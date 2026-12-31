package me.rerere.rikkahub.di

import android.content.Context
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.OracleService
import me.rerere.rikkahub.data.ai.context.ManualContextCompressor
import me.rerere.rikkahub.data.ai.context.RollingContextManager
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.local.LocalTools
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.DocumentReader
import me.rerere.rikkahub.data.memory.HistoryFragmentService
import me.rerere.rikkahub.data.memory.createJiebaTermTokenizer
import me.rerere.rikkahub.data.memory.createJiebaTokenizer
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.service.ChatFloatingTracker
import me.rerere.rikkahub.service.ChatNotificationManager
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.MediaCreationService
import me.rerere.rikkahub.ui.floating.ChatFloatingWindows
import me.rerere.rikkahub.ui.pages.extensions.workspace.WorkspaceTerminalSessionManager
import me.rerere.rikkahub.utils.EmojiData
import me.rerere.rikkahub.utils.EmojiUtils
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.SoundEffectPlayer
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.web.WebServerManager
import me.rerere.tts.provider.TTSManager
import org.koin.dsl.module

val appModule = module {
    single<Json> { JsonInstant }

    single {
        AppEventBus()
    }

    single {
        PhoneUseManager()
    }

    single {
        LocalTools(get(), get(), get(), get(), get(), get())
    }

    single {
        UpdateChecker(
            client = get(),
            appScope = get(),
        )
    }

    single {
        AppScope()
    }

    single<EmojiData> {
        EmojiUtils.loadEmoji(get())
    }

    single {
        TTSManager(get())
    }

    single {
        SoundEffectPlayer(get())
    }

    single {
        WorkspaceTerminalSessionManager(get(), get(), get(), get())
    }

    // 生成通知与业务解耦：ChatService 只发事件，通知由这里消费；
    // createdAtStart 保证进程启动即订阅，否则后台生成的事件会因无订阅者而丢失
    single(createdAtStart = true) {
        ChatNotificationManager(
            context = get(),
            appScope = get(),
            eventBus = get(),
            settingsStore = get(),
        )
    }

    // ChatService 只在后台才用到，延迟创建
    single {
        ChatFloatingTracker(
            appScope = get(),
            lazyChatService = lazy { get() },
            settingsStore = get(),
        )
    }

    // 同上，进程启动即开始监听前后台切换
    single(createdAtStart = true) {
        ChatFloatingWindows(
            context = get(),
            appScope = get(),
            tracker = get(),
            phoneUseManager = get(),
            lazyChatService = lazy { get() },
        )
    }

    single { DocumentReader(cacheDir = get<Context>().cacheDir) }

    single {
        ChatToolFactory(
            context = get(),
            memoryRepository = get(),
            conversationRepository = get(),
            localTools = get(),
            mcpManager = get(),
            skillManager = get(),
            workspaceRepository = get(),
            backgroundShellManager = get(),
            documentReader = get(),
        )
    }

    single {
        BackgroundShellManager(
            context = get(),
            workspaceRepository = get(),
        )
    }

    single {
        ChatRequestFactory(
            context = get(),
            providerManager = get(),
            usageRecorder = get(),
            chatToolFactory = get(),
            memoryRepository = get(),
            templateTransformer = get(),
            workspaceRepository = get(),
            documentReader = get(),
            rollingContext = get(),
            beatPlanRepository = get(),
        )
    }

    // 本项目：按对话的滚动压缩（摘要生成 / 注入 / 续压）
    single {
        RollingContextManager(
            context = get(),
            repository = get(),
            providerManager = get(),
            usageRecorder = get(),
            historyRecall = get(),
            // 压缩跑几十秒，落库前要按「此刻的最新消息」再对账一次；ChatService 此刻还没建好，延迟取
            latestMessages = { conversationId ->
                get<ChatService>().getConversation(conversationId)?.currentMessages.orEmpty()
            },
        )
    }

    // 本项目：滚动压缩原文召回（碎片级索引 + 三通道 W-RRF 融合 + 可选 rerank 精排）。
    // 源仓库：`HistoryFragmentService`（data/memory），DAO 在 DataSourceModule、仓库在 RepositoryModule
    single {
        HistoryFragmentService(
            repository = get(),
            gateway = get(),
            jiebaTokenizer = createJiebaTokenizer(get()),
            jiebaTermTokenizer = createJiebaTermTokenizer(get()),
        )
    }

    // 本项目：手动压缩上下文（用户主动触发一次滚动压缩；与自动压缩共用 RollingContextManager.compact）
    single {
        ManualContextCompressor(
            context = get(),
            chatService = get(),
            settingsStore = get(),
            requestFactory = get(),
            rollingContext = get(),
            scope = get(),
        )
    }

    // 本项目：剧情助手系（设定摘要 / 小剧场 / 问剧情 / 参谋 / 工坊 / 选段校正）
    single {
        OracleService(
            context = get(),
            settingsStore = get(),
            providerManager = get(),
            usageRecorder = get(),
            conversationRepository = get(),
            rollingContextRepository = get(),
            beatPlanRepository = get(),
            // 会话可能还只在内存里（新对话未落库），剧情助手三个功能都靠这一步兜底
            inMemoryConversation = { id -> get<ChatService>().getConversation(id) },
            appEventBus = get(),

        )
    }

    single {
        ChatService(
            context = get(),
            appScope = get(),
            appEventBus = get(),
            settingsStore = get(),
            conversationRepo = get(),
            requestFactory = get(),
            memoryConsolidationScheduler = get(),
            translationHandler = get(),
            metaGenerator = get(),
            toolApprovalReviewer = get(),
            mcpManager = get(),
            filesManager = get(),
            folderRepository = get(),
            backgroundShellManager = get(),
            // 本项目：落拍感应要把汇报写回拍列表（OracleService → beatPlanRepository，不反向依赖 ChatService）
            oracleService = get(),
            draftStore = get(),
        )
    }

    single {
        MediaCreationService(
            context = get(),
            appScope = get(),
            settingsStore = get(),
            repository = get(),
            manager = get(),
            remoteFileStore = get(),
            okHttpClient = get(),
        )
    }

    single {
        WebServerManager(
            context = get(),
            appScope = get(),
            chatService = get(),
            conversationRepo = get(),
            folderRepo = get(),
            settingsStore = get(),
            filesManager = get()
        )
    }
}
