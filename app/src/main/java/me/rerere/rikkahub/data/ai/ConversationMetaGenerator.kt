package me.rerere.rikkahub.data.ai

import android.content.Context
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.prompts.InlineOptions
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale

/** 用快速模型生成会话的标题和聊天建议，只负责请求模型，写回会话由调用方处理 */
class ConversationMetaGenerator(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
) {
    /** 快速模型或它的提供商找不到时抛出异常，提示用户检查设置 */
    suspend fun generateTitle(settings: Settings, conversation: Conversation): String {
        val model = settings.findModelById(settings.fastModelId)
            ?: throw IllegalStateException(context.getString(R.string.error_fast_model_not_found))
        val provider = model.findProvider(settings.providers)
            ?: throw IllegalStateException(context.getString(R.string.error_fast_model_provider_not_found))
        return generate(
            settings,
            model,
            provider,
            conversation,
            // 标题走纯要求文本（没有格式契约），和内联/回退两条选项路径无关
            buildPrompt = { content ->
                settings.titlePrompt.applyPlaceholders(
                    "locale" to Locale.getDefault().displayName,
                    "content" to content,
                )
            },
            recentMessages = 4,
            source = UsageSource.TITLE,
        )
            .trim()
    }

    /** 没有配置快速模型时返回 null */
    suspend fun generateSuggestions(settings: Settings, conversation: Conversation): List<String>? {
        val model = settings.findModelById(settings.fastModelId) ?: return null
        val provider = model.findProvider(settings.providers) ?: return null
        // 目标仓库没有 personas 列表，玩家名就是全局昵称（与 {{user}} / {{nickname}} 同源）。
        // 扩展规范这里取 personas[activePersonaId].name；这是已知取舍，见 docs/FIDELITY_AUDIT.md。
        val personaName = settings.displaySetting.userNickname
        return generate(
            settings,
            model,
            provider,
            conversation,
            // 回退路径和「行动选项」内联路径共用同一份格式块（`<options>` + 四条示例），
            // 上下文以 `<content>` 块附在末尾，见 buildSuggestionRequestPrompt 的注释
            buildPrompt = { content ->
                buildSuggestionRequestPrompt(
                    suggestionPrompt = settings.suggestionPrompt,
                    content = content,
                    persona = personaName,
                )
            },
            recentMessages = 8,
            source = UsageSource.SUGGESTION,
        )
            .let { raw ->
                // 回退请求现在也带 <options> 契约，先用同一个解析器剥块；
                // 剥不到（模型没按格式输出）再退回按行切。
                val (_, options) = InlineOptions.extract(raw)
                if (options.isNotEmpty()) {
                    options
                } else {
                    raw.split("\n")
                        .map { InlineOptions.stripOptionPrefix(it) }
                        .filter { it.isNotBlank() && !it.isOptionTagLine() }
                        .take(10)
                }
            }
    }

    /** `<options>` / `</options>` / `【选项】` 这类只有标签的行，不能当成一条建议。 */
    private fun String.isOptionTagLine(): Boolean {
        val text = trim().lowercase()
        if (text.startsWith("<") || text.startsWith("</") || text.endsWith("/>")) {
            val inner = text.trim('<', '>', '/', ' ')
            return inner == "options" || inner == "选项"
        }
        return text == "【行动选项】" || text == "【选项】" || text == "<选项>" || text == "</选项>"
    }

    private suspend fun generate(
        settings: Settings,
        model: Model,
        provider: ProviderSetting,
        conversation: Conversation,
        buildPrompt: (content: String) -> String,
        recentMessages: Int,
        source: UsageSource,
    ): String {
        val content = conversation.currentMessages
            .takeLast(recentMessages)
            .joinToString("\n\n") { it.summaryAsText(maxLength = 500) }
        val result = usageRecorder.wrap(
            providerManager.getProviderByType(provider),
            UsageTag(source, conversation.assistantId, conversation.id),
        ).generateText(
            providerSetting = provider,
            messages = listOf(UIMessage.user(buildPrompt(content))),
            params = backgroundTextGenerationParams(model, conversation.id, settings.fastModelReasoningLevel),
        )
        return result.message.toText()
    }
}

/**
 * 「聊天建议」回退路径（单独一次请求）的 prompt。
 *
 * 与扩展规范一致：[InlineOptions.buildStandalonePrompt]，也就是**内联路径那份格式块** +
 * 用户要求文本，上下文以 `<content>` 块附在末尾。回退路径原先直接把裸提示词发出去，
 * 模型没有 `<options>` 契约，[InlineOptions.extract] 剥不到块，只能按行切。
 *
 * `locale` / `persona` 的取数与扩展规范同口径：`Locale.getDefault().displayName` 与玩家名
 * （移植侧没有 personas，用全局昵称，见调用处注释）。
 */
internal fun buildSuggestionRequestPrompt(
    suggestionPrompt: String,
    content: String,
    persona: String,
    locale: String = Locale.getDefault().displayName,
): String = InlineOptions.buildStandalonePrompt(
    userPrompt = suggestionPrompt,
    content = content,
    locale = locale,
    persona = persona,
)
