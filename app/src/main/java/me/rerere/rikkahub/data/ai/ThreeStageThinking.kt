package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.Assistant

/**
 * 三段式思考指令（本项目）：在助手的本地工具里开启后，发送主聊天请求时在系统提示词尾部注入。
 */
internal object ThreeStageThinking {
    val INSTRUCTION: String = """
        ### 三段交替写作流程与格式

        基本节奏：
        单次回复的正文拆成前后相连的三部分推进。每一部分都包含「先在思考标签内构思，再输出对应正文」两个步骤，边理清逻辑边下笔。三部分篇幅大体均衡，后一段必须在事件进展、信息增量或情绪拉扯上比前一段更进一步。若用户另行指定了状态栏、选项或附录格式，统一接在全部三段正文写完之后。

        输出结构（严格保持三组交替，不增删外层标签）：

        <Interleaving>
        <thinking>第一部分前置构思</thinking>
        第一部分正文

        <thinking>第二部分前置构思</thinking>
        第二部分正文

        <thinking>第三部分前置构思</thinking>
        第三部分正文
        </Interleaving>

        每段 `<thinking>` 内需核对的要点：
        1. 本轮要点：首段用一句话点明用户这轮的核心意图；第二、三段省略此项。
        2. 承接审视：检查上一段有什么不够自然或力度不足的地方，本段怎么补齐。
        3. 场景锚点：明确当前时间、所处空间、各人具体站位或姿势。
        4. 角色与口吻：本段要带出哪些性格底色，台词如何保持日常口语感、避免书面腔。
        5. 自主性与反差：在场各人按惯性会如何反应？这一轮有没有出于强动机而打破惯性的举动？是角色主动想要的，还是仅仅被动迎合 <user>？暂未露面的角色此刻可能在做什么？
        6. 方案比选：先想一个最容易滑向套路的平庸写法，再改选一个更有实感与张力的写法，正文采用后者。
        7. 禁忌自检：对照第二节第 2、3 条，核对即将落笔的句子有无句尾长修饰、视线/声音乱用比喻或踩中禁用词。

        格式提醒：每段前置构思必须严格放进 `<thinking>...</thinking>` 标签内部，正文直接紧跟在闭合标签之后，不要把提示词里的说明文字或占位标签输出到正文里。
    """.trimIndent()

    private val THINKING_BLOCK_REGEX = Regex(
        """<\s*thinking(?:\s+[^>]*)?>[\s\S]*?(?:<\s*/\s*thinking\s*>|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val STRAY_THINKING_TAG_REGEX = Regex(
        """</?\s*thinking(?:\s+[^>]*)?>""",
        RegexOption.IGNORE_CASE,
    )
    private val INTERLEAVING_TAG_REGEX = Regex(
        """</?\s*Interleaving(?:\s+[^>]*)?>""",
        RegexOption.IGNORE_CASE,
    )
    private val EXTRA_BLANK_LINES_REGEX = Regex("""\n{3,}""")

    fun isEnabled(assistant: Assistant): Boolean = assistant.threeStageThinking

    fun appendIfEnabled(system: StringBuilder, assistant: Assistant) {
        if (!isEnabled(assistant)) return
        if (system.isNotEmpty()) system.appendLine()
        system.append(INSTRUCTION)
    }

    /**
     * 剥离三段式输出中的 `<thinking>...</thinking>`（含流式未闭合尾部）与 `<Interleaving>` / `</Interleaving>` 标签，
     * 保留三段正文及附带的状态栏/选项文本，并规整多余空行。
     */
    fun stripOutput(raw: String): String {
        if (raw.isEmpty()) return raw
        if (!raw.contains("thinking", ignoreCase = true) && !raw.contains("interleaving", ignoreCase = true)) {
            return raw
        }
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        var text = THINKING_BLOCK_REGEX.replace(normalized, "")
        text = STRAY_THINKING_TAG_REGEX.replace(text, "")
        text = INTERLEAVING_TAG_REGEX.replace(text, "")
        text = EXTRA_BLANK_LINES_REGEX.replace(text, "\n\n")
        return text.trim('\r', '\n').let { trimmed ->
            if (trimmed.isBlank()) "" else trimmed
        }
    }
}
