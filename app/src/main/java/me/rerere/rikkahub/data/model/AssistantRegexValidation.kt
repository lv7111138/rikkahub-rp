package me.rerere.rikkahub.data.model

/**
 * 消息正则的「编辑期」纯函数：合法性校验 + 本地预览。
 *
 * 编译与替换全部委托给 [compileTavernRegex] / [previewRegexReplacement]（即运行时同一套代码），
 * 因此界面里看到的「非法」判定、以及「测试这段正则」的结果，与真正出稿时的行为一致：
 * 不会出现界面说合法、聊天里却静默不动的情况。
 *
 * 不碰数据库、不请求模型，可以在单测里直接调。
 */

/** 一条 `findRegex` 的校验结论。 */
sealed interface RegexValidation {
    /** 空串：还没填，不报错也不参与匹配。 */
    data object Empty : RegexValidation

    /** 合法，运行时会正常生效。 */
    data object Valid : RegexValidation

    /**
     * 能跑，但依赖运行时的兜底（目前只有变长 lookbehind：`java.util.regex` 编不过，
     * 引擎按官方 JS 语义手动模拟）。与 [Invalid] 分开，免得把实际可用的脚本标成红色。
     */
    data class Warning(val message: String) : RegexValidation

    /** 编不过：运行时这条正则会被跳过（原文不动）。 */
    data class Invalid(val message: String) : RegexValidation

    /** 是否要显示成红字（只有 [Invalid] 算错）。 */
    val isError: Boolean
        get() = this is Invalid
}

/**
 * 校验一条酒馆正则的 `findRegex`。
 *
 * 支持官方 `/pattern/flags` 内联写法（flags 认 `i m s x`，`g/y/u/d` 忽略），
 * 与 [compileTavernRegex] 的解析完全一致。
 *
 * 变长 lookbehind（如 `(?<=ab+)c`）判为 [RegexValidation.Warning]：JDK 能编、部分设备的
 * ICU 实现编不过，引擎两种情况下都按官方 JS 语义出同样的结果，所以不该标红。
 * 这里按「模式形状」判定而不是「本机编不编得过」，结果与运行平台无关（单测才能稳定）。
 */
fun validateFindRegex(findRegex: String): RegexValidation {
    val pattern = findRegex.trim()
    if (pattern.isEmpty()) return RegexValidation.Empty
    val failure = runCatching { compileTavernRegex(pattern) }.exceptionOrNull()
    if (canSimulateVariableLookbehind(pattern)) {
        return RegexValidation.Warning(VARIABLE_LOOKBEHIND_HINT)
    }
    if (failure == null) return RegexValidation.Valid
    return RegexValidation.Invalid(failure.message ?: "invalid regex")
}

/** 变长断言的提示文案（界面用，纯字符串方便单测断言）。 */
const val VARIABLE_LOOKBEHIND_HINT: String =
    "含变长 lookbehind 断言：部分平台编不过，运行时按酒馆（JS）语义模拟"

/**
 * 「测试这段正则」的结果。
 *
 * [output] 是替换后的文本；[matchCount] 是匹配到的处数（变长 lookbehind 走模拟时无法直接计数，给 0）；
 * [error] 非空表示正则非法，此时 [output] 就是输入原文。
 */
data class RegexPreview(
    val output: String,
    val matchCount: Int = 0,
    val error: String? = null,
    val warning: String? = null,
) {
    val hasMatch: Boolean get() = matchCount > 0
}

/**
 * 本地跑一遍这条正则：`input` 经 `findRegex` → `replaceString` 得到输出。
 *
 * 不看 `enabled`、不看作用域与深度（那些是「这条规则在聊天里什么时候跑」，
 * 与「这条正则本身对不对/会替换成什么」无关），所以关掉的规则也能测。
 */
fun runRegexPreview(regex: AssistantRegex, input: String): RegexPreview =
    when (val validation = validateFindRegex(regex.findRegex)) {
        RegexValidation.Empty -> RegexPreview(output = input)
        is RegexValidation.Invalid -> RegexPreview(output = input, error = validation.message)
        is RegexValidation.Warning -> RegexPreview(
            output = previewRegexReplacement(regex, input),
            matchCount = 0,
            warning = validation.message,
        )

        RegexValidation.Valid -> RegexPreview(
            output = previewRegexReplacement(regex, input),
            matchCount = countMatches(regex.findRegex, input),
        )
    }

private fun countMatches(findRegex: String, input: String): Int {
    val compiled = runCatching { compileTavernRegex(findRegex.trim()) }.getOrNull() ?: return 0
    return runCatching { compiled.findAll(input).count() }.getOrDefault(0)
}
