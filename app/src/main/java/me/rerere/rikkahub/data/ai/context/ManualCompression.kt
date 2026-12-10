package me.rerere.rikkahub.data.ai.context

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.service.ChatService
import kotlin.uuid.Uuid

/**
 * 手动压缩上下文的结果，供 UI 决定提示文案（与源仓库同名同义）。
 *
 * 五个状态各自对应一条明确的用户提示，不要用「成功/失败」两分法吞掉原因：
 * 大多数「压不了」其实是功能没开、正在生成、或者这段对话本来就没多少可压。
 */
enum class ManualCompressionResult {
    /** 已生成并写回新摘要 */
    COMPRESSED,

    /** 没有可压缩的内容（对话太短，或已被现有摘要全部覆盖） */
    NOTHING_TO_COMPRESS,

    /** 滚动压缩没开：压了也不会进请求 */
    DISABLED,

    /** 这个对话正在生成或正在压缩 */
    BUSY,

    /** 请求失败 / 摘要是空的 / 会话不存在 */
    FAILED,
}

/**
 * 一次手动压缩的结果载荷：状态 + 压缩成功时「这次压了几条」。
 *
 * 源仓库只回一个枚举；这里多带两个计数，是因为 toast 要显示「已压缩 N 条」。
 * [result] 与源仓库的 `ManualCompressionResult` 一一对应。
 */
data class ManualCompressionOutcome(
    val result: ManualCompressionResult,
    /** 这次刚压进摘要的消息条数 */
    val newlyCompressed: Int = 0,
    /** 摘要现在覆盖的前缀总条数（含之前几轮压过的） */
    val coveredCount: Int = 0,
    val failureReason: String? = null,
    val summaryTokens: Int = 0,
)

/**
 * 共用压缩结果 → UI 结果（纯函数，单测覆盖）。
 *
 * 这里只做映射，不做任何判定：可压/不可压、开没开、忙不忙都已经在
 * [RollingContextManager.compressNow] 里判完了，两条入口用的是同一份实现。
 */
fun RollingContextCompaction.toManualOutcome(): ManualCompressionOutcome = when (this) {
    is RollingContextCompaction.Compacted -> ManualCompressionOutcome(
        result = ManualCompressionResult.COMPRESSED,
        newlyCompressed = plan.newlyCompressedCount(),
        coveredCount = plan.sourceMessageIds.size,
        summaryTokens = estimateTextTokens(summary.content),
    )

    RollingContextCompaction.NothingToCompress -> ManualCompressionOutcome(ManualCompressionResult.NOTHING_TO_COMPRESS)
    RollingContextCompaction.Disabled -> ManualCompressionOutcome(ManualCompressionResult.DISABLED)
    RollingContextCompaction.Busy -> ManualCompressionOutcome(ManualCompressionResult.BUSY)
}

/** 结果 → 一句用户能看懂的话（toast 文案，纯函数，单测覆盖） */
fun manualCompressionMessage(outcome: ManualCompressionOutcome): String = when (outcome.result) {
    ManualCompressionResult.COMPRESSED -> buildString {
        append("已压缩 ${outcome.newlyCompressed} 条（摘要现在覆盖最早的 ${outcome.coveredCount} 条）")
        if (outcome.summaryTokens > MAX_SUMMARY_TOKENS) {
            append("；注意：本次摘要约 ${outcome.summaryTokens} tokens，已超过 $MAX_SUMMARY_TOKENS")
        }
    }

    ManualCompressionResult.NOTHING_TO_COMPRESS ->
        "没有可压缩的消息：对话太短，或者早期消息已经在摘要里了"

    ManualCompressionResult.DISABLED ->
        "滚动压缩没开：先到「设置 → 偏好设置 → 通用」里打开「滚动压缩上下文」"

    ManualCompressionResult.BUSY ->
        "这个对话正在生成或压缩，等这一轮结束再试"

    ManualCompressionResult.FAILED ->
        "压缩失败：${outcome.failureReason ?: "未知原因"}"
}

/**
 * 手动压缩的重活调度器。
 *
 * 组装这一段（`createContext` 里的工具/记忆解析、输入链的全量变换、`limitContext`、
 * 逐消息 token 估算、摘要提示词拼接）在长对话上要算好几秒；共用压缩
 * （[RollingContextManager.compressNow]）同样先在本地把计划算完再发请求。
 * 入口协程跑在 `AppScope`（= `Dispatchers.Main`）上，这些活留在主线程就是肉眼可见的卡顿，
 * 所以统一切到 [Dispatchers.Default]。
 */
internal val ManualCompressionHeavyDispatcher: CoroutineDispatcher
    get() = Dispatchers.Default

/**
 * 把 [block] 切到 [dispatcher] 上执行，返回值与异常原样透传（取消也照常上抛）。
 *
 * 单独抽成函数是为了单测能用**可挂起的假实现**钉住「重活不在 Main 上跑」；
 * 生产代码只用 [ManualCompressionHeavyDispatcher] 这一个实参。
 */
internal suspend fun <T> onHeavyThread(
    dispatcher: CoroutineDispatcher,
    block: suspend () -> T,
): T = withContext(dispatcher) { block() }

/**
 * 手动压缩上下文（本项目自定义功能，来源：本地 fork 的 `ChatService.compressRollingContextNow`）。
 *
 * **这里只是薄封装**：解析会话与模型 → 调 [RollingContextManager.compressNow] →
 * 把结果映射成 [ManualCompressionOutcome]。摘要请求、提示词预算、usage 标签、摘要合并形状、
 * 向量索引全部在 [RollingContextManager] 里，与阈值路径共用同一段代码——手动压缩只改「什么时候压」。
 *
 * **线程**：入口是 `scope.launch`（`AppScope` = `Dispatchers.Main`），所以两段重活
 * （组装 + 共用压缩）都经 [onHeavyThread] 切到 [ManualCompressionHeavyDispatcher]；
 * 主线程只留 UI 状态回写（`processingStatus`、`onStarted`、`onFinished`）。
 */
class ManualContextCompressor(
    private val context: Context,
    private val chatService: ChatService,
    private val settingsStore: SettingsStore,
    private val requestFactory: ChatRequestFactory,
    private val rollingContext: RollingContextManager,
    private val scope: AppScope,
) {
    /**
     * 用户点一下「手动压缩上下文」。
     *
     * 顺序照源仓库：并发闸（生成中/已有一份手动压缩）→ 开关闸 → 进度文案 + [onStarted]
     * → 共用压缩 `manual = true` → finally 恢复进度、清任务、[onFinished]。
     * DISABLED / BUSY 这两条分支不该先弹「正在压缩…」，所以它们都在 [onStarted] 之前返回。
     */
    fun compressRollingContextNow(
        conversationId: Uuid,
        onStarted: () -> Unit = {},
        onFinished: (ManualCompressionOutcome) -> Unit = {},
    ) {
        val session = chatService.sessionOf(conversationId)
        // 生成中不并发压缩：会和正在生成的那一轮抢同一份上下文，压完摘要立刻过期
        if (session.isGenerating || session.manualCompressionJob?.isActive == true) {
            onFinished(ManualCompressionOutcome(ManualCompressionResult.BUSY))
            return
        }
        val job = scope.launch {
            val previousStatus = session.processingStatus.value
            // 被取消时 finally 也要给一个结果，别让 UI 一直停在「正在压缩…」
            var outcome = ManualCompressionOutcome(
                result = ManualCompressionResult.FAILED,
                failureReason = "压缩已取消",
            )
            try {
                outcome = compressOnce(conversationId) {
                    session.processingStatus.value = context.getString(R.string.chat_page_compressing)
                    onStarted()
                }
            } finally {
                session.processingStatus.value = previousStatus
                session.manualCompressionJob = null
                onFinished(outcome)
            }
        }
        session.manualCompressionJob = job
    }

    /** 供 suspend 调用方使用；与回调版走同一条 [compressOnce] */
    suspend fun compressNow(conversationId: Uuid): ManualCompressionOutcome = compressOnce(conversationId) {}

    /** 手动压缩是否正在跑（抽屉里的入口据此显示「正在压缩…」） */
    fun isCompressing(conversationId: Uuid): Boolean =
        chatService.sessionOf(conversationId).manualCompressionJob?.isActive == true

    private suspend fun compressOnce(
        conversationId: Uuid,
        onStarted: () -> Unit,
    ): ManualCompressionOutcome {
        val settings = settingsStore.awaitLoaded()
        // 开关闸：与阈值路径同一个判定函数（automaticRollingContextThreshold）
        val thresholdTokens = automaticRollingContextThreshold(
            enabled = settings.displaySetting.enableRollingContextSummary,
            configuredThresholdTokens = settings.displaySetting.rollingContextThresholdTokens,
        )
        if (thresholdTokens == null) {
            RollingDiagnostics.record("manual", "skip:disabled — 滚动压缩没开")
            return ManualCompressionOutcome(ManualCompressionResult.DISABLED)
        }
        val conversation = chatService.getConversation(conversationId)
            ?: return ManualCompressionOutcome(ManualCompressionResult.FAILED, failureReason = "找不到这个会话")
        val turn = try {
            // 重活：工具/记忆解析 + 组装本轮的模型与上下文，不能在主线程上跑
            onHeavyThread(ManualCompressionHeavyDispatcher) {
                requestFactory.createContext(settings, conversation)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RollingDiagnostics.record("manual", "context failed: ${e.javaClass.simpleName}: ${e.message}")
            reportFailure(e)
            return ManualCompressionOutcome(
                result = ManualCompressionResult.FAILED,
                failureReason = e.message?.takeIf { it.isNotBlank() } ?: "无法准备本轮的模型与工具",
            )
        }
        onStarted()
        return try {
            // 重活：全量输入变换 + 逐消息 token 估算 + 摘要提示词拼接都在这里
            onHeavyThread(ManualCompressionHeavyDispatcher) {
                rollingContext.compressNow(turn, conversation.currentMessages).toManualOutcome()
            }
        } catch (e: CancellationException) {
            RollingDiagnostics.record("cancel", "manual compression cancelled")
            throw e
        } catch (e: Throwable) {
            RollingDiagnostics.record("manual", "compression failed: ${e.javaClass.simpleName}: ${e.message}")
            reportFailure(e)
            ManualCompressionOutcome(
                result = ManualCompressionResult.FAILED,
                failureReason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
            )
        }
    }

    private fun reportFailure(error: Throwable) {
        chatService.addError(
            error = error,
            title = context.getString(R.string.error_title_compress_conversation),
        )
    }
}
