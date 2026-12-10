package me.rerere.rikkahub.data.ai.macros

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * 宏渲染的接线点：把 [MacroEngine] 接进 `PlaceholderTransformer` 的输入链。
 *
 * ## 调用顺序（与源仓库一致）
 * 源仓库的 `PlaceholderTransformer` 不是「先占位符、再宏」两段式，而是**一次**
 * `MacroEngine.substitute(...)`：[MacroEngine.substitute] 内部先做旧单花括号占位符（`{cur_date}`）
 * 单遍预替换，再 `parse`/`evaluate` 双花括号宏（宏表里的 `{{char}}`/`{{user}}` 等在同一遍里取值）。
 * 所以这里也是一个 [MacroEngine.substitute] 调用，不额外串第二个 transformer——
 * 反过来说，`TemplateTransformer`（Pebble）仍在输入链的**后面**单独跑，宏先于模板渲染，
 * 与源仓库一致：宏产出的是「消息正文」，模板再拿它当 `{{ message }}`。
 *
 * ## 按用户轮冻结（源仓库 `frozenTurnMacros` 同款）
 * agentic 工具循环每一步都会重跑输入链。时间族/位置族宏（`{{time}}`/`{{datetimeformat}}`/
 * `{{allChatRange}}`/`{{lastCharMessage}}`）每步重新取值会改写提示词前缀，打断供应商的
 * 前缀缓存；所以同一轮（助手 + 会话 + 最后一条用户消息不变）只取一次快照，整轮复用。
 * 首步允许变量副作用（setvar/incvar），复用快照的后续步骤不再重复执行（见 [MacroContext.allowVarMutations]）。
 *
 * ## 变量持久化（源仓库 `SettingsMacroVars` 同款）
 * 变量走 [SettingsMacroVars]，落到 `Settings.macroGlobalVariables` / `macroChatVariables`（DataStore）。
 * 渲染期间所有 `{{setvar}}`/`{{incvar}}` 先攒在内存 dirty 表里，**整个 transform 末尾只 [SettingsMacroVars.flush] 一次**，
 * 不按消息写盘；`get` 会回退到实时 flow，所以同一轮后续步骤能读到首步写入的值。
 */
object MacroRenderer {

    /** 上游基础占位符表（文末的 `cur_date`/`model_id`/`char`/`user` 等），与变量目录同源。 */
    private val legacyPlaceholders = DefaultPlaceholderProvider.placeholders

    /** key = assistantId:conversationId，value = (最后一条用户消息 id, 快照) */
    private val frozenTurnMacros = ConcurrentHashMap<String, Pair<String?, TurnMacroSnapshot>>()

    /** 冻结缓存上限：超出时整体清空（防长期驻留内存） */
    private const val MAX_FROZEN_TURNS = 64

    /** 输入链入口：对每条消息的 Text 部件做宏替换（变量落 DataStore，末尾统一 flush 一次）。 */
    suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
        settingsStore: SettingsStore,
    ): List<UIMessage> {
        // 本轮快照：首步建，后续步骤复用
        val turnKey = "${ctx.assistant.id}:${ctx.conversationId ?: "no-conversation"}"
        val lastUserMsgId = messages.lastOrNull { it.role == MessageRole.USER }?.id?.toString()
        val cached = frozenTurnMacros[turnKey]?.takeIf { it.first == lastUserMsgId }?.second
        val reusedFrozen = cached != null
        val frozen = cached ?: run {
            val now = LocalDateTime.now()
            // 缓存友好时间宏（助手开关，源：扩展规范 `cacheFriendlyNow`）：
            // 开 = 对齐 5 分钟边界，同一窗口内的请求共享同一取值，只在窗口翻转时失效；
            // 关 = 保持实时精度
            val frozenTime = if (ctx.assistant.cacheFriendlyTimeMacros) {
                now.minusMinutes((now.minute % 5).toLong()).withSecond(0).withNano(0)
            } else {
                now
            }
            val snapshot = TurnMacroSnapshot(
                frozenTime = frozenTime,
                frozenLastIndex = messages.lastIndex,
                frozenLastCharText = messages.lastOrNull { msg ->
                    msg.role == MessageRole.ASSISTANT && !msg.isNoticeOnly
                }?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("") { it.text } ?: "",
            )
            if (lastUserMsgId != null) {
                if (frozenTurnMacros.size >= MAX_FROZEN_TURNS) frozenTurnMacros.clear()
                frozenTurnMacros[turnKey] = lastUserMsgId to snapshot
            }
            snapshot
        }

        val vars = SettingsMacroVars(settingsStore, ctx.settings)
        val engine = MacroEngine(legacyPlaceholders, vars)

        val rendered = messages.map { message ->
            message.copy(
                parts = message.parts.map { part ->
                    if (part is UIMessagePart.Text) {
                        part.copy(
                            text = engine.substitute(
                                text = part.text,
                                ctx = MacroContext(
                                    placeholder = PlaceholderCtx(
                                        context = ctx.context,
                                        settingsStore = settingsStore,
                                        settings = ctx.settings,
                                        model = ctx.model,
                                        assistant = ctx.assistant,
                                    ),
                                    messages = messages,
                                    conversationId = ctx.conversationId,
                                    turnFrozen = frozen,
                                    // 首步才允许变量副作用：后续步骤复用同一份快照，
                                    // 再执行一次 incvar 会把同一个 +1 累加两次。
                                    // （源仓库这里写的是 reusedFrozen，方向反了——单步对话里
                                    //   {{setvar}} 永远不落库；本项目按注释语义改成 !reusedFrozen。）
                                    allowVarMutations = !reusedFrozen,
                                    // 缓存友好开关跟着助手走（源仓库 `Assistant.cacheFriendly*Macros`）
                                    cacheFriendlyTimeMacros = ctx.assistant.cacheFriendlyTimeMacros,
                                    cacheFriendlyRandomMacros = ctx.assistant.cacheFriendlyRandomMacros,
                                ),
                            ),
                        )
                    } else {
                        part
                    }
                }
            )
        }
        // 一次 transform 只写一次盘：所有 setvar/incvar 攒在 dirty 表里合并写回
        vars.flush()
        return rendered
    }

    /**
     * 单段文本的宏替换（生成管线之外也用它，保证语义一致）。
     *
     * 变量同样走 [SettingsMacroVars]，返回前 flush 一次。没有 SettingsStore 的场景
     * （纯 JVM 单测）请直接用 `MacroEngine(placeholders, InMemoryMacroVars)`。
     */
    suspend fun substitute(text: String, ctx: MacroContext, settingsStore: SettingsStore): String {
        if (!text.contains("{")) return text
        val vars = SettingsMacroVars(settingsStore, ctx.placeholder.settings)
        val rendered = MacroEngine(legacyPlaceholders, vars).substitute(text, ctx)
        vars.flush()
        return rendered
    }
}
