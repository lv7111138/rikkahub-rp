package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.replaceRegexes
import java.util.concurrent.ConcurrentHashMap
import org.koin.core.component.KoinComponent

/**
 * 消息正则的三态分层（官方酒馆语义，判定在 `String.replaceRegexes` 里）。
 *
 * | `promptOnly` | `visualOnly` | 发送给模型 | 落库（气泡 / 历史 / 导出） | 显示 |
 * | --- | --- | --- | --- | --- |
 * | false | false | 改 | **改** | 改 |
 * | false | true  | 不改 | 不改 | 改 |
 * | true  | false | **改** | 不改 | 不改 |
 *
 * 三处落点分别是：
 * - **落库**：[RegexOutputTransformer.transform]（`finishStep` 的 `transforms` 阶段），只跑
 *   [storageLayerRegexes]；
 * - **发送**：[RegexPromptOnlyTransformer]（输入链），只跑 [promptLayerRegexes]，作用在请求副本上；
 * - **显示**：渲染侧（`ChatMessage` / `ChatMessageReasoning` 里的 `replaceRegexes(visual = true)`），
 *   跑 `visualOnly` + 默认脚本。
 *
 * ## 为什么不能只实现 `visualTransform`
 * `AgentLoop.generateStep` 把 `hooks.finishStep(...)` 的返回值**直接落进会话**
 * （`ai/src/main/java/me/rerere/ai/agent/AgentLoop.kt`），而 `finishStep` 里是
 * `transforms → visualTransforms → onGenerationFinish` 三次的输出一起被持久化。
 * 所以在 `visualTransform` 里跑 `visual = false` 的替换，等于把「只改发送」的脚本
 * 也写进了正文：气泡、历史、导出全是改后的文本，事后关掉开关也回滚不了。
 * 落库只能用 [transform]，显示交给渲染侧。
 *
 * `minDepth` / `maxDepth`（深度）：官方酒馆里 **1 = 最新一条消息**，往上递增。
 * 深度必须**按用户轮冻结**：agentic 生成循环每一步都会重跑本转换器，消息列表在不断增长，
 * depth 逐轮变化会让同一条消息的判定来回翻转（表现为"这条正则时灵时不灵"）。
 * 因此按 `assistantId:conversationId:lastUserMsgId` 记一份 `消息 id → depth`，一轮内固定。
 */
private val depthMemo = ConcurrentHashMap<String, MutableMap<String, Int>>()

/**
 * 落库层要用的脚本：只留下**两层都生效**的那一类（`promptOnly` 与 `visualOnly` 都没设）。
 *
 * 落库是一次性的：写进去之后关开关也回滚不了，所以这一层必须只做「本来就该改存档」的替换。
 */
internal fun List<AssistantRegex>.storageLayerRegexes(): List<AssistantRegex> =
    filter { !it.promptOnly && !it.visualOnly }

/**
 * 「只改发送」这一层要用的脚本：只留 `promptOnly`。
 *
 * 默认脚本（两层都生效）**不能**在这里再跑一遍——它们在落库时已经写进消息了，
 * 这里再套等于对同一条文本应用两次，替换串里带标记的脚本会叠出双份。
 * `visualOnly` 的脚本在提示词层必须跳过（那是"对模型隐藏"的反向语义）。
 */
internal fun List<AssistantRegex>.promptLayerRegexes(): List<AssistantRegex> =
    filter { it.promptOnly }

/**
 * 「显示」这一层要用的脚本：只留 `visualOnly`。
 *
 * 默认脚本（两个都不选）在落库时就替换进了正文，渲染侧再跑一遍等于对同一段文字应用两次，
 * 替换串不是幂等的时候会叠成双份——用户看到的就是「明明没选仅视觉，气泡里的字却和存档对不上」。
 * 流式期间正文还没落库，这时仍然要跑默认脚本，否则标记会先闪现再消失（见渲染侧的 [streaming] 分支）。
 */
internal fun List<AssistantRegex>.displayLayerRegexes(): List<AssistantRegex> =
    filter { it.visualOnly }

/**
 * 对助手消息应用一组正则。
 *
 * [regexes] 通常是**已经按层筛过**的列表（[storageLayerRegexes] / [promptLayerRegexes]）；
 * 传全量列表时，引擎里的三态判定会按 [visual] 自己挑（[replaceRegexesForDisplay] 就是这条路）。
 *
 * 只有助手消息参与（与源仓库一致）。
 */
internal fun List<UIMessage>.replaceRegexesForLayer(
    assistant: Assistant,
    regexes: List<AssistantRegex>,
    conversationId: String?,
    scope: AssistantAffectScope = AssistantAffectScope.ASSISTANT,
    visual: Boolean = false,
): List<UIMessage> {
    if (regexes.isEmpty()) return this
    val lastUserMsgId = lastOrNull { it.role == MessageRole.USER }?.id?.toString()
    val memo = if (lastUserMsgId != null) {
        val memoKey = "${assistant.id}:${conversationId ?: "no-conversation"}:$lastUserMsgId"
        depthMemo.getOrPut(memoKey) {
            if (depthMemo.size >= 64) depthMemo.clear()
            ConcurrentHashMap()
        }
    } else {
        null
    }
    return mapIndexed { index, message ->
        // 官方深度语义：1 = 最新一条消息
        val depth = memo?.getOrPut(message.id.toString()) { size - index } ?: (size - index)
        if (message.role != MessageRole.ASSISTANT) return@mapIndexed message
        message.copy(
            parts = message.parts.map { part ->
                when (part) {
                    is UIMessagePart.Text -> part.copy(
                        text = part.text.replaceRegexes(regexes, scope, visual, depth),
                    )

                    is UIMessagePart.Reasoning -> part.copy(
                        reasoning = part.reasoning.replaceRegexes(regexes, scope, visual, depth),
                    )

                    else -> part
                }
            }
        )
    }
}

/**
 * 全量脚本走引擎三态判定（`visual = false` → 提示词层，`visual = true` → 显示层）。
 *
 * 生产路径已经改成「先按层筛脚本，再交给 [replaceRegexesForLayer]」，
 * 这个函数留着给深度 / 三态的行为测试用（`WorldbookInjectionBehaviorTest`），
 * 也方便以后想在一个地方跑全量脚本的场合。
 */
internal fun List<UIMessage>.replaceRegexesForDisplay(
    assistant: Assistant,
    conversationId: String?,
    visual: Boolean,
    globalRegexes: List<AssistantRegex> = emptyList(),
): List<UIMessage> = replaceRegexesForLayer(
    assistant = assistant,
    regexes = assistant.regexes + globalRegexes,
    conversationId = conversationId,
    visual = visual,
)

/**
 * 落库层：结果会写回会话。只跑「两层都生效」的脚本。
 *
 * `promptOnly` 的脚本在这里被跳过（它们只改发送，见 [RegexPromptOnlyTransformer]），
 * `visualOnly` 的也跳过（它们只改显示，见渲染侧的 `visual = true`）。
 */
object RegexOutputTransformer : OutputMessageTransformer, KoinComponent {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        // 落库层已经挪到 ChatService.applyStorageRegexes（生成结束后一次性替换），
        // 这里只留观察日志：finishStep 只处理本步新增的 part，跑不全。
        val storageRegexes = ctx.assistant.regexes.storageLayerRegexes()
        if (storageRegexes.isEmpty()) return messages
        val applied = messages
        // 排查「正则看起来只改了显示」：这里能看到落库层拿到几条脚本、是否真的改动了文本
        runCatching {
            fun flat(list: List<UIMessage>) = list.joinToString("") { m ->
                m.parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
            }
            val before = flat(messages)
            val after = flat(applied)
            android.util.Log.i(
                "RegexStorage",
                "storage regexes=${storageRegexes.size} changed=${before != after} len ${before.length}->${after.length}",
            )
        }
        return applied
    }
}
