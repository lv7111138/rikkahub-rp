package me.rerere.rikkahub.ui.pages.chat.oracle

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.OracleService
import me.rerere.rikkahub.data.ai.applyAdvisorRegenerationResult
import me.rerere.rikkahub.data.ai.deleteAdvisorMessageAt
import me.rerere.rikkahub.data.ai.editAdvisorMessageAt
import me.rerere.rikkahub.data.ai.planAdvisorRegeneration
import me.rerere.rikkahub.data.ai.selectAdvisorVersionAt
import me.rerere.rikkahub.data.ai.prompts.BeatAdvisorPrompt
import me.rerere.rikkahub.data.ai.prompts.OutlineAdvisorPrompt
import me.rerere.rikkahub.data.ai.prompts.OutlinePatchApplier
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.AdvisorMessage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.data.model.DramaScene
import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.data.model.INTENSITY_NORMAL
import me.rerere.rikkahub.data.model.OutlinePlot
import me.rerere.rikkahub.data.model.SavedDramaScene
import me.rerere.rikkahub.data.model.StoryOutline
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getStoredAssistantOf
import me.rerere.rikkahub.data.repository.DramaSceneRepository
import me.rerere.rikkahub.service.ChatService
import kotlin.uuid.Uuid

/**
 * 剧情助手面板的状态（本项目移植件）。
 *
 * **所有模型调用都在 [viewModelScope] 里跑**：切后台、关键盘都不打断，
 * 面板本身可以关掉再打开，内容不丢（状态在 VM 上，不在 Composable 的 remember 里）。
 *
 * 小剧场的四种形态各自独立一格状态：切标签不会串内容，
 * 只有点「重新生成」才清掉**当前形态**的那一份。
 */
class OracleVM(
    private val conversationId: Uuid,
    private val settingsStore: SettingsStore,
    private val chatService: ChatService,
    private val oracleService: OracleService,
    private val dramaSceneRepository: DramaSceneRepository,
) : ViewModel() {

    val settings = settingsStore.settingsFlow

    val conversation = chatService.getConversationFlow(conversationId)

    /** 本项目：在参谋面板内快捷切换全局辅助模型（Settings.advanceModelId；传 null 恢复跟随快速模型）。 */
    fun setAdvanceModel(model: Model?) {
        viewModelScope.launch {
            settingsStore.update { it.copy(advanceModelId = model?.id) }
        }
    }

    /** 本项目：当前会话所属角色卡（剧情参谋 / 大纲参谋自定义提示词绑定到角色卡，切换角色卡自动隔离）。 */
    val currentAssistant: StateFlow<Assistant?> = combine(settings, conversation) { s, c ->
        runCatching { s.getStoredAssistantOf(c) }.getOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 本项目：更新当前角色卡的剧情参谋自定义提示词（最高优先级，留空仅用内置规则）。 */
    fun updateBeatAdvisorCustomPrompt(prompt: String) {
        updateCurrentAssistant { it.copy(beatAdvisorCustomPrompt = prompt) }
    }

    /** 本项目：更新当前角色卡的大纲参谋自定义提示词（最高优先级，留空仅用内置规则）。 */
    fun updateOutlineAdvisorCustomPrompt(prompt: String) {
        updateCurrentAssistant { it.copy(outlineAdvisorCustomPrompt = prompt) }
    }

    private fun updateCurrentAssistant(transform: (Assistant) -> Assistant) {
        viewModelScope.launch {
            val loadedSettings = settingsStore.awaitLoaded()
            val targetId = currentAssistant.value?.id
                ?: runCatching { loadedSettings.getStoredAssistantOf(conversation.value).id }.getOrNull()
                ?: return@launch
            settingsStore.update { current ->
                current.copy(
                    assistants = current.assistants.map { assistant ->
                        if (assistant.id == targetId) transform(assistant) else assistant
                    }
                )
            }
        }
    }

    // ---- 设定摘要是否就绪（面板顶部提示用）----

    val digestMissing: StateFlow<Boolean> = combine(settings, conversation) { s, c ->
        val assistant = runCatching { s.getAssistantOf(c) }.getOrNull()
        assistant?.advanceContextSnippet.isNullOrBlank()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // ---- 小剧场 ----

    /** 一种形态的一格状态。[scene] 非空且没在跑时是预览态。 */
    data class DramaTabState(
        val scene: DramaScene? = null,
        val running: Boolean = false,
        val error: String? = null,
        /** 玩家这一次的要求（各形态各记各的，切标签不串）。 */
        val hint: String = "",
        /** 正在等待 AI 续评回复的动态下标（局部加载态，不阻塞整屏）。 */
        val replyingPostIndex: Int? = null,
        /** 续评请求失败时的可读错误提示。 */
        val replyError: String? = null,
    )

    /** 玩家在小剧场互动中使用的显示名。 */
    val playerDisplayName: StateFlow<String> = settings
        .map { s -> s.displaySetting.userNickname.trim().ifBlank { "我" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "我")

    private val _drama = MutableStateFlow<Map<DramaType, DramaTabState>>(emptyMap())
    val drama: StateFlow<Map<DramaType, DramaTabState>> = _drama.asStateFlow()

    private val _dramaSaved = MutableStateFlow<List<SavedDramaScene>>(emptyList())
    val dramaSaved: StateFlow<List<SavedDramaScene>> = _dramaSaved.asStateFlow()

    fun dramaOf(type: DramaType): DramaTabState = _drama.value[type] ?: DramaTabState()

    fun updateDramaHint(type: DramaType, hint: String) {
        _drama.value = _drama.value + (type to dramaOf(type).copy(hint = hint))
    }

    /** 切换朋友圈或论坛某条动态的玩家点赞态。 */
    fun togglePostLike(type: DramaType, postIndex: Int) {
        val current = dramaOf(type)
        val scene = current.scene ?: return
        val updatedScene = updatePostAt(scene, type, postIndex) { post ->
            post.copy(playerLiked = !post.playerLiked)
        } ?: return
        _drama.value = _drama.value + (type to current.copy(scene = updatedScene))
    }

    /** 玩家在某条动态/主帖下发表评论，并调用快速/辅助模型补生成 1~3 条角色反应回复。 */
    fun replyToDramaPost(type: DramaType, postIndex: Int, commentText: String) {
        val trimmed = commentText.trim()
        if (trimmed.isBlank()) return
        val current = dramaOf(type)
        if (current.running || current.replyingPostIndex != null) return
        val scene = current.scene ?: return
        val playerName = playerDisplayName.value.ifBlank { "我" }
        val playerComment = me.rerere.rikkahub.data.model.DramaComment(
            author = playerName,
            text = trimmed,
            isPlayer = true,
        )
        val optimisticScene = updatePostAt(scene, type, postIndex) { post ->
            post.copy(comments = post.comments + playerComment)
        } ?: return
        _drama.value = _drama.value + (
            type to current.copy(
                scene = optimisticScene,
                replyingPostIndex = postIndex,
                replyError = null,
            )
            )
        viewModelScope.launch {
            val result = oracleService.generateDramaPostReplies(
                conversationId = conversationId,
                type = type,
                scene = optimisticScene,
                postIndex = postIndex,
                userComment = trimmed,
            )
            val latestTab = dramaOf(type)
            val latestScene = latestTab.scene
            val finalScene = result.getOrNull()?.let { replies ->
                if (latestScene != null) {
                    updatePostAt(latestScene, type, postIndex) { post ->
                        post.copy(comments = post.comments + replies)
                    } ?: latestScene
                } else {
                    null
                }
            } ?: latestScene
            _drama.value = _drama.value + (
                type to latestTab.copy(
                    scene = finalScene,
                    replyingPostIndex = null,
                    replyError = result.exceptionOrNull()?.message,
                )
                )
        }
    }

    fun dismissDramaReplyError(type: DramaType) {
        val current = dramaOf(type)
        if (current.replyError != null) {
            _drama.value = _drama.value + (type to current.copy(replyError = null))
        }
    }

    private fun updatePostAt(
        scene: DramaScene,
        type: DramaType,
        postIndex: Int,
        transform: (me.rerere.rikkahub.data.model.DramaPost) -> me.rerere.rikkahub.data.model.DramaPost,
    ): DramaScene? = when (type) {
        DramaType.MOMENTS -> {
            if (postIndex !in scene.moments.indices) null
            else scene.copy(
                moments = scene.moments.mapIndexed { idx, p -> if (idx == postIndex) transform(p) else p }
            )
        }
        DramaType.FORUM -> {
            if (postIndex !in scene.forum.indices) null
            else scene.copy(
                forum = scene.forum.mapIndexed { idx, p -> if (idx == postIndex) transform(p) else p }
            )
        }
        else -> null
    }

    /** 生成（或重新生成）某一形态。[reset] 为 true 时先清空当前形态的内容。 */
    fun generateDrama(type: DramaType, reset: Boolean) {
        val current = dramaOf(type)
        if (current.running) return
        _drama.value = _drama.value + (
            type to current.copy(
                scene = if (reset) null else current.scene,
                running = true,
                error = null,
            )
            )
        viewModelScope.launch {
            val result = oracleService.generateDramaScene(conversationId, type, current.hint)
            _drama.value = _drama.value + (
                type to (_drama.value[type] ?: DramaTabState()).copy(
                    scene = result.getOrNull(),
                    running = false,
                    error = result.exceptionOrNull()?.message,
                )
                )
        }
    }

    fun saveDrama(type: DramaType) {
        val scene = dramaOf(type).scene ?: return
        viewModelScope.launch {
            runCatching { dramaSceneRepository.save(conversationId, type, scene) }
        }
    }

    /** 把留档里的一条放回预览位（只是看，不动库里那份）。 */
    fun showDrama(type: DramaType, scene: DramaScene) {
        _drama.value = _drama.value + (
            type to dramaOf(type).copy(scene = scene, error = null)
            )
    }

    fun refreshSavedDrama() {
        viewModelScope.launch {
            runCatching {
                dramaSceneRepository.observe(conversationId).collect { _dramaSaved.value = it }
            }
        }
    }

    fun deleteSavedDrama(id: String) {
        viewModelScope.launch { runCatching { dramaSceneRepository.delete(id) } }
    }

    // ---- 多轮助手统一通道（问剧情 / 剧情参谋 / 大纲参谋 共用）----

    /**
     * 多轮参谋通道控制器。
     *
     * 关键保证：
     * 1. 发送消息时先立刻把用户消息落库，再调模型——即使请求报错、超时或手动取消，用户的话绝不会消失；
     * 2. 重新生成支持任意气泡：点助手气泡会新增版本分支（保留旧回复可左右切换），点用户气泡会保留用户消息并重跑；
     * 3. 支持原地编辑（用户消息可选择仅保存或保存并重发）、删除单条、分支切换与中止生成；
     * 4. 所有写库动作经由 [saveMutex] 串行执行，避免快速切换分支/编辑导致乱序覆盖。
     */
    private inner class AdvisorChannel(
        private val load: suspend () -> List<AdvisorMessage>,
        private val save: suspend (List<AdvisorMessage>) -> Unit,
        private val clearRemote: suspend () -> Unit,
        private val request: suspend (history: List<AdvisorMessage>, question: String) -> Result<String>,
    ) {
        private val _state = MutableStateFlow(AdvisorHistoryState())
        val state: StateFlow<AdvisorHistoryState> = _state.asStateFlow()

        private val saveMutex = Mutex()
        private var activeJob: Job? = null
        private var historyMutated = false

        fun loadHistory() {
            if (historyMutated || _state.value.messages.isNotEmpty() || _state.value.running) return
            viewModelScope.launch {
                runCatching { load() }
                    .onSuccess { stored ->
                        if (!historyMutated && stored.isNotEmpty() && _state.value.messages.isEmpty()) {
                            _state.value = _state.value.copy(messages = stored)
                        }
                    }
            }
        }

        fun send(text: String) {
            val question = text.trim()
            if (question.isBlank() || _state.value.running) return
            historyMutated = true
            val before = _state.value.messages
            val withUser = before + AdvisorMessage(role = "user", text = question)
            val userIndex = withUser.lastIndex
            _state.value = _state.value.copy(
                messages = withUser,
                running = true,
                regeneratingIndex = null,
                error = null,
                failedIndex = null,
            )
            lateinit var job: Job
            job = viewModelScope.launch {
                try {
                    // 先持久化用户消息：后续无论报错还是取消，这句话都安全留在历史里
                    persist(withUser)
                    val result = request(before, question)
                    result.fold(
                        onSuccess = { reply ->
                            val updated = withUser + AdvisorMessage(role = "advisor", text = reply)
                            persist(updated)
                            _state.value = _state.value.copy(
                                messages = updated,
                                running = false,
                                regeneratingIndex = null,
                                error = null,
                                failedIndex = null,
                            )
                        },
                        onFailure = { error ->
                            _state.value = _state.value.copy(
                                running = false,
                                regeneratingIndex = null,
                                error = error.message?.takeIf { it.isNotBlank() } ?: "请求失败",
                                failedIndex = userIndex,
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    _state.value = _state.value.copy(
                        running = false,
                        regeneratingIndex = null,
                    )
                    throw e
                } finally {
                    if (activeJob === job) activeJob = null
                }
            }
            activeJob = job
        }

        fun regenerateAt(index: Int) {
            if (_state.value.running) return
            val plan = planAdvisorRegeneration(_state.value.messages, index) ?: return
            historyMutated = true
            val isAdvisorRegen = plan.replaceAdvisorAt != null
            _state.value = _state.value.copy(
                messages = plan.baseHistory,
                running = true,
                regeneratingIndex = plan.replaceAdvisorAt,
                error = null,
                failedIndex = null,
            )
            lateinit var job: Job
            job = viewModelScope.launch {
                try {
                    if (!isAdvisorRegen) {
                        // 从某条用户消息重新生成时，截断后的历史立即落库
                        persist(plan.baseHistory)
                    }
                    val result = request(plan.requestHistory, plan.question)
                    result.fold(
                        onSuccess = { reply ->
                            val updated = applyAdvisorRegenerationResult(plan, reply)
                            persist(updated)
                            _state.value = _state.value.copy(
                                messages = updated,
                                running = false,
                                regeneratingIndex = null,
                                error = null,
                                failedIndex = null,
                            )
                        },
                        onFailure = { error ->
                            _state.value = _state.value.copy(
                                running = false,
                                regeneratingIndex = null,
                                error = error.message?.takeIf { it.isNotBlank() } ?: "请求失败",
                                failedIndex = plan.replaceAdvisorAt ?: plan.baseHistory.lastIndex,
                            )
                        },
                    )
                } catch (e: CancellationException) {
                    _state.value = _state.value.copy(
                        running = false,
                        regeneratingIndex = null,
                    )
                    throw e
                } finally {
                    if (activeJob === job) activeJob = null
                }
            }
            activeJob = job
        }

        fun edit(index: Int, newText: String, resend: Boolean = false) {
            if (_state.value.running) return
            val current = _state.value.messages
            val target = current.getOrNull(index) ?: return
            val updated = editAdvisorMessageAt(current, index, newText) ?: return
            historyMutated = true
            _state.value = _state.value.copy(
                messages = updated,
                error = null,
                failedIndex = null,
            )
            if (resend && target.role == "user") {
                regenerateAt(index)
            } else if (updated != current) {
                viewModelScope.launch { persist(updated) }
            }
        }

        fun selectVersion(index: Int, versionIndex: Int) {
            if (_state.value.running) return
            val current = _state.value.messages
            val updated = selectAdvisorVersionAt(current, index, versionIndex)
            if (updated == current) return
            historyMutated = true
            _state.value = _state.value.copy(messages = updated)
            viewModelScope.launch { persist(updated) }
        }

        fun delete(index: Int) {
            if (_state.value.running) return
            val current = _state.value.messages
            val updated = deleteAdvisorMessageAt(current, index)
            if (updated == current) return
            historyMutated = true
            _state.value = _state.value.copy(
                messages = updated,
                error = null,
                failedIndex = null,
            )
            viewModelScope.launch { persist(updated) }
        }

        fun stop() {
            activeJob?.cancel()
            activeJob = null
            _state.value = _state.value.copy(
                running = false,
                regeneratingIndex = null,
            )
        }

        fun dismissError() {
            _state.value = _state.value.copy(error = null, failedIndex = null)
        }

        fun clear() {
            activeJob?.cancel()
            activeJob = null
            historyMutated = true
            _state.value = AdvisorHistoryState()
            viewModelScope.launch {
                withContext(NonCancellable) {
                    saveMutex.withLock {
                        runCatching { clearRemote() }
                    }
                }
            }
        }

        private suspend fun persist(history: List<AdvisorMessage>) {
            withContext(NonCancellable) {
                saveMutex.withLock {
                    runCatching { save(history) }
                }
            }
        }
    }

    // ---- 问剧情（剧情助手）----

    private val storyChannel = AdvisorChannel(
        load = { oracleService.storyHistory(conversationId) },
        save = { oracleService.saveStoryHistory(conversationId, it) },
        clearRemote = { oracleService.clearStoryHistory(conversationId) },
        request = { history, question ->
            oracleService.requestStoryReply(conversationId, history, question)
        },
    )
    val storyQa: StateFlow<AdvisorHistoryState> = storyChannel.state

    fun loadStoryHistory() = storyChannel.loadHistory()
    fun askStory(text: String) = storyChannel.send(text)
    fun regenerateStoryAt(index: Int) = storyChannel.regenerateAt(index)
    fun editStoryMessage(index: Int, newText: String, resend: Boolean = false) =
        storyChannel.edit(index, newText, resend)
    fun selectStoryVersion(index: Int, versionIndex: Int) =
        storyChannel.selectVersion(index, versionIndex)
    fun deleteStoryMessage(index: Int) = storyChannel.delete(index)
    fun stopStory() = storyChannel.stop()
    fun dismissStoryError() = storyChannel.dismissError()
    fun clearStory() = storyChannel.clear()

    // ---- 剧情参谋 ----

    /** 是否在剧情参谋对话时自动注入当前大纲进行中情节（默认开启；可临时关掉做自由讨论）。 */
    private val _linkOutlineToAdvisor = MutableStateFlow(true)
    val linkOutlineToAdvisor: StateFlow<Boolean> = _linkOutlineToAdvisor.asStateFlow()

    fun toggleAdvisorOutlineLink(enabled: Boolean) {
        _linkOutlineToAdvisor.value = enabled
    }

    /** 本项目：是否在剧情参谋对话时自动带入当前节拍列表中尚未开始的「待演」节拍（默认开启，便于跨情节衔接优化）。 */
    private val _includePendingBeats = MutableStateFlow(true)
    val includePendingBeats: StateFlow<Boolean> = _includePendingBeats.asStateFlow()

    fun toggleAdvisorPendingBeats(enabled: Boolean) {
        _includePendingBeats.value = enabled
    }

    private val advisorChannel = AdvisorChannel(
        load = { oracleService.advisorHistory(conversationId) },
        save = { oracleService.saveAdvisorHistory(conversationId, it) },
        clearRemote = { oracleService.clearAdvisorHistory(conversationId) },
        request = { history, question ->
            oracleService.requestAdvisorReply(
                conversationId = conversationId,
                history = history,
                question = question,
                includeOutline = _linkOutlineToAdvisor.value,
                includePendingBeats = _includePendingBeats.value,
            )
        },
    )
    val advisor: StateFlow<AdvisorHistoryState> = advisorChannel.state

    fun loadAdvisorHistory() = advisorChannel.loadHistory()
    fun sendAdvisor(text: String) = advisorChannel.send(text)
    fun regenerateAdvisorAt(index: Int) = advisorChannel.regenerateAt(index)
    fun editAdvisorMessage(index: Int, newText: String, resend: Boolean = false) =
        advisorChannel.edit(index, newText, resend)
    fun selectAdvisorVersion(index: Int, versionIndex: Int) =
        advisorChannel.selectVersion(index, versionIndex)
    fun deleteAdvisorMessage(index: Int) = advisorChannel.delete(index)
    fun stopAdvisor() = advisorChannel.stop()
    fun dismissAdvisorError() = advisorChannel.dismissError()
    fun clearAdvisor() = advisorChannel.clear()

    // ---- 故事大纲 & 大纲参谋 ----

    private val _outline = MutableStateFlow(StoryOutline())
    val outline: StateFlow<StoryOutline> = _outline.asStateFlow()
    private val outlineSaveMutex = Mutex()
    private var outlineLoaded = false

    private val outlineAdvisorChannel = AdvisorChannel(
        load = { oracleService.outlineAdvisorHistory(conversationId) },
        save = { oracleService.saveOutlineAdvisorHistory(conversationId, it) },
        clearRemote = { oracleService.clearOutlineAdvisorHistory(conversationId) },
        request = { history, question ->
            oracleService.requestOutlineAdvisorReply(conversationId, history, question)
        },
    )
    val outlineAdvisor: StateFlow<AdvisorHistoryState> = outlineAdvisorChannel.state

    fun loadOutline() {
        if (outlineLoaded || !_outline.value.isEmpty) return
        outlineLoaded = true
        viewModelScope.launch {
            runCatching { oracleService.loadOutline(conversationId) }
                .onSuccess { stored ->
                    if (!stored.isEmpty && _outline.value.isEmpty) {
                        _outline.value = stored
                    }
                }
        }
    }

    fun updateCoreHook(hook: String) = mutateOutline { it.withCoreHook(hook) }

    fun selectOutlinePlot(index: Int) = mutateOutline { it.selectCurrent(index) }

    /** 切换进行中的情节到下一条（剧情参谋顶部「下一个」快捷按钮）。 */
    fun advanceOutlineToNextPlot() = mutateOutline { it.advanceToNext() }

    fun addOutlinePlot(title: String, conflict: String, goal: String) {
        val t = title.trim()
        val c = conflict.trim()
        val g = goal.trim()
        if (t.isBlank() && c.isBlank() && g.isBlank()) return
        val resolvedTitle = t.ifBlank { c.take(12).ifBlank { g.take(12) } }
        mutateOutline { it.addItem(OutlinePlot(title = resolvedTitle, conflict = c, goal = g)) }
    }

    fun updateOutlinePlot(index: Int, title: String, conflict: String, goal: String) =
        mutateOutline { it.updateItem(index, title, conflict, goal) }

    fun removeOutlinePlot(index: Int) = mutateOutline { it.removeItem(index) }

    /** 长按拖动调序：内存同步更新保流畅，串行落库防乱序覆盖。 */
    fun moveOutlinePlot(fromIndex: Int, toIndex: Int) =
        mutateOutline { it.moveItem(fromIndex, toIndex) }

    private fun mutateOutline(transform: (StoryOutline) -> StoryOutline) {
        val next = transform(_outline.value)
        if (next == _outline.value) return
        _outline.value = next
        outlineLoaded = true
        viewModelScope.launch {
            outlineSaveMutex.withLock {
                val latest = _outline.value
                runCatching { oracleService.updateOutline(conversationId) { latest } }
            }
        }
    }

    fun loadOutlineAdvisorHistory() = outlineAdvisorChannel.loadHistory()
    fun sendOutlineAdvisor(text: String) = outlineAdvisorChannel.send(text)
    fun regenerateOutlineAdvisorAt(index: Int) = outlineAdvisorChannel.regenerateAt(index)
    fun editOutlineAdvisorMessage(index: Int, newText: String, resend: Boolean = false) =
        outlineAdvisorChannel.edit(index, newText, resend)
    fun selectOutlineAdvisorVersion(index: Int, versionIndex: Int) =
        outlineAdvisorChannel.selectVersion(index, versionIndex)
    fun deleteOutlineAdvisorMessage(index: Int) = outlineAdvisorChannel.delete(index)
    fun stopOutlineAdvisor() = outlineAdvisorChannel.stop()
    fun dismissOutlineAdvisorError() = outlineAdvisorChannel.dismissError()
    fun clearOutlineAdvisor() = outlineAdvisorChannel.clear()

    /** 将大纲参谋最近一条回复里的 `<StoryOutline>` / `<StoryOutlinePatch>` 应用到正式大纲。 */
    fun applyOutlineProposalFromAdvisor(): Boolean {
        val text = outlineAdvisor.value.lastReply?.text ?: return false
        val proposal = OutlineAdvisorPrompt.extractProposal(text) ?: return false
        mutateOutline { current -> OutlinePatchApplier.apply(current, proposal) }
        return true
    }

    // ---- 节拍列表 ----

    private val _beatPlan = MutableStateFlow(BeatPlan())
    val beatPlan: StateFlow<BeatPlan> = _beatPlan.asStateFlow()
    private val beatPlanSaveMutex = Mutex()

    fun loadBeatPlan() {
        // 内存里已经有活跃计划就别读库覆盖：切助手回来、页面重建时读到的空值会把界面清空
        if (_beatPlan.value.isActive) return
        viewModelScope.launch {
            runCatching { oracleService.loadBeatPlan(conversationId) }
                .onSuccess { plan -> if (plan.isActive || !_beatPlan.value.isActive) _beatPlan.value = plan }
        }
    }

    /** 从参谋最近一条回复里抠 `<StorySequence>` / `<StoryPlan>` 起一份节拍列表。 */
    fun adoptBeatsFromAdvisor(): Boolean {
        val text = advisor.value.lastReply?.text ?: return false
        val beats = BeatAdvisorPrompt.extractBeats(text)
        if (beats.isEmpty()) return false
        val linkedPlot = if (_linkOutlineToAdvisor.value) _outline.value.current else null
        startBeats(
            beats = beats,
            outlinePlotId = linkedPlot?.id.orEmpty(),
            outlinePlotTitle = linkedPlot?.title.orEmpty(),
        )
        return true
    }

    fun startBeats(
        beats: List<Beat>,
        outlinePlotId: String = "",
        outlinePlotTitle: String = "",
    ) {
        if (beats.isEmpty()) return
        viewModelScope.launch {
            _beatPlan.value = oracleService.updateBeatPlan(conversationId) {
                BeatPlan(
                    beats = beats,
                    currentIndex = 0,
                    outlinePlotId = outlinePlotId,
                    outlinePlotTitle = outlinePlotTitle,
                )
            }
        }
    }

    fun advanceBeat() = mutatePlan { it.advance() }

    fun skipBeat() = mutatePlan { it.skipCurrent() }

    fun restartBeats() = mutatePlan { it.restart() }

    fun jumpToBeat(index: Int) = mutatePlan { it.jumpTo(index) }

    fun setIntensity(intensity: String) = mutatePlan { it.copy(intensity = intensity) }

    fun addBeat(title: String, goal: String) {
        val t = title.trim()
        val g = goal.trim()
        if (t.isBlank() && g.isBlank()) return
        val resolvedTitle = t.ifBlank { g.take(12) }
        mutatePlan { it.addBeat(Beat(title = resolvedTitle, goal = g)) }
    }

    fun updateBeat(index: Int, title: String, goal: String) =
        mutatePlan { it.updateBeat(index, title, goal) }

    fun removeBeat(index: Int) = mutatePlan { it.removeBeat(index) }

    /** 长按拖动调序：内存同步更新保流畅，串行落库防乱序覆盖。 */
    fun moveBeat(fromIndex: Int, toIndex: Int) =
        mutatePlan { it.moveBeat(fromIndex, toIndex) }

    private fun mutatePlan(transform: (BeatPlan) -> BeatPlan) {
        val next = transform(_beatPlan.value)
        if (next == _beatPlan.value) return
        _beatPlan.value = next
        viewModelScope.launch {
            beatPlanSaveMutex.withLock {
                val latest = _beatPlan.value
                runCatching { oracleService.updateBeatPlan(conversationId) { latest } }
            }
        }
    }

    // ---- AI校正 / 手动校正 ----

    data class FixState(
        /**
         * 这份预览是给**哪条消息**算的。
         *
         * 校正的结果是一段替换文本，配着调用时的字符偏移用；换了消息，偏移就没有意义了，
         * 所以换目标时必须把预览作废，避免把 A 的段落写进 B。
         */
        val messageId: Uuid? = null,
        val running: Boolean = false,
        val preview: String? = null,
        val error: String? = null,
        val applied: Boolean = false,
        val appliedSpan: me.rerere.rikkahub.ui.components.message.SelectionSpan? = null,
    )

    private val _fix = MutableStateFlow(FixState())
    val fix: StateFlow<FixState> = _fix.asStateFlow()

    /** 弹层对某条消息打开：跟上次那条不一样就把预览清掉（偏移只对算它的那段正文有效）。 */
    fun ensureFixTarget(messageId: Uuid) {
        if (_fix.value.messageId != messageId) {
            _fix.value = FixState(messageId = messageId)
        }
    }

    /** 清掉预览；带上 messageId 表示"还在这条消息上，只是退回重改"。 */
    fun resetFix(messageId: Uuid? = null) {
        _fix.value = FixState(messageId = messageId)
    }

    fun runFix(messageId: Uuid, fullText: String, start: Int, end: Int, instruction: String) {
        if (_fix.value.running) return
        _fix.value = _fix.value.copy(
            messageId = messageId,
            running = true,
            error = null,
            preview = null,
            applied = false,
            appliedSpan = null,
        )
        viewModelScope.launch {
            val result = oracleService.fixSelection(conversationId, messageId, fullText, start, end, instruction)
            _fix.value = FixState(
                messageId = messageId,
                running = false,
                preview = result.getOrNull(),
                error = result.exceptionOrNull()?.message,
            )
        }
    }

    /** 手动修改校正后的文字；若此前已采纳，修改后重新允许再次采纳。 */
    fun updateFixPreview(edited: String) {
        val state = _fix.value
        if (state.preview == null || state.running) return
        _fix.value = state.copy(preview = edited, applied = false, error = null)
    }

    fun applyFix(messageId: Uuid, start: Int, end: Int) {
        val state = _fix.value
        val preview = state.preview ?: return
        if (preview.isBlank()) {
            _fix.value = state.copy(error = "校正内容不能为空")
            return
        }
        // 写回的目标必须和算预览的目标是同一条消息，否则偏移会写到别的正文上
        if (state.messageId != messageId) {
            _fix.value = state.copy(error = "这份预览不是这条消息的，重新校正一次")
            return
        }
        viewModelScope.launch {
            runCatching { chatService.applySelectionFix(conversationId, messageId, start, end, preview) }
                .onSuccess { newMessageId ->
                    if (newMessageId != null) {
                        me.rerere.rikkahub.ui.components.message.SelectionFixRequest
                            .onTargetReplaced(oldId = messageId, newId = newMessageId)
                        _fix.value = _fix.value.copy(
                            messageId = newMessageId,
                            applied = true,
                            appliedSpan = me.rerere.rikkahub.ui.components.message.SelectionSpan(
                                start = start,
                                end = start + preview.length,
                            ),
                            error = null,
                        )
                    } else {
                        _fix.value = _fix.value.copy(error = "未定位到可替换的正文范围")
                    }
                }
                .onFailure { _fix.value = _fix.value.copy(error = it.message) }
        }
    }

    /** 本项目：手动校正——直接把用户手动编辑后的选区内容写回为新分支（允许删空单段，但整条消息不能为空）。 */
    fun applyManualFix(messageId: Uuid, start: Int, end: Int, replacement: String) {
        if (_fix.value.running) return
        _fix.value = FixState(messageId = messageId, running = false, error = null)
        viewModelScope.launch {
            runCatching {
                chatService.applySelectionFix(
                    conversationId = conversationId,
                    messageId = messageId,
                    start = start,
                    end = end,
                    replacement = replacement,
                    allowEmpty = true,
                )
            }
                .onSuccess { newMessageId ->
                    if (newMessageId != null) {
                        me.rerere.rikkahub.ui.components.message.SelectionFixRequest
                            .onTargetReplaced(oldId = messageId, newId = newMessageId)
                        _fix.value = _fix.value.copy(
                            messageId = newMessageId,
                            applied = true,
                            appliedSpan = me.rerere.rikkahub.ui.components.message.SelectionSpan(
                                start = start,
                                end = start + replacement.length,
                            ),
                            error = null,
                        )
                    } else {
                        _fix.value = _fix.value.copy(error = "未能保存：未定位到可替换范围，或修改后整条消息为空")
                    }
                }
                .onFailure { _fix.value = _fix.value.copy(error = it.message) }
        }
    }
}

/** 多轮助手（问剧情 / 剧情参谋 / 大纲参谋）共用的一份状态。 */
data class AdvisorHistoryState(
    val messages: List<AdvisorMessage> = emptyList(),
    val running: Boolean = false,
    /** 正在原地重新生成某条助手回复时的消息索引（用于原地显示重生成状态，保留旧版本不闪烁）。 */
    val regeneratingIndex: Int? = null,
    val error: String? = null,
    /** 最近一次失败请求对应的消息索引（错误卡点击「重试」时直接重跑该条）。 */
    val failedIndex: Int? = null,
) {
    val lastReply: AdvisorMessage?
        get() = messages.lastOrNull { it.role == "advisor" }
}

internal val DefaultIntensity = INTENSITY_NORMAL
