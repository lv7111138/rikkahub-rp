package me.rerere.rikkahub.data.model

import me.rerere.rikkahub.utils.SimpleCache
import java.util.concurrent.TimeUnit

/**
 * 酒馆正则的替换引擎（从扩展规范 `data/model/Assistant.kt` 整体搬过来）。
 *
 * ## 为什么单独一个文件
 * 这套东西有 250 行（缓存、`/pattern/flags` 解析、变长 lookbehind 模拟、手动替换串应用），
 * 塞回 `Assistant.kt` 会让上游那份文件越来越难 rebase。函数签名与源仓库逐字一致，
 * 调用点一行都不用改（同一个包）。
 *
 * ## 与上游旧实现的差异（都是有意的）
 * 1. **三态层级**：`promptOnly` → 只改发给 AI 的内容；`visualOnly` → 只改显示；
 *    两者都 false（酒馆默认）→ 两层都生效。旧实现只有 `visualOnly == visual` 二态，
 *    "对 AI 隐藏但显示原文"这类脚本无法表达。
 * 2. **深度过滤**：`minDepth` / `maxDepth`（官方酒馆语义，1 = 最新一条消息；0 = 不过滤）。
 * 3. **`/pattern/flags` 内联写法**：官方脚本常见 `/(?<=x)y/gi`，旧实现按纯文本编译直接失败。
 * 4. **替换串宽容**：酒馆正则的替换串常常是整段 HTML（含 `${i + 4}` 这种 JS 模板字符串），
 *    Kotlin 的 `Regex.replace` 会把它当组引用抛异常并静默放弃整条替换。这里按 JS 语义兜底。
 *
 * ## 老数据安全
 * 旧 `AssistantRegex` 没有新字段 → 反序列化拿默认值（`promptOnly=false`、`minDepth=maxDepth=0`），
 * 层级判定退化为"两层都生效"，深度过滤不生效：不会崩，也不会误伤。
 */

// 流式输出时每个chunk都会调用replaceRegexes，正则必须缓存编译结果，
// 否则长回复期间会重复编译上万次；编译失败也缓存，避免反复构造异常
private val regexCache = SimpleCache.builder<String, Result<Regex>>()
    .expireAfterWrite(10, TimeUnit.MINUTES)
    .build()

private fun compileRegexCached(pattern: String): Regex? {
    regexCache.getIfPresent(pattern)?.let { return it.getOrNull() }
    val result = runCatching { compileTavernRegex(pattern) }.onFailure { it.printStackTrace() }
    regexCache.put(pattern, result)
    return result.getOrNull()
}

/**
 * 编译一条酒馆正则（含 `/pattern/flags` 内联形式）。
 *
 * 本仓库新增：正则编辑页的「实时校验」与「测试这段正则」都调这里，保证界面里判定的
 * 合法性 / 匹配结果与运行时**逐字一致**，不再另写一套解析。抛异常的语义与 [Regex] 相同。
 */
fun compileTavernRegex(pattern: String): Regex {
    // 官方酒馆脚本支持 /pattern/flags 内联形式（如 /(?<=x)y/gi）
    val slashForm = Regex("""^/(.*)/([a-z]*)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(pattern)
    if (slashForm != null) {
        val body = slashForm.groupValues[1]
        val flagChars = slashForm.groupValues[2]
        var options = 0
        for (c in flagChars) {
            options = when (c) {
                'i' -> options or RegexOption.IGNORE_CASE.value
                'm' -> options or RegexOption.MULTILINE.value
                's' -> options or RegexOption.DOT_MATCHES_ALL.value
                'x' -> options or RegexOption.COMMENTS.value
                'u', 'y', 'g', 'd' -> options // JS 独有/默认标志，忽略
                else -> throw IllegalArgumentException("Unknown regex flag: $c")
            }
        }
        // options 是 Pattern 位标志（Int）
        val optionSet = RegexOption.entries.filter { options and it.value != 0 }.toSet()
        return Regex(body, optionSet)
    }
    return Regex(pattern)
}

/**
 * 编辑页「测试这段正则」：忽略 enabled / 深度过滤 / 层级，只看
 * `findRegex` → `replaceString` 的一次替换结果，纯本地、不请求模型。
 *
 * 复用本文件的编译缓存、`{{match}}` 展开与替换串兜底，所以预览结果与真实出稿一致。
 */
fun previewRegexReplacement(regex: AssistantRegex, input: String): String = replaceWithRegex(input, regex)

/**
 * 模式是否属于「变长 lookbehind，运行时会走 [VariableLookbehind] 模拟」那一类。
 *
 * 本仓库新增：编辑页用它把这类模式降级成提示，避免把实际能用的脚本标成非法。
 */
internal fun canSimulateVariableLookbehind(pattern: String): Boolean =
    VariableLookbehind.canHandle(pattern)

fun String.replaceRegexes(
    assistant: Assistant?,
    scope: AssistantAffectScope,
    visual: Boolean = false,
    depth: Int = 0, // 官方酒馆深度语义：1 = 最新一条消息；0/未知 = 不按深度过滤
): String = replaceRegexes(assistant?.regexes.orEmpty(), scope, visual, depth)

/** 对一组正则依次应用（角色卡正则 + 全局正则合并后走这里） */
fun String.replaceRegexes(
    regexes: List<AssistantRegex>,
    scope: AssistantAffectScope,
    visual: Boolean = false,
    depth: Int = 0,
): String {
    if (regexes.isEmpty()) return this
    return regexes.fold(this) { acc, regex ->
        val depthOk = depth <= 0 || ((regex.minDepth <= 0 || depth >= regex.minDepth) &&
            (regex.maxDepth <= 0 || depth <= regex.maxDepth))
        // 层级语义（对齐官方酒馆 markdownOnly/promptOnly 三态）：
        //   markdownOnly=true         → 仅显示层
        //   promptOnly=true           → 仅提示词层（显示层必须是原文）
        //   两者都 false（酒馆默认）    → 两层都生效
        val layerOk = when {
            regex.promptOnly -> !visual
            regex.visualOnly -> visual
            else -> true
        }
        if (regex.enabled && depthOk && layerOk && regex.affectingScope.contains(scope)) {
            replaceWithRegex(acc, regex)
        } else {
            acc
        }
    }
}

// {{match}} 替换结果同样缓存：流式期间每个chunk每条消息都会调用
private val matchReplacementCache = SimpleCache.builder<String, String>()
    .expireAfterWrite(10, TimeUnit.MINUTES)
    .build()

private fun resolveReplacement(replaceString: String): String {
    matchReplacementCache.getIfPresent(replaceString)?.let { return it }
    // 官方酒馆：替换字符串里的 {{match}}（不区分大小写）= 当前完整匹配
    // 不能用 Regex 编译：Android ICU 对裸 }} 抛语法错误
    val replacement = replaceString.replace("{{match}}", "$0", ignoreCase = true)
    matchReplacementCache.put(replaceString, replacement)
    return replacement
}

private fun replaceWithRegex(input: String, regex: AssistantRegex): String {
    val compiled = compileRegexCached(regex.findRegex)
    val replacement = resolveReplacement(regex.replaceString)
    if (compiled != null) {
        try {
            return input.replace(regex = compiled, replacement = replacement)
        } catch (e: Exception) {
            // 走降级路径：见 applyReplacementManually 的说明
            return applyReplacementManually(input, compiled, replacement) ?: input
        }
    }
    // 编译失败：尝试变长 lookbehind 模拟（官方 JS 引擎支持）
    val simulated = VariableLookbehind.replace(input, regex.findRegex, replacement)
    return simulated ?: input
}

/**
 * 逐匹配手动应用替换串。
 *
 * 为什么需要它：Kotlin 的 `Regex.replace` 把替换串里的 `$` 一概当作组引用，
 * 遇到 `$1` 之外的写法会抛 `IllegalArgumentException: Illegal group reference`。
 * 而酒馆正则的替换串常常是**整段 HTML 文档**，里面 `$` 属于 CSS/JS 语法——
 * 典型如 JS 模板字符串 `${i + 4}`、`${characterName}`，它们不是组引用。
 *
 * 官方酒馆跑在 JS 引擎上，`String.replace` 对不存在的命名组不会抛异常
 * （替换为空串），所以同一张卡在酒馆里正常。这里用同样的语义兜底。
 */
private fun applyReplacementManually(input: String, compiled: Regex, replacement: String): String? {
    return runCatching {
        val out = StringBuilder()
        var last = 0
        for (m in compiled.findAll(input)) {
            out.append(input, last, m.range.first)
            out.append(VariableLookbehind.applyReplacement(m, replacement))
            last = m.range.last + 1
        }
        // 注意：不要写成 out.append(input, last)。
        // Kotlin 对 StringBuilder 没有 (CharSequence, Int, Int) 的三参重载，
        // 两参调用会被解析成 append(input) + append(last)，
        // 即「把整段原文再追加一遍，末尾拼上偏移量」，实测产出形如 "...</mainbody>3253" 的脏数据。
        out.append(input.substring(last))
        out.toString()
    }.getOrNull()
}

/**
 * 变长 lookbehind 模拟（官方酒馆正则脚本常用 (?<=...) 变长断言，JS 支持而 java.util.regex 只支持固定长度）。
 *
 * 策略（只处理模式开头的 lookbehind，官方脚本的变长断言几乎都在开头）：
 * 1. 提取开头的 (?<=P) / (?<!P)，P 内不允许捕获组（移除后 $N 编号会错乱）
 * 2. 剩余主体编译，逐匹配验证"匹配位置之前的前缀以 P 结尾 / 不以 P 结尾"
 * 3. 验证通过的匹配手动应用替换字符串（支持 $N / ${name} / $& 引用）
 */
private object VariableLookbehind {
    /**
     * 本模式能否由 [replace] 处理（只判定、不替换）。
     *
     * 本仓库新增：变长 lookbehind 用 `Regex` 编译必然抛异常，但运行时**是可用的**，
     * 编辑页判断「非法正则」时要放行这一种，只给提示而不是红字报错。
     */
    fun canHandle(pattern: String): Boolean {
        val leading = extractLeadingLookbehinds(pattern) ?: return false
        val (assertions, body) = leading
        if (body.isEmpty()) return false
        if (runCatching { Regex(body) }.isFailure) return false
        return assertions.all { runCatching { Regex(it.second) }.isSuccess }
    }

    fun replace(input: String, pattern: String, replacement: String): String? {
        val leading = extractLeadingLookbehinds(pattern) ?: return null
        val (assertions, body) = leading
        if (body.isEmpty()) return null
        val bodyRegex = runCatching { Regex(body) }.getOrNull() ?: return null
        val compiledAssertions = assertions.map { (negative, p) ->
            val compiled = runCatching { Regex(p) }.getOrNull() ?: return null
            Triple(negative, compiled, p)
        }

        val out = StringBuilder()
        var last = 0
        for (m in bodyRegex.findAll(input)) {
            val pass = compiledAssertions.all { (negative, compiled, _) ->
                val prefixOk = prefixEndsWith(input, m.range.first, compiled)
                if (negative) !prefixOk else prefixOk
            }
            if (!pass) continue
            out.append(input, last, m.range.first)
            out.append(applyReplacement(m, replacement))
            last = m.range.last + 1
        }
        out.append(input, last)
        return out.toString()
    }

    /** 前缀 input[0..end) 是否存在以 end 结束的匹配（即 lookbehind 断言成立）。 */
    private fun prefixEndsWith(input: String, end: Int, compiled: Regex): Boolean {
        for (m in compiled.findAll(input)) {
            if (m.range.first > end) return false
            if (m.range.last + 1 == end) return true
        }
        return false
    }

    /** 提取模式开头的 (?<=P) / (?<!P) 断言；P 内不允许捕获组或嵌套断言。 */
    private fun extractLeadingLookbehinds(pattern: String): Pair<List<Pair<Boolean, String>>, String>? {
        val assertions = mutableListOf<Pair<Boolean, String>>()
        var rest = pattern
        while (true) {
            if (!rest.startsWith("(?<")) break
            val negative = rest.startsWith("(?<!", 0)
            if (!negative && !rest.startsWith("(?<=", 0)) break
            val openLen = 4
            // 扫描 P 到配对的 )（括号配对、跳过转义与字符类）
            var depth = 0
            var i = openLen
            var inClass = false
            while (i < rest.length) {
                val c = rest[i]
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '[') inClass = true
                if (c == ']') inClass = false
                if (!inClass) {
                    if (c == '(') depth++
                    if (c == ')') {
                        if (depth == 0) break
                        depth--
                    }
                }
                i++
            }
            if (i >= rest.length) return null
            val p = rest.substring(openLen, i)
            if (p.isEmpty() || !isSafeAssertionBody(p)) return null
            assertions.add(negative to p)
            rest = rest.substring(i + 1)
        }
        return if (assertions.isEmpty()) null else assertions to rest
    }

    /** 断言体安全：无捕获组（裸 (）、无嵌套 lookbehind、无未配对括号。 */
    private fun isSafeAssertionBody(p: String): Boolean {
        var i = 0
        var inClass = false
        while (i < p.length) {
            val c = p[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '[') inClass = true
            if (c == ']') inClass = false
            if (!inClass) {
                if (c == '(') {
                    if (i + 1 < p.length && p[i + 1] == '?') {
                        // (?: (?= (?! (?<= (?<! (?<name —— 都不是捕获组
                        val special = p.substring(i, minOf(i + 4, p.length))
                        if (special.startsWith("(?<") && !special.startsWith("(?<=") && !special.startsWith("(?<!")) {
                            // (?<name> 命名捕获组，也排除
                            return false
                        }
                    } else {
                        return false
                    }
                }
            }
            i++
        }
        return true
    }

    /**
     * 按名字取捕获组，组不存在时返回 null。
     *
     * Kotlin 的 `MatchResult.groups[name]` 对未定义的名字会抛
     * `IllegalArgumentException: No group with name <x>`，而不是返回 null。
     * 酒馆正则的替换串常是整段 HTML 文档，里面的 `${i + 4}`、`${characterName}`
     * 属于 JS 模板字符串而非组引用；JS 引擎遇到不存在的组会静默替换成空串。
     * 不对齐这个语义，整条替换就会被异常打断，卡片渲染不出来。
     */
    private fun safeNamedGroup(m: MatchResult, name: String): String? = try {
        m.groups[name]?.value
    } catch (_: IllegalArgumentException) {
        null
    }

    /** 手动应用替换字符串：$N、${name}、$&（=$0）、\$ 与 \\ 转义。 */
    internal fun applyReplacement(m: MatchResult, replacement: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i]
            when {
                // 反斜杠只在转义「对替换有特殊含义的字符」时才是转义符，
                // 其余一律原样保留。此前无条件把 \X 折叠成 X，会把替换串里的
                // JS 正则字面量毁掉：`/<\/Status>/gi` 被写成 `/</Status>/gi`
                // —— 反斜杠一丢，正则字面量提前闭合，整段 <script>
                // 直接 SyntaxError，卡片内容渲染为空。
                // 酒馆跑在 JS 上，只有 \$ 与 \\ 是真转义，其它反斜杠原样透传。
                c == '\\' && i + 1 < replacement.length &&
                    (replacement[i + 1] == '$' || replacement[i + 1] == '\\') -> {
                    sb.append(replacement[i + 1])
                    i += 2
                }

                c == '$' && i + 1 < replacement.length && replacement[i + 1] == '{' -> {
                    val close = replacement.indexOf('}', i)
                    if (close > 0) {
                        val name = replacement.substring(i + 2, close)
                        // m.groups[name] 对不存在的名字会抛 IllegalArgumentException
                        // （"No group with name <x>"）
                        // 替换串常是整段 HTML，里面的 ${i + 4} 属于 JS 模板字符串，
                        // 不是组引用；JS 引擎遇到不存在的组会静默替换为空串，
                        // 这里对齐同样的语义，否则整条替换会被异常打断。
                        sb.append(safeNamedGroup(m, name) ?: "")
                        i = close + 1
                    } else {
                        sb.append('$')
                        i++
                    }
                }

                c == '$' && i + 1 < replacement.length && replacement[i + 1] == '&' -> {
                    sb.append(m.groupValues.getOrElse(0) { "" })
                    i += 2
                }

                c == '$' -> {
                    var j = i + 1
                    while (j < replacement.length && replacement[j].isDigit()) j++
                    if (j > i + 1) {
                        val g = replacement.substring(i + 1, j).toIntOrNull() ?: 0
                        sb.append(if (g < m.groupValues.size) m.groupValues[g] else "")
                        i = j
                    } else {
                        sb.append('$')
                        i++
                    }
                }

                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }
}
