package me.rerere.rikkahub.data.repository

import android.util.Log
import me.rerere.rikkahub.data.ai.BeatPlanRegistry
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.entity.BeatPlanStoreEntity
import me.rerere.rikkahub.data.model.AdvisorMessage
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

private const val TAG = "BeatPlanRepository"

/**
 * 拍列表与几份「戏外对话」历史的读写（本项目自定义功能）。
 *
 * 上游的会话保存是整行 `@Update`，所以这些数据各占一列、只由这里写：
 * `ConversationRepository.updateConversation` 保存前会把库里已有的值原样带回，
 * 不会被内存里的会话快照（不认识这些列）覆盖掉。做法与 `rolling_summary` 一致。
 *
 * 每次读到/写到拍列表都顺手同步 [BeatPlanRegistry]：输入侧变换器只拿得到
 * `conversationId`，拿不到 Conversation 对象，只能从注册表取当前计划。
 */
class BeatPlanRepository(
    private val conversationDAO: ConversationDAO,
    /** 独立表：不依赖会话行是否存在（Migration_38_39 / 39_40） */
    private val beatPlanStoreDAO: me.rerere.rikkahub.data.db.dao.BeatPlanStoreDAO,
) {

    /** 进程内的参谋历史（会话行写不进去时也能撑到下一次读）；重启后靠数据库恢复 */
    private val advisorCache = java.util.concurrent.ConcurrentHashMap<String, List<AdvisorMessage>>()
    private val storyHistoryCache = java.util.concurrent.ConcurrentHashMap<String, List<AdvisorMessage>>()

    /** 进程内的故事大纲与大纲参谋历史缓存；重启后靠数据库恢复 */
    private val outlineCache = java.util.concurrent.ConcurrentHashMap<String, StoryOutline>()
    private val outlineHistoryCache = java.util.concurrent.ConcurrentHashMap<String, List<AdvisorMessage>>()

    /** 读拍列表；没有计划、JSON 坏掉、列不存在一律当成「没有计划」。 */
    suspend fun beatPlan(conversationId: Uuid): BeatPlan {
        // 内存里已经有这份计划就用它：库里那次 UPDATE 可能因为会话行还没写入而落空，
        // 只读库会让「切到别的助手再切回来」时拍列表凭空消失。
        BeatPlanRegistry.get(conversationId.toString())?.let { return it }
        val raw = runCatching { beatPlanStoreDAO.getPlan(conversationId.toString()) }
            .onFailure { Log.w(TAG, "Failed to read beat plan of $conversationId", it) }
            .getOrNull()
            ?: runCatching { conversationDAO.getBeatPlan(conversationId.toString()) }.getOrNull()
        val plan = decodeBeatPlan(raw)
        // 只有读到「真的有计划」才更新注册表。原来无条件 put（空计划 → null），
        // 一次读失败/读空就会把内存里还活着的计划清掉。
        if (plan.isActive) BeatPlanRegistry.put(conversationId.toString(), plan)
        Log.i(TAG, "beatPlan read conversation=$conversationId beats=${plan.beats.size} index=${plan.currentIndex} rawLen=${raw?.length ?: 0}")
        return plan
    }

    suspend fun saveBeatPlan(conversationId: Uuid, plan: BeatPlan) {
        val normalized = plan.takeIf { it.isActive } ?: BeatPlan()
        BeatPlanRegistry.noteMutation("beat-plan-repo")
        BeatPlanRegistry.put(conversationId.toString(), normalized.takeIf { it.isActive })
        Log.i(TAG, "beatPlan save conversation=$conversationId beats=${normalized.beats.size} index=${normalized.currentIndex}")
        writeStore(conversationId) { it.copy(plan = encodeBeatPlan(normalized)) }
    }

    /** 参谋会话历史；历史只用于参谋侧聊，不参与正文。 */
    suspend fun advisorHistory(conversationId: Uuid): List<AdvisorMessage> {
        advisorCache[conversationId.toString()]?.let { return it }
        val raw = runCatching { beatPlanStoreDAO.getAdvisorHistory(conversationId.toString()) }
            .onFailure { Log.w(TAG, "Failed to read advisor history of $conversationId", it) }
            .getOrNull()
            ?: runCatching { conversationDAO.getBeatAdvisorHistory(conversationId.toString()) }.getOrNull()
        val decoded = decodeHistory(raw)
        if (decoded.isNotEmpty()) advisorCache[conversationId.toString()] = decoded
        return decoded
    }

    suspend fun saveAdvisorHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        // 先落内存：会话行还没写入时那条 UPDATE 会打空，下次读库就是空的
        if (history.isEmpty()) advisorCache.remove(conversationId.toString())
        else advisorCache[conversationId.toString()] = history
        writeStore(conversationId) { it.copy(advisorHistory = encodeHistory(history)) }
    }

    /**
     * 剧情助手（问剧情）的会话历史。
     *
     * 与参谋同理：多轮对话，中途切走或关掉弹层再回来，记录不该没。
     */
    suspend fun storyHistory(conversationId: Uuid): List<AdvisorMessage> {
        storyHistoryCache[conversationId.toString()]?.let { return it }
        val decoded = decodeHistory(
            runCatching { beatPlanStoreDAO.getStoryHistory(conversationId.toString()) }
                .onFailure { Log.w(TAG, "Failed to read story history of $conversationId", it) }
                .getOrNull(),
        )
        if (decoded.isNotEmpty()) storyHistoryCache[conversationId.toString()] = decoded
        return decoded
    }

    suspend fun saveStoryHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        if (history.isEmpty()) storyHistoryCache.remove(conversationId.toString())
        else storyHistoryCache[conversationId.toString()] = history
        writeStore(conversationId) { it.copy(storyHistory = encodeHistory(history)) }
    }

    /** 故事大纲（核心梗 + 情节列表 + 当前进度）；绝不注入主聊天正文。 */
    suspend fun outline(conversationId: Uuid): StoryOutline {
        outlineCache[conversationId.toString()]?.let { return it }
        val raw = runCatching { beatPlanStoreDAO.getOutline(conversationId.toString()) }
            .onFailure { Log.w(TAG, "Failed to read outline of $conversationId", it) }
            .getOrNull()
        val decoded = decodeOutline(raw)
        if (!decoded.isEmpty) outlineCache[conversationId.toString()] = decoded
        return decoded
    }

    suspend fun saveOutline(conversationId: Uuid, outline: StoryOutline) {
        if (outline.isEmpty) outlineCache.remove(conversationId.toString())
        else outlineCache[conversationId.toString()] = outline
        writeStore(conversationId) { it.copy(outline = encodeOutline(outline)) }
    }

    /** 大纲参谋的多轮会话历史。 */
    suspend fun outlineHistory(conversationId: Uuid): List<AdvisorMessage> {
        outlineHistoryCache[conversationId.toString()]?.let { return it }
        val raw = runCatching { beatPlanStoreDAO.getOutlineHistory(conversationId.toString()) }
            .onFailure { Log.w(TAG, "Failed to read outline history of $conversationId", it) }
            .getOrNull()
        val decoded = decodeHistory(raw)
        if (decoded.isNotEmpty()) outlineHistoryCache[conversationId.toString()] = decoded
        return decoded
    }

    suspend fun saveOutlineHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        if (history.isEmpty()) outlineHistoryCache.remove(conversationId.toString())
        else outlineHistoryCache[conversationId.toString()] = history
        writeStore(conversationId) { it.copy(outlineHistory = encodeHistory(history)) }
    }

    /**
     * 写一行 `beat_plan_store`：先读回整行再改目标列。
     *
     * 四个列各存各的，如果每次 upsert 都手写一遍「另外三列照抄」，早晚会漏一列把别人的
     * 数据清空——所以统一在这里改。
     */
    private suspend fun writeStore(
        conversationId: Uuid,
        transform: (BeatPlanStoreEntity) -> BeatPlanStoreEntity,
    ) {
        runCatching {
            val existing = beatPlanStoreDAO.get(conversationId.toString())
                ?: BeatPlanStoreEntity(conversationId = conversationId.toString())
            beatPlanStoreDAO.upsert(
                transform(existing.copy(conversationId = conversationId.toString()))
                    .copy(updatedAt = System.currentTimeMillis()),
            )
        }.onFailure { Log.w(TAG, "Failed to write beat_plan_store of $conversationId", it) }
    }

    companion object {
        /**
         * 会话加载路径上只有实体、没有 suspend 上下文，拍列表要在这里顺手登记进注册表，
         * 否则进程重启后第一轮请求不会带上引导指令。
         */
        fun decodeBeatPlan(raw: String?): BeatPlan {
            if (raw.isNullOrBlank()) return BeatPlan()
            return runCatching { JsonInstant.decodeFromString<BeatPlan>(raw) }
                .getOrDefault(BeatPlan())
        }

        fun encodeBeatPlan(plan: BeatPlan): String =
            if (!plan.isActive) "" else JsonInstant.encodeToString(plan)

        fun decodeHistory(raw: String?): List<AdvisorMessage> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching { JsonInstant.decodeFromString<List<AdvisorMessage>>(raw) }
                .getOrDefault(emptyList())
        }

        /** 空历史写成空串：表里「空串 = 没有记录」，读的时候不用区分 `[]`。 */
        fun encodeHistory(history: List<AdvisorMessage>): String =
            if (history.isEmpty()) "" else JsonInstant.encodeToString(history)

        fun decodeOutline(raw: String?): StoryOutline {
            if (raw.isNullOrBlank()) return StoryOutline()
            return runCatching { JsonInstant.decodeFromString<StoryOutline>(raw) }
                .getOrDefault(StoryOutline())
        }

        fun encodeOutline(outline: StoryOutline): String =
            if (outline.isEmpty) "" else JsonInstant.encodeToString(outline)
    }
}
