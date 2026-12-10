package me.rerere.rikkahub.data.ai

import kotlinx.serialization.SerializationException
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.UIMessage
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/**
 * 剧情辅助系功能的错误归因与可读文案整理（本项目新增）。
 *
 * 将底层网络异常、provider 报错、空回（安全拦截 / 仅输出思考 / 误调工具）、
 * AI 道歉拒答以及掉格式（JSON 残缺 / 未按格式输出）统一转成用户一眼看懂的中文提示。
 */
internal object OracleErrorFormatter {

    private val HTTP_CODE_REGEX = Regex("""\b([45]\d{2})\b""")

    private val REFUSAL_PATTERNS = listOf(
        Regex("""^(?:非常|十分|真|实在|很)?抱歉[，,。！!\s]"""),
        Regex("""^(?:对不起|不好意思)[，,。！!\s]"""),
        Regex("""^(?:我|作为(?:一个)?\s*AI|作为人工智能)[^。\n]{0,20}(?:无法|不能|不便|拒绝)"""),
        Regex("""(?:无法|不能|不便)(?:满足|完成|协助|处理|生成|继续|提供)[^。\n]{0,24}(?:请求|要求|内容|场景|改写|摘要)"""),
        Regex("""(?:违反|违背|不符合|触及)[^。\n]{0,16}(?:安全|政策|准则|规范|道德|伦理)"""),
        Regex("""^(?:I(?:'m| am)?\s+sorry|Sorry|I\s+cannot|I\s+can't|As\s+an\s+AI)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:cannot fulfill|against my safety|content policy|safety guidelines)\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * 从 [TextGenerationResult] 中提取并清理正文；若清理后为空，按空回原因抛出可读异常。
     */
    fun extractCleanOutput(
        result: TextGenerationResult,
        restoredMessage: UIMessage,
    ): String {
        val rawText = restoredMessage.toText()
        val cleaned = rawText
            .let(OracleOutputSanitizer::stripThinking)
            .let(KunlunOutputSanitizer::stripIdeTraceEcho)
            .trim()
        if (cleaned.isNotEmpty()) return cleaned

        val tools = restoredMessage.getTools()
        if (tools.isNotEmpty()) {
            val names = tools.joinToString("、") { it.toolName }.ifBlank { "未知工具" }
            error("AI 误调用了工具（$names）而未输出正文，请重试")
        }

        if (rawText.isNotBlank()) {
            error("AI 只输出了思考过程或内部标记，未输出有效正文，请重试")
        }

        val reason = result.finishReason?.trim().orEmpty()
        val upper = reason.uppercase()
        when {
            upper.contains("SAFETY") ||
                upper.contains("RECITATION") ||
                upper.contains("CONTENT_FILTER") ||
                upper.contains("PROHIBITED") ||
                upper.contains("BLOCK") ||
                upper.contains("SPII") -> {
                error("内容被模型安全审核拦截（$reason），可尝试开启「抗输入审」后重试")
            }

            upper.contains("MAX_TOKENS") || upper.contains("LENGTH") -> {
                error("生成达到长度上限被截断，未输出有效正文，请重试")
            }

            reason.isNotBlank() -> {
                error("AI 空回了，未返回任何内容（原因：$reason），可尝试开启「抗输入审」或重试")
            }

            else -> {
                error("AI 空回了，未返回任何内容（可能被安全审核拦截），可尝试开启「抗输入审」或重试")
            }
        }
    }

    /**
     * 判断文本是否明显属于模型拒绝/道歉回复（用于结构化输出或单轮加工任务的归因）。
     */
    fun looksLikeRefusalOrApology(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        // 正常剧情/结构化长文不会在几百字内以拒绝句开头
        val head = trimmed.take(300)
        return REFUSAL_PATTERNS.any { it.containsMatchIn(head) }
    }

    /**
     * 将底层异常转换为用户可读的中文错误（保留已整理好的中文提示）。
     */
    fun toReadableError(throwable: Throwable): IllegalStateException {
        val msg = throwable.message?.trim().orEmpty()
        return when {
            throwable is SocketTimeoutException ||
                throwable is TimeoutException ||
                msg.contains("timed out", ignoreCase = true) ||
                msg.contains("timeout", ignoreCase = true) -> {
                IllegalStateException("请求超时，模型响应过慢或网络不稳定，请重试", throwable)
            }

            throwable is UnknownHostException || throwable is ConnectException -> {
                IllegalStateException("网络连接失败，请检查网络或代理设置", throwable)
            }

            msg.contains("No candidates in response", ignoreCase = true) -> {
                IllegalStateException("AI 空回了（服务商未返回候选内容，可能被安全审核拦截），可尝试开启「抗输入审」或重试", throwable)
            }

            msg.startsWith("Failed to get response:", ignoreCase = true) -> {
                val code = HTTP_CODE_REGEX.find(msg)?.groupValues?.get(1)?.toIntOrNull()
                val readable = when (code) {
                    400 -> "请求参数被服务商拒绝（HTTP 400），请检查模型配置或提示词内容"
                    401, 403 -> "服务商鉴权失败（HTTP $code），请检查 API Key 或权限"
                    404 -> "模型或接口地址不存在（HTTP 404），请检查模型 ID 与接口配置"
                    429 -> "请求过于频繁或额度不足（HTTP 429），请稍后再试"
                    in 500..599 -> "模型服务商暂时异常（HTTP $code），请稍后重试"
                    else -> "模型服务商请求失败（$msg）"
                }
                IllegalStateException(readable, throwable)
            }

            throwable is SerializationException -> {
                IllegalStateException("AI 掉格式了，输出的 JSON 不完整或有语法错误（可能被截断），请重试", throwable)
            }

            msg.isNotBlank() -> IllegalStateException(msg, throwable)

            else -> IllegalStateException("请求失败（${throwable.javaClass.simpleName}），请重试", throwable)
        }
    }
}
