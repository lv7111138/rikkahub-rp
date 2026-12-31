package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.ApprovalReview
import me.rerere.ai.agent.RetryAttempt
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.agent.withRetry
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.prompts.buildMemoryPrompt
import me.rerere.rikkahub.data.ai.context.RollingContextManager
import me.rerere.rikkahub.data.ai.context.insertHistoryRecallAtDepth
import me.rerere.rikkahub.data.ai.context.appendRollingContextSummary
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.READ_DOCUMENT_TOOL
import me.rerere.rikkahub.data.ai.tools.attachedDocuments
import me.rerere.rikkahub.data.ai.transformers.AutoRewritePreTransformer
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.BeatGuideTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.GameContentTransformer
import me.rerere.rikkahub.data.ai.transformers.InlineOptionsInstructionTransformer
import me.rerere.rikkahub.data.ai.transformers.InlineOptionsOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.KunlunOutputSanitizerTransformer
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.PromptInjectionTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.DegenerateTextBlockTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexPromptOnlyTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.ThreeStageThinkingOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.TimeReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.files.DocumentReader
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.BeatPlanRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import java.io.IOException
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

/**
 * 一轮对话的请求上下文，按会话固定的配置解析一次。
 *
 * 正常对话和压缩用同一份上下文组装请求，系统提示词、工具定义、参数和 sessionId 都相同，
 * 压缩请求的前缀才能和上一轮对话一致，命中提示词缓存。
 */
class ChatTurnContext(
    val settings: Settings,
    val assistant: Assistant,
    val model: Model,
    val providerSetting: ProviderSetting,
    val conversationId: Uuid,
    val conversationSystemPrompt: String?,
    val workspaceCwd: String?,
    val memories: List<MemoryFile>,
    val tools: List<Tool>,
) {
    /** 本项目：手动二次生成时强制启用 `<pre>` 批评块折叠（即使助手自动二次生成开关关闭）。 */
    fun withAutoRewritePreFold(): ChatTurnContext =
        if (assistant.autoRewrite) this else ChatTurnContext(
            settings = settings,
            assistant = assistant.copy(autoRewrite = true),
            model = model,
            providerSetting = providerSetting,
            conversationId = conversationId,
            conversationSystemPrompt = conversationSystemPrompt,
            workspaceCwd = workspaceCwd,
            memories = memories,
            tools = tools,
        )
}

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryRepository: MemoryRepository,
    templateTransformer: TemplateTransformer,
    workspaceRepository: WorkspaceRepository,
    documentReader: DocumentReader,
    // 本项目：按对话的滚动压缩上下文（摘要生成 / 注入 / 前缀裁剪）
    private val rollingContext: RollingContextManager,
    // 本项目：发请求前兜底从 beat_plan_store 预热 BeatPlanRegistry，避免冷启或竞态漏注入拍列表
    private val beatPlanRepository: BeatPlanRepository? = null,
) {
    private val inputTransformers: List<InputMessageTransformer> = listOf(
        TimeReminderTransformer,
        PromptInjectionTransformer,
        PlaceholderTransformer,
        DocumentAsPromptTransformer(documentReader),
        OcrTransformer,
        templateTransformer,
        WorkspaceReminderTransformer(workspaceRepository),
        // 本项目：拍列表引导（放在行动选项之前，避免压在消息末尾）
        BeatGuideTransformer,
        // 本项目：让正文模型顺带输出 <options>（省掉一次单独的建议调用）
        InlineOptionsInstructionTransformer,
        // 本项目：「只改发送」那一层正则（酒馆 promptOnly）。作用在请求副本上，不写回会话；
        // 落库层只跑「两层都生效」的脚本（见 RegexOutputTransformer）
        RegexPromptOnlyTransformer,
    )

    private val outputTransformers: List<OutputMessageTransformer> = listOf(
        // 本项目：抗截断的正文还原必须排在最前面——先把伪工具参数还原为 Text，
        // 后面的 InlineOptions / ThinkTag / RegexOutput 才能在流式与落库阶段直接处理真正的正文。
        GameContentTransformer,
        // 本项目：**协议块紧随还原后最先摘**。<options> 是这一层的机器协议，
        // 必须在任何用户正则之前取走：正则里常见的 `</?[^>]+>` 会先把标签吃掉，
        // 之后再找就永远找不到（表现为「模型明明输出了选项，却一条都不显示」）。
        InlineOptionsOutputTransformer,
        // 本项目：抗输入审回显清理（自动剥离正文开头的 [IDE_AST_TRACE] / Level N 标记）
        KunlunOutputSanitizerTransformer,
        ThinkTagTransformer,
        // 本项目：二次生成开头的 <pre>...</pre> 批评分析折叠进思维链区域
        AutoRewritePreTransformer,
        // 本项目：三段式思考输出清理（剥离 <thinking> 思考过程与 <Interleaving> 控制标签）
        ThreeStageThinkingOutputTransformer,
        Base64ImageToLocalFileTransformer,
        // 用户正则必须排在控制标签清理**之前**：
        // 「剥离被标签包裹的内容」这类正则依赖标签本身还在（`<tag>…</tag>` 之间取内容），
        // 先清标签会让它们只剥掉标签、内容留在正文里。
        RegexOutputTransformer,
        // 本项目：最后丢掉「只剩标点/空白」的文本块（不动任何标签，标签由用户正则处理）
        DegenerateTextBlockTransformer,
    )

    /**
     * 解析本轮的助手、模型、记忆和工具；MCP 服务名不合法时抛出 InvalidMcpServerNamesException。
     *
     * [history] 是本轮能看到的消息，还没按检查点裁剪，读取附件的工具只能访问其中的附件：
     * 重新生成较早的回复时不能读到之后才上传的文件，已经压缩掉的仍然可以读。
     */
    suspend fun createContext(
        settings: Settings,
        conversation: Conversation,
        history: List<UIMessage> = conversation.currentMessages,
        // 本项目：二次生成初稿阶段可临时指定草稿模型，第二轮仍用会话当前模型
        modelOverride: Pair<Model, ProviderSetting>? = null,
    ): ChatTurnContext {
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val assistant = settings.getAssistantOf(conversation)
        val model = modelOverride?.first
            ?: settings.getChatModelOf(conversation)
            ?: throw IllegalStateException("No chat model selected")
        val provider = modelOverride?.second
            ?: model.findProvider(settings.providers)
            ?: error("Provider not found")
        return ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = model,
            providerSetting = provider,
            conversationId = conversation.id,
            conversationSystemPrompt = conversation.customSystemPrompt,
            workspaceCwd = conversation.workspaceCwd,
            memories = if (assistant.enableMemory) memoryRepository.getFiles(assistant.memoryId) else emptyList(),
            tools = chatToolFactory.createTools(
                settings = settings,
                assistant = assistant,
                model = model,
                conversationId = conversation.id,
                workspaceCwd = conversation.workspaceCwd,
                documents = history.attachedDocuments(),
            ),
        )
    }

    /**
     * 本轮交给 runAgent 的请求和钩子。[messages] 的最后一条是助手消息时从它继续，否则新建一条助手消息。
     * [processingStatus] 用来显示 OCR 这类输入转换的进度；[takePendingParts] 取出要在请求模型前写进助手消息的通知。
     * [pauseAfterTools] 在一批工具执行完之后调用，返回 true 时这次运行以 Paused 结束。
     * [reviewApprovals] 审核需要审批的工具调用，含义同 [AgentHooks.reviewApprovals]。
     */
    fun createAgent(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?>,
        takePendingParts: suspend () -> List<UIMessagePart> = { emptyList() },
        pauseAfterTools: (UIMessage) -> Boolean = { false },
        reviewApprovals: suspend (UIMessage, List<UIMessagePart.Tool>) -> Map<String, ApprovalReview> =
            { _, _ -> emptyMap() },
    ): Pair<AgentRequest, AgentHooks> {
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            tools = turn.tools,
            stream = turn.assistant.streamOutput,
            retry = turn.settings.retryPolicy(),
        )
        // 本项目：载体包装移至 buildStep 末尾（滚动压缩、输入变换与召回之后），createAgent 保持原始消息以便计算摘要与裁剪
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                Log.i(TAG, "prepareStep: ${turn.model.id}")
                return buildStep(turn, messages, processingStatus, applyToolCarrier = true)
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                }

            // 落库这一份的层叠是刻意的：
            // - transforms 里只放「要写进会话」的转换（正则的落库层、剥 <options> / <so_seq> 的写 store 段）；
            // - visualTransforms 是**显示层**（流式气泡里看到的样子），它的结果同样会被落库，
            //   所以任何「只改显示」的东西都不能写在这里；
            // - 「只改发送」的那一层在 buildStep 的输入链上，对请求副本生效，不经过这里。
            // conversationId 也传进 transforms：协议块（<options>）要按会话写进 store，没有 id 就写不进去。
            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.transforms(
                        outputTransformers,
                        context,
                        turn.model,
                        turn.assistant,
                        turn.settings,
                        conversationId = turn.conversationId.toString(),
                    )
                        .visualTransforms(outputTransformers, context, turn.model, turn.assistant, turn.settings)
                        .onGenerationFinish(outputTransformers, context, turn.model, turn.assistant, turn.settings, conversationId = turn.conversationId.toString())
                }

            override suspend fun pendingParts() = takePendingParts()

            override suspend fun reviewApprovals(message: UIMessage, calls: List<UIMessagePart.Tool>) =
                reviewApprovals.invoke(message, calls)

            override suspend fun shouldPause(message: UIMessage) = pauseAfterTools(message)
        }
        return request to hooks
    }

    /**
     * 生成压缩摘要。
     *
     * 请求按正常对话组装（系统提示词、工具定义、参数和 sessionId 都相同），只在末尾追加压缩指令，
     * 前缀与上一轮对话一致，可以命中提示词缓存，模型也能看到工具调用和结果。
     * 工具定义必须保留：它属于请求前缀，去掉或改动 tool_choice 都会让缓存失效。
     *
     * [onRetry] 在每次重试等待前调用；[onReceiving] 在收到第一份内容时调用，说明重试已经成功。
     */
    suspend fun generateCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
        onRetry: (RetryAttempt) -> Unit = {},
        onReceiving: () -> Unit = {},
    ): String {
        // 组装请求要把全部历史过一遍输入转换器，长对话要算好几秒：不能放在调用方的主线程上，
        // 这段纯计算里也检查不到取消。放进独立的协程，调用方取消时 await 立刻返回、不用等它算完；
        // 没算完的那份同时被取消，在下一个挂起点停下，最迟在发出请求之前
        val work = CoroutineScope(Dispatchers.IO).async {
            requestCompressionSummary(turn, messages, compressPrompt, onRetry, onReceiving)
        }
        return try {
            work.await()
        } finally {
            work.cancel()
        }
    }

    private suspend fun requestCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
        onRetry: (RetryAttempt) -> Unit,
        onReceiving: () -> Unit,
    ): String {
        // 本项目：压缩摘要不走昆仑载体包装
        val step = buildStep(turn, messages, applyToolCarrier = false)
        // 压缩指令不经过输入转换器，模板转换器会把其中的花括号当成模板语法
        val requestMessages = step.messages + UIMessage.user(compressPrompt)
        // 助手的输出上限是给聊天回复定的，结构化摘要写不完会被截断；max_tokens 不属于请求前缀，改了不影响缓存
        val params = step.params.copy(maxTokens = null)
        val provider = usageRecorder.wrap(
            providerManager.getProviderByType(turn.providerSetting),
            UsageTag(UsageSource.COMPRESSION, turn.assistant.id, turn.conversationId),
        )
        val reply = withRetry(policy = turn.settings.retryPolicy(), onRetry = { onRetry(it) }) {
            // 不看助手的流式输出开关，一律用流式：长对话的摘要要写几分钟，非流式期间连接上没有任何数据，
            // 容易被网关或运营商断开，客户端要等到读超时（10 分钟）才发现
            provider.streamText(turn.providerSetting, requestMessages, params)
                .collectCompressionReply(turn.model, onReceiving)
        }
        val summary = reply.compressionSummaryOrNull()
            ?: error(context.getString(R.string.chat_page_compress_tool_call_response))
        return summary.ifBlank { error("Failed to generate compressed summary") }
    }

    /** 一步请求实际发出的消息和参数；正常对话和压缩共用，二者的请求前缀必须一致才能命中提示词缓存 */
    internal suspend fun buildStep(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        applyToolCarrier: Boolean = true,
    ): StepRequest {
        val assistant = turn.assistant
        val kunlunEnabled = applyToolCarrier && KunlunBypass.isEnabled(assistant)
        // 本项目：确保当前对话的拍列表已从 beat_plan_store 载入 BeatPlanRegistry，防止冷启/重生成漏注入
        if (BeatPlanRegistry.get(turn.conversationId.toString()) == null) {
            beatPlanRepository?.beatPlan(turn.conversationId)
        }
        // 本项目：滚动压缩。摘要覆盖的前缀不再发送（省 token），摘要块拼到第一条 system 尾部
        val rolling = rollingContext.prepare(turn, messages)
        val effectiveMessages = (rolling?.dropCount ?: 0).let { dropped ->
            if (dropped > 0) messages.drop(dropped) else messages
        }
        val baseSystemMessage = run {
            val system = buildString {
                val effectiveSystemPrompt =
                    if (assistant.allowConversationSystemPrompt && !turn.conversationSystemPrompt.isNullOrBlank()) {
                        turn.conversationSystemPrompt
                    } else {
                        assistant.systemPrompt
                    }
                if (effectiveSystemPrompt.isNotBlank()) {
                    append(effectiveSystemPrompt)
                }

                // 记忆
                if (assistant.enableMemory) {
                    appendLine()
                    append(buildMemoryPrompt(turn.memories))
                }
                // 工具prompt
                turn.tools.forEach { tool ->
                    appendLine()
                    append(tool.systemPrompt(turn.model, messages))
                }
                // custom: 角色立绘背景 — 要求模型标记出场角色（见 data/ai/SceneTags.kt）
                if (assistant.useCharacterBackground) {
                    appendLine()
                    append(buildSceneTagInstruction(assistant.backgroundArtConfig))
                }
                // 本项目：三段式思考 — 在系统提示词尾部注入三段交替写作流程与格式
                ThreeStageThinking.appendIfEnabled(this, assistant)
            }
            if (system.isNotBlank()) {
                UIMessage.system(prompt = system).copy(isSynthetic = true)
            } else {
                null
            }
        }
        val requestMessages = buildList {
            if (baseSystemMessage != null) {
                add(baseSystemMessage)
            }
            addAll(effectiveMessages.limitContext(assistant.contextMessageLimit).withContinuationHint())
        }.transforms(
            // 本项目：开启昆仑载体时，行动选项留在载体包装后的外层「继续。」末尾注入
            transformers = if (kunlunEnabled) {
                inputTransformers.filterNot { it === InlineOptionsInstructionTransformer }
            } else {
                inputTransformers
            },
            context = context,
            model = turn.model,
            assistant = assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
            // 本项目：拍列表的注入侧（BeatGuide）只拿得到 conversationId，
            // 不传就是 null，两个变换器会直接 return —— 拍指令与 <so_seq> 协议都发不出去，
            // 落拍感应自然永远收不到汇报。顺手也让世界书的 sticky/cooldown、宏的会话变量按对话隔离。
            conversationId = turn.conversationId.toString(),
            kunlunCarrierApplied = kunlunEnabled,
            baseSystemMessageId = baseSystemMessage?.id,
            canReadDocuments = turn.tools.any { it.name == READ_DOCUMENT_TOOL },
        ).expandNotices()
            // 本项目：滚动压缩摘要。**并进第一条 system 的尾部**（扩展规范口径）——独立中段 system 块会让
            // 网关缓存恒卡在两态，丢到最后一条用户消息又会让模型把摘要当新发言复读；只有并进
            // systemInstruction 所在的首块前缀，压缩后缓存才回到正常命中，而且这块只在压缩时变一次。
            .appendRollingContextSummary(rolling?.injectionBlock)
            // 召回块按扩展规范世界书 @D=4 深度插在倒数第 4 条消息之前（开启昆仑时会随载体一起封入 <content> 同位置）
            .insertHistoryRecallAtDepth(rolling?.recalledBlock)
        val params = TextGenerationParams(
            model = turn.model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            maxTokens = assistant.maxTokens,
            tools = turn.tools,
            reasoningLevel = assistant.reasoningLevel,
            customHeaders = buildList {
                addAll(assistant.customHeaders)
                addAll(turn.model.customHeaders)
            },
            customBody = buildList {
                addAll(assistant.customBodies)
                addAll(turn.model.customBodies)
            },
            sessionId = turn.conversationId.toString(),
        )
        // 本项目：先过输入转义、昆仑载体包装、反路由护盾与能力位补丁，再写入「查看发送的提示词」缓存，
        // 这样调试页能看到最终发给模型的真实 messages（含摘要与反路由噪声）和真实 tools（含载体工具）。
        val sealedStep = StepRequest(requestMessages, params).withCustomGenerationHooks(
            turn = turn,
            context = context,
            applyToolCarrier = applyToolCarrier,
            baseSystemMessageId = baseSystemMessage?.id,
            preserveFirstSystemFallback = false,
        )
        val finalTools = sealedStep.params.tools
        PromptDebugCache.store(
            conversationId = turn.conversationId,
            messages = sealedStep.messages,
            toolNames = finalTools.map { it.name },
            // 带上描述：整段工作区内容都在工具描述里，不带就等于没发过（schema 槽位沿用源仓库的空值）
            toolSigs = finalTools.map { tool -> "${tool.name}\u0000${tool.description}\u0000" },
        )
        return sealedStep
    }
}

private const val CONTINUATION_HINT =
    "The conversation history before this point was replaced by the summary above. " +
        "If a task was in progress, continue it from where it left off: do not reply to the summary itself, " +
        "and do not ask the user to repeat anything."

/**
 * 检查点后面不是用户消息时（一轮中途压缩，后面直接是助手的回复或什么都没有），告诉模型接着干活，
 * 否则它会把摘要当成用户发来的内容去回应。
 *
 * 按"后面不是用户消息"而不是"在末尾"判断：这一轮之后的请求里检查点仍然带着这段话，前缀不变，不影响提示词缓存。
 */
internal fun List<UIMessage>.withContinuationHint(): List<UIMessage> {
    val index = indexOfLast { it.isContextCheckpoint }
    if (index < 0 || getOrNull(index + 1)?.role == MessageRole.USER) return this
    val checkpoint = this[index]
    return toMutableList().also {
        it[index] = checkpoint.copy(parts = checkpoint.parts + UIMessagePart.Text(CONTINUATION_HINT))
    }
}

/**
 * 把压缩请求的响应流合并成一条消息，收到第一份内容时调用 [onReceiving]。
 *
 * 连接中途正常关闭时流也会正常结束，只是没有结束原因。半截摘要会让之后的请求丢掉没写到的历史，
 * 所以当成网络中断报错，可以自动重试。
 */
internal suspend fun Flow<StreamChunk>.collectCompressionReply(
    model: Model,
    onReceiving: () -> Unit = {},
): UIMessage {
    val handler = StreamChunkHandler(model)
    var reply = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList(), modelId = model.id)
    var receiving = false
    var finishReason: String? = null
    collect { chunk ->
        if (!receiving) {
            receiving = true
            onReceiving()
        }
        if (chunk is StreamChunk.Finish) finishReason = chunk.finishReason
        reply = handler.handle(listOf(reply), chunk).single()
    }
    if (finishReason == null) throw IOException("The response ended before the summary was complete")
    return reply
}

/**
 * 取出压缩请求回复里的摘要正文。
 *
 * 指令要求不调用工具，模型仍可能发起调用。这时附带的文本只是"我先看看文件"之类的说明，
 * 当成摘要保存会让之后的请求丢掉全部历史，所以返回 null 交给调用方报错。
 * 压缩请求不经过输出转换器，正文开头的 <think> 思考内容也要在这里剥掉，否则会存进摘要。
 */
internal fun UIMessage.compressionSummaryOrNull(): String? {
    if (getTools().isNotEmpty()) return null
    return listOf(this)
        .transformThinkTags(now = Clock.System.now(), generationFinished = true)
        .single()
        .toText()
        .trim()
}

/**
 * 输出转换只处理这一步新生成的 part：之前步骤的内容已经处理过，再处理一遍会让正则这类改写叠加，
 * 也能让每一步开头的 <think> 都被识别出来。
 */
internal suspend fun UIMessage.transformNewParts(
    newPartsFrom: Int,
    transform: suspend (List<UIMessage>) -> List<UIMessage>,
): UIMessage {
    val transformed = transform(listOf(copy(parts = parts.drop(newPartsFrom)))).single()
    return transformed.copy(parts = parts.take(newPartsFrom) + transformed.parts)
}

/** 标题、建议、记忆整理这类后台请求的参数：只带模型自己的自定义请求头和请求体 */
internal fun backgroundTextGenerationParams(
    model: Model,
    sessionId: Uuid,
    reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
): TextGenerationParams = TextGenerationParams(
    model = model,
    reasoningLevel = reasoningLevel,
    customHeaders = model.customHeaders,
    customBody = model.customBodies,
    sessionId = sessionId.toString(),
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE
