package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.BeatPlanRegistry
import me.rerere.rikkahub.data.model.BeatPlan

/**
 * 拍列表的注入侧：把**整条拍列表**交给正文模型，并标出当前进行到哪一拍。
 *
 * ## 为什么要发全部拍，而不是只发当前这一拍
 * 只发当前拍时，模型只知道"这一拍要达成什么"，不知道后面还有几拍、上一拍是什么，
 * 于是它写到这里就收尾，不会为下一拍铺垫。把整条序列发过去、并标明当前位置，
 * 模型才会把剧情往下一拍推进。
 *
 * MARKER 用「【剧情推进目标】」，与源实现保持一致。
 *
 * **挂在最后一条用户消息末尾**，不新增 SYSTEM 消息——OpenAI / Google / Anthropic 的适配层
 * 会把 SYSTEM 消息统一提到最前面（systemInstruction / system 参数），插在中间会被搬走，
 * 而且整段前缀缓存每轮重建。追加在尾巴上只影响最后一条消息之后的部分。
 */
object BeatGuideTransformer : InputMessageTransformer {

    /** 令牌：用来避免同一段历史被反复追加。 */
    internal const val MARKER = "【剧情推进目标】"

    internal fun buildGuide(plan: BeatPlan): String? {
        val current = plan.current ?: return null
        val injection = current.effectiveInjection(plan.intensity)
        if (injection.isBlank()) return null

        return buildString {
            // 1) 当前这一拍的具体要求（仅 goal + 强度，不注入写作指导）
            appendLine(MARKER)
            appendLine(injection)
            appendLine()

            // 2) 整条序列：只说"现在是哪一节拍"，不告诉模型别的节拍完成没完成——
            //    完成/跳过由用户自己掌握，模型知道了反而会提前跳节拍或者把没演的当成演过了
            if (plan.beats.size > 1) {
                appendLine("【全部节拍（共 ${plan.beats.size} 个节拍，当前是第 ${plan.currentIndex + 1} 节拍）】")
                plan.beats.forEachIndexed { index, beat ->
                    val title = beat.title.ifBlank { beat.goal.take(12) }
                    val goal = beat.goal.trim().ifEmpty { beat.baseInjection() }
                    if (index == plan.currentIndex) append("▶ ") else append("　 ")
                    append(index + 1).append(". ").append(title)
                    if (goal.isNotEmpty() && goal != title) append("：").append(goal)
                    appendLine()
                }
                appendLine()
                appendLine(
                    "只写当前这一节拍，但要把剧情往它之后的下一节拍推进；" +
                        "当前这一节拍完全落地后再收尾，不要提前跳节拍。"
                )
            }
            appendLine("若前面已演完本节拍的部分内容，必须从上一条已定稿正文结尾接着推进，严禁重头再写一遍本节拍。")
        }.trim()
    }

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        // 开启工具载体封装且载体工具已生效时，拍列表已经并入 asset_registry 工具定义，不再追加到外层「继续。」
        if (ctx.kunlunCarrierApplied) return messages
        val plan = BeatPlanRegistry.get(ctx.conversationId ?: return messages) ?: return messages
        if (plan.isFinished) return messages
        val guide = buildGuide(plan) ?: return messages

        val lastUser = messages.lastOrNull { it.role == MessageRole.USER } ?: return messages
        if (lastUser.toText().contains(MARKER)) return messages
        return InlineOptionsInstructionTransformer.appendInstruction(messages, guide)
    }
}
