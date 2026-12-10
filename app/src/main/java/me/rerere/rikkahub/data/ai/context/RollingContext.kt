package me.rerere.rikkahub.data.ai.context

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.adjustSeparatedCachePromptTokens
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlin.math.max
import kotlin.time.Clock

/**
 * 一个对话的滚动摘要（本项目的自定义功能，和助手级记忆文件互不相干）。
 *
 * [sourceMessageIds] 是摘要覆盖的前缀消息 id，读取时按「最长公共前缀」重新对账：
 * 重新生成/编辑大分支末尾的消息不会让整份摘要作废，只有被改动位置之后的覆盖会失效。
 *
 * 摘要以 JSON 存在 conversationentity 的 `rolling_summary` 列里（`Migration_32_33` 新增），
 * 旧数据这一列是空串，解码失败按「没有摘要」处理，不会影响启动或请求组装。
 */
@Serializable
data class RollingContextSummary(
    val content: String = "",
    /** 摘要覆盖的前缀消息 id，顺序与对话里的顺序一致 */
    val sourceMessageIds: List<String> = emptyList(),
    val updatedAtMillis: Long = 0L,
    /** 已经续压过多少次：续压时告诉模型「这是第几次合并」，也方便排查 */
    val compressionCount: Int = 0,
    /**
     * 上一版摘要（单级，不递归）：每次重新压缩时把被替换的那一版挂在这里，
     * 抽屉「压缩摘要」弹窗可一键换回——这正是「第二次压缩不满意」的撤销入口。
     * 老数据没有这个字段，反序列化为 null。
     */
    val previous: RollingContextSummary? = null,
)

/**
 * 撤销本次压缩：把上一版摘要提为当前，本次结果丢弃。
 *
 * 一次性操作——previous 置空、按钮随之消失，没有重做；下次压缩会重新挂快照。
 * [sourceMessageIds] 随摘要一起还原，写回后覆盖对齐（最长公共前缀）自动接管。
 * 没有上一版返回 null（调用方无操作）。
 */
fun RollingContextSummary?.rollback(): RollingContextSummary? {
    val prev = this?.previous ?: return null
    return prev.copy(previous = null)
}

/**
 * 一次压缩计划：把 [messagesToSummarize] 并入旧摘要，覆盖到 [sourceMessageIds] 为止。
 *
 * [targetTokens] 是这次摘要本身的目标 token 数（= 阈值的四分之一，夹在
 * [MIN_SUMMARY_TOKENS]~[MAX_SUMMARY_TOKENS]），首压时直接作为摘要请求的 maxTokens 与
 * 提示词里的 `{target_tokens}`；合并续压时改用 [MAX_SUMMARY_TOKENS]（扩展规范口径）。
 */
data class RollingContextPlan(
    val previousSummary: RollingContextSummary?,
    val messagesToSummarize: List<UIMessage>,
    val sourceMessageIds: List<String>,
    val coveredCount: Int,
    val targetTokens: Int = 0,
)

/**
 * 注入到请求里的内容。
 *
 * [dropCount] 是被摘要覆盖、这次请求不再发送的前缀条数（只有真正位于用户轮边界、且摘要非空时才非 0）；
 * [injectionBlock] 是并进第一条 system 尾部的摘要块；[recalledBlock] 是按世界书 `@D=4` 深度
 * 插入的 `<history_context_recall>` 原文召回块（见 [insertHistoryRecallAtDepth]）。
 *
 * 两块**不合并**成一个字符串：落点不同，拼一起就必然有一块放错位置。
 */
data class RollingContextInjection(
    val summary: RollingContextSummary?,
    val coveredCount: Int,
    val dropCount: Int,
    val injectionBlock: String,
    val recalledBlock: String = "",
)

/**
 * 语义上的最低阈值：低于这个数的对话压了也没什么可省的。
 *
 * 只用于设置页滑块的下限；阈值归一化不再拿它当门槛（扩展规范口径是 `>0` 即采用），
 * 见 [effectiveRollingContextThreshold]。
 */
const val MIN_ROLLING_CONTEXT_THRESHOLD_TOKENS = 4_000

/**
 * 压缩一次的结果（[RollingContextManager.compressNow] 的返回）。
 *
 * 只用来让调用方区分「压了 / 没东西可压 / 功能没开 / 正忙」；
 * 压缩本身的副作用与参数在阈值路径和手动路径之间完全一致（同一个 `compact`）。
 */
sealed interface RollingContextCompaction {
    data class Compacted(
        val plan: RollingContextPlan,
        val summary: RollingContextSummary,
    ) : RollingContextCompaction

    data object NothingToCompress : RollingContextCompaction

    data object Disabled : RollingContextCompaction

    data object Busy : RollingContextCompaction
}

/**
 * 这次新压进摘要的条数：计划覆盖的前缀，减去旧摘要已经覆盖的那一段。
 *
 * 续压时计划里带的是「旧覆盖 + 新一段」，直接拿 `sourceMessageIds.size` 报给用户会把之前压过的条数
 * 重复算一遍（越压越离谱），所以一律按差值算。
 */
fun RollingContextPlan.newlyCompressedCount(): Int =
    (sourceMessageIds.size - coveredCount).coerceAtLeast(0)

/**
 * 默认触发阈值：150K（扩展规范口径逐字照搬）。
 *
 * 大窗口模型下注意力在 150K 内可靠，压到这个量级再压；用户按公益站体验要求从 128K 上调。
 * 阈值完全由配置决定，**不参考模型上下文窗口**：模型目录里的 contextWindowTokens
 * 经常过时或不准（写着 128K 实际 1M），按它折算安全线会在错误的数字上提前触发压缩。
 * 需要时在设置页手动调 `DisplaySetting.rollingContextThresholdTokens`。
 */
const val DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS = 150_000

/** 保留窗口最少保留几条消息（扩展规范 `MIN_RECENT_MESSAGE_COUNT`）：至少留一条，避免把一切都压光 */
internal const val MIN_RECENT_MESSAGE_COUNT = 1

/** 少于等于这个条数的对话根本不进计划（扩展规范 `MIN_ROLLING_CONTEXT_MESSAGES`） */
private const val MIN_ROLLING_CONTEXT_MESSAGES = 1

/** 摘要目标 token = 阈值 / 4，夹在 [MIN_SUMMARY_TOKENS]~[MAX_SUMMARY_TOKENS]（扩展规范 `SUMMARY_TARGET_DIVISOR`） */
private const val SUMMARY_TARGET_DIVISOR = 4
private const val MIN_SUMMARY_TOKENS = 512

/** 合并续压时的摘要上限（扩展规范 `MAX_SUMMARY_TOKENS`）：旧摘要 + 新一段塞进一份完整档案 */
internal const val MAX_SUMMARY_TOKENS = 8_000

/** 可压内容不到阈值的十分之一就不压（扩展规范 `COMPRESSION_HYSTERESIS_DIVISOR`） */
private const val COMPRESSION_HYSTERESIS_DIVISOR = 10

/**
 * 无实报 usage 时兜底的固定开销下限（系统提示词/工具 schema，扩展规范 `MIN_CONTEXT_RESERVE_TOKENS`）。
 *
 * 保留窗口预算要从阈值里先把这块扣掉，否则压完的上下文仍然贴着阈值 → 下一轮立刻又触发。
 */
internal const val MIN_CONTEXT_RESERVE_TOKENS = 1_024

/** 摘要素材默认不做字符截断（对齐扩展规范 `summaryAsText(Int.MAX_VALUE)`），防止首压或大段压缩时把中段整天剧情掐掉 */
internal const val SUMMARY_SEGMENT_MAX_CHARS = Int.MAX_VALUE

/** 摘要块标记，单测按它断言注入形状（已去指纹化，避开已知预设特征词） */
const val ROLLING_CONTEXT_TAG = "session_context_notes"

/**
 * 摘要块的固定说明头（去指纹化改写，保留语义优先级：纪要优先于初始背景、让位于最新消息）。
 *
 * 末行就是开标签：摘要正文紧跟在它后面，再由 [buildRollingContextBlock] 补上闭标签。
 */
private const val ROLLING_CONTEXT_SYSTEM_PROMPT =
    "下列纪要整理自本会话较早轮次的已确认进展，请据此衔接上下文。" +
        "若此处记录的事实与初始背景存在出入，以纪要为准；" +
        "若后续最新消息另有推进或变动，以最新消息为准：\n" +
        "<$ROLLING_CONTEXT_TAG>"

/**
 * 归一化配置值：**>0 原样使用**，0/负数（未配置或已恢复默认）回退默认阈值。
 *
 * 扩展规范口径：阈值只认这一个数，不做任何基于模型窗口的折算，也不设「太小就忽略」的下限——
 * 用户填 4000 就是 4000（此前移植侧用 `>= 4000` 才采用，1~3999 全被静默换成 32K，
 * 与配置面板显示的数字对不上）。
 */
fun effectiveRollingContextThreshold(configuredThresholdTokens: Int): Int =
    configuredThresholdTokens.takeIf { it > 0 }
        ?: DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS

/**
 * 这个配置该不该压缩、按多少阈值压：开关关着时返回 null。
 *
 * 阈值路径和手动触发路径共用这一个判定（与源仓库同名同义），
 * 手动压缩的「DISABLED」就是它返回 null——两条入口对「功能有没有开」不会有两种答案。
 */
fun automaticRollingContextThreshold(
    enabled: Boolean,
    configuredThresholdTokens: Int,
): Int? = if (enabled) {
    effectiveRollingContextThreshold(configuredThresholdTokens)
} else {
    null
}

/** 摘要覆盖了多少条前缀消息：最长公共前缀匹配，不是全等 */
fun RollingContextSummary.coveredMessageCount(messages: List<UIMessage>): Int {
    if (sourceMessageIds.isEmpty()) return 0
    val limit = minOf(sourceMessageIds.size, messages.size)
    var covered = 0
    while (covered < limit && messages[covered].id.toString() == sourceMessageIds[covered]) {
        covered++
    }
    return covered
}

/**
 * 计划覆盖的前缀，在 [messages] 里是否仍然成立（源 `RollingContext.kt` 同名同义）。
 *
 * 压缩要跑几十秒，期间用户可能重新生成/编辑消息让分支整体换掉：
 * 那时按旧分支算出来的 `sourceMessageIds` 指向已经不存在的消息，落库后下次对账会在分叉点截断
 * （极端情况直接归零）→ 摘要不进请求、原文被重新发出去，等于白压还倒亏。
 */
fun RollingContextPlan.isStillApplicableTo(messages: List<UIMessage>): Boolean =
    sourceMessageIds.size <= messages.size &&
        messages.take(sourceMessageIds.size).map { it.id.toString() } == sourceMessageIds

/**
 * 落库前的会话一致性校验（源 `ChatService.refreshRollingContextSummary` 里同一道闸）。
 *
 * @throws IllegalStateException 会话在压缩期间变过：摘要被另一次压缩先落库，或计划覆盖的前缀已经不成立。
 *   抛出即意味着**不保存、不索引**，上层按失败处理（后台路径记日志，手动路径报 FAILED）。
 */
fun requireCompressionStillApplicable(
    plan: RollingContextPlan,
    latestStoredSummary: RollingContextSummary?,
    latestMessages: List<UIMessage>,
) {
    val summaryChanged = latestStoredSummary?.sourceMessageIds.orEmpty() != plan.previousSummary?.sourceMessageIds.orEmpty()
    if (summaryChanged || !plan.isStillApplicableTo(latestMessages)) {
        throw IllegalStateException("Conversation changed while compression was running")
    }
}

/**
 * 本次摘要的目标 token 数：阈值的四分之一，夹 512~8000（扩展规范 `RollingContext.kt:172-173,432-434`）。
 *
 * 它同时决定两件事：保留窗口预算里要先预留多少给摘要，以及首压时摘要请求的 maxTokens /
 * 提示词里的 `{target_tokens}`。
 */
internal fun rollingContextTargetSummaryTokens(effectiveThreshold: Int): Int =
    (effectiveThreshold / SUMMARY_TARGET_DIVISOR).coerceIn(MIN_SUMMARY_TOKENS, MAX_SUMMARY_TOKENS)

/**
 * 保留窗口的 token 预算（扩展规范公式，逐项照抄）：
 *
 * ```
 * min(threshold − overhead − targetSummary, threshold / 2)
 * ```
 *
 * 150K 阈值下得 ≈75K（此前移植侧是 `max(threshold/4, 2000)` → 37.5K，保留近文少一半）。
 * 封顶「阈值一半」的原因写在扩展规范注释里：公式给 125K 时压完 working 恒贴阈值，裁决全靠滞后线，
 * 而未覆盖尾巴（20 条≈11.9K）离 15K 只差 3K → 重新生成多塞两条消息就把线踩过，触发重压。
 * 砍到 75K 后压完 working≈105K、toSummarize=0，离阈值和滞后线都远。
 *
 * [force] 是「整段压光」语义，保留窗口为 0；[manual] 再按当前上下文一半封顶，
 * 否则对话本身还装得下整个保留窗口时可压内容为零、点了按钮毫无反应。
 */
internal fun rollingContextKeepTokenBudget(
    effectiveThreshold: Int,
    workingTokens: Int,
    force: Boolean = false,
    manual: Boolean = false,
    overheadTokens: Int = lastMeasuredFixedOverhead,
): Int {
    if (force) return 0
    val overhead = overheadTokens.coerceAtLeast(MIN_CONTEXT_RESERVE_TOKENS)
    val targetSummaryTokens = rollingContextTargetSummaryTokens(effectiveThreshold)
    val thresholdBudget = (effectiveThreshold - overhead - targetSummaryTokens)
        .coerceAtLeast(0)
        .coerceAtMost(effectiveThreshold / 2)
    return if (manual) minOf(thresholdBudget, workingTokens / 2) else thresholdBudget
}

/**
 * 计算这次是否要压缩、压缩哪一段（判定与参数全部按扩展规范对齐）。
 *
 * 规则：
 * - 判定值 = 供应商实报的 promptTokens 直出（见 [estimateActiveContextTokens]），不到阈值不压；
 * - 保留窗口预算 = [rollingContextKeepTokenBudget]（阈值 − 固定开销 − 摘要目标，封顶阈值一半），
 *   至少保留 [MIN_RECENT_MESSAGE_COUNT] 条，且窗口**从用户轮开始**；
 * - 可压内容太薄（不到阈值的十分之一）不压，避免「每发一条消息就压一遍」的循环压缩；
 * - [force] 跳过阈值与滞后判定，保留窗口为 0（一次性压光的语义）；
 * - [manual] 用户手动点「立即压缩」：跳过阈值与滞后判定，**保留**自适应最近窗口
 *   （按当前上下文一半再封顶），等价于「提前触发的自动压缩」，而不是 [force] 那种把整段压光；
 * - [targetTokensOverride] 给人工指定摘要目标（扩展规范 `targetTokensOverride`）；
 * - [pruneTransient] 参与估算的瞬态内容裁剪（扩展规范 `enableTransientContentPrune`）。
 *   本仓库还没有 `pruneOldTransientContent`，参数保留默认 false 以便调用侧将来接线。
 */
fun createRollingContextPlan(
    messages: List<UIMessage>,
    storedSummary: RollingContextSummary?,
    thresholdTokens: Int,
    force: Boolean = false,
    manual: Boolean = false,
    targetTokensOverride: Int? = null,
    pruneTransient: Boolean = false,
): RollingContextPlan? {
    if (messages.size <= MIN_ROLLING_CONTEXT_MESSAGES) return null

    val effectiveThreshold = effectiveRollingContextThreshold(thresholdTokens)
    val coveredCount = storedSummary?.coveredMessageCount(messages) ?: 0
    val previousSummary = storedSummary?.takeIf { coveredCount > 0 }
    val unsummarizedMessages = messages.drop(coveredCount)
    val workingTokens = estimateActiveContextTokens(messages, previousSummary, pruneTransient)
    // 锚点对账：最近一次实报输入量（= 气泡下数字）。有实报时 working 就等于它
    val providerUsage = lastProviderPromptTokens(messages, storedSummary)
    if (!force && !manual && workingTokens < effectiveThreshold) {
        RollingDiagnostics.record(
            "plan",
            "skip:belowThreshold working=$workingTokens threshold=$effectiveThreshold " +
                "providerUsage=$providerUsage " +
                "summary=${storedSummary != null} savedIds=${storedSummary?.sourceMessageIds?.size ?: 0} " +
                "covered=$coveredCount msgs=${messages.size}",
        )
        return null
    }

    val targetSummaryTokens = rollingContextTargetSummaryTokens(effectiveThreshold)
    val overhead = lastMeasuredFixedOverhead.coerceAtLeast(MIN_CONTEXT_RESERVE_TOKENS)
    val keepTokenBudget = rollingContextKeepTokenBudget(
        effectiveThreshold = effectiveThreshold,
        workingTokens = workingTokens,
        force = force,
        manual = manual,
    )
    val keepCount = unsummarizedMessages.recentWindowCount(
        tokenBudget = keepTokenBudget,
        pruneTransient = pruneTransient,
    )
    val messagesToSummarize = unsummarizedMessages.dropLast(keepCount)
    if (messagesToSummarize.isEmpty()) {
        RollingDiagnostics.record(
            "plan",
            "skip:beyondKeepEmpty working=$workingTokens threshold=$effectiveThreshold " +
                "covered=$coveredCount unsummarized=${unsummarizedMessages.size} keepCount=$keepCount " +
                "keepBudget=$keepTokenBudget overhead=$overhead msgs=${messages.size}",
        )
        return null
    }
    // 滞后阈值：本次可压缩的内容太少（例如上一轮刚压缩完，只新增了一两条小消息）时不压缩。
    // 否则固定开销（系统提示词/工具 schema）会让估算长期贴着阈值，造成「每发一条新消息就压一遍、
    // 每次只压掉几条」的循环压缩，同时把长文本反复发给压缩模型。
    if (!force && !manual &&
        estimateContextTokens(messagesToSummarize) < effectiveThreshold / COMPRESSION_HYSTERESIS_DIVISOR
    ) {
        RollingDiagnostics.record(
            "plan",
            "skip:hysteresis compressible=${estimateContextTokens(messagesToSummarize)} " +
                "need=${effectiveThreshold / COMPRESSION_HYSTERESIS_DIVISOR} covered=$coveredCount " +
                "summary=${storedSummary != null} msgs=${messages.size}",
        )
        return null
    }

    RollingDiagnostics.record(
        "plan",
        "PLAN TRIGGERED: working=$workingTokens " +
            (if (manual) "(manual, threshold=$effectiveThreshold ignored)" else ">= threshold=$effectiveThreshold") + " " +
            "providerUsage=$providerUsage " +
            "summary=${storedSummary != null} savedIds=${storedSummary?.sourceMessageIds?.size ?: 0} " +
            "covered=$coveredCount msgs=${messages.size} toSummarize=${messagesToSummarize.size} " +
            "overhead=$overhead keepBudget=$keepTokenBudget keepCount=$keepCount " +
            "targetSummary=$targetSummaryTokens compressible=${estimateContextTokens(messagesToSummarize)}",
    )
    return RollingContextPlan(
        previousSummary = previousSummary,
        messagesToSummarize = messagesToSummarize,
        sourceMessageIds = messages.take(coveredCount + messagesToSummarize.size).map { it.id.toString() },
        coveredCount = coveredCount,
        targetTokens = targetTokensOverride ?: targetSummaryTokens,
    )
}

fun estimateContextTokens(messages: List<UIMessage>): Int = messages.sumOf(::estimateMessageTokens)

/**
 * 估算「实际会发送」的消息 token。
 *
 * 扩展规范在这里先做瞬态内容裁剪（旧图片/搜索结果被占位文本替换后不再计入多模态大块 token）；
 * 本仓库尚未移植 `pruneOldTransientContent`，所以 [pruneEnabled] 目前不改变结果——
 * 参数先留着，等裁剪实现接进来时只需在这里分叉，调用侧签名不用再改一遍。
 */
fun estimateSentContextTokens(
    messages: List<UIMessage>,
    @Suppress("UNUSED_PARAMETER") pruneEnabled: Boolean = false,
): Int = estimateContextTokens(messages)

fun estimateMessageTokens(message: UIMessage): Int {
    val parts = message.parts.sumOf(::estimatePartTokens)
    val produced = message.usage?.completionTokens ?: 0
    return max(parts, produced) + MESSAGE_OVERHEAD_TOKENS
}

/**
 * 进程级的「固定开销反推」缓存：真实输入量 − 摘要 − 窗口本地估算。
 *
 * 只用于两件事：保留窗口预算里扣掉固定开销、以及**无实报时**兜底加回来。
 * 它**不参与触发判定**——扩展规范注释记录了教训：中文本地估算 1 字≈1 token 系统性高于实报分词，
 * 反推结果常为负、被钳到 0 后恒等式断裂，判定退化为纯本地估算，比实报虚高 15~20% 导致提前压缩。
 */
@Volatile
private var lastMeasuredFixedOverhead = 0

/**
 * 仅测试用：清掉进程级的「固定开销反推」缓存。
 *
 * 这个值按设计是跨请求累积的（无实报时拿它兜底），但单元测试共用一个 JVM，
 * 前一个用例反推出的大开销会让后一个用例的保留窗口被撑爆、算不出可压内容。
 */
internal fun resetMeasuredFixedOverheadForTest() {
    lastMeasuredFixedOverhead = 0
}

/**
 * 这条消息实报的**输入量**，已按「未命中 + 命中」口径归一化；无实报返回 null。
 *
 * 必须走 [UIMessage.lastRequestUsage]（而非多步累计的 `usage`）：开启「抗截断（`game_content`）」
 * 或其他多轮工具调用时，`usage.promptTokens` 是多步之和（通常会翻倍到 2 倍以上），直接读会让
 * 压缩判定在刚压缩完、实际上下文仅 ~80K 时就误判超过 150K 阈值而反复触发压缩。
 * 同时走 `adjustSeparatedCachePromptTokens()` 修正部分渠道分离上报缓存命中的口径问题。
 */
internal fun UIMessage.reportedPromptTokens(): Int? =
    lastRequestUsage()?.adjustSeparatedCachePromptTokens()?.promptTokens?.takeIf { it > 0 }

/**
 * 这条消息是否是在 [summary] 落库之后才发起请求的。
 *
 * 压缩在后台跑几十秒：在它落库前就已生成（或并发生成）的消息，其 `reportedPromptTokens()`
 * 统计的是压缩前的全量历史（例如 155K），而不是压缩后的上下文（例如 83K）。
 * 若不排除这些压缩前的旧消息，即使它们处于保留窗口内（不在 `sourceMessageIds` 中），
 * 下一轮也会被误读成 155K 从而立刻触发第二次压缩并污染 `lastMeasuredFixedOverhead`。
 */
private fun UIMessage.wasRequestedAfter(summary: RollingContextSummary?): Boolean {
    val updatedAt = summary?.updatedAtMillis ?: return true
    if (updatedAt <= 0L) return true
    val msgMillis = createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
    return msgMillis >= updatedAt
}

/** 最近一条带实报 usage 的请求输入量（= 本轮实际发送的 prompt tokens）；无实报返回 null。 */
internal fun lastProviderPromptTokens(
    messages: List<UIMessage>,
    storedSummary: RollingContextSummary?,
): Int? {
    val coveredCount = storedSummary?.coveredMessageCount(messages) ?: 0
    val validSummary = storedSummary?.takeIf { coveredCount > 0 }
    val measuredMessageIndex = messages.indexOfLast { message ->
        message.reportedPromptTokens() != null &&
            message.id.toString() !in validSummary?.sourceMessageIds.orEmpty() &&
            message.wasRequestedAfter(validSummary)
    }
    return measuredMessageIndex.takeIf { it >= 0 }?.let { messages[it].reportedPromptTokens() }
}

/**
 * 判定值：**供应商实报的 promptTokens（气泡下那个数字）直出**，不叠加任何本地估算。
 *
 * 实报已含系统提示词/工具/摘要/当时的全部尾部，是最诚实的数字；阈值余量本来就宽裕，
 * 不需要更精准。历史教训（保留在此防止回退）：旧实现走「反推固定开销再 + 摘要 + 全尾部本地估算」，
 * 反推常为负被钳掉后 working 退化为纯本地估算，比实报虚高 ~15-20%，导致提前压缩
 * （用户实测：气泡 80 多 K 时判定 100K 过线）。
 *
 * 无实报兜底（供应商不上报 usage 的极少数情况）：本地估算 + 上次反推的固定开销下限。
 *
 * @param pruneTransient 估算前是否先做瞬态内容裁剪（本仓库未移植，见 [estimateSentContextTokens]）
 */
fun estimateActiveContextTokens(
    messages: List<UIMessage>,
    storedSummary: RollingContextSummary?,
    pruneTransient: Boolean = false,
): Int {
    val coveredCount = storedSummary?.coveredMessageCount(messages) ?: 0
    val validSummary = storedSummary?.takeIf { coveredCount > 0 }
    val summaryTokens = validSummary.orEmptySummaryTokens()

    val measuredMessageIndex = messages.indexOfLast { message ->
        message.reportedPromptTokens() != null &&
            message.id.toString() !in validSummary?.sourceMessageIds.orEmpty() &&
            message.wasRequestedAfter(validSummary)
    }
    val measuredUsage = measuredMessageIndex.takeIf { it >= 0 }
        ?.let { messages[it].reportedPromptTokens() }

    if (measuredUsage != null) {
        val measuredWindowTokens = estimateSentContextTokens(
            messages.drop(coveredCount).take((measuredMessageIndex - coveredCount).coerceAtLeast(0)),
            pruneTransient,
        )
        // 固定开销反推仅用于 keepBudget 与无实报兜底，不参与触发判定
        lastMeasuredFixedOverhead = (measuredUsage - summaryTokens - measuredWindowTokens).coerceAtLeast(0)
        return measuredUsage
    }

    // 无实报兜底：本地估算 + 上次反推的固定开销下限
    val fixedOverhead = lastMeasuredFixedOverhead.coerceAtLeast(MIN_CONTEXT_RESERVE_TOKENS)
    return fixedOverhead + summaryTokens +
        estimateSentContextTokens(messages.drop(coveredCount), pruneTransient)
}

/** 中文按 1 字 1 token，其他字符按 4 字符 1 token 粗估 */
fun estimateTextTokens(text: String): Int {
    if (text.isBlank()) return 0
    val cjk = text.count(::isCjkCharacter)
    val other = text.length - cjk
    return cjk + (other + 3) / 4
}

private fun RollingContextSummary?.orEmptySummaryTokens(): Int = this?.content?.let(::estimateTextTokens) ?: 0

@Suppress("DEPRECATION")
private fun estimatePartTokens(part: UIMessagePart): Int = when (part) {
    is UIMessagePart.Text -> estimateTextTokens(part.text)
    is UIMessagePart.Reasoning -> estimateTextTokens(part.reasoning)
    is UIMessagePart.Tool -> estimateTextTokens(part.input) + part.output.sumOf(::estimatePartTokens)
    is UIMessagePart.ServerTool -> estimateTextTokens(part.input?.toString().orEmpty()) +
        estimateTextTokens(part.output?.toString().orEmpty())

    is UIMessagePart.ToolCall -> estimateTextTokens(part.arguments)
    is UIMessagePart.ToolResult -> estimateTextTokens(part.content.toString()) +
        estimateTextTokens(part.arguments.toString())

    is UIMessagePart.Image -> IMAGE_TOKEN_ESTIMATE
    is UIMessagePart.Video -> VIDEO_TOKEN_ESTIMATE
    is UIMessagePart.Audio -> AUDIO_TOKEN_ESTIMATE
    is UIMessagePart.Document -> DOCUMENT_TOKEN_ESTIMATE
    is UIMessagePart.Notice -> estimateTextTokens(part.text)
    UIMessagePart.Search -> 0
}

private fun isCjkCharacter(character: Char): Boolean =
    character in '\u3040'..'\u30ff' || character in '\u3400'..'\u4dbf' || character in '\u4e00'..'\u9fff'

/**
 * 摘要注入块：并进**第一条 system 消息的尾部**（扩展规范 `GenerationLoop.kt:893-915` 口径）。
 *
 * 为什么不单独占一条中段 system、也不丢到最后一条用户消息：
 * - 独立中段 system 块：用户实测（Gemini 经 opencode-go 网关）压缩后缓存恒卡在 ~20K / 0 两态，
 *   疑似网关按「第一条之前的固定区 + 逐块切分」做隐式缓存，中段块每轮被路由到不同缓存分片；
 *   并入 systemInstruction 所在的首块前缀后回到正常命中。
 * - 丢最尾：摘要成了「最新消息」，模型会复读它（召回块当年就踩过这条）。
 *
 * 覆盖条数只用于裁剪，**不写进注入文本**（扩展规范同）。形状固定（单测断言）。
 */
fun buildRollingContextBlock(summary: RollingContextSummary): String = buildString {
    append("\n\n")
    append(ROLLING_CONTEXT_SYSTEM_PROMPT)
    appendLine()
    append(summary.content.trim())
    appendLine()
    append("</$ROLLING_CONTEXT_TAG>")
}

/**
 * 把摘要块追加到**第一条 system 消息**的首个文本部件尾部（与扩展规范 `appendSystemText` 同构）。
 *
 * 没有 system 消息时退化为单独一条 system（前缀本身为空，行为等价旧版）。
 * 块为空、或没有可追加的消息时原样返回。
 */
fun List<UIMessage>.appendRollingContextSummary(block: String?): List<UIMessage> {
    if (block.isNullOrBlank()) return this
    val systemIndex = indexOfFirst { it.role == MessageRole.SYSTEM }
    if (systemIndex < 0) {
        return listOf(UIMessage.system(prompt = block.trim())) + this
    }
    val system = this[systemIndex]
    val textIndex = system.parts.indexOfFirst { it is UIMessagePart.Text }
    val parts = if (textIndex >= 0) {
        val textPart = system.parts[textIndex] as UIMessagePart.Text
        system.parts.toMutableList().also {
            it[textIndex] = textPart.copy(text = textPart.text + block)
        }
    } else {
        system.parts + UIMessagePart.Text(block.trim())
    }
    return toMutableList().also { it[systemIndex] = system.copy(parts = parts) }
}

/**
 * 从 system 文本中拆出滚动压缩摘要块（`ROLLING_CONTEXT_SYSTEM_PROMPT` + `<rolling_context_summary>...</rolling_context_summary>`）。
 *
 * 返回 `(剥离摘要后的其余 system 文本, 摘要块正文)`；未命中时摘要块为 null。
 * 供 `KunlunBypass.wrapStepIfEnabled` 在开启抗输入审时把摘要从外层 `SYSTEM` 搬入工具定义 `<content>` 头部。
 */
internal fun extractRollingContextSummaryBlock(text: String): Pair<String, String?> {
    val endTag = "</$ROLLING_CONTEXT_TAG>"
    val tagStart = text.indexOf("<$ROLLING_CONTEXT_TAG>")
    if (tagStart < 0) return text to null
    val endIdx = text.indexOf(endTag, tagStart)
    if (endIdx < 0) return text to null
    val promptStart = text.lastIndexOf(ROLLING_CONTEXT_SYSTEM_PROMPT, tagStart)
    val startIdx = if (promptStart >= 0) promptStart else tagStart
    val blockEnd = endIdx + endTag.length
    val summaryBlock = text.substring(startIdx, blockEnd).trim()
    val before = text.substring(0, startIdx).trimEnd()
    val after = text.substring(blockEnd).trimStart()
    val remaining = when {
        before.isEmpty() -> after
        after.isEmpty() -> before
        else -> "$before\n\n$after"
    }
    return remaining to summaryBlock
}

/** 召回块插入深度（世界书 @D 同款语义：1 = 最后一条消息之前，默认 4；扩展规范 `HISTORY_RECALL_INJECT_DEPTH`）。 */
const val HISTORY_RECALL_INJECT_DEPTH = 4

/**
 * 把 [block]（`<history_context_recall>` 原文召回块）按世界书 `@D` 深度语义插入到倒数第 [depth] 条消息之前
 * （对齐扩展规范 `GenerationLoop.kt:105-107, 1080-1086`）：
 * - 不钉在头部：否则每轮召回变化都会打断全段历史前缀缓存；
 * - 不丢在最后一条消息末尾：否则召回内容成为「最新消息」，实测会诱导模型复读它，
 *   开启昆仑破限载体时也会落在 `<content>` 末段紧邻「继续。」；
 * - 深度插入（默认 4）后前缀绝大多数历史仍可命中，召回块之后垫着最近几条对话。
 *   插入位置限在对话区（不跨过开头的 `SYSTEM`/摘要前缀），并避开 `USER → ASSISTANT(含Tool)` / `TOOL` 边界。
 */
fun List<UIMessage>.insertHistoryRecallAtDepth(
    block: String?,
    depth: Int = HISTORY_RECALL_INJECT_DEPTH,
): List<UIMessage> {
    if (block.isNullOrBlank()) return this
    val recallMessage = UIMessage.system(prompt = block.trim()).copy(isSynthetic = true)
    val firstDialogueIndex = indexOfFirst { it.role != MessageRole.SYSTEM }
    if (firstDialogueIndex < 0) return this + recallMessage
    val clampedDepth = depth.coerceAtLeast(0)
    var insertIndex = (size - clampedDepth).coerceIn(firstDialogueIndex, size)
    while (insertIndex > firstDialogueIndex) {
        val prev = getOrNull(insertIndex - 1)
        val curr = getOrNull(insertIndex)
        val breaksToolTurn = (prev?.role == MessageRole.USER &&
            curr?.role == MessageRole.ASSISTANT &&
            curr.getTools().isNotEmpty()) ||
            curr?.role == MessageRole.TOOL
        if (breaksToolTurn) {
            insertIndex--
        } else {
            break
        }
    }
    return take(insertIndex) + recallMessage + drop(insertIndex)
}

/**
 * 从末尾往前数，在 [tokenBudget] 以内尽量多保留消息，且窗口**必须从用户轮开始**。
 *
 * 末尾往前走时，窗口起点若落在助手消息上就继续往前推到最近的 user——请求不能从助手消息开始。
 * 这里只往前推（丢弃窗口里靠前的非 user 消息），**绝不往回扩**：往回扩会把一整条超长文档轮次
 * 重新拉进请求，压缩等于白做（扩展规范注释里的原话）。
 *
 * [pruneTransient] 扩展规范按整窗裁剪后的总量均摊估算；本仓库未移植瞬态裁剪，两种取值结果相同。
 */
internal fun List<UIMessage>.recentWindowCount(tokenBudget: Int, pruneTransient: Boolean = false): Int {
    var count = 0
    var tokens = 0
    for (index in lastIndex downTo 0) {
        val next = estimateMessageTokens(this[index]).coerceAtLeast(1)
        if (count >= MIN_RECENT_MESSAGE_COUNT && tokens + next > tokenBudget) break
        count++
        tokens += next
    }
    var startIndex = (size - count).coerceAtLeast(0)
    while (startIndex < size && this[startIndex].role != MessageRole.USER) {
        startIndex++
    }
    return size - startIndex
}

/** 一段消息压成纯文本，带 [user]/[assistant] 前缀，供摘要提示词使用（默认全量保留，不掐头去尾丢失中段事件） */
fun buildSegmentText(messages: List<UIMessage>, maxChars: Int = SUMMARY_SEGMENT_MAX_CHARS): String {
    val text = messages
        .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT || it.role == MessageRole.SYSTEM }
        .mapNotNull { message ->
            val content = message.toText().trim()
            if (content.isEmpty()) return@mapNotNull null
            val role = when (message.role) {
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                else -> "system"
            }
            "[$role] $content"
        }
        .joinToString(separator = "\n\n")
        .trim()
    if (maxChars == Int.MAX_VALUE || text.length <= maxChars) return text
    val head = (maxChars * 2) / 3
    val tail = maxChars - head
    return text.take(head) + "\n\n…（中间省略）…\n\n" + text.takeLast(tail)
}

/**
 * 摘要素材（首压）：只有待摘要的对话正文。
 *
 * 只有「覆盖 > 0 但正文为空」这种边缘态才会带上旧摘要，且标成「仅供参考、不要复述」，
 * 与压缩提示词规则 8 配套。
 */
fun RollingContextPlan.toCompressionContent(): String = buildString {
    previousSummary?.takeIf { it.content.isNotBlank() }?.let { summary ->
        appendLine("[Existing summary for reference only — do NOT repeat it in your output]")
        appendLine(summary.content)
        appendLine()
    }
    append(buildSegmentText(messagesToSummarize))
}

/**
 * 摘要素材（合并续压）——**除首轮外的唯一路径**。
 *
 * 旧摘要不带「参考别复述」标记：它作为普通素材和新对话一起整体重压成一份完整摘要（四栏档案）。
 * 压缩提示词规则 8 只对 `[Existing summary ...]` 生效，这里换成规则 9 认的标记头，
 * 模型据此把旧叙述一并吸收进同一份档案，栏头不重复、事实不丢。
 */
fun RollingContextPlan.toMergeCompressionContent(): String = buildString {
    previousSummary?.takeIf { it.content.isNotBlank() }?.let { summary ->
        appendLine("[Previous summary — integrate it with the new conversation below into ONE complete summary]")
        appendLine(summary.content)
        appendLine()
    }
    append(buildSegmentText(messagesToSummarize))
}

/** 模型返回空/失败时退化成「旧摘要 + 原文节选」，保证摘要不会因为一次失败的请求丢掉；不按 8000 硬截断正文，仅设 32000 字符防极端异常 */
fun mergeRollingSummaryContent(previousSummary: String?, generated: String, maxChars: Int = 32_000): String {
    val cleaned = generated.trim()
    if (cleaned.isNotEmpty()) return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars)
    val previous = previousSummary?.trim().orEmpty()
    return previous.take(maxChars)
}

fun newRollingContextSummary(
    previous: RollingContextSummary?,
    generated: String,
    sourceMessageIds: List<String>,
    nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
): RollingContextSummary = RollingContextSummary(
    content = mergeRollingSummaryContent(previous?.content, generated),
    sourceMessageIds = sourceMessageIds,
    updatedAtMillis = nowMillis,
    compressionCount = (previous?.compressionCount ?: 0) + 1,
    // 被替换的旧摘要挂进 previous 供撤销；压平成单级，避免链表无限长
    previous = previous?.copy(previous = null),
)

private const val MESSAGE_OVERHEAD_TOKENS = 4
private const val IMAGE_TOKEN_ESTIMATE = 1_024
private const val AUDIO_TOKEN_ESTIMATE = 4_096
private const val VIDEO_TOKEN_ESTIMATE = 8_192
private const val DOCUMENT_TOKEN_ESTIMATE = 32
