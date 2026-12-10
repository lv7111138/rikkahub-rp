package me.rerere.ai.core

import kotlinx.serialization.Serializable

@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val cachedTokens: Int = 0,
    val totalTokens: Int = 0,
)

/**
 * 缓存命中数与输入量对不上时，把「未命中 + 命中」修正成真实输入量。
 *
 * 绝大多数渠道的 prompt_tokens 已经**包含**缓存命中（OpenAI、DeepSeek 官方口径都是
 * 总输入）。但有渠道只报未命中部分，命中数另放在 prompt_cache_hit_tokens /
 * cached_tokens 里，两者相加才是真实输入——于是界面上会出现
 * `5000 tokens (12000 cached / 240%)` 这种命中率超过 100% 的荒谬结果，
 * 压缩阈值锚点（读 promptTokens）也会被低估一半以上。
 *
 * 判据就用用户指出的那条：**命中数 > 括号外输入**。在「输入已含命中」的口径下
 * 这不可能出现（命中必然是输入的子集），一旦出现就说明这家报的是未命中数。
 *
 * 正常情况下本函数是恒等变换，不会影响任何按标准口径汇报的渠道。
 */
fun TokenUsage.adjustSeparatedCachePromptTokens(): TokenUsage {
    if (cachedTokens <= promptTokens) return this
    val realPrompt = promptTokens + cachedTokens
    return copy(
        promptTokens = realPrompt,
        // 渠道的 total_tokens 通常也只加了未命中部分，跟着抬到至少 prompt+completion
        totalTokens = maxOf(totalTokens, realPrompt + completionTokens),
    )
}

/**
 * 合并同一次请求内的 usage 快照：各字段取最新的非零值。
 * 跨请求（如多轮工具调用的各个步骤）累计请用 [sum]。
 */
fun TokenUsage?.merge(other: TokenUsage): TokenUsage {
    val promptTokens = if (other.promptTokens > 0) {
        other.promptTokens
    } else {
        this?.promptTokens ?: 0
    }
    val completionTokens = if (other.completionTokens > 0) {
        other.completionTokens
    } else {
        this?.completionTokens ?: 0
    }
    val totalTokens = promptTokens + completionTokens
    val cachedTokens = if (other.cachedTokens > 0) {
        other.cachedTokens
    } else {
        this?.cachedTokens ?: 0
    }
    return TokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        cachedTokens = cachedTokens
    )
}

/**
 * 累加多次请求的 usage，每次请求都会按完整上下文计费，因此 prompt 也直接相加。
 */
fun TokenUsage?.sum(other: TokenUsage?): TokenUsage? {
    if (this == null) return other
    if (other == null) return this
    return TokenUsage(
        promptTokens = promptTokens + other.promptTokens,
        completionTokens = completionTokens + other.completionTokens,
        cachedTokens = cachedTokens + other.cachedTokens,
        totalTokens = totalTokens + other.totalTokens,
    )
}
