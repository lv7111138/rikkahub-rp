package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.dao.ConversationDAO

/**
 * 摘要管理页的一行（本项目自定义功能）。
 *
 * 只带列表要显示的四列：不读整份会话（消息 JSON 很大），列表滚动才不会卡。
 */
data class RollingSummaryRow(
    val id: String,
    val title: String,
    val rollingSummary: String,
    val updateAt: Long,
)

/**
 * 滚动摘要的批量管理：设置页「滚动摘要管理」用它列出所有带摘要的会话、单独清空某一会话的摘要。
 *
 * 清空走 [ConversationDAO.clearRollingSummary] 的单列 UPDATE（只动 `rolling_summary`，不碰整行），
 * 再让 [RollingContextRepository] 丢掉内存缓存，避免同一轮请求又把旧摘要拼回去。
 */
class RollingSummaryAdminRepository(
    private val conversationDAO: ConversationDAO,
    private val rollingContextRepository: RollingContextRepository,
) {
    fun observeSummaries(): Flow<List<RollingSummaryRow>> = conversationDAO.observeRollingSummaries()

    suspend fun clear(conversationId: String) {
        conversationDAO.clearRollingSummary(conversationId)
        rollingContextRepository.clear(conversationId)
    }
}
