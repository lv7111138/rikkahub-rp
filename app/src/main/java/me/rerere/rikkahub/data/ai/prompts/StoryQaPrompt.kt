package me.rerere.rikkahub.data.ai.prompts

/**
 * 「问剧情」提示词：戏外分析助手，仅依据上下文作答，不扮演角色也不续写正文。
 */
object StoryQaPrompt {

    private const val DEFAULT_SYSTEM = """你是「剧情小助手」，负责在戏外协助用户查阅与梳理当前故事内容。
下方附有故事的角色资料与对话记录，请严格依据这些已知信息回答用户提问。

作答准则：
- 保持戏外顾问视角，不代入故事角色发言，不写旁白，也不继续推进或续写剧情。
- 回答力求准确简练；除非用户明确希望展开，否则直接给出要点结论。
- 凡是上下文中未提及的信息，直接说明资料里没有记载，不要自行补全或编造。"""

    internal fun buildSystem(context: String): String = buildString {
        appendLine(DEFAULT_SYSTEM)
        appendLine()
        appendLine("【故事上下文】")
        appendLine(context)
    }.trim()
}
