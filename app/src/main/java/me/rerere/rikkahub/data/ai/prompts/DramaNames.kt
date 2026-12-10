package me.rerere.rikkahub.data.ai.prompts

/**
 * 只留名字，去掉后面的身份说明。
 *
 * 模型很爱写「林晓萌（初一学生·小宇妹妹）」：身份来自设定上下文（设定摘要 / 世界书），
 * 出现在名字后面只是噪音——头像行、评论前缀都会被撑长，而身份本来就该在正文里体现。
 * 中英文括号都切；没有括号时原样返回。
 */
internal fun String.bareName(): String {
    val cut = indexOfFirst { it == '\uFF08' || it == '(' }
    val name = if (cut > 0) substring(0, cut) else this
    return name.trim()
}
