package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.KunlunOutputSanitizer
import me.rerere.rikkahub.data.ai.prompts.AdvanceContextDigest
import me.rerere.rikkahub.data.ai.prompts.BeatAdvisorPrompt
import me.rerere.rikkahub.data.ai.prompts.DramaScenePrompt
import me.rerere.rikkahub.data.ai.prompts.FullStoryContext
import me.rerere.rikkahub.data.ai.prompts.OutlineAdvisorPrompt
import me.rerere.rikkahub.data.ai.prompts.SceneContextBuilder
import me.rerere.rikkahub.data.ai.prompts.SelectionFix
import me.rerere.rikkahub.data.ai.prompts.StoryQaPrompt
import me.rerere.rikkahub.data.ai.prompts.SuggestionContext
import me.rerere.rikkahub.data.ai.tools.GameContentTool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.AdvisorMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.DramaScene
import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.getStoredAssistantOf
import me.rerere.rikkahub.data.repository.BeatPlanRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.RollingContextRepository
import me.rerere.rikkahub.service.ChatGenerationForegroundService
import me.rerere.rikkahub.service.SessionActivity
import kotlin.uuid.Uuid

private const val TAG = "OracleService"

/**
 * 「剧情助手」系的模型调用（本项目移植件）。
 *
 * 四个 AI 功能（小剧场 / 问剧情 / 参谋 / 工坊）统一形状：
 * **SYSTEM = 任务提示词 + 设定上下文 + 剧情上下文；USER = 玩家这次的要求。**
 * 这个形状是刻意的——设定与剧情都进 SYSTEM，USER 只留「这次要什么」，
 * 于是同一个功能的多次调用前缀稳定，能吃到提示词缓存，也避免把世界观塞进 USER 之后
 * 被模型当成"用户提供的一段素材"而随意改写。
 *
 * 选段校正与设定摘要不套这个形状：前者是纯文本加工（只认选区 + 前后文），
 * 后者读的是助手设定本身，没有"剧情"可言。
 *
 * 排版沿用上游 `ConversationMetaGenerator` 的后台请求参数（只带模型自己的自定义请求头/请求体），
 * 用量照常经 [UsageRecorder] 记账。
 */
class OracleService(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val conversationRepository: ConversationRepository,
    private val rollingContextRepository: RollingContextRepository,
    private val beatPlanRepository: BeatPlanRepository,
    /**
     * 兜底取会话：刚新建、还没落库的对话只有 ChatService 的内存会话里有。
     * 只读库会直接报「找不到这个对话」——剧情助手三个功能都撞在这个点上。
     */
    private val inMemoryConversation: suspend (Uuid) -> Conversation? = { null },
    /** 剧情辅助系生成完成后发事件（后台时弹完成通知） */
    private val appEventBus: me.rerere.rikkahub.data.event.AppEventBus,
) {

    // ---- 模型选择 ----

    /**
     * 剧情辅助系功能用的模型：小剧场社交专用（仅朋友圈/论坛）→ **辅助模型**（[Settings.advanceModelId]）→ **快速模型**（[Settings.fastModelId]）。
     *
     * 快速模型也未配置时直接报错，不再降级到聊天模型，避免剧情助手误耗高价正文模型。
     */
    private fun resolveModel(
        settings: Settings,
        assistant: Assistant,
        conversation: Conversation?,
        dramaType: DramaType? = null,
    ): Model = resolveOracleModel(settings, dramaType)

    // ---- 上下文 ----

    /** 剧情上下文：场景抬头 + 滚动摘要 + 最近对话（[SuggestionContext] 的预算规则）。 */
    private suspend fun storyContext(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String {
        val summary = if (settings.displaySetting.enableRollingContextSummary) {
            runCatching { rollingContextRepository.load(conversation.id.toString()) }
                .onFailure { Log.w(TAG, "Failed to read rolling summary", it) }
                .getOrNull()
        } else {
            null
        }
        return SuggestionContext.build(
            messages = conversation.currentMessages,
            summary = summary?.content,
            assistantName = assistant.name.takeIf { it.isNotBlank() },
            userName = settings.displaySetting.userNickname.takeIf { it.isNotBlank() },
        )
    }

    /** 完整剧情上下文：标准与主聊天一致，有摘要则用摘要替换被覆盖楼层，其余保留完整对话记录（供参谋 / 剧情助手 / 工坊使用）。 */
    private suspend fun fullStoryContext(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
    ): String {
        val summary = if (settings.displaySetting.enableRollingContextSummary) {
            runCatching { rollingContextRepository.load(conversation.id.toString()) }
                .onFailure { Log.w(TAG, "Failed to read rolling summary", it) }
                .getOrNull()
        } else {
            null
        }
        return FullStoryContext.build(
            messages = conversation.currentMessages,
            rollingSummary = summary,
            contextMessageLimit = assistant.contextMessageLimit,
            assistantName = assistant.name.takeIf { it.isNotBlank() },
            userName = settings.displaySetting.userNickname.takeIf { it.isNotBlank() },
        )
    }

    /** 静态设定 + 剧情上下文 + 动态世界书拼成 SYSTEM 里的上下文段（世界书后置以保护前缀缓存）。 */
    private suspend fun fullContext(
        settings: Settings,
        conversation: Conversation,
        assistant: Assistant,
        fullHistory: Boolean = false,
    ): String = listOf(
        SceneContextBuilder.buildStaticSetting(
            settings = settings,
            conversation = conversation,
            assistant = assistant,
        ),
        if (fullHistory) {
            fullStoryContext(settings, conversation, assistant)
        } else {
            storyContext(settings, conversation, assistant)
        },
        SceneContextBuilder.buildMatchedLorebook(
            settings = settings,
            conversation = conversation,
            assistant = assistant,
        ),
    ).filter { it.isNotBlank() }.joinToString("\n\n")

    // ---- 一次模型调用 ----

    private suspend fun generate(
        settings: Settings,
        model: Model,
        assistant: Assistant,
        system: String,
        user: String,
        sessionId: Uuid,
        notificationTitle: String,
    ): String = withBackgroundKeepAlive(sessionId) {
        // 通知要在前台服务还活着的时候发出去；先 release 再发，进程可能在通知发出前被系统冻住
        generateInner(settings, model, assistant, system, user, sessionId)
            .also { notifyOracleDone(sessionId, notificationTitle, it) }
    }

    private suspend fun generateInner(
        settings: Settings,
        model: Model,
        assistant: Assistant,
        system: String,
        user: String,
        sessionId: Uuid,
    ): String {
        val provider = model.findProvider(settings.providers) ?: error("没有可用的服务商")
        val initialMessages = buildList {
            if (system.isNotBlank()) add(UIMessage.system(system))
            add(UIMessage.user(user))
        }
        val initialParams = backgroundTextGenerationParams(
            model = model,
            sessionId = sessionId,
            reasoningLevel = assistant.reasoningLevel,
        )
        val (messages, params) = sealOracleRequest(assistant, initialMessages, initialParams)
        val result = usageRecorder.wrap(
            providerManager.getProviderByType(provider),
            UsageTag(UsageSource.ORACLE, assistant.id, sessionId),
        ).generateText(
            providerSetting = provider,
            messages = messages,
            params = params,
        )
        return OracleErrorFormatter.extractCleanOutput(
            result = result,
            restoredMessage = result.message.restoredGameContent(),
        )
    }

    /** 抗截断把正文塞进 `game_content` 工具参数里：取回正文，否则会读到 JSON。 */
    private fun UIMessage.restoredGameContent(): UIMessage =
        me.rerere.rikkahub.data.ai.transformers.GameContentTransformer.restoreForTest(this)

    private suspend fun assistantAndConversation(
        conversationId: Uuid,
    ): Triple<Settings, Conversation, Assistant> {
        val settings = settingsStore.awaitLoaded()
        val conversation = conversationRepository.getConversationById(conversationId)
            ?: inMemoryConversation(conversationId)
            ?: error("找不到这个对话（id=$conversationId；库和内存里都没有，可能是新对话还没落库）")
        val assistant = settings.getStoredAssistantOf(conversation)
        return Triple(settings, conversation, assistant)
    }

    // ---- 1. 设定摘要 ----

    /**
     * 把「写正文用的设定」压成一份设定摘要，存进助手自己的 [Assistant.advanceContextSnippet]。
     *
     * 读的资料：助手 systemPrompt + 对话级 systemPrompt + **全部启用世界书的全部条目**
     * （含 constantActive 常驻条目）——设定不只在系统提示词里，漏了世界书摘要就缺大半个世界。
     */
    suspend fun generateAdvanceContextDigest(
        assistantId: Uuid,
        mode: AdvanceContextDigest.Mode = AdvanceContextDigest.Mode.COMPACT,
        conversationId: Uuid? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val settings = settingsStore.awaitLoaded()
            val assistant = settings.getAssistantById(assistantId)
                ?: settings.assistants.first()
            val conversation = conversationId?.let {
                conversationRepository.getConversationById(it) ?: inMemoryConversation(it)
            }

            val bookIds = (assistant.lorebookIds + (conversation?.lorebookIds ?: emptySet())).toSet()
            val lorebookText = buildString {
                settings.lorebooks
                    .filter { it.enabled && it.id in bookIds }
                    .forEach { book ->
                        appendLine("【世界书 · ${book.name}】")
                        book.entries.forEach { entry ->
                            val content = entry.content.trim()
                            if (content.isNotBlank()) appendLine("· $content")
                        }
                    }
            }.trim()

            val rawSetting = listOf(
                assistant.systemPrompt.trim(),
                conversation?.customSystemPrompt.orEmpty().trim(),
                lorebookText,
            ).filter { it.isNotBlank() }.joinToString("\n\n")
            if (rawSetting.isBlank()) {
                error("这个助手的系统提示词和世界书都是空的，先写设定再生成摘要")
            }

            // 设定摘要改走压缩模型（compressModelId；未设时按压缩模型口径回落到当前对话/助手聊天模型）
            val model = resolveDigestModel(settings, assistant, conversation)
            val digest = generate(
                settings = settings,
                model = model,
                assistant = assistant,
                system = "",
                user = AdvanceContextDigest.buildPrompt(rawSetting, mode),
                sessionId = assistant.id,
                notificationTitle = "设定摘要",
            )
            if (OracleErrorFormatter.looksLikeRefusalOrApology(digest)) {
                error("AI 道歉并拒绝了本次设定摘要请求：${digest.trim().take(80)}")
            }

            settingsStore.update { current ->
                current.copy(
                    assistants = current.assistants.map {
                        if (it.id == assistant.id) it.copy(advanceContextSnippet = digest) else it
                    }
                )
            }
            digest
        }
    }

    // ---- 2/3. 小剧场 ----

    /** 生成一份小剧场内容（不落库，等用户点留档）。 */
    suspend fun generateDramaScene(
        conversationId: Uuid,
        type: DramaType,
        hint: String,
    ): Result<DramaScene> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            val model = resolveModel(settings, assistant, conversation, dramaType = type)
            val baseContext = fullContext(settings, conversation, assistant)
            // 本项目：附加当前正在进行的节拍标题与目标（仅作氛围/暗线参考，严禁未在场旁观者剧透）
            val currentBeat = runCatching { loadBeatPlan(conversationId).current }.getOrNull()
            val sceneContext = if (currentBeat != null) {
                val summary = listOf(currentBeat.title.trim(), currentBeat.goal.trim())
                    .filter { it.isNotBlank() }
                    .joinToString("：")
                if (summary.isNotBlank()) {
                    "$baseContext\n\n【当前进行中的剧情节点（仅用于把握此刻氛围与暗线，严禁未在场人物直接剧透）】\n$summary"
                } else {
                    baseContext
                }
            } else {
                baseContext
            }
            val raw = generate(
                settings = settings,
                model = model,
                assistant = assistant,
                system = DramaScenePrompt.buildSystem(
                    type = type,
                    context = sceneContext,
                    hint = hint,
                ),
                user = DramaScenePrompt.buildUser(hint),
                sessionId = conversationId,
                notificationTitle = "小剧场",
            )
            DramaScenePrompt.parse(raw).getOrThrow()
        }
    }

    /** 玩家在小剧场动态/主帖下发表评论后，现场补生成 1~3 条角色反应回复。 */
    suspend fun generateDramaPostReplies(
        conversationId: Uuid,
        type: DramaType,
        scene: DramaScene,
        postIndex: Int,
        userComment: String,
    ): Result<List<me.rerere.rikkahub.data.model.DramaComment>> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            val model = resolveModel(settings, assistant, conversation, dramaType = type)
            val contextText = fullContext(settings, conversation, assistant)
            val targetPost = (if (type == DramaType.MOMENTS) scene.moments else scene.forum)
                .getOrNull(postIndex)
                ?: error("找不到对应动态")
            val playerName = settings.displaySetting.userNickname.trim().ifBlank { "我" }
            val raw = generate(
                settings = settings,
                model = model,
                assistant = assistant,
                system = DramaScenePrompt.buildPostReplySystem(
                    type = type,
                    context = contextText,
                    scene = scene,
                    targetPost = targetPost,
                ),
                user = DramaScenePrompt.buildPostReplyUser(
                    playerName = playerName,
                    commentText = userComment,
                ),
                sessionId = conversationId,
                notificationTitle = "小剧场互动",
            )
            DramaScenePrompt.parsePostReplies(raw).getOrThrow()
        }
    }

    // ---- 4. 问剧情 / 参谋 / 工坊（带历史的多轮） ----

    /** 把历史 + 这次的输入排成 USER/ASSISTANT 消息；SYSTEM 已含任务与上下文。 */
    private fun historyMessages(
        history: List<AdvisorMessage>,
        question: String,
    ): List<Pair<MessageRole, String>> = buildList {
        history.forEach { entry ->
            add(
                (if (entry.role == "user") MessageRole.USER else MessageRole.ASSISTANT) to entry.text
            )
        }
        add(MessageRole.USER to question.trim())
    }

    private suspend fun multiTurn(
        conversationId: Uuid,
        history: List<AdvisorMessage>,
        question: String,
        system: String,
        notificationTitle: String,
    ): String = withBackgroundKeepAlive(conversationId) {
        val (settings, conversation, assistant) = assistantAndConversation(conversationId)
        val model = resolveModel(settings, assistant, conversation)
        val provider = model.findProvider(settings.providers) ?: error("没有可用的服务商")
        val initialMessages = buildList {
            add(UIMessage.system(system))
            historyMessages(history, question).forEach { (role, text) ->
                add(UIMessage(role = role, parts = listOf(UIMessagePart.Text(text))))
            }
        }
        val initialParams = backgroundTextGenerationParams(
            model = model,
            sessionId = conversationId,
            reasoningLevel = assistant.reasoningLevel,
        )
        val (messages, params) = sealOracleRequest(assistant, initialMessages, initialParams)
        val result = usageRecorder.wrap(
            providerManager.getProviderByType(provider),
            UsageTag(UsageSource.ORACLE, assistant.id, conversationId),
        ).generateText(
            providerSetting = provider,
            messages = messages,
            params = params,
        )
        OracleErrorFormatter.extractCleanOutput(
            result = result,
            restoredMessage = result.message.restoredGameContent(),
        )
            // 和单轮 generate 一样：通知在 keep-alive 还活着时发，避免后台进程刚生成完就被冻住
            .also { notifyOracleDone(conversationId, notificationTitle, it) }
    }

    /**
     * 剧情辅助系一次生成完成 → 发一条事件，后台时由 `ChatNotificationManager` 弹完成通知。
     *
     * 前台不发：结果就在眼前。开关沿用「生成完成通知」那一个。
     */
    private suspend fun notifyOracleDone(conversationId: Uuid, title: String, text: String) {
        if (text.isBlank()) return
        // 低频率事件用 emit 而不是 tryEmit：聊天流式更新占满事件缓冲时也不能把完成通知丢掉
        appEventBus.emit(
            me.rerere.rikkahub.data.event.AppEvent.OracleGenerationEnded(
                conversationId = conversationId,
                title = title,
                contentPreview = text.replace(Regex("\\s+"), " ").take(80),
            )
        )
    }

    /**
     * 「问剧情（小助手）」：基于 [history] + [question] 请求一轮戏外分析，只返回本次回复原文。
     *
     * 历史落库由调用方在发起请求前（先存用户消息）与成功后（再存回复）分别调用 [saveStoryHistory]，
     * 这样即便网络/模型报错，用户刚发出去的问题也不会丢失。
     */
    suspend fun requestStoryReply(
        conversationId: Uuid,
        history: List<AdvisorMessage>,
        question: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            multiTurn(
                conversationId = conversationId,
                history = history,
                question = question,
                system = StoryQaPrompt.buildSystem(
                    fullContext(settings, conversation, assistant, fullHistory = true)
                ),
                notificationTitle = "小助手",
            )
        }
    }

    suspend fun storyHistory(conversationId: Uuid): List<AdvisorMessage> =
        beatPlanRepository.storyHistory(conversationId)

    suspend fun saveStoryHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        beatPlanRepository.saveStoryHistory(conversationId, history)
    }

    suspend fun clearStoryHistory(conversationId: Uuid) {
        beatPlanRepository.saveStoryHistory(conversationId, emptyList())
    }

    /**
     * 「剧情参谋」：基于 [history] + [question] 请求参谋回复，只返回本次回复原文。
     *
     * 只要填写了核心梗，始终注入系统提示词；当 [includeOutline] 为 true 且当前对话已有大纲情节时，
     * 还会一并注入当前进行中情节与后续未写情节，让剧情参谋围绕该情节生成节拍列表。
     */
    suspend fun requestAdvisorReply(
        conversationId: Uuid,
        history: List<AdvisorMessage>,
        question: String,
        includeOutline: Boolean = true,
        includePendingBeats: Boolean = true,
    ): Result<String> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            val outline = beatPlanRepository.outline(conversationId)
            val outlineSection = OutlineAdvisorPrompt.buildContextForBeatAdvisor(
                outline = outline,
                includePlots = includeOutline,
            )
            val pendingPlanSection = if (includePendingBeats) {
                BeatAdvisorPrompt.buildPendingBeatsSection(
                    plan = loadBeatPlan(conversationId),
                    currentOutlinePlotId = if (includeOutline) outline.current?.id.orEmpty() else "",
                )
            } else {
                ""
            }
            multiTurn(
                conversationId = conversationId,
                history = history,
                question = question,
                system = BeatAdvisorPrompt.buildSystem(
                    context = fullContext(settings, conversation, assistant, fullHistory = true),
                    outlineSection = outlineSection,
                    pendingPlanSection = pendingPlanSection,
                    customPrompt = assistant.beatAdvisorCustomPrompt,
                ),
                notificationTitle = "剧情参谋",
            )
        }
    }

    suspend fun advisorHistory(conversationId: Uuid): List<AdvisorMessage> =
        beatPlanRepository.advisorHistory(conversationId)

    suspend fun saveAdvisorHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        beatPlanRepository.saveAdvisorHistory(conversationId, history)
    }

    suspend fun clearAdvisorHistory(conversationId: Uuid) {
        beatPlanRepository.saveAdvisorHistory(conversationId, emptyList())
    }

    // ---- 大纲与大纲参谋 ----

    suspend fun loadOutline(conversationId: Uuid): StoryOutline =
        beatPlanRepository.outline(conversationId)

    suspend fun updateOutline(
        conversationId: Uuid,
        transform: (StoryOutline) -> StoryOutline,
    ): StoryOutline {
        val current = beatPlanRepository.outline(conversationId)
        val next = transform(current)
        beatPlanRepository.saveOutline(conversationId, next)
        return next
    }

    /** 「大纲参谋」：基于 [history] + [question] 请求一轮大纲规划/微调回复；绝不注入主聊天正文。 */
    suspend fun requestOutlineAdvisorReply(
        conversationId: Uuid,
        history: List<AdvisorMessage>,
        question: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            val currentOutline = beatPlanRepository.outline(conversationId)
            multiTurn(
                conversationId = conversationId,
                history = history,
                question = question,
                system = OutlineAdvisorPrompt.buildSystem(
                    context = fullContext(settings, conversation, assistant, fullHistory = true),
                    outline = currentOutline,
                    customPrompt = assistant.outlineAdvisorCustomPrompt,
                ),
                notificationTitle = "大纲参谋",
            )
        }
    }

    suspend fun outlineAdvisorHistory(conversationId: Uuid): List<AdvisorMessage> =
        beatPlanRepository.outlineHistory(conversationId)

    suspend fun saveOutlineAdvisorHistory(conversationId: Uuid, history: List<AdvisorMessage>) {
        beatPlanRepository.saveOutlineHistory(conversationId, history)
    }

    suspend fun clearOutlineAdvisorHistory(conversationId: Uuid) {
        beatPlanRepository.saveOutlineHistory(conversationId, emptyList())
    }

    // ---- 7. AI校正 ----

    /**
     * AI校正：与小助手 / 剧情参谋 / 大纲参谋共享同一份完整故事上下文
     * （[fullContext] `fullHistory = true`：设定摘要/世界书 + 滚动摘要 + 完整对话历史），
     * 并附带本气泡与相邻气泡作为局部锚点；只输出 `<Target>` 选区的改写结果。
     */
    suspend fun fixSelection(
        conversationId: Uuid,
        messageId: Uuid,
        fullText: String,
        start: Int,
        end: Int,
        instruction: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runOracleCatching {
            val (settings, conversation, assistant) = assistantAndConversation(conversationId)
            val model = resolveModel(settings, assistant, conversation)
            val storyCtx = fullContext(settings, conversation, assistant, fullHistory = true)
            val neighbors = conversation.currentMessages
            val index = neighbors.indexOfFirst { it.id == messageId }
            val previousBubble = if (index > 0) neighbors[index - 1].toText() else ""
            val nextBubble = if (index >= 0 && index + 1 < neighbors.size) neighbors[index + 1].toText() else ""
            val raw = generate(
                settings = settings,
                model = model,
                assistant = assistant,
                system = SelectionFix.buildSystem(storyCtx),
                user = SelectionFix.buildUser(
                    fullText = fullText,
                    start = start,
                    end = end,
                    instruction = instruction,
                    previousBubble = previousBubble,
                    nextBubble = nextBubble,
                ),
                sessionId = conversationId,
                notificationTitle = "AI校正",
            )
            val cleaned = SelectionFix.cleanOutput(raw)
            if (cleaned.isBlank()) {
                error("AI 空回了，未返回校正结果，请重试")
            }
            if (OracleErrorFormatter.looksLikeRefusalOrApology(cleaned)) {
                error("AI 道歉并拒绝了本次校正请求：${cleaned.take(80)}")
            }
            cleaned
        }
    }

    // ---- 5. 节拍列表 ----

    suspend fun loadBeatPlan(conversationId: Uuid): BeatPlan =
        beatPlanRepository.beatPlan(conversationId).healed()

    /**
     * 读-改-写拍列表。
     *
     * 所有写操作都走这里：注册表（给注入侧变换器用）与库里那两列始终一致。
     * 换拍不产生任何模型调用。
     */
    suspend fun updateBeatPlan(
        conversationId: Uuid,
        transform: (BeatPlan) -> BeatPlan,
    ): BeatPlan {
        val current = beatPlanRepository.beatPlan(conversationId).healed()
        val next = transform(current)
        beatPlanRepository.saveBeatPlan(conversationId, next)
        return next
    }

    /**
     * 剧情辅助系请求的前台服务保护。
     *
     * 这几个功能都在 `viewModelScope` 里跑，切后台本不该被打断——但系统会在进程被回收时
     * 直接掐断网络请求（和正文生成同一个坑）。正文那边靠 [ChatGenerationForegroundService]
     * 把进程钉住，这里给剧情助手的每次请求也上同一把锁，用完即放。
     */
    private suspend fun <T> withBackgroundKeepAlive(
        conversationId: Uuid,
        block: suspend () -> T,
    ): T {
        val generationId = Uuid.random()
        val started = runCatching {
            ChatGenerationForegroundService.acquire(
                context = context,
                generationId = generationId,
                conversationId = conversationId,
                activity = SessionActivity.Generating,
            )
        }.getOrDefault(false)
        return try {
            block()
        } finally {
            if (started) {
                runCatching { ChatGenerationForegroundService.release(context, generationId) }
            }
        }
    }

    private inline fun <T> runOracleCatching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(OracleErrorFormatter.toReadableError(t))
    }
}

/**
 * 剧情辅助系请求按作用域套用「抗截断 / 随机片段注入 / 输入转义 / 抗输入审」（本项目）。
 *
 * 聊天那边是挂在 `ChatRequestFactory` 的请求链上做的；剧情助手走的是独立的一次性
 * `generateText`，不在那条链上，所以这里单独套一遍，顺序与聊天保持一致：
 *
 * 1. 抗截断（`game_content`）：始终按助手开关生效，把伪工具加进本轮 `tools`，并把路由指令追加进 system；
 * 2. 随机片段注入：仅当 `antiRouteShieldForOracle = true` 时生效；昆仑关着时给 messages 加噪声，
 *    昆仑开着时经显式 `shieldLevel` 落在工单载荷内部，完整档再抖采样参数；
 * 3. 输入转义：仅当 `inputEscapeForOracle = true` 时生效，需在昆仑打包载体前完成消息级转义；
 * 4. 抗输入审（工具载体封装）：仅当 `kunlunBypassForOracle = true` 时生效，使用剧情助手专用只读工单载体
 *    （[KunlunBypass.buildOracleCarrier]），完整保留 `SYSTEM` 任务规约与多轮角色边界；
 * 5. 有工具时补 TOOL 能力位 —— 否则部分模型会把 `tools` 当废物丢掉。
 */
internal fun sealOracleRequest(
    assistant: Assistant,
    messages: List<UIMessage>,
    params: me.rerere.ai.provider.TextGenerationParams,
): Pair<List<UIMessage>, me.rerere.ai.provider.TextGenerationParams> {
    var sealedMessages = messages
    var sealedParams = params
    val model = params.model
    val kunlunEnabled = KunlunBypass.isEnabledForOracle(assistant)

    // ---- 抗截断 ----
    if (GameContentTool.isEnabled(assistant)) {
        val tool = GameContentTool.create()
        val routing = runCatching { tool.systemPrompt(model, sealedMessages) }.getOrDefault("")
        if (routing.isNotBlank()) {
            sealedMessages = appendToOracleSystemPrompt(sealedMessages, routing)
        }
        sealedParams = sealedParams.copy(tools = sealedParams.tools + tool)
    }

    // ---- 反路由 ----
    val shieldLevel = if (assistant.antiRouteShieldForOracle) {
        AntiRouteShieldLevel.parseEnabled(assistant.antiRouteShieldLevel)
    } else {
        null
    }
    if (shieldLevel != null) {
        if (!kunlunEnabled) {
            sealedMessages = AntiRouteShield.apply(sealedMessages, level = shieldLevel)
        }
        if (shieldLevel == AntiRouteShieldLevel.FULL) {
            sealedParams = sealedParams.copy(
                temperature = AntiRouteShield.jitterTemperature(sealedParams.temperature),
                topP = AntiRouteShield.jitterTopP(sealedParams.topP),
            )
        }
    }

    // ---- 输入转义（按作用域对剧情助手生效；需在昆仑打包载体前完成消息级转义，确保载荷内部也受保护） ----
    if (InputEscape.isEnabledForOracle(assistant)) {
        sealedMessages = InputEscape.applyToMessages(
            messages = sealedMessages,
            assistant = assistant,
            isOracle = true,
        )
        sealedParams = InputEscape.applyWireHeader(sealedParams, assistant)
    }

    // ---- 工具载体封装（剧情助手专用只读工单载体；显式透传经作用域过滤的 shieldLevel 防止跨开关泄漏） ----
    if (kunlunEnabled) {
        KunlunBypass.buildOracleCarrier(
            messages = sealedMessages,
            tools = sealedParams.tools,
            assistant = assistant,
            shieldLevel = shieldLevel,
        )?.let { carrier ->
            sealedMessages = carrier.messages
            sealedParams = sealedParams.copy(tools = carrier.tools)
        }
    }

    // ---- 有工具就得有 TOOL 能力位 ----
    if (sealedParams.tools.isNotEmpty() &&
        me.rerere.ai.provider.ModelAbility.TOOL !in model.abilities
    ) {
        sealedParams = sealedParams.copy(
            model = model.copy(abilities = model.abilities + me.rerere.ai.provider.ModelAbility.TOOL),
        )
    }
    return sealedMessages to sealedParams
}

/** 把一段指令追加到 system 消息尾部；没有 system 时新起一条。 */
private fun appendToOracleSystemPrompt(messages: List<UIMessage>, extra: String): List<UIMessage> {
    val index = messages.indexOfFirst { it.role == me.rerere.ai.core.MessageRole.SYSTEM }
    if (index < 0) {
        return listOf(UIMessage.system(extra)) + messages
    }
    return messages.mapIndexed { i, message ->
        if (i != index) {
            message
        } else {
            message.copy(
                parts = message.parts + me.rerere.ai.ui.UIMessagePart.Text(extra),
            )
        }
    }
}
