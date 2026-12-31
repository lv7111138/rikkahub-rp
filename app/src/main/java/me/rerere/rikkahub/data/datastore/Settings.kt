package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ChatGPTRegistration
import me.rerere.ai.provider.ProviderSetting
import me.rerere.asr.ASRProviderSetting
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.rikkahub.data.ai.context.DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_COMPRESS_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_OCR_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_SUGGESTION_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TITLE_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TRANSLATION_PROMPT
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.PresetThemes
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import me.rerere.tts.provider.TTSProviderSetting
import kotlin.uuid.Uuid

@Serializable
data class Settings(
    @Transient
    val init: Boolean = false,
    val dynamicColor: Boolean = true,
    val themeId: String = PresetThemes[0].id,
    val customThemes: List<CustomTheme> = emptyList(),
    val developerMode: Boolean = false,
    val displaySetting: DisplaySetting = DisplaySetting(),
    val networkSetting: NetworkSetting = NetworkSetting(),
    val favoriteModels: List<Uuid> = emptyList(),
    val chatModelId: Uuid = Uuid.random(),
    val fastModelId: Uuid = Uuid.random(),
    val fastModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    // 记忆整理用的模型，没设置时用快速模型
    val memoryModelId: Uuid? = null,

    /**
     * 本项目：剧情助手系的「推进模型」（拍列表起草 / 小剧场 / 参谋 / 问剧情 / 选段校正 / 设定摘要）。
     *
     * 留空 = 跟随快速模型（[fastModelId]）；快速模型也未设置时直接报错，不降级到聊天模型。
     * 来源：扩展规范 `Settings.advanceModelId`。
     */
    val advanceModelId: Uuid? = null,

    /**
     * 本项目：小剧场「朋友圈」与「论坛」共用的单独模型。
     *
     * 留空 = 跟随辅助模型（[advanceModelId]；若辅助模型也留空则继续跟随快速模型）。
     */
    val dramaSocialModelId: Uuid? = null,

    /**
     * 本项目：剧情助手系的「设定摘要」（全局兜底）。
     *
     * 助手自己填了 `Assistant.advanceContextSnippet` 就只用助手那份；助手没填时用这段——
     * 老数据把摘要留在全局字段里，这是给它们的回退路径。填了它就**只送这段**，
     * 不再送整份系统提示词——后者动辄几万字，既贵又会把写作技巧/输出格式的契约带进来，
     * 和剧情辅助系的 JSON 要求打架。
     * 来源：扩展规范 `Settings.advanceContextSnippet`（`Settings.kt:62-67`）。
     */
    val advanceContextSnippet: String = "",
    val memoryModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    // ---- 本项目：向量检索 / 精排模型（只能在设置页选对应类型的模型；留空 = 嵌入跟随当前提供商、精排关闭）----
    val vectorStorageModelId: Uuid? = null,
    val rerankModelId: Uuid? = null,
    // ---- 本项目：向量检索（源：扩展规范 `Settings.kt:133-137`，官方 Vector Storage 同款旋钮）----
    // 总开关：关着就不索引、不召回（`RollingContextManager` 的两条路径都先看它）
    val vectorStorageEnabled: Boolean = false,
    // 相似度阈值：召回语义准入底线，与「世界书向量激活」共用同一个旋钮（官方默认 0.25）
    val vectorStorageThreshold: Float = 0.25f,
    // 查询取最近 N 条非系统消息（官方默认 2；用户常只输入"继续"，需要上一条回复补语境）
    val vectorStorageScanDepth: Int = 2,
    val imageGenerationModelId: Uuid = Uuid.random(),
    val enableAutoTitle: Boolean = true,
    val enableToolAutoApproval: Boolean = true, // 需要审批的工具调用先由快速模型审核, 放行的直接执行
    val titlePrompt: String = DEFAULT_TITLE_PROMPT,
    val translateModeId: Uuid = Uuid.random(),
    val translatePrompt: String = DEFAULT_TRANSLATION_PROMPT,
    val translateThinkingBudget: Int = 0,
    // 翻译页的目标语言，存 BCP 47 语言标签
    val translateTargetLanguage: String = "zh-CN",
    val enableSuggestion: Boolean = true,
    val suggestionPrompt: String = DEFAULT_SUGGESTION_PROMPT,
    // 回复结束后上下文占用达到聊天模型上下文窗口的 autoCompressThreshold 时自动压缩历史
    // 本项目：默认保持关闭（不合入上游默认开启自动压缩的改动）
    val enableAutoCompress: Boolean = false,
    val autoCompressThreshold: Float = 0.8f,
    val ocrModelId: Uuid = Uuid.random(),
    val ocrPrompt: String = DEFAULT_OCR_PROMPT,

    /**
     * 本项目：滚动压缩摘要用的模型与提示词（来源：扩展规范 `Settings.compressModelId` /
     * `compressPrompt`，DataStore key 名也照抄 `compress_model` / `compress_prompt`）。
     *
     * [compressModelId] 留空 = 回落到该对话的聊天模型（老用户升级后行为不变）；
     * [compressPrompt] 是用户可改的四栏档案提示词，支持 `{locale}` `{target_tokens}`
     * `{additional_context}` `{content}` 四个占位符。
     */
    val compressModelId: Uuid? = null,
    val compressPrompt: String = DEFAULT_COMPRESS_PROMPT,
    val assistantId: Uuid = DEFAULT_ASSISTANT_ID,
    val providers: List<ProviderSetting> = DEFAULT_PROVIDERS,
    // 这台设备用过的 ChatGPT 客户端注册，最近用的在最后。不跟着提供商删除，否则重新添加后又要注册一个
    val chatGPTRegistrations: List<ChatGPTRegistration> = emptyList(),
    val assistants: List<Assistant> = DEFAULT_ASSISTANTS,
    val assistantTags: List<Tag> = emptyList(),
    val searchServices: List<SearchServiceOptions> = listOf(SearchServiceOptions.DEFAULT),
    val searchCommonOptions: SearchCommonOptions = SearchCommonOptions(),
    val searchServiceSelected: Int = 0,
    val mcpServers: List<McpServerConfig> = emptyList(),
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val s3Config: S3Config = S3Config(),
    // RemoteFileStore 上传临时素材用的桶，和备份的 s3Config 互不影响；items 字段在这里不使用
    val uploadS3Config: S3Config = S3Config(),
    val mediaGenerationProviders: List<MediaGenerationProviderSetting> = emptyList(),
    val ttsProviders: List<TTSProviderSetting> = DEFAULT_TTS_PROVIDERS,
    val selectedTTSProviderId: Uuid = DEFAULT_SYSTEM_TTS_ID,
    val defaultTTSPlaybackSpeed: Float = 1.0f,
    val asrProviders: List<ASRProviderSetting> = emptyList(),
    val selectedASRProviderId: Uuid? = null,
    val modeInjections: List<PromptInjection.ModeInjection> = DEFAULT_MODE_INJECTIONS,
    val lorebooks: List<Lorebook> = emptyList(),
    // ---- 本项目：全局世界书参数（源：扩展规范 `Settings.kt:116-132`，官方 `world_info_*`）----
    // 消费方只有一个：`data/ai/transformers/PromptInjectionTransformer`——`Settings.toWorldInfoRuntime()`
    // 把这些值一次性取成快照，再喂给 `collectInjections` 的同名参数。
    // 默认值必须与 `WorldInfoRuntimeDefaults` 的常量逐项相等：一边是"设置默认值"，一边是
    // "函数默认参数值"，不相等就会出现"用户没改过设置、但两条调用路径行为不同"的怪现象
    // （`WorldInfoSettingsTest` 守着这条不变量）。
    // 预算 `world_info_budget` 官方按上下文百分比、默认 25；源仓库因为不再按预算裁剪条目
    // 改成 100（见 `collectInjections` 里「不再按预算裁剪」那段），这里跟随源仓库。
    val worldInfoBudget: Int = 100,
    // 预算的绝对 token 上限（0 = 不限制）
    val worldInfoBudgetCap: Int = 0,
    // 最少激活条数（0 = 关闭，官方 min_activations）
    val worldInfoMinActivations: Int = 0,
    // min_activations 递增扫描的深度上限（0 = 不限制）
    val worldInfoMinActivationsDepthMax: Int = 0,
    // 递归扫描开关（官方 world_info_recursive）
    val worldInfoRecursive: Boolean = false,
    // 递归扫描轮数上限（0 = 不限制）
    val worldInfoMaxRecursionSteps: Int = 0,
    // 条目没写 scanDepth 时的全局扫描深度（官方默认 2）
    val worldInfoDepth: Int = 2,
    // 角色卡内嵌书与全局书的排序策略：0 = 混排 1 = 角色卡优先 2 = 全局优先
    val worldInfoCharacterStrategy: Int = 1,
    // 预算溢出时提示（配合 worldInfoBudgetCap 才有意义）
    val worldInfoOverflowAlert: Boolean = false,
    // 分组按匹配关键词数评分的全局默认（官方 world_info_use_group_scoring）
    val worldInfoUseGroupScoring: Boolean = false,
    val quickMessages: List<QuickMessage> = emptyList(),
    // 宏引擎全局变量（跨对话持久）：{{setglobalvar::x::1}} 写这里
    val macroGlobalVariables: Map<String, String> = emptyMap(),
    // 宏引擎会话变量（conversationId → 变量）：{{setvar::x::1}} 写这里
    val macroChatVariables: Map<String, Map<String, String>> = emptyMap(),
    val webServerEnabled: Boolean = false,
    val webServerPort: Int = 8080,
    val webServerJwtEnabled: Boolean = false,
    val webServerAccessPassword: String = "",
    val webServerLocalhostOnly: Boolean = false,
    val backupReminderConfig: BackupReminderConfig = BackupReminderConfig(),
    val sponsorAlertDismissedAt: Int = 0,
) {
    companion object {
        // 构造一个用于初始化的settings, 但它不能用于保存，防止使用初始值存储
        fun dummy() = Settings(init = true)
    }
}

@Serializable
data class NetworkSetting(
    val userAgent: String = "",
    val proxyUrl: String = "",
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val enableAutoRetry: Boolean = true,
)

@Serializable
enum class ChatFontFamily {
    @SerialName("default")
    DEFAULT,

    @SerialName("serif")
    SERIF,

    @SerialName("monospace")
    MONOSPACE,

    @SerialName("custom")
    CUSTOM,
}

// 发送消息后聊天列表怎么滚
@Serializable
enum class ChatScrollMode {
    // 用户消息停在顶部，回复在下方展开
    @SerialName("pin_message")
    PIN_MESSAGE,

    // 滚到底部并跟随回复输出
    @SerialName("follow_reply")
    FOLLOW_REPLY,
}

@Serializable
enum class BackgroundEffectType {
    @SerialName("blur")
    BLUR,

    @SerialName("glass")
    GLASS,
}

@Serializable
enum class ConversationSortOrder {
    @SerialName("update_time")
    UPDATE_TIME,

    @SerialName("create_time")
    CREATE_TIME,
}

@Serializable
enum class ChainOfThoughtStyle {
    // 卡片包裹，步骤之间用时间线串起来
    @SerialName("card")
    CARD,

    // 无容器，步骤以图标 + 文字平铺在消息流里
    @SerialName("text")
    TEXT,
}

@Serializable
data class DisplaySetting(
    val userAvatar: Avatar = Avatar.Dummy,
    val userNickname: String = "",
    val showUserAvatar: Boolean = true,
    val showAssistantBubble: Boolean = true,
    val splitAssistantBubbleByParagraph: Boolean = false,
    val bubbleOpacity: Float = 0.8f,
    val showModelIcon: Boolean = true,
    val showModelName: Boolean = true,
    val showDateTimeInMessage: Boolean = false,
    val showTokenUsage: Boolean = true,
    val showThinkingContent: Boolean = true,
    val autoCloseThinking: Boolean = true,
    val chainOfThoughtStyle: ChainOfThoughtStyle = ChainOfThoughtStyle.CARD,
    val updateCheckDisabledUntilEpochMillis: Long = 0L,
    val showMessageJumper: Boolean = true,
    val messageJumperOnLeft: Boolean = false,
    val fontSizeRatio: Float = 1.0f,
    val enableMessageGenerationHapticEffect: Boolean = false,
    val skipCropImage: Boolean = true,
    val enableNotificationOnMessageGeneration: Boolean = false,
    val enableLiveUpdateNotification: Boolean = false,
    val enableFloatingChatWindow: Boolean = false,
    val codeBlockAutoWrap: Boolean = false,
    val codeBlockAutoCollapse: Boolean = false,
    val showLineNumbers: Boolean = false,
    val ttsOnlyReadQuoted: Boolean = false,
    val ttsOnlyReadOutsideBrackets: Boolean = false,
    val autoPlayTTSAfterGeneration: Boolean = false,
    val voiceModeListenWhileReplying: Boolean = true,
    val pasteLongTextAsFile: Boolean = false,
    val pasteLongTextThreshold: Int = 1000,
    val sendOnEnter: Boolean = false,
    val chatScrollMode: ChatScrollMode = ChatScrollMode.FOLLOW_REPLY,
    val swipeToConversationMap: Boolean = true,
    val enableLatexRendering: Boolean = true,
    val enableQuoteHighlight: Boolean = false,
    val enableBlurEffect: Boolean = false,
    val backgroundEffectType: BackgroundEffectType = BackgroundEffectType.BLUR,
    val chatFontFamily: ChatFontFamily = ChatFontFamily.DEFAULT,
    val chatCustomFontPath: String = "",
    val chatCustomFontName: String = "",
    val enableVolumeKeyScroll: Boolean = false,
    val volumeKeyScrollRatio: Float = 1.0f,
    val conversationSortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
    // ---- 自定义：文本着色（引号对白 / 括号旁白 / 斜体心理），颜色为空串表示跟随默认值 ----
    val textColorEnabled: Boolean = true,
    val quoteColor: String = "",
    val bracketColor: String = "",
    val italicsColor: String = "",
    // ---- 自定义：聊天页列表顶部渐隐开关（默认关 = 旧版观感：消息停在标题栏下沿） ----
    // 与扩展规范 `enableChatTopFade` 默认 false 对齐。老数据只要写过设置就已经落盘了
    // （JsonInstant 是 encodeDefaults = true），因此这里改默认值只影响新装用户与从未写过设置的用户。
    val chatTopFadeEnabled: Boolean = false,
    // ---- 本项目：按对话的滚动压缩上下文（摘要拼在最后一条用户消息尾部，前缀缓存不受影响）----
    val enableRollingContextSummary: Boolean = true,
    // 触发阈值（token）：0 表示用默认值；设置页按 4K 一档调
    val rollingContextThresholdTokens: Int = DEFAULT_ROLLING_CONTEXT_THRESHOLD_TOKENS,
    // 向量召回的开关/条数不再放这里：改为顶层 `vectorStorageEnabled`（+ 固定预算三连），
    // 「本地哈希向量」这条来源按用户要求整个删掉，旧字段 enableVectorRecall/vectorRecallTopK/
    // vectorEmbeddingMode 随之删除（源 Settings.kt:133-137 的口径）。
)

@Serializable
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val path: String = "rikkahub_backups",
    val items: List<BackupItem> = listOf(
        BackupItem.DATABASE,
        BackupItem.FILES
    ),
) {
    @Serializable
    enum class BackupItem {
        DATABASE,
        FILES,
    }
}

@Serializable
data class BackupReminderConfig(
    val enabled: Boolean = false,
    val intervalDays: Int = 7,
    val lastBackupTime: Long = 0L,
)
