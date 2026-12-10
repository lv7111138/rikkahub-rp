package me.rerere.rikkahub.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/**
 * 酒馆角色卡结构化数据。
 *
 * 逐字段移植自源仓库 `SillyTavern 兼容规范`（只读参照，
 * 酒馆 V2/V3 卡片字段规范）：
 * - `app/src/main/java/me/rerere/rikkahub/data/model/TavernCard.kt`（113 → upstream 114 行，多了 `outletName`）
 *
 * 与源仓库的差别只有一处：`extensions` 等字段的注释是照抄的，字段名/默认值/顺序完全一致，
 * 这样两边写出的 JSON 可以互换。**没有**新增源仓库不存在的字段。
 */
@Serializable
data class TavernCharacterData(
    val spec: String = "", // "chara_card_v2" or "chara_card_v3"
    val specVersion: String = "", // e.g. "3.0"
    val name: String = "",
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMessage: String = "", // 开场白
    val alternateGreetings: List<String> = emptyList(), // 备选开场白
    val mesExample: String = "", // 示例对话
    val systemPrompt: String = "", // 系统提示词（角色卡原始system_prompt）
    val creator: String = "", // 作者
    val creatorNotes: String = "", // 作者备注
    val characterVersion: String = "", // 角色版本
    val tags: List<String> = emptyList(), // 文本标签
    val postHistoryInstructions: String = "", // 历史后指令
    val extensions: Map<String, String> = emptyMap(), // V3 扩展字段
    val extensionsRaw: String = "", // V3 扩展字段原始 JSON（无损保留，导出时原样带回）
    val assets: List<TavernAsset> = emptyList(), // V3 资源引用
    val groupOnlyGreetings: List<String> = emptyList(), // 群聊专用开场白
    // V3 高级字段（官方 spec，导入解析、导出原样写回）
    val nickname: String = "", // 角色别名（{{char}} 占位符替换用）
    val creatorNotesMultilingual: String = "", // 多语言作者备注原始 JSON（无损保留）
    val source: List<String> = emptyList(), // 来源引用 URL/ID 列表
    val creationDate: String = "", // 创建时间戳原始 JSON 文本（数字/字符串原样带回）
    val modificationDate: String = "", // 修改时间戳原始 JSON 文本
    // 官方深度提示（extensions.depth_prompt）：按指定深度/角色注入对话
    val depthPrompt: String = "", // depth_prompt.prompt 文本
    val depthPromptDepth: Int = 4, // depth_prompt.depth（官方默认 4）
    val depthPromptRole: String = "system", // depth_prompt.role（官方默认 system）
    // 内嵌世界书
    val embeddedBook: TavernEmbeddedBook? = null,
)

@Serializable
data class TavernAsset(
    val type: String = "", // "image", "audio", etc.
    val name: String = "",
    val uri: String = "", // asset URI
    val ext: String = "", // file extension
)

/**
 * 内嵌世界书（character_book）
 * 对齐酒馆 V2/V3 world book 格式
 */
@Serializable
data class TavernEmbeddedBook(
    val name: String = "",
    val description: String = "",
    val extensions: Map<String, String> = emptyMap(),
    val extensionsRaw: String = "", // 顶层 extensions 原始 JSON（无损保留，导出优先）
    val entries: List<TavernBookEntry> = emptyList(),
)

@Serializable
data class TavernBookEntry(
    val id: Int = 0,
    val keys: List<String> = emptyList(),
    val secondaryKeys: List<String> = emptyList(),
    val comment: String = "",
    val content: String = "",
    val constant: Boolean = false,
    val selective: Boolean = false,
    val selectiveLogic: Int = 0, // 官方 world_info_logic: 0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL
    val group: String = "",
    val position: Int = 1, // 官方枚举: 0=before_char 1=after_char 2=ANTop 3=ANBottom 4=atDepth 5=EMTop 6=EMBottom 7=outlet
    val priority: Int = 100, // order/priority，官方降序注入（order 大的先）
    val disable: Boolean = false,
    val caseSensitive: Boolean = false,
    val matchWholeWords: Boolean = false, // 整词匹配（酒馆 extensions.match_whole_words）
    val useRegex: Boolean = false,
    val probability: Int = 100, // 0-100, 触发概率
    val sticky: Int = 0, // 激活后持续保留N轮（0=不粘）
    val cooldown: Int = 0, // 冷却轮数
    val depth: Int = 4, // @D 模式插入深度
    val scanDepth: Int? = null, // 扫描最近N条消息；null = 用全局默认（官方 world_info_depth=2）
    val role: String = "system", // system/user/assistant（JSON兼容数字和字符串）
    val groupWeight: Int = 100, // 同组权重（随机选择时使用）
    val groupOverride: Boolean = false, // 是否覆盖同组其他条目
    val delay: Int = 0, // 延迟激活轮数（0=立即，酒馆 extensions.delay）
    val excludeRecursion: Boolean = false, // 内容不参与递归扫描（酒馆 extensions.exclude_recursion）
    val preventRecursion: Boolean = false, // 禁止被递归触发（酒馆 extensions.prevent_recursion）
    // 官方 extensions.delay_until_recursion：true 或数字层级（1/2/3…）；0=关闭
    @Serializable(with = DelayUntilRecursionSerializer::class)
    val delayUntilRecursion: Int = 0,
    val useProbability: Boolean = false, // 是否启用概率过滤（酒馆默认false）
    val inclusionGroup: String = "", // 本地遗留字段（官方无此字段；官方分组用顶层 group 逗号分隔）
    val useGroupScoring: Boolean = false, // 酒馆 extensions.use_group_scoring
    val groupPriority: Boolean = false, // 本地遗留字段（官方无此字段；官方优先用 group_override）
    val automationId: String = "", // 酒馆 extensions.automation_id
    val displayIndex: Int = 0, // 酒馆 display_index
    val displayPosition: Int = 0, // 酒馆 display_position
    val triggers: List<String> = emptyList(), // 酒馆 triggers
    val extensionsRaw: String = "", // 条目 extensions 原始 JSON（无损保留，导出优先）
    // 酒馆 match_* 扫描开关（默认 false = 只扫聊天，与官方一致）
    val matchPersonaDescription: Boolean = false, // extensions.match_persona_description
    val matchCharacterDescription: Boolean = false, // extensions.match_character_description
    val matchCharacterPersonality: Boolean = false, // extensions.match_character_personality
    val matchCharacterDepthPrompt: Boolean = false, // extensions.match_character_depth_prompt
    val matchScenario: Boolean = false, // extensions.match_scenario
    val matchCreatorNotes: Boolean = false, // extensions.match_creator_notes
    val ignoreBudget: Boolean = false, // extensions.ignore_budget（跳过预算上限）
    val outletName: String = "", // extensions.outlet_name（position=7 时被 {{outlet::name}} 展开）
    // 酒馆 vectorized：条目靠向量检索激活（本仓库暂无嵌入检索链路，字段先无损保留）
    val vectorized: Boolean = false,
)

/**
 * 官方 extensions.delay_until_recursion 序列化：接受 true/false、数字层级（1/2/3…）与字符串，
 * 统一存成 Int（0=关闭，N=第 N 级）。
 *
 * 移植自源仓库 `data/model/Assistant.kt`（upstream/HEAD 第 703~725 行）。
 */
object DelayUntilRecursionSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("DelayUntilRecursion", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: Int) {
        encoder.encodeInt(value)
    }

    override fun deserialize(decoder: Decoder): Int {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return decoder.decodeInt()
        val content = element.jsonPrimitive.contentOrNull ?: return 0
        content.toBooleanStrictOrNull()?.let { return if (it) 1 else 0 }
        return content.toIntOrNull() ?: 0
    }
}

// ==================== 取值访问器（tavernData 优先） ====================
//
// 源仓库把这些访问器写在 `data/model/Assistant.kt` 里（upstream/HEAD 第 948~1010 行）。
// 移植件单独放在这个文件，是为了让 `Assistant.kt` 只多**一行字段**，上游重排时不会撞车；
// 语义逐行照搬（比纸面注释更要紧的是 fallback 分支）：

/**
 * 官方 Chat Completion 结构拆分 — 主提示消息（对应官方 main prompt / system_prompt）。
 *
 * 角色卡导入时摊平过的 `systemPrompt` 只在卡里没有原始 `system_prompt` 时兜底，
 * 这样老数据（没有 `tavernData`）取到的值与移植前一模一样。
 */
fun Assistant.assembleMainPrompt(): String {
    return tavernData?.systemPrompt?.takeIf { it.isNotBlank() } ?: systemPrompt
}

/**
 * 角色卡问候列表（对齐官方 `{{greeting::N}}` 的取值顺序）：
 * 第 0 条 = `first_mes`，第 N 条 = `alternate_greetings[N - 1]`。
 *
 * 没有 `tavernData`（老数据）时返回空列表，调用方回退到 `presetMessages`。
 * 与源仓库一致：**不做** blank 过滤，否则 `{{greeting::1}}` 会指错条目。
 */
fun Assistant.tavernGreetings(): List<String> {
    val tav = tavernData ?: return emptyList()
    return buildList {
        add(tav.firstMessage)
        addAll(tav.alternateGreetings)
    }
}

/**
 * 解析角色卡 mes_example 为示例消息（对齐官方 parseMesExamples + parseExampleIntoIndividual）：
 * - 按 `<START>` 分块
 * - 块内按 "{{user}}:" / "{{char}}:" 前缀行切分 user/assistant 消息
 * - 官方跳过块首的 "This is how X should talk" 说明行
 *
 * 移植自源仓库 `data/model/Assistant.kt`（upstream/HEAD 第 997~1045 行）。
 * 唯一差别：源仓库给这些消息打了 `UIMessageAnnotation.ExampleMessage`，
 * 目标仓库 `ai` 模块的 `UIMessageAnnotation` 是 sealed 且只有 `UrlCitation`
 * （跨模块不能加子类），所以这里不打标注；消息角色与正文与源仓库逐字一致。
 */
fun Assistant.buildExampleMessages(userName: String): List<UIMessage> {
    val raw = this.tavernData?.mesExample ?: return emptyList()
    if (raw.isBlank() || raw.trim().equals("<START>", ignoreCase = true)) return emptyList()

    val text = if (!raw.trimStart().startsWith("<START>", ignoreCase = true)) {
        "<START>\n" + raw.trim()
    } else {
        raw
    }
    val blocks = Regex("<START>", RegexOption.IGNORE_CASE).split(text).drop(1)

    return blocks.flatMap { block ->
        parseExampleBlock(block, charName = this.name, userName = userName)
    }
}

private fun parseExampleBlock(block: String, charName: String, userName: String): List<UIMessage> {
    val lines = block.trim().lines()
    // 官方跳过第一行（如 "This is how {bot name} should talk" 说明行）
    val startIndex = if (lines.firstOrNull()?.contains("should talk", ignoreCase = true) == true) 1 else 0

    val result = mutableListOf<UIMessage>()
    val currentLines = mutableListOf<String>()
    var currentRole: MessageRole? = null

    fun flush() {
        val role = currentRole ?: return
        val content = currentLines.joinToString("\n").trim()
        if (content.isNotBlank()) {
            result.add(
                UIMessage(
                    role = if (role == MessageRole.USER) MessageRole.USER else MessageRole.ASSISTANT,
                    parts = listOf(UIMessagePart.Text(content)),
                )
            )
        }
        currentLines.clear()
    }

    for (i in startIndex until lines.size) {
        val line = lines[i]
        val isUserLine = line.startsWith("$userName:")
        val isCharLine = line.startsWith("$charName:")
        if (isUserLine || isCharLine) {
            flush()
            currentRole = if (isUserLine) MessageRole.USER else MessageRole.ASSISTANT
            currentLines.add(line.substringAfter(':'))
        } else {
            currentLines.add(line)
        }
    }
    flush()
    return result
}
