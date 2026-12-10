package me.rerere.rikkahub.data.ai.prompts

/**
 * 「选段校正」提示词与输出提取。
 *
 * 采用三步独立修订工序：精简行文 → 打磨对白 → 净化叙述；
 * 仅改写 `<Target>` 标出的局部选区，`<Context>` 与故事上下文只用于对齐语气与事实。
 */
object SelectionFix {

    private const val FIXER = """你是一名中文小说文字编辑，负责对角色扮演正文中的指定片段进行精修与去模板化。请严格按以下三道独立工序依次处理，每道工序只聚焦单一目标，在上一道结果上继续推进：

第一步【精简行文】：
- 压缩冗余修饰、空泛过渡语和重复句式，让句子长短错落、节奏利落。
- 过于拖沓的环境铺垫或反复强调的神态描写一笔带过，保留有效画面与信息。
- 本步只修剪行文结构，不改动引号内角色台词的原意与语气。

第二步【打磨对白】：
- 逐句审视引号内的角色台词，按语境分类处理，切忌一刀切磨平个性：
  · 正式与庄重场合（誓言、号令、仪式致辞、公开训话）：保留原有的句式分量与正式措辞。
  · 自然口语与情绪表达（吐槽、斗嘴、方言、短促情绪重复、平实对话）：原样保留鲜活的说话方式，不要为了追求“书面工整”而改得平淡。
  · 生硬机械台词（客服式套话、刻意解释自身动机的长段说明、像背设定说明书般堆砌术语）：改写为符合人物性格的自然口语。
- 拿不准时优先保留原台词，宁可保留性格瑕疵也不削成标准模板话。

第三步【净化叙述】：
- 只处理引号外的叙述与旁白，不再改动上一步已定稿的台词。
- 逐句排查并改写以下常见模板化写法：
  1. 堆砌生硬的四字格成语或矫情书面语，能用自然直白的中文表达就不用套话；
  2. 滥用陈旧比喻（将情绪、气势反复比作湖面、电流、潮水、针刺等），直接写具体感受或动作；
  3. 频繁特写局部身体部位（指尖、喉结、眼角、嘴角微勾等固定动作模板）；
  4. 替读者总结人物内心或动机的解说式旁白（如“那是他少见的温柔”“他当然明白”），删掉解说，让具体行为说话；
  5. 连续同结构排比短句或机械重复强调；
  6. 全知视角式的事后剧透腔（如“殊不知”“那一刻他终于懂了”“命运早已注定”）；
  7. 刻意用日常琐事做反差的套路句式（如“仿佛在谈论今天天气一样随意”），直接靠台词和神态呈现语气。

修订底线：
- 只清理生硬套话与冗余表达，完整保留原有剧情走向、事件顺序、关键动作与人物关系，不擅自增删情节。"""

    /** 相邻气泡最多各带多少字（太长会挤掉本次任务，语气判断也用不到那么多）。 */
    private const val NEIGHBOR_CHARS = 800

    /**
     * 本项目：与小助手 / 剧情参谋 / 大纲参谋对齐的 SYSTEM 形状：
     * 任务提示词（三道工序）+ 完整故事上下文（设定摘要 / 世界书 + 滚动摘要 + 完整对话历史）。
     * 设定与前情进 SYSTEM，既让模型在改写时能对照人设/伏笔/称呼/设定细节，也能命中前缀缓存。
     */
    internal fun buildSystem(storyContext: String): String = buildString {
        appendLine(FIXER)
        appendLine()
        appendLine("【本次任务范围 · 重要】")
        appendLine("只校正用户消息中 <Target> 里的文字。")
        appendLine("下方的【故事上下文】以及用户消息中 <Context> 里的内容（本气泡其余部分 + 前后各一条消息）")
        appendLine("只用来对照人物设定、关系称呼、剧情事实、语气与人称，**不许**出现在输出里，也不许改写。")
        if (storyContext.isNotBlank()) {
            appendLine()
            appendLine("【故事上下文（设定与完整前情，仅作参考，不可输出）】")
            appendLine(storyContext.trim())
        }
    }.trim()

    /**
     * 本项目：搭配 [buildSystem] 使用的 USER 消息：
     * 本气泡与相邻气泡局部锚点 `<Context>` + 待改选区 `<Target>` + 作者要求 + 输出格式。
     */
    internal fun buildUser(
        fullText: String,
        start: Int,
        end: Int,
        instruction: String,
        previousBubble: String = "",
        nextBubble: String = "",
    ): String {
        val safeStart = start.coerceIn(0, fullText.length)
        val safeEnd = end.coerceIn(safeStart, fullText.length)
        val target = fullText.substring(safeStart, safeEnd)
        val previous = previousBubble.trim().takeLast(NEIGHBOR_CHARS)
        val next = nextBubble.trim().take(NEIGHBOR_CHARS)

        return buildString {
            if (fullText.isNotBlank() || previous.isNotBlank() || next.isNotBlank()) {
                appendLine("<Context>")
                if (previous.isNotBlank()) {
                    appendLine("【上一段】")
                    appendLine(previous)
                }
                appendLine("【本段完整内容】")
                appendLine(fullText.trim())
                if (next.isNotBlank()) {
                    appendLine("【下一段】")
                    appendLine(next)
                }
                appendLine("</Context>")
                appendLine()
            }
            appendLine("<Target>")
            appendLine(target)
            appendLine("</Target>")
            appendLine()
            if (instruction.isNotBlank()) {
                appendLine("【作者这次的要求（优先于通用工序）】")
                appendLine(instruction.trim())
                appendLine()
            }
            appendLine("只输出下面两个区块，不要任何解释、寒暄：")
            appendLine("<工序记录>")
            appendLine("（各一句话：收紧了…；对白改了…；叙述改了…）")
            appendLine("</工序记录>")
            appendLine("<FixedReply>")
            appendLine("（三道工序后的最终稿，只含 <Target> 那一段的改写结果）")
            appendLine("</FixedReply>")
        }.trim()
    }

    internal fun buildPrompt(
        fullText: String,
        start: Int,
        end: Int,
        instruction: String,
        previousBubble: String = "",
        nextBubble: String = "",
    ): String = buildString {
        appendLine(buildSystem(storyContext = ""))
        appendLine()
        append(
            buildUser(
                fullText = fullText,
                start = start,
                end = end,
                instruction = instruction,
                previousBubble = previousBubble,
                nextBubble = nextBubble,
            )
        )
    }.trim()

    private val FIXED_REPLY = Regex("""<FixedReply>(.*?)</FixedReply>""", RegexOption.DOT_MATCHES_ALL)

    /** 取 `<FixedReply>` 区块；没有就退回整段（并清掉常见的客套前缀）。 */
    internal fun cleanOutput(raw: String): String {
        FIXED_REPLY.find(raw)?.let { return it.groupValues[1].trim() }
        var text = raw.trim()
        // 去掉 ``` 围栏（Python 写文件时把 \n 转成了真换行，这里改用 lines() 处理）
        if (text.startsWith("```")) {
            val withoutFence = text.removePrefix("```").lines().drop(1).joinToString("\n")
            text = withoutFence.removeSuffix("```").trim()
        }
        return text
    }
}
