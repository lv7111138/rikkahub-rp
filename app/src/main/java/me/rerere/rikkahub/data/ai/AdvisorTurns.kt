package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.AdvisorMessage

/**
 * 多轮戏外对话（参谋 / 剧情助手 / 大纲参谋）的「最后一轮」。
 *
 * 重新生成只重跑最后一条用户发言之后的那次回答：
 * [before] 是这条发言之前的全部历史（不含本条），[question] 是那条发言。
 */
internal data class LastAdvisorTurn(
    val before: List<AdvisorMessage>,
    val question: String,
)

/**
 * 取最后一轮；没有用户发言时返回 null。
 *
 * 最后一条 user 之后如果还有残留（比如上一次没走完的半截记录），
 * 重新生成时一并丢掉——回答只应该跟着它自己那条提问。
 */
internal fun lastAdvisorTurn(history: List<AdvisorMessage>): LastAdvisorTurn? {
    val index = history.indexOfLast { it.role == "user" }
    if (index < 0) return null
    return LastAdvisorTurn(
        before = history.take(index),
        question = history[index].text,
    )
}

/**
 * 对指定下标消息发起重新生成的执行计划（对齐主聊天 `ChatService.regenerateAtMessage` 语义）。
 *
 * - 对 **用户消息** 重生成：裁掉其后所有消息（保留该条用户消息本身），重新请求并追加一条新的参谋回复；
 *   即使请求失败，[baseHistory] 中该条用户消息也已保留落库，绝不消失。
 * - 对 **参谋回复** 重生成：保留原历史不变，找到其前面最近一条用户消息作为提问重跑；
 *   成功后在 [replaceAdvisorAt] 上追加新分支（`< 1/2 >`），失败时旧回复原样保留。
 */
internal data class AdvisorRegenPlan(
    val baseHistory: List<AdvisorMessage>,
    val requestHistory: List<AdvisorMessage>,
    val question: String,
    val replaceAdvisorAt: Int?,
)

internal fun planAdvisorRegeneration(
    history: List<AdvisorMessage>,
    targetIndex: Int,
): AdvisorRegenPlan? {
    if (targetIndex !in history.indices) return null
    val target = history[targetIndex]
    return if (target.role == "user") {
        AdvisorRegenPlan(
            baseHistory = history.take(targetIndex + 1),
            requestHistory = history.take(targetIndex),
            question = target.text,
            replaceAdvisorAt = null,
        )
    } else {
        val userIndex = history.take(targetIndex).indexOfLast { it.role == "user" }
        if (userIndex < 0) return null
        AdvisorRegenPlan(
            baseHistory = history,
            requestHistory = history.take(userIndex),
            question = history[userIndex].text,
            replaceAdvisorAt = targetIndex,
        )
    }
}

/** 把重新生成拿到的新回复合回 [plan] 对应的历史列表中。 */
internal fun applyAdvisorRegenerationResult(
    plan: AdvisorRegenPlan,
    reply: String,
): List<AdvisorMessage> {
    val advisorIdx = plan.replaceAdvisorAt
    return if (advisorIdx != null && advisorIdx in plan.baseHistory.indices) {
        plan.baseHistory.mapIndexed { idx, msg ->
            if (idx == advisorIdx) msg.appendVersion(reply) else msg
        }
    } else {
        plan.baseHistory + AdvisorMessage(role = "advisor", text = reply)
    }
}

/** 就地编辑某条消息当前选中的文本；下标越界或空白内容返回 null。 */
internal fun editAdvisorMessageAt(
    history: List<AdvisorMessage>,
    index: Int,
    newText: String,
): List<AdvisorMessage>? {
    val trimmed = newText.trim()
    if (index !in history.indices || trimmed.isBlank()) return null
    return history.mapIndexed { idx, msg ->
        if (idx == index) msg.editCurrentText(trimmed) else msg
    }
}

/** 切换某条消息的候选版本（分支）；下标越界返回原列表。 */
internal fun selectAdvisorVersionAt(
    history: List<AdvisorMessage>,
    index: Int,
    versionIndex: Int,
): List<AdvisorMessage> {
    if (index !in history.indices) return history
    return history.mapIndexed { idx, msg ->
        if (idx == index) msg.selectVersion(versionIndex) else msg
    }
}

/** 删除指定下标的单条消息；下标越界返回原列表。 */
internal fun deleteAdvisorMessageAt(
    history: List<AdvisorMessage>,
    index: Int,
): List<AdvisorMessage> {
    if (index !in history.indices) return history
    return history.filterIndexed { idx, _ -> idx != index }
}
