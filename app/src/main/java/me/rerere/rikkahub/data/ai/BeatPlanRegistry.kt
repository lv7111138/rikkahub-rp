package me.rerere.rikkahub.data.ai

import java.util.concurrent.ConcurrentHashMap
import me.rerere.rikkahub.data.model.BeatPlan

/**
 * 拍列表的内存索引：conversationId → 当前计划。
 *
 * 为什么需要它：输入侧变换器（[me.rerere.rikkahub.data.ai.transformers.BeatGuideTransformer]）
 * 只拿得到 `conversationId`，拿不到 Conversation 对象，没法直接读库里的 beat_plan。
 * 仓库层每次把实体映射成 Conversation 时顺手登记一份，变换器就能零成本取到。
 *
 * 拍列表本身仍以数据库里的 `ConversationEntity.beat_plan` 为唯一真相，
 * 这里只是**读缓存**——进程重启由首轮读库重新填。
 */
object BeatPlanRegistry {

    /**
     * 最近一次拍列表变更的来源（调用栈前几帧）。
     *
     * 排查"打开面板后自动一路打叉"用的：只有 skip/advance/jump/start/restart/clear
     * 会写拍列表，把这几个入口的调用栈记下来，面板底部直接显示，
     * 不用抓 logcat 也能看出是谁在推。
     */
    @Volatile
    var lastMutation: String = ""
        private set

    /** 变更次数与最近两次的间隔：用来区分"人手点的"和"某处循环推的"。 */
    @Volatile
    var mutationCount: Int = 0
        private set

    @Volatile
    var lastIntervalMs: Long = 0
        private set

    @Volatile
    private var lastAt: Long = 0

    internal fun noteMutation(tag: String) {
        val now = System.currentTimeMillis()
        mutationCount += 1
        if (lastAt > 0) lastIntervalMs = now - lastAt
        lastAt = now
        // 取 12 帧并包含 lambda（invoke 帧），否则看不出是哪个 Composable 的回调
        val frames = Throwable().stackTrace
            .drop(1)
            .take(12)
            .joinToString(" ← ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
        lastMutation = "$tag 第${mutationCount}次 间隔${lastIntervalMs}ms ← $frames"
    }

    private val plans = ConcurrentHashMap<String, BeatPlan>()

    fun get(conversationId: String): BeatPlan? = plans[conversationId]?.takeIf { it.isActive }

    fun put(conversationId: String, plan: BeatPlan?) {
        if (plan == null || !plan.isActive) plans.remove(conversationId) else plans[conversationId] = plan
    }

    fun clear(conversationId: String) {
        plans.remove(conversationId)
    }
}

