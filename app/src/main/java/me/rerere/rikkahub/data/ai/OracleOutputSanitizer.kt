package me.rerere.rikkahub.data.ai

/**
 * 剧情辅助系输出的「思考内容清理」（本项目新增）。
 *
 * 剧情助手这几件事（小剧场、问剧情、参谋、工坊、拍列表、选段校正）要的是**结论**，
 * 不把 `<thinking>` / `<Interleaving>` 摊在界面里，也避免干扰 JSON / 拍列表解析。
 *
 * 仅在输出侧兜底剥离 `<thinking>…</thinking>` 整块与 `<Interleaving>` 控制标签。
 */
internal object OracleOutputSanitizer {

    /** `<thinking>…</thinking>` 整块（含内容）：思考内容不该出现在结果里。 */
    private val THINKING_BLOCK = Regex(
        """<thinking>[\s\S]*?(?:</thinking>|$)""",
        RegexOption.IGNORE_CASE,
    )

    /** `<Interleaving>…</Interleaving>`：只去标签，里面的正文保留。 */
    private val INTERLEAVING_TAG = Regex("""</?Interleaving>""", RegexOption.IGNORE_CASE)

    /** 自闭合/单边的控制标签（`</thinking>` 之类漏出来的残片）。 */
    private val STRAY_TAG = Regex(
        """</?\s*(thinking|think|interleaving)\s*>""",
        RegexOption.IGNORE_CASE,
    )

    fun stripThinking(raw: String): String {
        if (raw.isBlank()) return raw
        var text = THINKING_BLOCK.replace(raw, "")
        text = INTERLEAVING_TAG.replace(text, "")
        text = STRAY_TAG.replace(text, "")
        return text.trim()
    }
}
