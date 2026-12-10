package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.CharacterArtConfig
import me.rerere.rikkahub.data.model.CharacterArtLabel

/**
 * 角色场景标签
 *
 * 开启「角色立绘背景」后, AI 在角色扮演输出中用 <scene>角色名</scene> 标记当前出场角色,
 * 并可在属性里附加任意数量的状态差分标签(剧情阶段/情绪/服装等, 由助手设置页定义):
 * <scene 事后 欣慰 薄纱睡衣>角色名</scene>
 * 聊天页背景会切换为最匹配的立绘文件(角色名_标签1_标签2...png), 缺少的差分自动降级回退。
 *
 * 特殊标签: "nsfw"(通用 NSFW 立绘); NSFW 分级别名 1|2|3、pre|during|after、前戏|正戏|余韵 会收敛为 事前|事中|事后。
 *
 * 标签保留在消息历史中(便于 AI 保持场景一致性、切换消息分支时背景跟随),
 * 仅在 UI 显示与复制时剥离, 见 [removeSceneTags]。
 */
private const val SCENE_TAG_NAMES = "scene|character|角色"

// 兼容半角/全角尖括号、标签内空白与大小写: 模型输出中文内容时经常把 <> 打成全角 ＜＞, 肉眼难以分辨
// 属性: 任意个空白分隔的状态标签(开心 伤心 事后 薄纱睡衣 nsfw=事中 ...), 以"="赋值时兼容 nsfw=xxx 前缀写法
private val SCENE_TAG_CLOSED_REGEX =
    Regex("[<＜]\\s*($SCENE_TAG_NAMES)(?:[\\s\\u3000]+([^\\s\\u3000>＞][^>＞]*?))?[\\s\\u3000]*[>＞]([^<＜]*)[<＜]\\s*/\\s*(?:$SCENE_TAG_NAMES)\\s*[>＞]", RegexOption.IGNORE_CASE)

// 流式输出中尚未闭合的标签, 如 "<scene>Rikka"
private val SCENE_TAG_OPEN_END_REGEX =
    Regex("[<＜]\\s*($SCENE_TAG_NAMES)(?:[\\s\\u3000]+([^\\s\\u3000>＞][^>＞]*?))?[\\s\\u3000]*[>＞]([^<＜]*)$", RegexOption.IGNORE_CASE)

// 模型偶尔自创的 scene 变体标签(如 <scene_log></scene_log>), 不属于打标约定, 显示时一并剥离
private val SCENE_VARIANT_NAMES = "scene[\\s\\u3000]*[-_][\\s\\u3000]*[\\w\\u4e00-\\u9fff]+|scene(?:Log|Record)[\\w\\u4e00-\\u9fff]*"
private val SCENE_VARIANT_CLOSED_REGEX =
    Regex("[<＜]\\s*($SCENE_VARIANT_NAMES)[^>＞]*[>＞][\\s\\S]*?[<＜]\\s*/\\s*\\1\\s*[>＞]", RegexOption.IGNORE_CASE)

// 末尾未闭合的变体标签: 仅在内容为空白时剥离, 带内容时无法与正文区分, 保守保留
private val SCENE_VARIANT_EMPTY_OPEN_END_REGEX =
    Regex("[<＜]\\s*(?:$SCENE_VARIANT_NAMES)[^>＞]*[>＞][\\s\\u3000]*$", RegexOption.IGNORE_CASE)

// 残留的孤立 scene 开/闭标签(后面没有可标记的内容, 紧跟另一个标签或文本结尾), 显示时剥掉
private val SCENE_TAG_ORPHAN_REGEX =
    Regex("[<＜]\\s*/?\\s*(?:$SCENE_TAG_NAMES)(?:[\\s\\u3000]+[^\\s\\u3000>＞][^>＞]*?)?[\\s\\u3000]*[>＞](?=[\\s\\u3000]*(?:[<＜]|\\Z))", RegexOption.IGNORE_CASE)

// 场景判定时跳过思考块, 避免把 AI 思考中提到的标签当作出场角色
private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>")
private val THINK_OPEN_START_REGEX = Regex("\\A\\s*<think>[\\s\\S]*$")

data class SceneCharacterMatch(
    val name: String,
    val closed: Boolean, // 是否为已闭合标签(流式期间未闭合标签里的名字可能不完整)
    val variants: List<String> = emptyList(), // 状态差分标签(归一化), 空 = 普通立绘
)

private fun stripThinkBlocks(text: String): String {
    return text
        .replace(THINK_BLOCK_REGEX, "")
        .replace(THINK_OPEN_START_REGEX, "")
}

// 单个标签词 -> 标准化标签: NSFW 分级别名收敛为 事前/事中/事后, 其余任意词原样保留(自定义差分)
internal fun canonicalizeVariantToken(token: String): String {
    return when {
        token == "nsfw" -> "nsfw"
        token == "1" || token.contains("事前") || token.contains("前戏") || token in setOf("pre", "foreplay") -> "事前"
        token == "2" || token.contains("事中") || token.contains("正戏") || token in setOf("during", "sex", "act") -> "事中"
        token == "3" || token.contains("事后") || token.contains("余韵") || token in setOf("after", "post") -> "事后"
        else -> token
    }
}

// 解析标签属性为差分标签集合: "开心 伤心" / "nsfw" / "nsfw=事中 欣慰" 等
private fun parseVariantLabels(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val tokens = raw.trim().lowercase()
        .split(Regex("[\\s\\u3000=]+"))
        .filter { it.isNotBlank() }
    val labels = LinkedHashSet<String>()
    for (token in tokens) {
        labels.add(canonicalizeVariantToken(token))
    }
    // "nsfw=事中 欣慰" 里的 nsfw 是语法前缀, 还有其他标签时去掉
    if (tokens.firstOrNull() == "nsfw" && labels.size > 1) {
        labels.remove("nsfw")
    }
    return labels.toList()
}

/**
 * 提取文本中第一个场景标签(同一条回复以开场场景为准, 后续标签不改变背景),
 * 无任何已闭合标签时回退到末尾未闭合标签(流式刚开始输出, 名字可能不完整), 无有效标签时返回 null
 */
fun extractSceneCharacterMatch(text: String): SceneCharacterMatch? {
    val clean = stripThinkBlocks(text)
    val firstNamedClosed = SCENE_TAG_CLOSED_REGEX.findAll(clean)
        .firstOrNull { it.groupValues[3].trim().isNotBlank() }
    if (firstNamedClosed != null) {
        return SceneCharacterMatch(
            name = firstNamedClosed.groupValues[3].trim(),
            closed = true,
            variants = parseVariantLabels(firstNamedClosed.groupValues[2]),
        )
    }
    // 尚无闭合标签(流式输出中第一个标签还未写完): 末尾的未闭合标签作为临时结果
    val open = SCENE_TAG_OPEN_END_REGEX.find(clean)
    val openName = open?.groupValues?.get(3)?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return SceneCharacterMatch(openName, closed = false, variants = parseVariantLabels(open.groupValues[2]))
}

fun extractSceneCharacter(text: String): String? = extractSceneCharacterMatch(text)?.name

/**
 * 只识别已闭合的标签(用于思考内容回退扫描, 避免流式期间名字不完整导致反复切换)
 */
fun extractClosedSceneCharacter(text: String): SceneCharacterMatch? {
    val clean = stripThinkBlocks(text)
    return SCENE_TAG_CLOSED_REGEX.findAll(clean)
        .firstOrNull { it.groupValues[3].trim().isNotBlank() }
        ?.let {
            SceneCharacterMatch(
                name = it.groupValues[3].trim(),
                closed = true,
                variants = parseVariantLabels(it.groupValues[2]),
            )
        }
}

/**
 * 从最新消息往前扫描, 返回最近一条带标记回复的开场角色(该回复的第一个标签);
 * 正文没有标记时回退扫描思考内容(模型有时会把标记写进 think 而不是正文)
 */
fun scanLastSceneCharacter(messages: List<UIMessage>, scanDepth: Int = 30): SceneCharacterMatch? {
    val recent = messages.takeLast(scanDepth).asReversed()
    for (message in recent) {
        val text = message.parts
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
        if (text.isBlank()) continue
        extractSceneCharacterMatch(text)?.let { return it }
    }
    for (message in recent) {
        val reasoning = message.parts
            .filterIsInstance<UIMessagePart.Reasoning>()
            .joinToString("\n") { it.reasoning }
        if (reasoning.isBlank()) continue
        extractClosedSceneCharacter(reasoning)?.let { return it }
    }
    return null
}

/**
 * 显示/复制时剥离场景标签
 */
fun String.removeSceneTags(): String {
    return this
        .replace(SCENE_TAG_CLOSED_REGEX, "")
        .replace(SCENE_VARIANT_CLOSED_REGEX, "")
        .replace(SCENE_TAG_OPEN_END_REGEX, "")
        .replace(SCENE_VARIANT_EMPTY_OPEN_END_REGEX, "")
        .replace(SCENE_TAG_ORPHAN_REGEX, "")
}

/**
 * 生成注入 system prompt 的输出约定; 由助手的立绘配置驱动(标签库的名称与定义)
 */
fun buildSceneTagInstruction(config: CharacterArtConfig): String {
    fun names(labels: List<CharacterArtLabel>) = labels
        .map { it.name.trim() }
        .filter { it.isNotEmpty() }
    val labels = names(config.labels)

    val labelBullets = if (labels.isNotEmpty()) {
        "- Available state labels: ${labels.joinToString(", ")}. Append one or more labels when they apply to the current scene: <scene LABEL>Character Name</scene> or combined <scene LABEL1 LABEL2>Character Name</scene>. Use fewer or no labels when they don't apply — the closest matching art will be shown. Choose labels whose literal meaning matches the current scene (e.g. the label 开心 when the character is happy)."
    } else {
        ""
    }

    // 每个标签的定义(用户在设置页编辑, 描述该状态何时使用);
    // 定义留空的标签不注入解释, AI 按标签字面含义自行判断, 无需内置兜底
    val definitions = config.labels
        .filter { it.name.isNotBlank() && it.definition.isNotBlank() }
        .joinToString(" ") { "${it.name} = ${it.definition}" }
    val definitionLine = if (definitions.isNotBlank()) {
        "- Label definitions (exact boundaries/meanings): $definitions"
    } else {
        ""
    }

    return """<scene_tag>
This conversation uses dynamic character backgrounds. At the start of every reply, decide for yourself which character is the main focus of this reply and which state the scene is in, then output exactly one tag for that character and state on its own line in the exact format: <scene>Character Name</scene>
$labelBullets$definitionLine
- Output the tag exactly once per reply. Do not write another <scene> tag later in the same reply, even if other characters appear or the state changes briefly — only the first tag is used.
- If the system prompt defines a structured reply format made of tag blocks (such as <content>), place the <scene> tag on the first line inside the main content block, and keep every block of that format exactly as specified.
- <scene> is the only tag used for this feature. Never invent any related tag (no <scene_log>, <scene-log>, <sceneLog> or similar), never output an extra tag to log or summarize the scene, and never leave the tag unclosed.
- The label nsfw alone means generic NSFW art.
- Use plain ASCII angle brackets < and > only, never full-width brackets like ＜ ＞.
- Use only the character's canonical name inside the tag (no actions, expressions, or titles, no markdown bold).
- Keep the name consistent with how the character was named earlier in the conversation.
- Never explain the tag, and never place it inside <think>.
</scene_tag>"""
}
