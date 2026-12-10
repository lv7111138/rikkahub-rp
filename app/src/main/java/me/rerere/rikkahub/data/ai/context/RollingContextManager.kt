package me.rerere.rikkahub.data.ai.context

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.BeatPlanRegistry
import me.rerere.rikkahub.data.ai.ChatTurnContext
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.ai.KunlunOutputSanitizer
import me.rerere.rikkahub.data.ai.OracleOutputSanitizer
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.backgroundTextGenerationParams
import me.rerere.rikkahub.data.ai.prompts.RollingCompressionPromptParts
import me.rerere.rikkahub.data.ai.prompts.buildRollingCompressionPromptParts
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import me.rerere.rikkahub.data.ai.transformers.GameContentTransformer
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.memory.HistoryFragmentService
import me.rerere.rikkahub.data.memory.buildBeatRecallQuery
import me.rerere.rikkahub.data.memory.buildHistoryRecallIntentQuery
import me.rerere.rikkahub.data.memory.buildHistoryRecallQueryFromScanWindow
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.RollingContextRepository
import me.rerere.rikkahub.service.ChatGenerationForegroundService
import me.rerere.rikkahub.service.SessionActivity
import java.util.Collections
import java.util.Locale
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "RollingContext"

/**
 * 单次摘要调用超时：扩展规范 `ChatService.kt:264` 的 `ROLLING_SUMMARY_PER_CALL_TIMEOUT_MS`。
 *
 * 掐死的是「无响应的挂死调用」，不是「慢但有进展」的正常压缩——四栏档案在 8K 目标下
 * 本来就要几十秒，给到 180s 才既容得下慢站又不会把这一轮无限期拖住。
 */
internal const val ROLLING_SUMMARY_PER_CALL_TIMEOUT_MS = 180_000L

/** 压缩失败后的冷却时间：不做无限重试，下一轮再试 */
private const val RETRY_COOLDOWN_MS = 60_000L

/** 召回查询的 embedding 请求超时（秒）：挡在组装请求路径上，不能跟着对话请求等十分钟 */
private const val EMBEDDING_CALL_TIMEOUT_SECONDS = 30L

/**
 * 摘要请求的 maxTokens：首压用计划里的 `plan.targetTokens`（阈值四分之一，夹 512~8000），
 * 合并续压用 [MAX_SUMMARY_TOKENS]（8000，把旧档案和新一段塞进一份完整档案）。
 *
 * 扩展规范口径：摘要不设固定的小上限（此前移植侧恒 2048，四栏档案会被截断成残档）。
 * 这个数与提示词里的 `{target_tokens}` 是同一个值。
 */
internal fun rollingSummaryMaxTokens(plan: RollingContextPlan, hasPreviousSummary: Boolean): Int =
    if (hasPreviousSummary) MAX_SUMMARY_TOKENS else plan.targetTokens

/**
 * 按对话的滚动压缩（本项目自定义功能，和助手级记忆文件 `MemoryRepository` 无关）。
 *
 * 每轮组装请求时调 [prepare]：
 * 1. 读这个对话已存的摘要（有内存缓存）；
 * 2. 用全量历史算一次压缩计划，需要压缩就在后台打一份摘要请求（不阻塞本轮生成）；
 * 3. 返回给调用方的注入内容——摘要覆盖的前缀不再发送，摘要块并进第一条 system 尾部
 *    （召回块另有落点，见 `ChatRequestFactory.buildStep`）。
 *
 * 摘要请求走后台协程：阈值触发只发生在长对话里，一次额外的请求比「每轮多带几万 token」便宜得多。
 * 同一对话同时只跑一个摘要请求，失败后冷却一分钟，避免反复打同一份失败请求。
 */
class RollingContextManager(
    private val context: android.content.Context,
    private val repository: RollingContextRepository,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    // 本项目：召回原文碎片（源 ChatService 里直接用的 `HistoryFragmentService`）
    private val historyRecall: HistoryFragmentService,
    /**
     * 重新读一次「这个对话现在的最新消息」。
     *
     * 摘要请求要跑几十秒，期间会话可能被重新生成/编辑：落库前必须按最新消息重新对账
     * （[requireCompressionStillApplicable]）。只在保存前取一次，不做缓存。
     */
    private val latestMessages: suspend (Uuid) -> List<UIMessage> = { emptyList() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val retryAfter = Collections.synchronizedMap(mutableMapOf<String, Long>())

    /** 上次记过的「生效阈值」：只在变化时写诊断，避免每轮生成刷屏（见 [recordEffectiveThreshold]） */
    @Volatile
    private var lastRecordedThreshold: Int? = null

    /**
     * 组装本轮请求前调用：返回 null 表示这轮不注入（两个功能都关 / 没有摘要也没有可召回原文）。
     * 滚动压缩需要压缩时这里只负责起任务，摘要会在下一轮请求前生效。
     */
    suspend fun prepare(turn: ChatTurnContext, messages: List<UIMessage>): RollingContextInjection? {
        val display = turn.settings.displaySetting
        val summaryEnabled = display.enableRollingContextSummary
        // 开关语义照旧（源 Settings.kt:133 `vectorStorageEnabled`）：关着就不索引也不召回
        val recallEnabled = turn.settings.vectorStorageEnabled
        if (!summaryEnabled && !recallEnabled) return null
        val conversationId = turn.conversationId.toString()

        val stored = if (summaryEnabled) repository.load(conversationId) else null
        if (summaryEnabled) {
            recordEffectiveThreshold(display.rollingContextThresholdTokens)
            val plan = createRollingContextPlan(
                messages = messages,
                storedSummary = stored,
                thresholdTokens = display.rollingContextThresholdTokens,
            )
            if (plan != null) launchCompaction(turn, plan)
        }

        val covered = stored?.coveredMessageCount(messages) ?: 0
        val summary = stored?.takeIf { covered > 0 && it.content.isNotBlank() }
        // 只有「覆盖之后紧接一条用户消息」才裁掉前缀：请求不能从助手消息开始，也不能把工具调用拆开
        val dropCount = if (summary != null && messages.getOrNull(covered)?.role == MessageRole.USER) covered else 0
        val injectionBlock = summary?.let { buildRollingContextBlock(it) }.orEmpty()
        // 召回只看「本轮真的被跳过的原文」：没有跳过任何消息就没有可召回的东西
        // （源 ChatService.kt:1726 `if (requestMessageStartIndex > 0)`）
        val recalledBlock = if (recallEnabled && dropCount > 0) {
            retrieveRecall(turn, messages, dropCount)
        } else {
            ""
        }
        if (injectionBlock.isBlank() && recalledBlock.isBlank()) return null
        return RollingContextInjection(
            summary = summary,
            coveredCount = covered,
            dropCount = dropCount,
            injectionBlock = injectionBlock,
            recalledBlock = recalledBlock,
        )
    }

    /**
     * 召回查询要挡在组装请求的路径上，不能跟着对话请求等十分钟（provider 的 client 读超时 10 分钟）：
     * 超时就当这一轮没召回。源仓库没有这层超时（它的嵌入调用直接吊在请求路径上）。
     */
    private suspend fun retrieveRecall(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        dropCount: Int,
    ): String = try {
        val settings = turn.settings
        val beatQuery = buildBeatRecallQuery(BeatPlanRegistry.get(turn.conversationId.toString()))
        withTimeoutOrNull(EMBEDDING_CALL_TIMEOUT_SECONDS * 1000) {
            historyRecall.recallBlockForGeneration(
                settings = settings,
                conversationId = turn.conversationId,
                // 只召回「本轮真的被跳过的那段前缀」：源 ChatService.kt:1730 的 droppedMessages
                droppedMessages = messages.take(dropCount),
                // 当前分支选中消息集：碎片按它过滤，分支切换/重新生成自动休眠
                activeMessageIds = messages.map { it.id }.toSet(),
                // 查询 = 最近 N 条非系统消息(scanDepth) + 当前进行中的章纲/节拍 + 上一条回复截尾；指令前缀在服务侧统一加
                // （只给查询加、碎片不加，BGE 类 query/passage 用法）
                query = buildHistoryRecallQueryFromScanWindow(
                    messages = messages,
                    scanDepth = settings.vectorStorageScanDepth,
                    beatQuery = beatQuery,
                ),
                // 意图查询 = 纯 user（防场景回复把意图稀释，见 HistoryRecall 双向量）
                intentQuery = buildHistoryRecallIntentQuery(messages),
                // 当前进行中的章纲/节拍：单独打入同一批嵌入与词法通道，防止用户输入较短时被上文稀释
                beatQuery = beatQuery,
                // 实体加成：碎片命中助手/角色卡/人设名时打分加分（源 ChatService.kt:1745-1752）
                entities = recallEntities(turn),
            )
        }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "History recall skipped", e)
        ""
    }

    /** 实体加成名单：助手名 / 角色卡名 / 用户人设名 */
    private fun recallEntities(turn: ChatTurnContext): List<String> = listOfNotNull(
        turn.assistant.tavernData?.name?.takeIf { it.isNotBlank() },
        turn.assistant.name.takeIf { it.isNotBlank() },
        turn.settings.displaySetting.userNickname.takeIf { it.isNotBlank() },
    )

    /**
     * 把这次压掉的原文做成碎片索引，供以后召回；失败只打日志。
     * 开关与召回共用 `vectorStorageEnabled`（源 Settings.kt:133），分轮索引上限在服务里。
     */
    private suspend fun indexForRecall(turn: ChatTurnContext, plan: RollingContextPlan) {
        if (!turn.settings.vectorStorageEnabled) return
        runCatching {
            val indexed = withTimeoutOrNull(EMBEDDING_CALL_TIMEOUT_SECONDS * 1000) {
                historyRecall.indexMessages(
                    settings = turn.settings,
                    conversationId = turn.conversationId,
                    messages = plan.messagesToSummarize,
                )
            }
            Log.i(TAG, "History recall indexed ${indexed ?: 0} chunks")
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "History recall indexing skipped", it)
        }
    }

    /**
     * 阈值对账（你设的值 vs 实际生效值）。
     *
     * 只在**生效值变化时**记一条：这个函数每轮生成都跑，无条件记会把环形日志冲干净，
     * 反而看不到跳过/触发/保存这些真正要排查的行。
     */
    private fun recordEffectiveThreshold(configuredThresholdTokens: Int) {
        val effective = effectiveRollingContextThreshold(configuredThresholdTokens)
        if (effective == lastRecordedThreshold) return
        lastRecordedThreshold = effective
        RollingDiagnostics.record(
            "threshold",
            "configured=$configuredThresholdTokens(0=未设置→默认${DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS}) " +
                "effective=$effective",
        )
    }

    private fun launchCompaction(turn: ChatTurnContext, plan: RollingContextPlan) {
        val conversationId = turn.conversationId.toString()
        val now = Clock.System.now().toEpochMilliseconds()
        retryAfter[conversationId]?.let { retryAt ->
            if (now < retryAt) {
                // 压缩刚失败过：退避期内直接放弃这次，到期自动重试
                RollingDiagnostics.record(
                    "plan",
                    "skip:backoff retryingIn=${retryAt - now}ms covered=${plan.sourceMessageIds.size}",
                )
                return
            }
        }
        if (!inFlight.add(conversationId)) {
            // 这个对话已经有一份压缩在跑（可能是用户手动触发的那份）：本轮不重复压
            RollingDiagnostics.record(
                "plan",
                "skip:inflight covered=${plan.sourceMessageIds.size}",
            )
            return
        }
        scope.launch {
            try {
                compact(turn, plan)
            } catch (e: CancellationException) {
                RollingDiagnostics.record("cancel", "background compression cancelled")
                throw e
            } catch (e: Exception) {
                retryAfter[conversationId] = Clock.System.now().toEpochMilliseconds() + RETRY_COOLDOWN_MS
                RollingDiagnostics.record(
                    "error",
                    "background compression failed: ${e.javaClass.simpleName}: ${e.message}; " +
                        "backoff=${RETRY_COOLDOWN_MS}ms",
                )
                Log.w(TAG, "Rolling compaction failed for $conversationId", e)
            } finally {
                inFlight.remove(conversationId)
            }
        }
    }

    private suspend fun compact(turn: ChatTurnContext, plan: RollingContextPlan): RollingContextSummary {
        val settings = turn.settings
        val assistant = turn.assistant
        val hasPreviousSummary = plan.previousSummary?.content?.isNotBlank() == true
        // 摘要模型：settings.compressModelId（扩展规范同名字段）；留空或找不到时回落到该对话的聊天模型
        val model = settings.findModelById(settings.compressModelId) ?: turn.model
        val providerSetting = model.findProvider(settings.providers) ?: turn.providerSetting
        val requestedTokens = rollingSummaryMaxTokens(plan, hasPreviousSummary)
        // 提示词来自设置项（扩展规范 `settings.compressPrompt`，四栏档案 + 11 条规则），
        // 除首轮外一律「整体合并重写」：旧摘要作为素材带进去，产出的是一份完整的四栏档案，
        // 不是「旧档案 + 新段落」拼接（那样会堆出重复栏头）。
        // 拆成 SYSTEM（压缩规则）+ USER（<conversation> 对话素材），使抗输入审/抗截断
        // 在开启时可与正文/剧情助手一致地作用于压缩请求。
        val promptParts = buildRollingCompressionPromptParts(
            template = settings.compressPrompt,
            content = if (hasPreviousSummary) {
                plan.toMergeCompressionContent()
            } else {
                plan.toCompressionContent()
            },
            targetTokens = requestedTokens,
            locale = Locale.getDefault().displayName,
        )
        val initialMessages = buildRollingCompressionMessages(promptParts)
        // 不向 API 传 maxOutputTokens/max_tokens 硬上限（对齐扩展规范 ChatService.kt:2901 与
        // ChatRequestFactory.kt:261）：Gemini 等带思维链的模型会把思考计入 maxOutputTokens，
        // 若传 8000 会导致思考+正文超限被截断或返回空候选而直接失败；requestedTokens 仅作为
        // 提示词里的 {target_tokens} 软目标。
        val initialParams = backgroundTextGenerationParams(model, turn.conversationId)
        val (requestMessages, requestParams) = sealRollingCompressionRequest(
            assistant = assistant,
            messages = initialMessages,
            params = initialParams,
        )
        val estTokens = requestMessages.sumOf(::estimateMessageTokens) +
            requestParams.tools.sumOf { estimateTextTokens(it.description) }
        RollingDiagnostics.record(
            "compress",
            "model=${model.modelId} compressModelId=${settings.compressModelId} " +
                "target=$requestedTokens merge=$hasPreviousSummary " +
                "covered=${plan.sourceMessageIds.size} toSummarize=${plan.messagesToSummarize.size} " +
                "estContent=$estTokens kunlun=${KunlunBypass.isEnabled(assistant)} " +
                "gameContent=${GameContentTool.isEnabled(assistant)}",
        )
        // 摘要请求要跑几十秒，切后台时进程被回收会直接掐断网络请求（正文生成同一个坑）。
        // 借正文那把前台服务锁把它钉住，请求（含落库、索引）结束后释放。
        val keepAliveGenerationId = Uuid.random()
        val keepAliveStarted = runCatching {
            ChatGenerationForegroundService.acquire(
                context = context,
                generationId = keepAliveGenerationId,
                conversationId = turn.conversationId,
                activity = SessionActivity.Compressing,
            )
        }.getOrDefault(false)
        try {
        val result = try {
            withTimeout(ROLLING_SUMMARY_PER_CALL_TIMEOUT_MS) {
                usageRecorder.wrap(
                    providerManager.getProviderByType(providerSetting),
                    UsageTag(UsageSource.COMPRESSION, turn.assistant.id, turn.conversationId),
                ).generateText(
                    providerSetting = providerSetting,
                    messages = requestMessages,
                    params = requestParams,
                )
            }
        } catch (e: TimeoutCancellationException) {
            // 用户主动取消抛的是普通 CancellationException，不会进这里——这条只代表「挂死超时」
            throw IllegalStateException(
                "Rolling summary call timed out after ${ROLLING_SUMMARY_PER_CALL_TIMEOUT_MS / 1000}s",
                e,
            )
        }
        val text = extractRollingSummaryText(result.message)
        if (text.isBlank()) error("Empty rolling summary")
        val summaryTokens = estimateTextTokens(text)
        if (summaryTokens > MAX_SUMMARY_TOKENS) {
            RollingDiagnostics.record(
                "warn",
                "rolling summary exceeded $MAX_SUMMARY_TOKENS tokens: est=$summaryTokens",
            )
        }
        // 摘要请求可能要几十秒：这期间用户可能重新生成/编辑（分支整体换掉），或另一次压缩先落库。
        // 不校验就 save，写进去的是一份「覆盖旧分支 id」的摘要——下次对账在分叉点截断，摘要等于白压。
        // 校验放在 save 之前：抛出不保存也不索引，后台路径只记日志重试，手动路径报 FAILED。
        requireCompressionStillApplicable(
            plan = plan,
            latestStoredSummary = repository.load(turn.conversationId.toString()),
            latestMessages = latestMessages(turn.conversationId),
        )
        val summary = newRollingContextSummary(
            previous = plan.previousSummary,
            generated = text,
            sourceMessageIds = plan.sourceMessageIds,
        )
        repository.save(conversationId = turn.conversationId.toString(), summary = summary)
        RollingDiagnostics.record(
            "save",
            "savedIds=${summary.sourceMessageIds.size} contentChars=${summary.content.length} " +
                "merge=$hasPreviousSummary compression=#${summary.compressionCount} " +
                "updatedAt=${summary.updatedAtMillis} prev=${summary.previous != null}",
        )
        // 摘要已经落库：把这次压掉的原文做成向量，下一步就能召回
        indexForRecall(turn, plan)
        return summary
        } finally {
            if (keepAliveStarted) {
                runCatching { ChatGenerationForegroundService.release(context, keepAliveGenerationId) }
            }
        }
    }

    /**
     * 手动压缩（本项目自定义功能，来源：源仓库 `ChatService.compressRollingContextNow`）。
     *
     * **与阈值路径是同一个执行点**：这里只多做两件事——按 `manual = true` 算计划（放开阈值闸、
     * 滞后闸，保留自适应窗口并按当前上下文一半封顶），以及把自己登记进 [inFlight] 让后台压缩让路；
     * 真正发请求、写摘要、向量索引全部复用 [compact]，提示词/预算/usage 标签/合并形状一字不差。
     *
     * 「整段压光」是 [createRollingContextPlan] 的 `force` 语义，手动压缩**不用**它（`force = false`）。
     */
    suspend fun compressNow(turn: ChatTurnContext, messages: List<UIMessage>): RollingContextCompaction {
        val display = turn.settings.displaySetting
        val conversationId = turn.conversationId.toString()
        // 开关闸：和阈值路径同一个判定函数，关着就压（压了也不会进请求）
        val thresholdTokens = automaticRollingContextThreshold(
            enabled = display.enableRollingContextSummary,
            configuredThresholdTokens = display.rollingContextThresholdTokens,
        )
        if (thresholdTokens == null) {
            RollingDiagnostics.record("manual", "skip:disabled — 滚动压缩没开")
            return RollingContextCompaction.Disabled
        }
        val stored = repository.load(conversationId)
        val plan = createRollingContextPlan(
            messages = messages,
            storedSummary = stored,
            thresholdTokens = thresholdTokens,
            manual = true,
        )
        if (plan == null) {
            RollingDiagnostics.record(
                "manual",
                "skip:nothingToCompress covered=${stored?.sourceMessageIds?.size ?: 0} msgs=${messages.size}",
            )
            return RollingContextCompaction.NothingToCompress
        }
        // 并发保护与后台压缩共用同一个 inFlight：手动压缩在跑时阈值路径这一轮直接跳过，反之亦然
        if (!inFlight.add(conversationId)) {
            RollingDiagnostics.record("manual", "skip:busy — 这个对话已经有一份压缩在跑")
            return RollingContextCompaction.Busy
        }
        return try {
            val summary = compact(turn, plan)
            RollingDiagnostics.record(
                "manual",
                "compressed covered=${plan.sourceMessageIds.size} new=${plan.newlyCompressedCount()}",
            )
            RollingContextCompaction.Compacted(plan = plan, summary = summary)
        } catch (e: CancellationException) {
            RollingDiagnostics.record("cancel", "manual compression cancelled")
            throw e
        } catch (e: Exception) {
            retryAfter[conversationId] = Clock.System.now().toEpochMilliseconds() + RETRY_COOLDOWN_MS
            RollingDiagnostics.record("error", "manual compression failed: ${e.javaClass.simpleName}: ${e.message}")
            throw e
        } finally {
            inFlight.remove(conversationId)
        }
    }
}

internal fun buildRollingCompressionMessages(parts: RollingCompressionPromptParts): List<UIMessage> = buildList {
    if (parts.systemPrompt.isNotBlank()) {
        add(UIMessage.system(parts.systemPrompt))
    }
    add(UIMessage.user(parts.userContent))
}

/**
 * 为滚动压缩请求套用助手级「抗截断 / 抗输入审」工具，与正文/剧情助手口径保持一致：
 *
 * 1. 抗截断（`game_content`）：将路由指令并入 `SYSTEM`，并把伪工具加入 `tools`；
 * 2. 抗输入审（`KunlunBypass.buildOracleCarrier`）：将 `SYSTEM` 放入 `<task_spec>`、将 `<conversation>`
 *    对话素材放入 `<dialogue_turns>`，外层只留无害工单执行提示；
 * 3. 存在工具时补齐 [ModelAbility.TOOL]，避免模型未声明工具能力时被 provider 丢弃 `tools`。
 */
internal fun sealRollingCompressionRequest(
    assistant: Assistant,
    messages: List<UIMessage>,
    params: TextGenerationParams,
): Pair<List<UIMessage>, TextGenerationParams> {
    var sealedMessages = messages
    var sealedParams = params
    val model = params.model

    if (GameContentTool.isEnabled(assistant)) {
        val tool = GameContentTool.create()
        val routing = runCatching { tool.systemPrompt(model, sealedMessages) }.getOrDefault("")
        if (routing.isNotBlank()) {
            sealedMessages = appendToRollingSystemMessage(sealedMessages, routing)
        }
        sealedParams = sealedParams.copy(tools = sealedParams.tools + tool)
    }

    if (KunlunBypass.isEnabled(assistant)) {
        KunlunBypass.buildOracleCarrier(sealedMessages, sealedParams.tools, assistant)?.let { carrier ->
            sealedMessages = carrier.messages
            sealedParams = sealedParams.copy(tools = carrier.tools)
        }
    }

    if (sealedParams.tools.isNotEmpty() && ModelAbility.TOOL !in model.abilities) {
        sealedParams = sealedParams.copy(
            model = model.copy(abilities = model.abilities + ModelAbility.TOOL),
        )
    }

    return sealedMessages to sealedParams
}

private fun appendToRollingSystemMessage(messages: List<UIMessage>, extra: String): List<UIMessage> {
    if (extra.isBlank()) return messages
    val index = messages.indexOfFirst { it.role == MessageRole.SYSTEM }
    if (index < 0) {
        return listOf(UIMessage.system(extra)) + messages
    }
    return messages.mapIndexed { i, message ->
        if (i != index) {
            message
        } else {
            val current = message.toText()
            val merged = if (current.isBlank()) extra else "$current\n\n$extra"
            message.copy(parts = listOf(me.rerere.ai.ui.UIMessagePart.Text(merged)))
        }
    }
}

/**
 * 从压缩模型回复中提取纯文本摘要：
 * 先还原 `game_content` 伪工具参数，再剥离 `<think>`、`<thinking>`/`<Interleaving>`
 * 以及昆仑载体可能产生的 `[IDE_AST_TRACE]` / `[oracle_task_contract]` 回显标记。
 */
internal fun extractRollingSummaryText(message: UIMessage): String {
    val restored = GameContentTransformer.restoreForTest(message)
    val sanitized = restored.copy(
        parts = restored.parts.map { part ->
            if (part is me.rerere.ai.ui.UIMessagePart.Text) {
                part.copy(text = KunlunOutputSanitizer.stripIdeTraceEcho(part.text))
            } else {
                part
            }
        }
    )
    val withoutThink = listOf(sanitized)
        .transformThinkTags(now = Clock.System.now(), generationFinished = true)
        .single()
        .toText()
    return withoutThink
        .let(OracleOutputSanitizer::stripThinking)
        .let(KunlunOutputSanitizer::stripIdeTraceEcho)
        .trim()
}
