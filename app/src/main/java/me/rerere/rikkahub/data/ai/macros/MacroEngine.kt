package me.rerere.rikkahub.data.ai.macros

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo
import me.rerere.rikkahub.data.model.assembleMainPrompt
import me.rerere.rikkahub.data.model.tavernGreetings
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.util.Locale
import kotlin.random.Random

/**
 * 宏引擎 2.0 移植件。
 *
 * 源实现：`SillyTavern 兼容规范` 的
 * `app/src/main/java/me/rerere/rikkahub/data/ai/transformers/MacroEngine.kt`（1058 行）。
 * 本文件与源实现逐段对齐（解析器/求值器/变量宏/官方实用宏全部照搬），只改了「从哪里取上下文」。
 *
 * ## 支持的能力（与源实现一致）
 * - 递归解析 `{{...}}`，参数内可嵌套宏；
 * - 作用域块宏：`{{if cond}}...{{/if}}`、`{{trim}}...{{/trim}}`、`{{//}}...{{///}}`；
 * - `{{if}}`：行内 `{{if::cond::A||B}}` 与块形式、`{{else}}`、`!` 取反、`.变量`/`$变量` 简写、
 *   裸宏名条件、比较运算符（`== != > >= < <=`）、`&& ||`、`#` 保留空白标志、延迟解析（只求值选中分支）；
 * - 变量家族：setvar/getvar/incvar/decvar/addvar/hasvar/deletevar/flushvar + global 版 + 别名；
 * - 变量简写：`{{.var}}`、`{{.var++}}`、`{{$var}}`、`{{.var = x}}`、`||` `??` `||=` `??=` 等全套运算符；
 * - 官方实用宏：space/newline/noop/reverse/comment/trim/random/pick/roll/datetimeformat/timeDiff/
 *   greeting/charFirstMessage/maxResponseTokens/allChatRange/isMobile/time::UTC±N 等；
 * - 旧单花括号兼容（`{char}`、`{cur_date}`）与 `\{{` 转义；
 * - **未知宏一律原样保留**（保护 Pebble 模板 `{{ message }}` 等）。
 *
 * ## 未移植 / 降级项（目标仓库缺少对应宿主字段，逐条列明）
 * 1. **角色卡字段**：**已接线**（`Assistant.tavernData` 由 `data/model/TavernCard.kt` +
 *    `data/card/TavernCardDataParser.kt` 提供，导入时填充）。
 *    `{{description}}` / `{{personality}}` / `{{scenario}}` / `{{charDescription}}` /
 *    `{{charPersonality}}` / `{{charScenario}}` / `{{mesExamples}}` / `{{mesExamplesRaw}}` /
 *    `{{jailbreak}}` / `{{charInstruction}}` / `{{charDepthPrompt}}` / `{{creatorNotes}}` /
 *    `{{charCreatorNotes}}` / `{{creator}}` / `{{charVersion}}` / `{{version}}` 现在取角色卡真实字段
 *    （对应源仓库 `PlaceholderTransformer` 的 `it.assistant.tavernData?.xxx ?: ""`）；
 *    角色卡是**摊平**导入的（`systemPrompt` 里带着描述/性格/场景的旧行为保留），
 *    所以 `{{charPrompt}}` / `{{systemPrompt}}` 走 `Assistant.assembleMainPrompt()`
 *    —— 卡里有原始 `system_prompt` 就用它，没有才回退到摊平后的 `Assistant.systemPrompt`；
 *    `{{firstMessage}}` / `{{charFirstMessage}}` / `{{greeting::N}}` 走 `Assistant.tavernGreetings()`
 *    （第 0 条 = `first_mes`，第 N 条 = `alternate_greetings[N-1]`），
 *    老数据（`tavernData == null`）仍回退到 `Assistant.presetMessages` 里第 N 条文本。
 * 2. **群聊**：本仓库不支持群聊 / 多角色——`Settings` 没有 `groupChats`，`Assistant` 也只有一个角色。
 *    `{{group}}` / `{{charIfNotGroup}}` 退化为角色名（与官方「单聊时返回角色名」的语义一致）；
 *    `{{groupNotMuted}}` / `{{notChar}}` 需要成员列表，**本仓库不支持，恒为空串**。
 * 3. **用户人设 / 作者注释**：`{{persona}}` 取「显示设置 · 用户昵称」（源仓库取
 *    `settings.personas[activePersonaId].description`，本仓库没有 persona 实体）；
 *    `{{authorNote}}` 取角色卡的 `tavernData.creatorNotes`（源仓库取全局 `settings.authorNote`，
 *    本仓库没有这个字段）。
 * 4. **缓存友好开关**：**已接线**——`Assistant.cacheFriendlyTimeMacros` / `cacheFriendlyRandomMacros`
 *    （源仓库同名字段，默认都开启）。`{{random}}` / `{{pick}}` / `{{roll}}` 按（会话 + 内容 + 位置）
 *    稳定取值；时间族按 5 分钟边界对齐（见 `MacroRenderer`）。关掉对应开关就恢复实时/真随机。
 * 5. **`{{lastGenerationType}}`**：本仓库没有 `GenerationType` 枚举，也没有记录每轮的生成类型，
 *    拿不到真实值时固定返回 `normal`（官方在该宏无值时同样回落到它）。
 * 6. **变量持久化**：**已接线**——生产路径用 [SettingsMacroVars]（落 `Settings.macroGlobalVariables` /
 *    `macroChatVariables`，DataStore 持久，重启不丢；一次渲染末尾 flush 一次，合并写回）。
 *    纯 JVM 单测用 `InMemoryMacroVars`（测试源集里的替身，不写盘）。
 * 7. **按消息冻结渲染结果**：源 `PlaceholderTransformer` 里还有一层「同一消息渲染一次就缓存」的优化，
 *    本移植未带（纯缓存优化，语义不变；按轮冻结 [TurnMacroSnapshot] 已移植）。
 */
class MacroEngine(
    private val legacy: Map<String, PlaceholderInfo>,
    private val vars: MacroVars,
) {

    /** 解析并求值整段文本。任何解析失败都会原样返回输入，绝不吞文本。 */
    fun substitute(text: String, ctx: MacroContext): String {
        if (!text.contains("{")) return text
        return try {
            // \{{ 转义：先换成哨兵，解析完再还原为字面 {{
            val escaped = text.replace("\\{{", ESCAPE_SENTINEL)
            // 旧单花括号兼容：{cur_date} {char} 等。必须在 parse 之前做，
            // 且单遍扫描、替换值不再重扫——否则把宏文档粘贴进消息时
            // （值里含字面 {{lastUserMessage}} 等自引用宏）会把原文反复展开复制
            var legacyRandomOccurrence = 0
            val preReplaced = legacyPlaceholderRegex?.replace(escaped) { match ->
                val key = match.groupValues[1]
                // 旧单花括号 {random} 走不到 {{random}} 的稳定种子路径（此前总是真随机，
                // agentic 步循环每步重渲染都会改写前缀、缓存归零）；缓存友好模式下
                // 对齐 {{random}} 的（对话+内容+位置）种子语义
                if (key.equals("random", ignoreCase = true) && ctx.cacheFriendlyRandomMacros) {
                    legacyStableRandom(ctx, escaped, legacyRandomOccurrence++)
                } else {
                    resolveLegacyKey(key, ctx) ?: match.value
                }
            } ?: escaped
            var out = if (preReplaced.contains("{{")) {
                val nodes = parse(preReplaced)
                val seedSource = preReplaced
                evaluate(nodes, EvalState(ctx, seedSource), 0)
            } else {
                preReplaced
            }
            // 非作用域 {{trim}} 后处理：去除周围的换行（对齐酒馆格式宏）
            out = trimRegex.replace(out) { "" }
            out.replace(ESCAPE_SENTINEL, "{{")
        } catch (_: Exception) {
            text
        }
    }

    /** 非作用域 {{trim}} 后处理：去除周围的换行（对齐酒馆格式宏） */
    private val trimRegex = Regex("""(?:\r?\n)?\s*\{\{?trim\}\}?\s*(?:\r?\n)?""", RegexOption.IGNORE_CASE)

    /** 旧单花括号 key 匹配：前后不能紧邻花括号，避免吃掉 {{char}} 的内层 */
    private val legacyPlaceholderRegex: Regex? by lazy {
        if (legacy.isEmpty()) {
            null
        } else {
            val names = legacy.keys.joinToString("|") { Regex.escape(it) }
            Regex("(?<!\\{)\\{($names)\\}(?!\\})", RegexOption.IGNORE_CASE)
        }
    }

    private fun resolveLegacyKey(key: String, ctx: MacroContext): String? {
        // 按用户轮冻结（见 TurnMacroSnapshot）：{{lastMessage}}/{{lastCharMessage}} 实时解析
        // 会在 agentic 循环第 2 步起解析到本轮新生成的 assistant 消息，改写前缀打断缓存
        if (ctx.turnFrozen != null &&
            (key.equals("lastMessage", ignoreCase = true) || key.equals("lastCharMessage", ignoreCase = true))
        ) {
            return ctx.turnFrozen.frozenLastCharText
        }
        val info = legacy.entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: return null
        return try {
            info.value.resolver(ctx.placeholder)
        } catch (_: Exception) {
            ""
        }
    }

    // ---------- 语法解析 ----------

    private sealed class Node {
        data class Text(val text: String) : Node()
        data class Macro(
            val raw: String,
            val name: String,
            val args: List<List<Node>> = emptyList(),
            val scopedContent: List<Node>? = null,
            val preserveWhitespace: Boolean = false,
            val isElse: Boolean = false,
            val isClosing: Boolean = false,
        ) : Node()
    }

    private fun parse(text: String, depth: Int = 0): List<Node> {
        if (depth > MAX_DEPTH) return listOf(Node.Text(text))
        val nodes = mutableListOf<Node>()
        var i = 0
        while (i < text.length) {
            val open = text.indexOf("{{", i)
            if (open < 0) {
                if (i < text.length) nodes.add(Node.Text(text.substring(i)))
                break
            }
            if (open > i) nodes.add(Node.Text(text.substring(i, open)))
            val parsed = tryParseMacro(text, open, depth)
            if (parsed == null) {
                // 无法闭合的 {{ —— 原样保留，跳过两个字符避免死循环
                nodes.add(Node.Text(text.substring(open, minOf(open + 2, text.length))))
                i = open + 2
                continue
            }
            val (node, nextIndex) = parsed
            nodes.add(node)
            i = nextIndex
        }
        return nodes
    }

    /** 从 open（指向 {{）开始解析一个宏，返回节点与下一扫描位置。失败返回 null。 */
    private fun tryParseMacro(text: String, open: Int, depth: Int): Pair<Node, Int>? {
        // 找匹配的闭合 }}，跟踪嵌套 {{...}}（参数里可以有宏）
        var braceDepth = 0
        var j = open + 2
        var close = -1
        while (j < text.length) {
            if (text.startsWith("{{", j)) {
                braceDepth++
                j += 2
            } else if (text.startsWith("}}", j)) {
                if (braceDepth == 0) {
                    close = j
                    break
                }
                braceDepth--
                j += 2
            } else {
                j++
            }
        }
        if (close < 0) return null

        val raw = text.substring(open, close + 2)
        val head = text.substring(open + 2, close).trim()
        if (head.isEmpty()) return null

        // {{/name}} 闭合标签。{{//}}/{{// 内容}} 是注释宏本体（块注释 {{//}}...{{///}} 的闭合是 {{///}}，含第三个斜杠）
        val isCommentMacro = head.startsWith("//") && head.getOrNull(2) != '/'
        if (head.startsWith("/") && !isCommentMacro) {
            return Node.Macro(raw = raw, name = head.drop(1).trim().lowercase(), isClosing = true) to close + 2
        }
        // {{else}}
        if (head.equals("else", ignoreCase = true)) {
            return Node.Macro(raw = raw, name = "else", isElse = true) to close + 2
        }

        // 宏名：字母数字 _ - / . $（注释宏为 //，变量简写为 .var/$var）
        val nameMatch = NAME_REGEX.find(head) ?: return null
        val name = nameMatch.value.lowercase()
        var rest = head.substring(nameMatch.range.last + 1).trim()
        var preserveWhitespace = false

        // # 保留空白标志：{{if::#::cond::content}} 或 {{if # cond}} 形式
        if (rest.startsWith("#")) {
            preserveWhitespace = true
            rest = rest.drop(1).trim()
        }

        // 参数分割（:: 在嵌套宏内部时不计）
        var args = if (rest.startsWith(":") && !rest.startsWith("::")) {
            // 旧语法：{{pick:A|B|C}} 单冒号
            listOf(rest.drop(1).trim())
        } else {
            splitArgs(rest)
        }
        if (args.firstOrNull() == "#") {
            preserveWhitespace = true
            args = args.drop(1)
        }
        if (args.isEmpty() && rest.isNotBlank()) {
            // 旧语法：{{roll 1d20}} 空格
            val single = rest.trim()
            if (single.isNotEmpty()) args = listOf(single)
        }

        // 作用域块：任何宏后面紧跟 {{/name}} 时，内容成为最后一个参数（官方通用 scoped 语法）
        val block = if (isScopedCandidate(name, rest)) findScopedBlock(text, close + 2, name) else null
        if (block != null) {
            val (content, end) = block
            val processedContent = if (preserveWhitespace) content else content.dedentAndTrim()
            val contentNodes = parse(processedContent, depth + 1)
            // if 特例：scopedContent 单独存放（分支逻辑用），不追加到参数
            val finalArgs = if (name == "if") args else args + processedContent
            return Node.Macro(
                raw = raw,
                name = name,
                args = finalArgs.map { parse(it, depth + 1) },
                scopedContent = contentNodes,
                preserveWhitespace = preserveWhitespace,
            ) to end
        }

        return Node.Macro(
            raw = raw,
            name = name,
            args = args.map { parse(it, depth + 1) },
            preserveWhitespace = preserveWhitespace,
        ) to close + 2
    }

    /** 在文本中查找 {{/name}} 并返回块内容（支持同名嵌套块配对）。 */
    private fun findScopedBlock(text: String, from: Int, name: String): Pair<String, Int>? {
        var depth = 1
        var i = from
        while (i < text.length) {
            val open = text.indexOf("{{", i)
            if (open < 0) return null
            val close = text.indexOf("}}", open)
            if (close < 0) return null
            val head = text.substring(open + 2, close).trim()
            val isClose = head.startsWith("/") && head.drop(1).trim().equals(name, ignoreCase = true)
            val isOpen = head.substringBefore(" ").substringBefore("::").trim()
                .equals(name, ignoreCase = true) && isScopedCandidate(name, head)
            if (isOpen) depth++
            if (isClose) {
                depth--
                if (depth == 0) {
                    return (text.substring(from, open)) to (close + 2)
                }
            }
            i = close + 2
        }
        return null
    }

    /** 按 :: 分割参数，嵌套 {{...}} 内部的 :: 不计。 */
    private fun splitArgs(rest: String): List<String> {
        if (rest.isEmpty()) return emptyList()
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var i = 0
        while (i < rest.length) {
            when {
                rest.startsWith("{{", i) -> {
                    depth++
                    current.append("{{")
                    i += 2
                }
                rest.startsWith("}}", i) -> {
                    if (depth > 0) depth--
                    current.append("}}")
                    i += 2
                }
                rest.startsWith("::", i) && depth == 0 -> {
                    parts.add(current.toString().trim())
                    current.setLength(0)
                    i += 2
                }
                else -> {
                    current.append(rest[i])
                    i++
                }
            }
        }
        parts.add(current.toString().trim())
        return parts.filterIndexed { index, s -> !(index == 0 && s.isEmpty()) }
    }

    /**
     * 该宏的此形式是否参与作用域块配对（官方语义下部分宏存在自闭合形式）：
     * - 注释宏 {{// 内容}} / {{comment 内容}}：有参数 = 单行注释，自闭合
     * - if 宏 {{if::条件::内容}}：顶层参数 >= 2 = 行内 if，自闭合（块 if 只带条件参数）
     * - 其余宏保持通用 scoped 语法
     */
    private fun isScopedCandidate(name: String, rest: String): Boolean {
        if (name == "//" || name == "comment") {
            return rest.substringAfter(name).trim().isEmpty()
        }
        if (name == "if") {
            return topLevelSegmentCount(rest) <= 2
        }
        return true
    }

    /** 统计顶层 :: 段数（嵌套 {{...}} 内部的 :: 不计）。 */
    private fun topLevelSegmentCount(rest: String): Int {
        if (rest.isEmpty()) return 1
        var count = 1
        var depth = 0
        var i = 0
        while (i < rest.length) {
            when {
                rest.startsWith("{{", i) -> {
                    depth++
                    i += 2
                }
                rest.startsWith("}}", i) -> {
                    if (depth > 0) depth--
                    i += 2
                }
                rest.startsWith("::", i) && depth == 0 -> {
                    count++
                    i += 2
                }
                else -> i++
            }
        }
        return count
    }

    // ---------- 求值 ----------

    private inner class EvalState(
        val ctx: MacroContext,
        seedSource: String,
    ) {
        val contentHash = seedSource.hashCode().toLong()
        var position = 0
    }

    private fun evaluate(nodes: List<Node>, state: EvalState, depth: Int): String {
        if (depth > MAX_DEPTH) {
            return nodes.joinToString("") { n ->
                when (n) {
                    is Node.Text -> n.text
                    is Node.Macro -> n.raw
                }
            }
        }
        val sb = StringBuilder()
        for (node in nodes) {
            sb.append(evalNode(node, state, depth))
        }
        return sb.toString()
    }

    private fun evalNode(node: Node, state: EvalState, depth: Int): String {
        return when (node) {
            is Node.Text -> node.text
            is Node.Macro -> {
                if (node.isClosing || node.isElse) return ""
                evalMacro(node, state, depth)
            }
        }
    }

    private fun evalMacro(node: Node.Macro, state: EvalState, depth: Int): String {
        val name = node.name
        // 变量简写：{{.var}} {{$var}} 及运算符（= ++ -- += -= || ?? ||= ??= == != > >= < <=）
        if (name.startsWith(".") || name.startsWith("$")) {
            return evalVarShorthand(node, state)
        }
        // 变量副作用优先执行（官方变量宏同语义）
        if (name in VARIABLE_MACROS) {
            return evalVariableMacro(node, state)
        }
        when (name) {
            "if" -> return evalIf(node, state, depth)
            "else" -> return ""
            "//", "comment" -> return ""
            "trim" -> {
                val content = node.scopedContent
                if (content != null) return evaluate(content, state, depth + 1).trim()
                return "{{trim}}" // 非作用域：交给后处理删除周围换行
            }
        }

        // 参数预求值（if/变量已特殊处理，其余宏参数先解析；
        // scoped 内容已在解析时追加为最后一个参数，这里不再重复求值）
        val inlineArgs = node.args.map { evaluate(it, state, depth + 1) }
        val content = node.scopedContent?.let { evaluate(it, state, depth + 1) }

        return resolveMacroValue(name, inlineArgs, content, state, depth) ?: node.raw
    }

    /** 变量简写：{{.var}} {{$var}} 及运算符（官方 Variable Shorthands 全套语义）。 */
    private fun evalVarShorthand(node: Node.Macro, state: EvalState): String {
        val global = node.name.startsWith("$")
        var varName = node.name.drop(1)
        val chatKey = if (global) null else state.ctx.conversationId
        var raw = node.args.map { evaluate(it, state, 1) }.firstOrNull()?.trim() ?: ""
        // '-' 属于宏名字符集，{{.counter--}} 会被解析成名为 ".counter--" 的变量；
        // 参数为空时把粘连在名字尾部的运算符拆出来（仅 "--" 可能发生，++ 不在名字字符集内）
        if (raw.isEmpty() && varName.endsWith("--")) {
            raw = "--"
            varName = varName.removeSuffix("--")
        }
        if (raw.isEmpty()) return vars.get(chatKey, varName) ?: ""

        for (op in VAR_SHORTHAND_OPS) {
            if (raw == op) {
                return when (op) {
                    "++" -> vars.inc(chatKey, varName)
                    "--" -> vars.dec(chatKey, varName)
                    "=" -> {
                        vars.set(chatKey, varName, "")
                        ""
                    }
                    "+=" -> {
                        vars.add(chatKey, varName, "")
                        ""
                    }
                    "-=" -> {
                        // 无值时保持变量不变（不能把缺失变量错误写成 0）
                        vars.get(chatKey, varName) ?: ""
                    }
                    "||" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur != null && !isFalseValue(cur)) cur else ""
                    }
                    "??" -> vars.get(chatKey, varName) ?: ""
                    "||=" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur == null || isFalseValue(cur)) {
                            vars.set(chatKey, varName, "")
                            ""
                        } else {
                            cur
                        }
                    }
                    "??=" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur == null) {
                            vars.set(chatKey, varName, "")
                            ""
                        } else {
                            cur
                        }
                    }
                    "==" -> (vars.get(chatKey, varName).orEmpty() == "").toString()
                    "!=" -> (vars.get(chatKey, varName).orEmpty() != "").toString()
                    ">=" -> (compareValues(vars.get(chatKey, varName).orEmpty(), "") >= 0).toString()
                    "<=" -> (compareValues(vars.get(chatKey, varName).orEmpty(), "") <= 0).toString()
                    ">" -> (compareValues(vars.get(chatKey, varName).orEmpty(), "") > 0).toString()
                    "<" -> (compareValues(vars.get(chatKey, varName).orEmpty(), "") < 0).toString()
                    else -> ""
                }
            }
            if (raw.startsWith(op)) {
                val value = raw.drop(op.length).trim()
                return when (op) {
                    "++" -> vars.inc(chatKey, varName)
                    "--" -> vars.dec(chatKey, varName)
                    "=" -> {
                        vars.set(chatKey, varName, value)
                        ""
                    }
                    "+=" -> {
                        vars.add(chatKey, varName, value)
                        ""
                    }
                    "-=" -> {
                        val delta = value.toLongOrNull()
                        if (delta != null) vars.add(chatKey, varName, (-delta).toString())
                        ""
                    }
                    "||" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur != null && !isFalseValue(cur)) cur else value
                    }
                    "??" -> vars.get(chatKey, varName) ?: value
                    "||=" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur == null || isFalseValue(cur)) {
                            vars.set(chatKey, varName, value)
                            value
                        } else {
                            cur
                        }
                    }
                    "??=" -> {
                        val cur = vars.get(chatKey, varName)
                        if (cur == null) {
                            vars.set(chatKey, varName, value)
                            value
                        } else {
                            cur
                        }
                    }
                    "==" -> (vars.get(chatKey, varName).orEmpty() == value).toString()
                    "!=" -> (vars.get(chatKey, varName).orEmpty() != value).toString()
                    ">=" -> (compareValues(vars.get(chatKey, varName).orEmpty(), value) >= 0).toString()
                    "<=" -> (compareValues(vars.get(chatKey, varName).orEmpty(), value) <= 0).toString()
                    ">" -> (compareValues(vars.get(chatKey, varName).orEmpty(), value) > 0).toString()
                    "<" -> (compareValues(vars.get(chatKey, varName).orEmpty(), value) < 0).toString()
                    else -> ""
                }
            }
        }
        return vars.get(chatKey, varName) ?: ""
    }

    /** 求值已注册宏；未知宏返回 null（调用方原样保留）。 */
    private fun resolveMacroValue(
        name: String,
        args: List<String>,
        content: String?,
        state: EvalState,
        depth: Int,
    ): String? {
        // 新官方宏带参数时优先：旧宏忽略参数，避免 {{random::A::B::C}} / {{time::UTC}} /
        // {{charFirstMessage::n}} 被同名旧宏遮蔽后永远取不到参数语义
        // 提示词缓存：无参旧宏 {{random}}（1~100 随机数）在缓存友好模式下按稳定种子取值，
        // 避免历史消息里的随机宏每轮重新掷导致前缀分叉
        if (name == "random" && args.isEmpty() && state.ctx.cacheFriendlyRandomMacros) {
            return (Math.floorMod(stableSeed(state, "random"), 100L) + 1).toString()
        }
        if (args.isNotEmpty()) {
            when (name) {
                "random" -> return randomPick(parseListArg(args), state)
                "time" -> return timeMacro(args[0], state.ctx)
                "charfirstmessage" -> return greetingMacro(args[0], state.ctx)
            }
        }
        // 上游基础占位符（cur_date / model_id / char / user ...），与目标仓库
        // DefaultPlaceholderProvider 是同一张表（提示词目录也从那张表派生）
        legacy.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.let { (_, info) ->
            return try {
                info.resolver(state.ctx.placeholder)
            } catch (_: Exception) {
                ""
            }
        }
        return builtinValue(name, args, state)
    }

    /**
     * 酒馆宏 + 官方实用宏的取值。
     *
     * 角色卡字段一律从 `Assistant.tavernData` 取（与源仓库 `PlaceholderTransformer` 逐条对齐）。
     */
    private fun builtinValue(name: String, args: List<String>, state: EvalState): String? {
        val ctx = state.ctx
        val tav = ctx.placeholder.assistant.tavernData
        return when (name) {
            // ---- 角色卡字段（源仓库：it.assistant.tavernData?.xxx ?: ""）----
            "description", "chardescription" -> tav?.description.orEmpty()
            "personality", "charpersonality" -> tav?.personality.orEmpty()
            "scenario", "charscenario" -> tav?.scenario.orEmpty()
            "mesexamples", "mesexamplesraw" -> tav?.mesExample.orEmpty()
            "jailbreak", "charinstruction" -> tav?.postHistoryInstructions.orEmpty()
            "chardepthprompt" -> tav?.depthPrompt.orEmpty()
            "creatornotes", "charcreatornotes" -> tav?.creatorNotes.orEmpty()
            "creator" -> tav?.creator.orEmpty()
            "charversion", "version" -> tav?.characterVersion.orEmpty()
            // 用户人设：源仓库取 `settings.personas[activePersonaId].description`，
            // 本仓库没有 persona 实体，玩家身份只存在于「显示设置 · 用户昵称」里
            "persona" -> ctx.placeholder.settings.displaySetting.userNickname
            // 作者备注：源仓库取全局 `settings.authorNote`，本仓库没有这个字段，
            // 按任务约定用角色卡的 `tavernData.creatorNotes`（没有就是空串）
            "authornote" -> tav?.creatorNotes.orEmpty()

            // 主提示词：卡里有原始 system_prompt 就用它，否则回退摊平后的 systemPrompt
            "charprompt", "systemprompt" -> ctx.placeholder.assistant.assembleMainPrompt()
            "firstmessage", "charfirstmessage", "greeting" -> greetingMacro(args.firstOrNull(), ctx)
            // 单聊语义：官方 macro-env-macros.js 里 {{group}} / {{charIfNotGroup}} 返回角色名
            "group", "charifnotgroup" -> ctx.placeholder.assistant.name.ifBlank { "assistant" }
            // 本仓库不支持群聊 / 多角色（`Assistant` 只有一个角色，也没有成员列表），
            // 这两个宏取不到任何成员名，恒为空串
            "groupnotmuted", "notchar" -> ""

            // ---- 消息 ----
            "input", "original", "lastusermessage" -> textOf(lastRealMessage(ctx, MessageRole.USER))
            "lastmessage" -> ctx.turnFrozen?.frozenLastCharText ?: textOf(ctx.messages.lastOrNull { !it.isNoticeOnly })
            "lastcharmessage" -> ctx.turnFrozen?.frozenLastCharText
                ?: textOf(lastRealMessage(ctx, MessageRole.ASSISTANT))
            "idleduration" -> idleDuration(ctx)
            // 本仓库没有 GenerationType 枚举，也不记录每轮的生成类型（正常/继续/重写/扮演…），
            // 拿不到真实值就固定按官方默认档 `normal`——官方也要在这个宏无值时回落到它
            "lastgenerationtype" -> ctx.generationType ?: "normal"

            // ---- 时间 ----
            "time" -> timeMacro(args.firstOrNull(), ctx)
            "date" -> LocalDate.now().toDateString()
            "weekday" -> DateTimeFormatter.ofPattern("EEEE").withLocale(Locale.getDefault()).format(LocalDate.now())
            "isodate" -> LocalDate.now().toString()
            "isotime" -> isoTime(ctx)
            "datetimeformat" -> formatDateTime(args.firstOrNull() ?: "", ctx)
            "timediff" -> timeDiff(args.getOrNull(0), args.getOrNull(1))

            // ---- 随机与工具 ----
            "space" -> " ".repeat(args.firstOrNull()?.toIntOrNull()?.coerceIn(0, 100) ?: 1)
            "newline" -> "\n".repeat(args.firstOrNull()?.toIntOrNull()?.coerceIn(0, 100) ?: 1)
            "noop" -> ""
            "reverse" -> args.firstOrNull()?.reversed() ?: ""
            "random" -> randomPick(parseListArg(args), state)
            "pick" -> stablePick(parseListArg(args), state)
            "roll" -> rollDice(args.firstOrNull() ?: "", state) ?: ""
            // {{allChatRange}} 若实时取 lastIndex，agentic 循环每步 +1 会改写前缀；冻结为本轮首步值
            "allchatrange" -> when {
                ctx.messages.isEmpty() -> ""
                ctx.turnFrozen != null -> "0-${ctx.turnFrozen.frozenLastIndex}"
                else -> "0-${ctx.messages.lastIndex}"
            }
            "model" -> ctx.placeholder.model.displayName
            "maxresponse", "maxresponsetokens" -> ctx.placeholder.assistant.maxTokens?.toString() ?: ""
            "ismobile" -> "true"
            else -> null
        }
    }

    private fun evalIf(node: Node.Macro, state: EvalState, depth: Int): String {
        if (node.args.isEmpty()) return node.raw
        // 条件：只求值条件参数（延迟解析，分支只求值选中的）
        val rawCondition = evaluate(node.args[0], state, depth + 1)
        val (inverted, condition) = parseInversion(rawCondition)

        val resolvedCondition = when {
            condition.matches(VAR_SHORTHAND_REGEX) -> {
                val prefix = condition[0]
                val varName = condition.drop(1)
                if (prefix == '.') {
                    vars.get(state.ctx.conversationId, varName) ?: ""
                } else {
                    vars.get(null, varName) ?: ""
                }
            }
            !COMPARE_OPS.any { condition.contains(it) } &&
                !condition.contains("&&") && !condition.contains("||") &&
                resolveMacroValue(condition, emptyList(), null, state, depth + 1) != null ->
                resolveMacroValue(condition, emptyList(), null, state, depth + 1) ?: ""
            condition.contains("&&") || condition.contains("||") -> evalLogical(condition, state)
            else -> resolveCompare(condition, state)
        }

        val isTruthy = !isFalseValue(resolvedCondition)
        val result = if (inverted) !isTruthy else isTruthy

        // 选择分支：块形式用 scopedContent（已按顶层 else 分割），行内形式参数2
        val branchNodes: List<Node>? = if (node.scopedContent != null) {
            val split = splitTopLevelElse(node.scopedContent)
            if (result) split.first else split.second
        } else {
            val contentNodes = node.args.getOrNull(1)
            if (contentNodes == null) {
                null
            } else {
                val split = splitInlineElse(contentNodes)
                if (result) split.first else split.second
            }
        }
        if (branchNodes == null || branchNodes.isEmpty()) return ""

        var out = evaluate(branchNodes, state, depth + 1)
        if (!node.preserveWhitespace) out = out.trim()
        return out
    }

    private fun parseInversion(raw: String): Pair<Boolean, String> {
        var inverted = false
        var s = raw.trim()
        while (s.startsWith("!")) {
            inverted = !inverted
            s = s.drop(1).trimStart()
        }
        return inverted to s
    }

    /** 逻辑表达式：|| 与 && 连接（比较优先）。 */
    private fun evalLogical(condition: String, state: EvalState): String {
        // 顶层 || 分割
        val orParts = splitTopLevel(condition, "||")
        if (orParts.size > 1) {
            for (part in orParts) {
                val v = evalAndChain(part.trim(), state)
                if (!isFalseValue(v)) return "true"
            }
            return "false"
        }
        return evalAndChain(condition, state)
    }

    private fun evalAndChain(expr: String, state: EvalState): String {
        val andParts = splitTopLevel(expr, "&&")
        if (andParts.size > 1) {
            for (part in andParts) {
                val v = resolveCompare(part.trim(), state)
                if (isFalseValue(v)) return "false"
            }
            return "true"
        }
        return resolveCompare(expr, state)
    }

    private fun splitTopLevel(s: String, sep: String): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var i = 0
        while (i < s.length) {
            when {
                s.startsWith("{{", i) -> {
                    depth++
                    cur.append("{{")
                    i += 2
                }
                s.startsWith("}}", i) -> {
                    if (depth > 0) depth--
                    cur.append("}}")
                    i += 2
                }
                s.startsWith(sep, i) && depth == 0 -> {
                    parts.add(cur.toString())
                    cur.setLength(0)
                    i += sep.length
                }
                else -> {
                    cur.append(s[i])
                    i++
                }
            }
        }
        parts.add(cur.toString())
        return parts
    }

    /** 比较表达式求值：== != > >= < <=，数值优先，否则字符串。 */
    private fun resolveCompare(expr: String, state: EvalState): String {
        val trimmed = expr.trim()
        for (op in listOf("==", "!=", ">=", "<=", ">", "<")) {
            val idx = findTopLevelOp(trimmed, op)
            if (idx >= 0) {
                val left = trimmed.substring(0, idx).trim()
                val right = trimmed.substring(idx + op.length).trim()
                val cmp = compareValues(left, right)
                val result = when (op) {
                    "==" -> cmp == 0
                    "!=" -> cmp != 0
                    ">=" -> cmp >= 0
                    "<=" -> cmp <= 0
                    ">" -> cmp > 0
                    "<" -> cmp < 0
                    else -> false
                }
                return result.toString()
            }
        }
        return trimmed
    }

    private fun findTopLevelOp(s: String, op: String): Int {
        var depth = 0
        var i = 0
        while (i < s.length) {
            when {
                s.startsWith("{{", i) -> {
                    depth++
                    i += 2
                }
                s.startsWith("}}", i) -> {
                    if (depth > 0) depth--
                    i += 2
                }
                s.startsWith(op, i) && depth == 0 -> return i
                else -> i++
            }
        }
        return -1
    }

    private fun compareValues(left: String, right: String): Int {
        val l = left.toDoubleOrNull()
        val r = right.toDoubleOrNull()
        return if (l != null && r != null) l.compareTo(r) else left.compareTo(right)
    }

    private fun isFalseValue(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return true
        if (v.equals("false", ignoreCase = true)) return true
        if (v.equals("off", ignoreCase = true)) return true
        if (v.equals("no", ignoreCase = true)) return true
        if (v == "0") return true
        return false
    }

    /** 官方 scoped 内容处理：去首尾空白 + 移除公共缩进。 */
    private fun String.dedentAndTrim(): String {
        val lines = this.split("\n")
        val indent = lines.filter { it.isNotBlank() }
            .minOfOrNull { it.takeWhile { c -> c == ' ' || c == '\t' }.length } ?: 0
        return lines.joinToString("\n") { line ->
            if (line.isBlank()) "" else line.drop(minOf(indent, line.length))
        }.trim()
    }

    /** 在节点列表中按顶层 {{else}} 分割。 */
    private fun splitTopLevelElse(nodes: List<Node>): Pair<List<Node>, List<Node>> {
        for (i in nodes.indices) {
            val n = nodes[i]
            if (n is Node.Macro && n.isElse) {
                return nodes.subList(0, i) to nodes.subList(i + 1, nodes.size)
            }
        }
        return nodes to emptyList()
    }

    /**
     * 行内 if 分支分割：支持官方行内语法 {{if::条件::A||B}}。
     * 只处理顶层文本节点中的 ||（嵌套宏内部的 || 属于变量默认值/逻辑或，不分割）。
     */
    private fun splitInlineElse(nodes: List<Node>): Pair<List<Node>, List<Node>> {
        val first = mutableListOf<Node>()
        val second = mutableListOf<Node>()
        var found = false
        for (node in nodes) {
            if (found) {
                second.add(node)
                continue
            }
            when (node) {
                is Node.Macro -> {
                    if (node.isElse) found = true else first.add(node)
                }
                is Node.Text -> {
                    val idx = node.text.indexOf("||")
                    if (idx >= 0) {
                        val before = node.text.substring(0, idx)
                        val after = node.text.substring(idx + 2)
                        if (before.isNotEmpty()) first.add(Node.Text(before))
                        if (after.isNotEmpty()) second.add(Node.Text(after))
                        found = true
                    } else {
                        first.add(node)
                    }
                }
            }
        }
        return first to second
    }

    // ---------- 变量宏 ----------

    private fun evalVariableMacro(node: Node.Macro, state: EvalState): String {
        val args = node.args.map { evaluate(it, state, 1) }
        val name = node.name
        val global = name.contains("global")
        val varName = args.getOrNull(0) ?: ""
        val value = args.getOrNull(1) ?: ""
        val chatKey = if (global) null else state.ctx.conversationId
        // 按用户轮冻结：复用冻结快照的后续 agentic 步骤不再执行变量副作用，
        // 否则 incvar/addvar 每步重复累加，{{getvar}} 渲染值逐步变化会改写前缀打断缓存
        if (state.ctx.turnFrozen != null && !state.ctx.allowVarMutations) {
            return when (name) {
                "getvar", "getglobalvar" -> vars.get(chatKey, varName) ?: ""
                "hasvar", "varexists", "hasglobalvar", "globalvarexists" ->
                    vars.has(chatKey, varName).toString()
                // inc/dec 首步已执行过，直接回读当前值（与首步渲染结果一致）
                "incvar", "incglobalvar", "decvar", "decglobalvar" -> vars.get(chatKey, varName) ?: ""
                else -> ""
            }
        }
        return when (name) {
            "setvar", "setglobalvar" -> {
                vars.set(chatKey, varName, value)
                ""
            }
            "getvar", "getglobalvar" -> vars.get(chatKey, varName) ?: ""
            "incvar", "incglobalvar" -> vars.inc(chatKey, varName)
            "decvar", "decglobalvar" -> vars.dec(chatKey, varName)
            "addvar", "addglobalvar" -> {
                vars.add(chatKey, varName, value)
                ""
            }
            "hasvar", "varexists", "hasglobalvar", "globalvarexists" ->
                vars.has(chatKey, varName).toString()
            "deletevar", "flushvar", "deleteglobalvar", "flushglobalvar" -> {
                vars.delete(chatKey, varName)
                ""
            }
            else -> ""
        }
    }

    // ---------- 工具实现 ----------

    /** 兼容旧语法列表：{{random:a|b|c}} / {{pick::A|B|C}} / 逗号分隔。 */
    private fun parseListArg(args: List<String>): List<String> {
        if (args.isEmpty()) return emptyList()
        if (args.size > 1) return args
        val single = args[0]
        return when {
            single.contains("|") -> single.split("|").map { it.trim() }.filter { it.isNotEmpty() }
            single.contains("::") -> single.split("::").map { it.trim() }.filter { it.isNotEmpty() }
            single.contains(",") -> single.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            else -> listOf(single.trim())
        }
    }

    private fun randomPick(list: List<String>, state: EvalState): String {
        if (list.isEmpty()) return ""
        // 提示词缓存：缓存友好模式下 random 与 pick 一样按（对话+内容+位置）稳定取值，
        // 同一条消息每轮请求渲染结果一致，不打断前缀缓存
        return if (state.ctx.cacheFriendlyRandomMacros) {
            list[stableIndex(state, list.size, "random")]
        } else {
            list[Random.nextInt(list.size)]
        }
    }

    /** 官方 pick：同一聊天 + 同一位置结果稳定（种子 = chat + 重掷种子 + 内容 hash + 位置）。 */
    private fun stablePick(list: List<String>, state: EvalState): String {
        if (list.isEmpty()) return ""
        return list[stableIndex(state, list.size, "pick")]
    }

    /**
     * 稳定随机种子：同一对话 + 同一消息内容 + 同一位置 → 同一结果。
     */
    private fun stableSeed(state: EvalState, macro: String): Long {
        val rerollSeed = vars.get(state.ctx.conversationId, "__pick_reroll_seed")?.toLongOrNull() ?: 0L
        val seed = "${state.ctx.conversationId ?: "global"}|$rerollSeed|${state.contentHash}|${state.position}|$macro"
        state.position++
        val hash = MessageDigest.getInstance("MD5").digest(seed.toByteArray())
        return ((hash[0].toLong() and 0xff) shl 56) or
            ((hash[1].toLong() and 0xff) shl 48) or
            ((hash[2].toLong() and 0xff) shl 40) or
            ((hash[3].toLong() and 0xff) shl 32) or
            ((hash[4].toLong() and 0xff) shl 24) or
            ((hash[5].toLong() and 0xff) shl 16) or
            ((hash[6].toLong() and 0xff) shl 8) or
            (hash[7].toLong() and 0xff)
    }

    private fun stableIndex(state: EvalState, size: Int, macro: String): Int =
        Math.floorMod(stableSeed(state, macro), size.toLong()).toInt()

    /**
     * 旧单花括号 {random} 的缓存友好取值：与 {{random}} 对齐，
     * 种子 = 对话 + 重掷种子 + 整段文本 hash + 出现序号。
     */
    private fun legacyStableRandom(ctx: MacroContext, text: String, occurrence: Int): String {
        val rerollSeed = vars.get(ctx.conversationId, "__pick_reroll_seed")?.toLongOrNull() ?: 0L
        val seed = "${ctx.conversationId ?: "global"}|$rerollSeed|${text.hashCode()}|$occurrence|legacy_random"
        val hash = MessageDigest.getInstance("MD5").digest(seed.toByteArray())
        val value = ((hash[0].toLong() and 0xff) shl 24) or
            ((hash[1].toLong() and 0xff) shl 16) or
            ((hash[2].toLong() and 0xff) shl 8) or
            (hash[3].toLong() and 0xff)
        return (Math.floorMod(value, 100L) + 1).toString()
    }

    /** 骰子：NdM±K / NdM。 */
    private fun rollDice(expr: String, state: EvalState): String? {
        val text = expr.trim().replace(" ", "")
        if (text.isEmpty()) return null
        val tokens = Regex("([+-]?\\d*d\\d+|[+-]?\\d+)", RegexOption.IGNORE_CASE).findAll(text).toList()
        if (tokens.isEmpty() || tokens.joinToString("") { it.value } != text) return null
        // 提示词缓存：缓存友好模式下同一消息的同一处骰子结果稳定（见 stableSeed）
        val rng = if (state.ctx.cacheFriendlyRandomMacros) {
            Random(stableSeed(state, "roll"))
        } else {
            Random
        }
        var total = 0
        for (token in tokens) {
            val raw = token.value
            val sign = if (raw.startsWith("-")) -1 else 1
            val body = raw.drop(1).takeIf { raw.startsWith("+") || raw.startsWith("-") } ?: raw
            if ('d' in body.lowercase()) {
                val parts = body.split(Regex("[dD]"))
                val count = parts.getOrNull(0)?.toIntOrNull() ?: 1
                val sides = parts.getOrNull(1)?.toIntOrNull() ?: return null
                if (count <= 0 || sides <= 0 || count > 1000 || sides > 100000) return null
                repeat(count) { total += sign * (rng.nextInt(sides) + 1) }
            } else {
                total += sign * (body.toIntOrNull() ?: return null)
            }
        }
        return total.toString()
    }

    /** moment.js 格式 → java.time 格式（常见 token 映射）。 */
    private fun formatDateTime(format: String, ctx: MacroContext): String {
        if (format.isEmpty()) return ""
        val mapped = format
            .replace("YYYY", "yyyy")
            .replace("YY", "yy")
            .replace("DD", "dd")
            .replace("D", "d")
            .replace("HH", "HH")
            .replace("mm", "mm")
            .replace("ss", "ss")
            .replace("A", "a")
            .replace("dddd", "EEEE")
            .replace("ddd", "EEE")
            .replace("LLLL", "yyyy年M月d日 EEEE")
            .replace("LLL", "yyyy年M月d日")
            .replace("LL", "yyyy年M月d日")
        return try {
            // 精确到秒的实时时间在 agentic 循环每步都不同（改写前缀打断缓存）；
            // 冻结为本轮首步的时间点
            DateTimeFormatter.ofPattern(mapped, Locale.getDefault())
                .format(ctx.turnFrozen?.frozenTime ?: LocalDateTime.now())
        } catch (_: Exception) {
            ""
        }
    }

    private fun timeMacro(offsetSpec: String?, ctx: MacroContext): String {
        if (offsetSpec.isNullOrBlank()) {
            // 无参 {{time}} 走冻结时间点，避免每步重取改写前缀
            val base = ctx.turnFrozen?.frozenTime?.toLocalTime()
                ?: LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
            return base.format(DateTimeFormatter.ofPattern("HH:mm"))
        }
        val match = Regex("^UTC([+-]\\d+)$", RegexOption.IGNORE_CASE).find(offsetSpec.trim())
        if (match == null) return timeMacro(null, ctx)
        val offset = match.groupValues[1].toIntOrNull() ?: return timeMacro(null, ctx)
        val now = ctx.turnFrozen?.frozenTime
            ?.atZone(ZoneId.systemDefault())?.toInstant()
            ?: java.time.Instant.now()
        val zoned = now.atOffset(ZoneOffset.ofHours(offset))
        return zoned.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    private fun isoTime(ctx: MacroContext): String {
        val base = ctx.turnFrozen?.frozenTime?.toLocalTime()
            ?: LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        return base.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    private fun timeDiff(left: String?, right: String?): String {
        if (left.isNullOrBlank() || right.isNullOrBlank()) return ""
        val a = parseTime(left) ?: return ""
        val b = parseTime(right) ?: return ""
        val diff = Duration.between(a, b).abs()
        return when {
            diff.toDays() >= 365 -> "${diff.toDays() / 365}年"
            diff.toDays() >= 30 -> "${diff.toDays() / 30}个月"
            diff.toDays() >= 1 -> "${diff.toDays()}天"
            diff.toHours() >= 1 -> "${diff.toHours()}小时"
            diff.toMinutes() >= 1 -> "${diff.toMinutes()}分钟"
            else -> "${diff.seconds}秒"
        }
    }

    private fun parseTime(s: String): LocalDateTime? {
        val t = s.trim()
        val formats = listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
        )
        for (f in formats) {
            try {
                return LocalDateTime.parse(t, f)
            } catch (_: DateTimeParseException) {
            }
        }
        try {
            return LocalDate.parse(t).atStartOfDay()
        } catch (_: DateTimeParseException) {
        }
        return null
    }

    /**
     * 开场白宏。取值顺序对齐源仓库 `MacroEngine.greetingMacro`：
     * `{{greeting}}` = 角色卡 `first_mes`，`{{greeting::N}}` = `alternate_greetings[N - 1]`
     * （`Assistant.tavernGreetings()` 与这个顺序一一对应）。
     *
     * 老数据（`tavernData == null`）回退到 `Assistant.presetMessages` 第 N 条文本 ——
     * 角色卡首条消息在导入时就落在那里，移植前的行为原样保留；
     * 卡里某一档为空（比如没写 `first_mes` 但有 `alternate_greetings`）时也走这条回退。
     */
    private fun greetingMacro(indexArg: String?, ctx: MacroContext): String {
        val index = (indexArg?.trim()?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val fromCard = ctx.placeholder.assistant.tavernGreetings().getOrNull(index)
        if (!fromCard.isNullOrBlank()) return fromCard
        val greetings = ctx.placeholder.assistant.presetMessages.mapNotNull { msg ->
            msg.parts.filterIsInstance<UIMessagePart.Text>()
                .joinToString("") { it.text }
                .takeIf { it.isNotBlank() }
        }
        return greetings.getOrNull(index) ?: ""
    }

    /** 从消息列表末尾找真正的该角色消息，跳过纯运行时通知。 */
    private fun lastRealMessage(ctx: MacroContext, role: MessageRole): UIMessage? =
        ctx.messages.lastOrNull { it.role == role && !it.isNoticeOnly }

    private fun textOf(message: UIMessage?): String =
        message?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("") { it.text } ?: ""

    /** 距最后一条用户消息的时长（对齐酒馆 {{idleDuration}}）。 */
    private fun idleDuration(ctx: MacroContext): String {
        val lastUser = lastRealMessage(ctx, MessageRole.USER) ?: return ""
        val then = lastUser.createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()
        val diff = System.currentTimeMillis() - then
        return when {
            diff < 60_000L -> "刚刚"
            diff < 3_600_000L -> "${diff / 60_000} 分钟前"
            diff < 86_400_000L -> "${diff / 3_600_000} 小时前"
            else -> "${diff / 86_400_000} 天前"
        }
    }

    private fun Temporal.toDateString() = DateTimeFormatter
        .ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(Locale.getDefault())
        .format(this)

    companion object {
        /**
         * 引擎宏目录：界面「可用变量」与本实现共用（`PromptVariableCatalog` 直接派生）。
         * 新增/删除宏时在此登记，目录与单测穷举会自动跟上。
         *
         * 注意：基础占位符（`cur_date` 等 11 个）不在这里——它们来自上游
         * `DefaultPlaceholderProvider.placeholders`，目录里单独成组。
         */
        val macroCatalog: List<MacroEntry> = listOf(
            // ---- 角色 ----
            MacroEntry("description", "角色描述（角色卡 tavernData.description）", MacroGroup.CHARACTER),
            MacroEntry("personality", "角色性格（角色卡 tavernData.personality）", MacroGroup.CHARACTER),
            MacroEntry("scenario", "角色场景（角色卡 tavernData.scenario）", MacroGroup.CHARACTER),
            MacroEntry("charDescription", "角色描述（官方别名，同 description）", MacroGroup.CHARACTER),
            MacroEntry("charPersonality", "角色性格（官方别名，同 personality）", MacroGroup.CHARACTER),
            MacroEntry("charScenario", "角色场景（官方别名，同 scenario）", MacroGroup.CHARACTER),
            MacroEntry("persona", "用户人设（本仓库取「显示设置 · 用户昵称」）", MacroGroup.CHARACTER),
            MacroEntry("mesExamples", "示例对话（角色卡 mes_example 原文）", MacroGroup.CHARACTER),
            MacroEntry("mesExamplesRaw", "示例对话原文（同 mes_example）", MacroGroup.CHARACTER),
            MacroEntry("firstMessage", "角色开场白（角色卡 first_mes；老数据取 presetMessages 第 0 条）", MacroGroup.CHARACTER),
            MacroEntry("charFirstMessage", "角色开场白（官方别名）", MacroGroup.CHARACTER),
            MacroEntry("charPrompt", "角色系统提示词（角色卡 system_prompt，缺省回退 Assistant.systemPrompt）", MacroGroup.CHARACTER),
            MacroEntry("systemPrompt", "系统提示词（官方别名，同 charPrompt）", MacroGroup.CHARACTER),
            MacroEntry("jailbreak", "历史后指令（角色卡 post_history_instructions）", MacroGroup.CHARACTER),
            MacroEntry("charInstruction", "历史后指令（别名，同 jailbreak）", MacroGroup.CHARACTER),
            MacroEntry("charDepthPrompt", "角色深度提示（extensions.depth_prompt.prompt）", MacroGroup.CHARACTER),
            MacroEntry("creatorNotes", "作者备注（角色卡 creator_notes）", MacroGroup.CHARACTER),
            MacroEntry("charCreatorNotes", "作者备注（官方别名）", MacroGroup.CHARACTER),
            MacroEntry("creator", "作者（角色卡 creator）", MacroGroup.CHARACTER),
            MacroEntry("charVersion", "角色卡版本（角色卡 character_version）", MacroGroup.CHARACTER),
            MacroEntry("version", "版本（官方别名，同 charVersion）", MacroGroup.CHARACTER),
            MacroEntry("group", "群成员（无群聊时退化为角色名）", MacroGroup.CHARACTER),
            MacroEntry("charIfNotGroup", "角色名或群成员（官方别名）", MacroGroup.CHARACTER),
            MacroEntry("groupNotMuted", "群聊未禁言成员（本仓库不支持群聊，恒为空）", MacroGroup.CHARACTER),
            MacroEntry("notChar", "除自己外成员（本仓库不支持群聊，恒为空）", MacroGroup.CHARACTER),

            // ---- 消息 ----
            MacroEntry("input", "本轮用户输入（最后一条用户消息）", MacroGroup.MESSAGE),
            MacroEntry("original", "当前消息原文（多为最后一条用户消息）", MacroGroup.MESSAGE),
            MacroEntry("lastUserMessage", "最后一条用户消息", MacroGroup.MESSAGE),
            MacroEntry("lastMessage", "最后一条消息", MacroGroup.MESSAGE),
            MacroEntry("lastCharMessage", "最后一条角色消息", MacroGroup.MESSAGE),
            MacroEntry("idleDuration", "距上次用户发言的时长", MacroGroup.MESSAGE),

            // ---- 环境 ----
            MacroEntry("model", "当前模型显示名", MacroGroup.ENVIRONMENT),
            MacroEntry("isMobile", "是否手机端", MacroGroup.ENVIRONMENT),
            MacroEntry("maxResponseTokens", "最大回复长度", MacroGroup.ENVIRONMENT),
            MacroEntry("allChatRange", "消息范围", MacroGroup.ENVIRONMENT),
            MacroEntry("lastGenerationType", "上次生成类型（本仓库无此枚举，固定 normal）", MacroGroup.ENVIRONMENT),

            // ---- 时间 ----
            MacroEntry("time", "当前时间（HH:mm）", MacroGroup.TIME),
            MacroEntry("time::UTC+8", "指定时区的时间", MacroGroup.TIME),
            MacroEntry("date", "今天日期（本地化）", MacroGroup.TIME),
            MacroEntry("weekday", "星期几", MacroGroup.TIME),
            MacroEntry("isodate", "ISO 日期", MacroGroup.TIME),
            MacroEntry("isotime", "ISO 时间（HH:mm）", MacroGroup.TIME),
            MacroEntry("datetimeformat::yyyy-MM-dd HH:mm", "自定义时间格式", MacroGroup.TIME),
            MacroEntry("timeDiff::时间A::时间B", "两个时间的时间差", MacroGroup.TIME),

            // ---- 变量 ----
            MacroEntry("setvar::变量名::值", "设置本对话变量", MacroGroup.VARIABLE),
            MacroEntry("getvar::变量名", "读取本对话变量", MacroGroup.VARIABLE),
            MacroEntry("incvar::变量名", "变量 +1", MacroGroup.VARIABLE),
            MacroEntry("decvar::变量名", "变量 -1", MacroGroup.VARIABLE),
            MacroEntry("addvar::变量名::值", "变量加值", MacroGroup.VARIABLE),
            MacroEntry("hasvar::变量名", "判断变量是否存在", MacroGroup.VARIABLE),
            MacroEntry("deletevar::变量名", "删除变量", MacroGroup.VARIABLE),
            MacroEntry("flushvar::变量名", "删除变量（别名）", MacroGroup.VARIABLE),
            MacroEntry("varexists::变量名", "判断变量是否存在（别名）", MacroGroup.VARIABLE),
            MacroEntry("setglobalvar::变量名::值", "设置全局变量", MacroGroup.VARIABLE),
            MacroEntry("getglobalvar::变量名", "读取全局变量", MacroGroup.VARIABLE),
            MacroEntry("incglobalvar::变量名", "全局变量 +1", MacroGroup.VARIABLE),
            MacroEntry("decglobalvar::变量名", "全局变量 -1", MacroGroup.VARIABLE),
            MacroEntry("addglobalvar::变量名::值", "全局变量加值", MacroGroup.VARIABLE),
            MacroEntry("hasglobalvar::变量名", "判断全局变量是否存在", MacroGroup.VARIABLE),
            MacroEntry("deleteglobalvar::变量名", "删除全局变量", MacroGroup.VARIABLE),
            MacroEntry("flushglobalvar::变量名", "删除全局变量（别名）", MacroGroup.VARIABLE),
            MacroEntry("globalvarexists::变量名", "判断全局变量是否存在（别名）", MacroGroup.VARIABLE),
            MacroEntry(".变量名", "变量简写读取", MacroGroup.VARIABLE),
            MacroEntry(".变量名++", "变量简写自增", MacroGroup.VARIABLE),
            MacroEntry(".变量名||默认值", "变量简写：空时取默认值", MacroGroup.VARIABLE),
            MacroEntry("\$变量名", "全局变量简写读取", MacroGroup.VARIABLE),

            // ---- 条件 ----
            MacroEntry("if::条件::内容", "条件分支（块形式可用 {{else}}）", MacroGroup.CONDITION),

            // ---- 随机与工具 ----
            MacroEntry("random", "1~100 随机数（按消息稳定）", MacroGroup.RANDOM_TOOL),
            MacroEntry("random::A::B::C", "随机选一", MacroGroup.RANDOM_TOOL),
            MacroEntry("pick::A::B::C", "稳定随机选一", MacroGroup.RANDOM_TOOL),
            MacroEntry("roll::2d6+1", "掷骰子", MacroGroup.RANDOM_TOOL),
            MacroEntry("space::N", "N 个空格", MacroGroup.RANDOM_TOOL),
            MacroEntry("newline::N", "N 个换行", MacroGroup.RANDOM_TOOL),
            MacroEntry("noop", "空（占位）", MacroGroup.RANDOM_TOOL),
            MacroEntry("reverse::文本", "反转文本", MacroGroup.RANDOM_TOOL),
            MacroEntry("trim", "去掉周围的换行", MacroGroup.RANDOM_TOOL),
            MacroEntry("greeting::N", "第 N 条开场白", MacroGroup.RANDOM_TOOL),
            MacroEntry("// 注释", "注释（不发送）", MacroGroup.RANDOM_TOOL),
            MacroEntry("comment 注释", "注释（别名）", MacroGroup.RANDOM_TOOL),
        )

        private const val MAX_DEPTH = 32
        private const val ESCAPE_SENTINEL = "\u0000ESCAPED_LBRACE\u0000"

        // 官方宏名/变量名规则：字母（含 Unicode，如中文）、数字、_、-（简写允许 . 和 $ 前缀）
        private val NAME_REGEX = Regex("""[\p{L}\p{N}_\-/.\$]+""")
        private val VAR_SHORTHAND_REGEX = Regex("""^[.\$][\p{L}\p{N}_\-]+$""")
        private val COMPARE_OPS = setOf("==", "!=", ">=", "<=", ">", "<")
        private val VAR_SHORTHAND_OPS = listOf(
            "||=", "??=", "++", "--", "+=", "-=", "==", "!=", ">=", "<=", "||", "??", ">", "<", "=",
        )
        private val VARIABLE_MACROS = setOf(
            "setvar", "getvar", "incvar", "decvar", "addvar", "hasvar", "deletevar", "varexists", "flushvar",
            "setglobalvar", "getglobalvar", "incglobalvar", "decglobalvar", "addglobalvar",
            "hasglobalvar", "deleteglobalvar", "globalvarexists", "flushglobalvar",
        )
    }
}
