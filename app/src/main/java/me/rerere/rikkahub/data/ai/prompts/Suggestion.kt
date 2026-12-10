package me.rerere.rikkahub.data.ai.prompts

internal val DEFAULT_SUGGESTION_PROMPT = """
要求：
1. 字数与可直接发送性：每条控制在 35～65 字之间，写成可直接作为玩家输入发送的完整行动与台词。
2. 选项类型池（供动态抽取的 5 种维度）：
   - 【温情关照】：顺应当前情境，体贴照顾角色情绪、分担眼前压力，或通过细心举动拉近彼此距离。
   - 【情感互动】：结合当前氛围与关系阶段，通过更坦诚的眼神交流、克制的肢体互动或心理试探深化关系张力。
   - 【言语交锋】：通过追问隐情、表明立场、机智调侃或反向试探，打破客套僵局并撬动角色真实反应。
   - 【推进事态】：针对眼前的谜团、危机、目标或悬而未决的事务，提出具体行动方案、排查线索或果断破局。
   - 【场景转换】：在当前对话告一段落后，自然推进时间线或切换至下一地点、引入合理的新契机或关联人物。
3. 动态分配规则：
   - 不要机械固定各类型的排列顺序，请根据当前剧情节奏与互动饱和度，灵活挑选并组合出 4 个选项。
   - 允许同类型多选：在剧情高潮或关键抉择节点，可同时给出 2～3 个同类型但切入角度或态度不同的选项。
   - 按需安排转场：仅当当前互动接近尾声时，再放入 1～2 个【场景转换】选项；互动正酣时全部选项均围绕当下展开。
4. 视角与口吻：涉及玩家主动言行的选项以玩家（{persona}）的第一人称“我”编写；纯时间或地点推进的转场选项可用简明叙事口吻。
5. 选项不属于正文，不要混进正文段落，不要在选项前加【类型标签】，也不要解释为什么提供这些选项。
""".trimIndent()

/**
 * 历史上游默认值（英文、3~5 条、每条不超过 10 字）。
 *
 * 盘里仍是这一段时说明用户没改过，加载设置时升级成新的「类型池」默认值；
 * 用户手改过的则不动（[upgradeIfLegacyDefault] 只做相等判断）。
 */
internal val LEGACY_SUGGESTION_PROMPTS = listOf(
    """
    I will provide you with some chat content in the `<content>` block, including conversations between the User and the AI assistant.
    You need to act as the **User** to reply to the assistant, generating 3~5 appropriate and contextually relevant responses to help the assistant improve its answers.

    Rules:
    1. Reply directly with suggestions, do not add any formatting, and separate suggestions with newlines, no need to add markdown list formats.
    2. Use {locale} language.
    3. Ensure each suggestion is valid.
    4. Each suggestion should not exceed 10 characters.
    5. Imitate the user's previous conversational style.
    6. Act as a User, not an Assistant!

    <content>
    {content}
    </content>
    """.trimIndent(),
)

/** 盘里是旧默认值时升级成新默认；用户手改过的不动。 */
internal fun upgradeLegacySuggestionPrompt(prompt: String): String =
    if (LEGACY_SUGGESTION_PROMPTS.any { it.trim() == prompt.trim() }) DEFAULT_SUGGESTION_PROMPT else prompt
