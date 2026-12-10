package me.rerere.rikkahub.data.export

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.intOrNull
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import kotlin.uuid.Uuid

/**
 * 酒馆正则脚本（Regex Script）解析器 + 把脚本并进助手的移植件。
 *
 * ## 为什么要单独一个文件
 * 上游的角色卡 / 预设导入只解析提示词与首条消息，`extensions.regex_scripts`
 * （前端卡、状态栏清洗、对 AI 隐藏字段都挂在这）整段被丢掉，导进来的卡少了半条命。
 * 解析逻辑放在这里，上游导入文件只多**一行**调用，rebase 不会撞车。
 *
 * ## 酒馆字段语义（按源仓库解析器对齐）
 * - `scriptName` / `findRegex` 缺一不可，`findRegex` 为空串视为无效脚本；
 * - `placement`：1=用户输入、2=AI 输出、3=Slash 命令、4=世界信息、5=推理；
 *   3~5 本客户端没有对应层，忽略；**未填**时按酒馆默认行为退化为两者都生效；
 * - `markdownOnly` / `promptOnly` 三态语义：
 *   (F,F)=显示与提示词两层都生效（最常见）、(T,F)=仅显示、(F,T)=仅提示词、(T,T)=两层都关（按仅提示词处理）。
 *   上一轮 `AssistantRegex` 只有 `visualOnly` 一个开关位，(F,T) 只能退化成"两层都生效"；
 *   现在模型补了 `promptOnly`，三态按官方语义原样落地（见 `AssistantRegexEngine.kt`）。
 * - `minDepth` / `maxDepth`：官方深度过滤，1 = 最新一条消息，0 = 不设限。
 * - `disabled` = true 的脚本照样导入，但保持关闭（用户能在界面里再打开）。
 */
object TavernRegexScriptImporter {

    /** 支持的挂载路径（按酒馆实际导出格式，按出现顺序收集）。 */
    private val SCRIPT_CONTAINERS = listOf("regex_scripts")

    /**
     * 从一整份 JSON（角色卡 V2/V3、酒馆 Chat Completion 预设、单条脚本）里抽正则脚本。
     *
     * 覆盖路径：
     * - 顶层 `regex_scripts`（"导出全部脚本"直接贴进预设的写法）
     * - 顶层 `extensions.regex_scripts`（酒馆预设的实际位置）
     * - `data.regex_scripts` / `data.extensions.regex_scripts`（角色卡 V2/V3 的 spec 层）
     */
    fun parseFromJson(json: JsonObject): List<AssistantRegex> {
        val roots = buildList {
            add(json)
            (json["data"] as? JsonObject)?.let { add(it) }
        }
        val scripts = roots.flatMap { root ->
            buildList {
                SCRIPT_CONTAINERS.forEach { key -> addAll(parseScripts(root[key])) }
                (root["extensions"] as? JsonObject)?.let { extensions ->
                    SCRIPT_CONTAINERS.forEach { key -> addAll(parseScripts(extensions[key])) }
                }
            }
        }
        // 同一份 JSON 里同一条脚本可能同时出现在 data 层与顶层，按内容去重
        return scripts.distinctBy { it.contentKey() }
    }

    /** 解析单个脚本对象 / 脚本数组。认不出的条目直接跳过，不抛异常。 */
    fun parseScripts(element: JsonElement?): List<AssistantRegex> = when (element) {
        is JsonArray -> element.mapNotNull { item -> (item as? JsonObject)?.let(::parseScript) }
        is JsonObject -> listOfNotNull(parseScript(element))
        else -> emptyList()
    }

    /** 把 JSON 里的脚本并进助手；返回新助手与**实际新增**的条数。 */
    fun mergeInto(assistant: Assistant, json: JsonObject): ImportResult {
        val scripts = parseFromJson(json)
        if (scripts.isEmpty()) return ImportResult(assistant = assistant, imported = 0)

        val existingKeys = assistant.regexes.map { it.contentKey() }.toSet()
        val fresh = scripts.filter { it.contentKey() !in existingKeys }
        if (fresh.isEmpty()) return ImportResult(assistant = assistant, imported = 0)
        return ImportResult(assistant = assistant.copy(regexes = assistant.regexes + fresh), imported = fresh.size)
    }

    /** [mergeInto] 的结果：并完的助手 + 新增条数（用于"已导入 N 条"提示）。 */
    data class ImportResult(
        val assistant: Assistant,
        val imported: Int,
    )

    private fun parseScript(obj: JsonObject): AssistantRegex? {
        val name = obj.string("scriptName") ?: return null
        val findRegex = obj.string("findRegex") ?: return null
        if (findRegex.isBlank()) return null

        val placement = (obj["placement"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            .orEmpty()
        val scopes = buildSet {
            if (placement.isEmpty() || 1 in placement) add(AssistantAffectScope.USER)
            if (placement.isEmpty() || 2 in placement) add(AssistantAffectScope.ASSISTANT)
        }
        if (scopes.isEmpty()) return null // 只作用于 3~5（Slash/世界信息/推理）的脚本本客户端无处落地

        val markdownOnly = obj.boolean("markdownOnly") ?: false
        val promptOnly = obj.boolean("promptOnly") ?: false

        return AssistantRegex(
            id = Uuid.random(),
            name = name,
            enabled = !(obj.boolean("disabled") ?: false),
            findRegex = findRegex,
            replaceString = obj.string("replaceString") ?: "",
            affectingScope = scopes,
            // 三态：markdownOnly = 仅显示；promptOnly = 仅提示词；都 false = 两层都生效
            visualOnly = markdownOnly && !promptOnly,
            promptOnly = promptOnly,
            // 官方深度过滤：1 = 最新一条消息；0 = 不设限
            minDepth = (obj.int("minDepth") ?: 0).coerceAtLeast(0),
            maxDepth = (obj.int("maxDepth") ?: 0).coerceAtLeast(0),
        )
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    /** 去重键：名字 + 匹配式 + 替换式（酒馆同一份文件里重复导出同一条脚本时用得上）。 */
    private fun AssistantRegex.contentKey(): String = "$name\u0000$findRegex\u0000$replaceString"
}
