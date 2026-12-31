package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Share04
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.ChatScrollMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.canForkFromCheckpoint
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
// 本项目：小手机入口图标
import me.rerere.hugeicons.stroke.AiPhone01
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.EditStateContent
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.ui.pages.home.isHomeTwoPane
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

@Composable
fun ChatPage(id: Uuid, text: String?, files: List<Uri>, nodeId: Uuid? = null, assistantId: Uuid? = null) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString(), assistantId?.toString())
        }
    )
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val currentChatModel by vm.currentChatModel.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    // 新会话发出第一条消息前，跟随抽屉当前选中的文件夹（#2133）
    val drawerVm: ChatDrawerVM = koinViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val selectedFolderId by drawerVm.selectedFolderId.collectAsStateWithLifecycle()
    // IM 模式没有抽屉，新会话不归入任何文件夹
    val imMode = navController.isImMode
    LaunchedEffect(selectedFolderId, imMode) {
        vm.updateDraftFolder(if (imMode) null else selectedFolderId)
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Handle back press when drawer is open
    // IM 模式不显示抽屉：从打开的抽屉进设置再开启 IM 模式时，恢复出的抽屉状态仍是打开的，不能拦截返回
    BackHandler(enabled = !imMode && drawerState.isOpen) {
        scope.launch {
            drawerState.close()
        }
    }

    // Clear input focus so popup transitions cannot reopen the keyboard.
    // isOpen 要等展开动画结束才变，期间键盘和光标手柄会盖在抽屉上；targetValue 在动画开始时就变（#2439）
    LaunchedEffect(drawerState.targetValue) {
        if (drawerState.targetValue == DrawerValue.Open) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen =
        windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp

    // 进入大屏（永久抽屉）模式时重置抽屉状态为关闭，
    // 避免从横屏旋转回竖屏后，模态抽屉残留为打开状态且无法关闭（#1304）
    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) {
            drawerState.close()
        }
    }

    val startVoiceMode = rememberVoiceModeStarter(vm, setting)

    val inputState = vm.inputState

    // 处理传入的 files 和 text 参数，和草稿的先后由 VM 决定
    LaunchedEffect(files, text) {
        vm.applyIncomingContent(files, text?.base64Decode())
    }

    // 本项目：停在底部或向上回翻历史时提前预取上方 2 条（矮用户气泡 + 带状态栏代码块的上一条 AI 回复），消除首次上滑顿挫
    val chatPrefetchStrategy = remember { me.rerere.rikkahub.ui.components.message.ChatBottomPrefetchStrategy() }
    val chatListState = rememberLazyListState(prefetchStrategy = chatPrefetchStrategy)
    LaunchedEffect(nodeId, conversation.messageNodes.size) {
        if (!vm.chatListInitialized && conversation.messageNodes.isNotEmpty()) {
            if (nodeId != null) {
                val index = conversation.messageNodes.indexOfFirst { it.id == nodeId }
                if (index >= 0) {
                    chatListState.scrollToItem(index)
                }
            } else {
                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
            }
            vm.chatListInitialized = true
        }
    }

    when {
        // IM 模式下聊天页是从 Home 推进来的二级页面，不带抽屉；宽屏时它在首页右侧，不需要返回按钮
        imMode -> {
            ChatPageContent(
                onStartVoiceMode = startVoiceMode,
                inputState = inputState,
                loadingJob = loadingJob,
                processingStatus = processingStatus,
                setting = setting,
                conversation = conversation,
                drawerState = drawerState,
                navController = navController,
                vm = vm,
                chatListState = chatListState,
                assistant = assistant,
                currentChatModel = currentChatModel,
                bigScreen = isHomeTwoPane(),
                imMode = true,
                errors = errors,
                onDismissError = { vm.dismissError(it) },
                onClearAllErrors = { vm.clearAllErrors() },
            )
        }

        isBigScreen -> {
            PermanentNavigationDrawer(
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    bigScreen = true,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
        }

        else -> {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    bigScreen = false,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
            BackHandler(drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }
        }
    }
}

@Composable
private fun ChatPageContent(
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    imMode: Boolean = false,
    conversation: Conversation,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    assistant: Assistant,
    currentChatModel: Model?,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    val sessionActivity by vm.sessionActivity.collectAsStateWithLifecycle()

    var previewMode by rememberSaveable { mutableStateOf(false) }

    // 本项目：沉浸模式——只在「按出场角色切背景」开启时，点助手气泡进入；点任意处/返回键退出
    var immersiveChrome by rememberSaveable { mutableStateOf(false) }
    // 点气泡时把文字选中一起清掉（BetterText 的选择状态在容器内部，只能靠重建容器取消）
    var textSelectionEpoch by remember { mutableStateOf(0) }
    BackHandler(enabled = immersiveChrome) { immersiveChrome = false }
    val selectionState = rememberChatSelectionState()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    // 本项目：剧情助手面板 + 选段校正弹层
    var showOracleSheet by remember { mutableStateOf(false) }
    // 本项目：节拍列表、故事大纲与参谋各自一个弹层（不再挤在剧情助手的标签页里）
    var showBeatPlanSheet by remember { mutableStateOf(false) }
    var showOutlineSheet by remember { mutableStateOf(false) }
    var outlineReturnTo by remember { mutableStateOf("") }
    var showAdvisor by remember { mutableStateOf(false) }
    var showSelectionFix by remember { mutableStateOf(false) }
    var manualRewriteTargetId by remember { mutableStateOf<Uuid?>(null) }
    // 本项目：把上面这个开关接给消息操作行上的入口（每条消息都能对自己那条做选段校正），
    // 离开页面自动撤掉——助手提示词预览页也渲染 ChatMessage，那里不该冒出这颗按钮
    me.rerere.rikkahub.ui.components.message.rememberSelectionFixBinding { showSelectionFix = it }
    // 本项目：气泡下方「手动二次生成」入口挂接（点击先弹重写建议弹窗，离开页面自动解绑）
    me.rerere.rikkahub.ui.components.message.rememberManualAutoRewriteBinding { manualRewriteTargetId = it }
    val oracleVm: me.rerere.rikkahub.ui.pages.chat.oracle.OracleVM = koinViewModel(
        key = "oracle-${conversation.id}",
        parameters = { parametersOf(conversation.id) },
    )
    // 本项目：输入框上方的节拍状态条与大纲状态要一直有内容：进页面就把节拍列表与大纲读进来（只读，不触发生成）
    val beatPlan by oracleVm.beatPlan.collectAsStateWithLifecycle()
    val storyOutline by oracleVm.outline.collectAsStateWithLifecycle()
    LaunchedEffect(conversation.id) {
        oracleVm.loadBeatPlan()
        oracleVm.loadOutline()
    }
    // 等用户选择分支从哪里开始的消息
    var forkingMessageId by remember { mutableStateOf<Uuid?>(null) }
    val forkAt: (Uuid, Boolean) -> Unit = { messageId, fromLastCheckpoint ->
        scope.launch {
            val fork = vm.forkMessage(messageId, fromLastCheckpoint)
            navigateToChatPage(navController, chatId = fork.id)
        }
    }
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
    val attachmentPickerActions = rememberChatAttachmentPickerActions(
        inputState = inputState,
        setting = setting,
        onAttachmentAdded = { showFilesSheet = false },
    )
    val allowAudioVideoAttachments =
        currentChatModel?.findProvider(setting.providers) is ProviderSetting.Google

    val completionProviders = remember(assistant.workspaceId, conversation.workspaceCwd, workspaceRepository) {
        assistant.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    // 概览页有自己的列表状态
    val previewListState = rememberLazyListState()
    val chatScrollAnchor = remember(setting.displaySetting.chatScrollMode) {
        ChatScrollAnchorState(followReply = setting.displaySetting.chatScrollMode == ChatScrollMode.FOLLOW_REPLY)
    }
    val listScrolledUnderTopBar by remember(chatListState, previewListState) {
        derivedStateOf {
            if (previewMode) previewListState.canScrollBackward else chatListState.canScrollBackward
        }
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    BackHandler(previewMode) {
        previewMode = false
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        // custom: 角色立绘背景（实现在 CharacterArtBackground.kt，未开启/未命中时内部原样委派回 AssistantBackground）
        CharacterArtBackground(
            setting = setting,
            conversation = conversation,
            modifier = Modifier.hazeSource(hazeState),
            generating = loadingJob != null,
            // 往上翻阅时按视口中心那一轮切换立绘（源仓库 scrollMatch）
            listState = chatListState,
        )
        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    conversation = conversation,
                    bigScreen = bigScreen,
                    drawerState = drawerState,
                    onBack = if (imMode && !bigScreen) navController::popBackStack else null,
                    hazeState = hazeState,
                    // 顶部三个按钮不跟随滚动变底色：用户明确要「滑动时不要变」。
                    // 胶囊底色原本是「列表掠过标题栏时淡入一层磨砂」，在深色主题下看着就是发黑。
                    showCapsuleBackground = false,
                    onNewChat = {
                        navigateToChatPage(navController)
                    },
                    onShowOverview = {
                        selectionState.selecting = false
                        previewMode = true
                    },
                    onExport = {
                        // 跟消息上的分享一样进入多选，默认全选，用户可以再挑
                        previewMode = false
                        selectionState.start(conversation.messageNodes.map { it.id })
                    },
                    onDelete = {
                        showDeleteConfirm = true
                    },
                    onUpdateTitle = {
                        vm.updateTitle(it)
                    }
                )
            },
            bottomBar = {
                val messageQueue by vm.messageQueue.collectAsStateWithLifecycle()
                val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
                val backgroundTasks by vm.backgroundTasks.collectAsStateWithLifecycle()
                var showBackgroundTasks by remember { mutableStateOf(false) }
                // 本项目：只留两个低调入口（剧情助手面板 / 选段校正），不抢输入框的视觉重心
                Column {
                    // 本项目：输入框上方一行——左边是拍状态条，右边两个低调入口
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            me.rerere.rikkahub.ui.components.message.BeatPlanBar(
                                plan = beatPlan,
                                onOpen = { showBeatPlanSheet = true },
                                onAdvance = { oracleVm.advanceBeat() },
                            )
                        }
                        Row(
                            modifier = Modifier.padding(end = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            me.rerere.rikkahub.ui.components.message.SubtleOverlayButton(
                                icon = HugeIcons.AiPhone01,
                                label = "小手机",
                                onClick = {
                                    oracleVm.loadBeatPlan()
                                    oracleVm.loadOutline()
                                    oracleVm.loadAdvisorHistory()
                                    oracleVm.loadStoryHistory()
                                    oracleVm.refreshSavedDrama()
                                    showOracleSheet = true
                                },
                            )
                        }
                    }
                    if (showBackgroundTasks) {
                    BackgroundTasksSheet(
                        tasks = backgroundTasks,
                        onStop = vm::stopBackgroundTask,
                        onDismiss = { showBackgroundTasks = false },
                    )
                }
                ChatInput(
                    onStartVoiceMode = onStartVoiceMode,
                    voiceState = voiceState,
                    onStopVoiceMode = vm.voiceSession::stop,
                    state = inputState,
                    messageQueue = messageQueue,
                    onRemoveQueuedMessage = vm::removeQueuedMessage,
                    onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
                    onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
                    onResumeMessageQueue = vm::resumeMessageQueue,
                    runningBackgroundTasks = backgroundTasks.count { it.status == BackgroundShellStatus.RUNNING },
                    onShowBackgroundTasks = { showBackgroundTasks = true },
                    loading = loadingJob != null,
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    onSendClick = {
                        if (currentChatModel == null) {
                            toaster.show("请先选择模型", type = ToastType.Error)
                            return@ChatInput
                        }
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.anchorNextUserMessage(conversation.messageNodes)
                            vm.handleMessageSend(inputState.getContents())
                        }
                        inputState.clearInput()
                    },
                    onLongSendClick = {
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.anchorNextUserMessage(conversation.messageNodes)
                            vm.handleMessageSend(content = inputState.getContents(), answer = false)
                        }
                        inputState.clearInput()
                    },
                    onUpdateChatModel = vm::setChatModel,
                    // 本项目：聊天页快捷切换辅助模型
                    onUpdateAdvanceModel = vm::setAdvanceModel,
                    onUpdateAssistant = vm::updateAssistant,
                    onMoreClick = {
                        showFilesSheet = true
                    },
                )
                }
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            androidx.compose.runtime.CompositionLocalProvider(
                me.rerere.rikkahub.ui.components.richtext.LocalTextSelectionEpoch provides textSelectionEpoch,
            ) {
            ChatList(
                innerPadding = innerPadding,
                conversation = conversation,
                state = chatListState,
                previewListState = previewListState,
                selectionState = selectionState,
                scrollAnchor = chatScrollAnchor,
                loading = loadingJob != null,
                compressing = sessionActivity == SessionActivity.Compressing,
                processingStatus = processingStatus,
                previewMode = previewMode,
                onPreviewModeChange = { previewMode = it },
                settings = setting,
                hazeState = hazeState,
                errors = errors,
                onDismissError = onDismissError,
                onClearAllErrors = onClearAllErrors,
                onRegenerate = {
                    chatScrollAnchor.anchorTurnOf(conversation.messageNodes, it.id)
                    vm.regenerateAtMessage(it)
                },
                onEdit = {
                    inputState.editingMessage = it.id
                    inputState.setContents(it.parts)
                },
                onForkMessage = {
                    if (conversation.canForkFromCheckpoint(it.id)) {
                        forkingMessageId = it.id
                    } else {
                        forkAt(it.id, false)
                    }
                },
                onQuote = {
                    inputState.quoteText(it)
                    inputState.focusRequester.requestFocus()
                },
                onDelete = {
                    if (loadingJob != null) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
                onUpdateMessage = { newNode ->
                    vm.selectMessageNode(newNode.id, newNode.selectIndex)
                },
                onClickSuggestion = { suggestion ->
                    inputState.exitEditing()
                    inputState.setMessageText(suggestion)
                },
                onTranslate = { message, locale ->
                    vm.translateMessage(message, locale)
                },
                onClearTranslation = { message ->
                    vm.clearTranslationField(message.id)
                },
                onJumpToMessage = { index ->
                    previewMode = false
                    scope.launch {
                        chatListState.requestScrollToItem(index)
                    }
                },
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversationSystemPrompt(newPrompt)
                },
                // 本项目：只有开启「按出场角色切背景」时才允许点气泡进沉浸模式
                onAssistantMessageTap = if (assistant.useCharacterBackground) {
                    {
                        textSelectionEpoch++
                        immersiveChrome = true
                    }
                } else {
                    null
                },
            )
            }
        }

        // 本项目：沉浸模式——把立绘背景再铺满一层盖住整页（顶栏/输入栏都在它下面）
        if (immersiveChrome) {
            Box(modifier = Modifier.fillMaxSize()) {
                CharacterArtBackground(
                    setting = setting,
                    conversation = conversation,
                    modifier = Modifier.fillMaxSize(),
                    generating = false,
                    listState = chatListState,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            textSelectionEpoch++
                            immersiveChrome = false
                        },
                )
            }
        }

        RikkaConfirmDialog(
            show = showDeleteConfirm,
            title = stringResource(R.string.confirm_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    vm.deleteConversation(conversation).join()
                    // IM 模式删完回到会话列表，经典模式开一个新会话
                    if (imMode) navController.popBackStack() else navigateToChatPage(navController)
                }
            },
            onDismiss = { showDeleteConfirm = false },
            text = { Text(stringResource(R.string.chat_page_delete_conversation_confirm)) },
        )

        forkingMessageId?.let { messageId ->
            ForkConversationDialog(
                onDismiss = { forkingMessageId = null },
                onFork = { fromLastCheckpoint ->
                    forkingMessageId = null
                    forkAt(messageId, fromLastCheckpoint)
                },
            )
        }

        if (showFilesSheet) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                chatModel = currentChatModel,
                vm = vm,
                attachmentPickerActions = attachmentPickerActions,
                onStartVoiceMode = onStartVoiceMode,
                onDismiss = { showFilesSheet = false },
            )
        }

        // 本项目：剧情助手面板（小剧场 / 剧情助手 / 工坊）
        // 宿主容器：下面这两个 SheetOverlay 的父级就是这个 Surface 内部的 Box（material3 的
        // Surface 是 Box(propagateMinConstraints = true)），它们在 Scaffold 之后、与 Scaffold
        // 同级，所以 fillMaxSize 的蒙版能盖住整页；不要挪进 bottomBar/topBar 的槽位里。
        if (showOracleSheet) {
            me.rerere.rikkahub.ui.components.message.OracleSheet(
                vm = oracleVm,
                onOpenAssistantPrompt = {
                    showOracleSheet = false
                    navController.navigate(
                        me.rerere.rikkahub.Screen.AssistantPrompt(assistant.id.toString())
                    )
                },
                onDismiss = { showOracleSheet = false },
            )
        }

        // 本项目：节拍列表独立弹层（输入框上方的状态条点开；空列表时可新增节拍、去参谋或故事大纲）
        if (showBeatPlanSheet) {
            me.rerere.rikkahub.ui.components.message.BeatPlanSheet(
                plan = beatPlan,
                outline = storyOutline,
                onDismiss = { showBeatPlanSheet = false },
                onJump = oracleVm::jumpToBeat,
                onMoveBeat = oracleVm::moveBeat,
                onAddBeat = oracleVm::addBeat,
                onUpdateBeat = oracleVm::updateBeat,
                onRemoveBeat = oracleVm::removeBeat,
                onIntensity = oracleVm::setIntensity,
                onOpenAdvisor = {
                    showBeatPlanSheet = false
                    oracleVm.loadAdvisorHistory()
                    oracleVm.loadOutline()
                    showAdvisor = true
                },
                onOpenOutline = {
                    showBeatPlanSheet = false
                    oracleVm.loadOutline()
                    oracleVm.loadOutlineAdvisorHistory()
                    outlineReturnTo = "beat_plan"
                    showOutlineSheet = true
                },
            )
        }

        // 本项目：故事大纲独立弹层（核心梗 + 长按拖动排序情节列表 + 大纲参谋）
        if (showOutlineSheet) {
            me.rerere.rikkahub.ui.components.message.OutlineSheet(
                vm = oracleVm,
                onDismiss = {
                    val back = outlineReturnTo
                    outlineReturnTo = ""
                    showOutlineSheet = false
                    when (back) {
                        "beat_plan" -> showBeatPlanSheet = true
                        "advisor" -> showAdvisor = true
                    }
                },
                onOpenBeatAdvisor = {
                    outlineReturnTo = ""
                    showOutlineSheet = false
                    oracleVm.loadAdvisorHistory()
                    showAdvisor = true
                },
                onOpenAssistantPrompt = {
                    outlineReturnTo = ""
                    showOutlineSheet = false
                    navController.navigate(
                        me.rerere.rikkahub.Screen.AssistantPrompt(assistant.id.toString())
                    )
                },
            )
        }

        // 本项目：剧情参谋独立弹层（顶部可直接切换当前大纲情节及一键「下一个」）
        if (showAdvisor) {
            me.rerere.rikkahub.ui.components.message.AdvisorSheet(
                vm = oracleVm,
                // 参谋是从节拍列表进来的：收掉它就回节拍列表
                onDismiss = {
                    showAdvisor = false
                    showBeatPlanSheet = true
                },
                onOpenBeatPlan = { showBeatPlanSheet = true },
                onOpenOutline = {
                    showAdvisor = false
                    oracleVm.loadOutline()
                    oracleVm.loadOutlineAdvisorHistory()
                    outlineReturnTo = "advisor"
                    showOutlineSheet = true
                },
                onOpenAssistantPrompt = {
                    showAdvisor = false
                    navController.navigate(
                        me.rerere.rikkahub.Screen.AssistantPrompt(assistant.id.toString())
                    )
                },
            )
        }

        // 本项目：手动二次生成重写建议弹窗（留空按默认逻辑，填写则纳入用户建议）
        manualRewriteTargetId?.let { targetId ->
            me.rerere.rikkahub.ui.components.message.ManualAutoRewriteDialog(
                onDismiss = { manualRewriteTargetId = null },
                onConfirm = { suggestion ->
                    manualRewriteTargetId = null
                    vm.autoRewriteAtMessage(targetId, suggestion)
                },
            )
        }

        // 本项目：AI校正 / 手动校正——气泡长按划选哪条就改哪条；没指定则是最后一条助手回复
        val fixTarget = me.rerere.rikkahub.ui.components.message.SelectionFixRequest
            .resolve(conversation.currentMessages)
        if (showSelectionFix && fixTarget != null) {
            me.rerere.rikkahub.ui.components.message.SelectionFixSheet(
                vm = oracleVm,
                messageId = fixTarget.id,
                rawText = fixTarget.parts
                    .filterIsInstance<me.rerere.ai.ui.UIMessagePart.Text>()
                    .joinToString("") { it.text },
                initialSelection = me.rerere.rikkahub.ui.components.message.SelectionFixRequest.initialSelection,
                mode = me.rerere.rikkahub.ui.components.message.SelectionFixRequest.mode,
                sessionId = me.rerere.rikkahub.ui.components.message.SelectionFixRequest.sessionId,
                onDismiss = {
                    showSelectionFix = false
                    oracleVm.resetFix()
                },
            )
        }
    }
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    chatModel: Model?,
    vm: ChatVM,
    attachmentPickerActions: ChatAttachmentPickerActions,
    onStartVoiceMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showCompressDialog by remember { mutableStateOf(false) }

    fun dismissAll() {
        showCompressDialog = false
        onDismiss()
    }

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            mcpManager = vm.mcpManager,
            onCompressContext = vm::handleCompressContext,
            onUpdateAssistant = vm::updateAssistant,
            onUpdateWorkspaceCwd = vm::updateWorkspaceCwd,
            onUpdateSearchMode = { mode ->
                vm.updateSearch(
                    enableWebSearch = mode == SearchMode.LOCAL,
                    builtInSearch = mode == SearchMode.BUILT_IN,
                )
            },
            onUpdateSearchService = { index ->
                vm.updateSettings { it.copy(searchServiceSelected = index) }
            },
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
            onTakePic = attachmentPickerActions.onTakePicture,
            onPickImage = attachmentPickerActions.onPickImage,
            onPickVideo = attachmentPickerActions.onPickVideo,
            onPickAudio = attachmentPickerActions.onPickAudio,
            onPickFile = attachmentPickerActions.onPickFile,
            onSketch = attachmentPickerActions.onSketch,
            onStartVoiceMode = if (
                setting.getSelectedASRProvider()?.supportsServerVadVoiceMode == true &&
                voiceState.phase == VoicePhase.Off
            ) {
                {
                    dismissAll()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else null,
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    assistant: Assistant,
    chatModel: Model?,
    conversation: Conversation,
    drawerState: DrawerState,
    bigScreen: Boolean,
    onBack: (() -> Unit)?,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    onNewChat: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onUpdateTitle: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            if (onBack != null) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(HugeIcons.ArrowLeft01, stringResource(R.string.back))
                    }
                }
            } else if (!bigScreen) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(
                        onClick = {
                            scope.launch { drawerState.open() }
                        }
                    ) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.chat_page_open_conversation_list))
                    }
                }
            }
        },
        title = {
            val editTitleWarning = stringResource(R.string.chat_page_edit_title_warning)
            Surface(
                onClick = {
                    if (conversation.messageNodes.isNotEmpty()) {
                        titleState.open(conversation.title)
                    } else {
                        toaster.show(editTitleWarning, type = ToastType.Warning)
                    }
                },
                color = Color.Transparent,
            ) {
                Column {
                    val provider = chatModel?.findProvider(providers = settings.providers, checkOverwrite = false)
                    Text(
                        text = conversation.title.ifBlank { stringResource(R.string.chat_page_new_chat) },
                        maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chatModel != null && provider != null) {
                        Text(
                            text = "${assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }} / ${chatModel.displayName} (${provider.name})",
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            color = LocalContentColor.current.copy(0.65f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                            )
                        )
                    }
                }
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                IconButton(
                    onClick = {
                        onNewChat()
                    }
                ) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_conversation))
                }
                ChatPageMenu(
                    enabled = conversation.messageNodes.isNotEmpty(),
                    onShowOverview = onShowOverview,
                    onExport = onExport,
                    onDelete = onDelete,
                )
            }
        },
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}

// 顶栏右侧的会话菜单；空对话没有内容可概览、导出或删除，菜单项全部置灰
@Composable
private fun ChatPageMenu(
    enabled: Boolean,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun MenuItem(
        text: String,
        icon: ImageVector,
        index: Int,
        count: Int,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(text) },
            onClick = {
                expanded = false
                onClick()
            },
            shape = MenuDefaults.itemShape(index = index, count = count).shape,
            leadingIcon = { Icon(icon, contentDescription = null) },
            enabled = enabled,
            colors = if (destructive) {
                val errorColor = MaterialTheme.colorScheme.error
                MenuDefaults.itemColors(textColor = errorColor, leadingIconColor = errorColor)
            } else {
                MenuDefaults.itemColors()
            },
        )
    }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(HugeIcons.MoreVertical, stringResource(R.string.more_options))
        }
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 2)) {
                MenuItem(
                    text = stringResource(R.string.chat_page_conversation_map),
                    icon = HugeIcons.LeftToRightListBullet,
                    index = 0,
                    count = 2,
                    onClick = onShowOverview,
                )
                MenuItem(
                    text = stringResource(R.string.export_title),
                    icon = HugeIcons.Share04,
                    index = 1,
                    count = 2,
                    onClick = onExport,
                )
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 1, count = 2)) {
                MenuItem(
                    text = stringResource(R.string.delete),
                    icon = HugeIcons.Delete01,
                    index = 0,
                    count = 1,
                    destructive = true,
                    onClick = onDelete,
                )
            }
        }
    }
}
