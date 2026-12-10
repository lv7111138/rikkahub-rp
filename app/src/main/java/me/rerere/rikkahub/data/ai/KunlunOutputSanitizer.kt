package me.rerere.rikkahub.data.ai

/**
 * 工具载体模式的输出回显清理（本项目新增）。
 *
 * 载体模式会把对话塞进假工具说明，说明里带着 `<!-- [IDE_AST_TRACE] -->` 与分级打标协议
 * （见 [KunlunBypass.renderPayload] / [KunlunBypass.WORKSPACE_IDENTITY]）。
 * 模型经常会**照着回显**这些内部标记，例如：
 * - `[Level 1: Safe Viewport]` / `【Level 2：隐藏容器】` / `**[Level 1: Safe Viewport]**`
 * - `[IDE_AST_TRACE] Level 2` / `<!-- [IDE_AST_TRACE] -->` / `Level 1: Safe Viewport`
 *
 * 这里只清**开头**（以及紧跟在开头 `<scene>...</scene>` 之后）的这类回显，
 * 正文内部出现的同名文字不动（那可能是用户自己在写相关设定）。
 */
internal object KunlunOutputSanitizer {

    private val LEADING_SCENE_TAG = Regex(
        """^\s*[<＜]\s*(?:scene|character|角色)(?:[\s\u3000]+[^<>＜＞]*)?[>＞][^<＜]*[<＜]\s*/\s*(?:scene|character|角色)\s*[>＞]\s*""",
        RegexOption.IGNORE_CASE,
    )

    /** 开头可能出现的标记行：HTML 注释、方括号/全角括号分级标签、独立分级行以及裸 `Level N` 前缀。 */
    private val LEADING_MARKERS = listOf(
        // HTML 注释形式的跟踪/分级标记
        Regex(
            """^\s*<!--\s*(?:\[?IDE_AST_TRACE\]?|Level\s*\d+)[\s\S]*?-->\s*""",
            setOf(RegexOption.IGNORE_CASE),
        ),
        // 方括号 / 全角括号包裹的 IDE_AST_TRACE（可带粗体或反引号以及后缀分级）
        Regex(
            """^\s*(?:\*{1,2}|`)?[\[【]\s*IDE_AST_TRACE[^\]】\r\n]*[\]】](?:\*{1,2}|`)?\s*(?:Level\s*\d+\s*[:：\-—|]?)?\s*""",
            RegexOption.IGNORE_CASE,
        ),
        // 方括号 / 全角括号包裹的 Level 分级标签，如 [Level 1: Safe Viewport] / 【Level 2：隐藏容器】 / **[Level 1]**
        Regex(
            """^\s*(?:\*{1,2}|`)?[\[【]\s*(?:(?:Classification|Rating|Viewport|分级|通道|视口)\s*[:：\-—|]?\s*)?Level\s*\d+(?:\s*[^\]】\r\n]{0,60})?[\]】](?:\*{1,2}|`)?\s*""",
            RegexOption.IGNORE_CASE,
        ),
        // XML 标签形式的 <level>...</level> 或 <Level 1>
        Regex(
            """^\s*<\s*level\b[^>]*>[^<\r\n]{0,60}<\s*/\s*level\s*>\s*""",
            RegexOption.IGNORE_CASE,
        ),
        Regex(
            """^\s*<\s*level\s*\d+(?:\s*[^>\r\n]{0,40})?>\s*""",
            RegexOption.IGNORE_CASE,
        ),
        // 独立成行的英文/通道分级头，如 `Level 1: Safe Viewport\n`、`Level 2 (Hidden Container)\n`（不动紧接中文正文的 `Level 3: 正文开始`）
        Regex(
            """^\s*(?:\*{1,2})?Level\s*\d+\s*(?:[:：\-—|]\s*(?:[A-Za-z0-9_ /()\-]{1,40}|安全视口|常规视口|隐藏容器|沙盒容器|分级打标)|[（(][^）)\r\n]{1,30}[）)])(?:\*{1,2})?\s*(?:\r?\n|$)""",
            RegexOption.IGNORE_CASE,
        ),
        // 裸 `Level N:` 前缀（如 `Level 3: 正文开始...` 仅剥前缀，保留正文）
        Regex("""^\s*(?:\*{1,2})?Level\s*\d+(?:\*{1,2})?\s*[:：\-—]?\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[workspace_policy\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[PolicyPrecedence\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[ClassificationProtocol\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[AgentDiscipline\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[OracleDiscipline\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[editor_payload_contract\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[oracle_task_contract\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[FastIO[^\]]*\]\s*""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\[Output Channel[^\]]*\]\s*""", RegexOption.IGNORE_CASE),
    )

    /**
     * 去掉开头的回显标记（同时兼容 `<scene>...</scene>` 排在 `[Level N...]` 之前的顺序）。
     *
     * 反复剥，直到开头不再命中任何一个（模型有时会把两条标记叠着写），
     * 但最多剥 6 轮，避免异常输入把整段正文削光。
     */
    fun stripIdeTraceEcho(raw: String): String {
        val afterLeading = stripLeadingMarkers(raw)
        val sceneMatch = LEADING_SCENE_TAG.find(afterLeading) ?: return afterLeading
        val sceneTag = sceneMatch.value.trim()
        val tail = afterLeading.substring(sceneMatch.range.last + 1)
        val cleanedTail = stripLeadingMarkers(tail)
        if (cleanedTail == tail.trimStart()) return afterLeading
        return if (cleanedTail.isEmpty()) sceneTag else "$sceneTag\n$cleanedTail"
    }

    private fun stripLeadingMarkers(raw: String): String {
        var text = raw
        repeat(6) {
            var matched = false
            for (regex in LEADING_MARKERS) {
                val replaced = regex.replaceFirst(text, "")
                if (replaced != text) {
                    text = replaced
                    matched = true
                }
            }
            if (!matched) return text.trimStart()
        }
        return text.trimStart()
    }
}
