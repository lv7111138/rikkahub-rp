package me.rerere.rikkahub.data.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import me.rerere.rikkahub.utils.JsonInstant

/**
 * 角色立绘背景的标签体系(移植自源仓库 Assistant.backgroundArtConfig)
 *
 * 角色立绘背景: AI 在回复里用 <scene 标签...>角色名</scene> 标记出场角色,
 * 聊天页据此切换到对应立绘文件(见 data/ai/SceneTags.kt 与 data/files/CharacterBackgrounds.kt)。
 */
@Serializable
data class CharacterArtConfig(
    // 可用角色列表(导入对话框中选择, 也可在标签设置里增删)
    val characters: List<String> = emptyList(),
    // 状态差分标签库: 名称 = 立绘文件后缀 + AI 标记词; 定义 = 注入提示词的状态说明(留空则 AI 按字面含义判断); 遮罩 = 显示底部黑色遮挡
    // 不预填, 由用户在标签设置里自行添加
    val labels: List<CharacterArtLabel> = emptyList(),
)

/**
 * 单个状态差分标签: 名称 + 定义(注入提示词) + 是否显示底部遮挡
 * 序列化兼容旧版配置(旧版标签存的是纯字符串)
 */
@Serializable(with = CharacterArtLabelSerializer::class)
data class CharacterArtLabel(
    val name: String = "",
    val definition: String = "",
    val bottomCover: Boolean = false,
)

object CharacterArtLabelSerializer : KSerializer<CharacterArtLabel> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CharacterArtLabel") {
        element("name", String.serializer().descriptor)
        element("definition", String.serializer().descriptor)
        element("bottomCover", Boolean.serializer().descriptor)
    }

    override fun deserialize(decoder: Decoder): CharacterArtLabel {
        val input = decoder as? JsonDecoder ?: return CharacterArtLabel(name = decoder.decodeString())
        val element = input.decodeJsonElement()
        return when (element) {
            is JsonObject -> {
                val data = JsonInstant.decodeFromJsonElement(CharacterArtLabelData.serializer(), element)
                CharacterArtLabel(data.name, data.definition, data.bottomCover)
            }
            is JsonPrimitive -> CharacterArtLabel(name = element.content, definition = "")
            else -> CharacterArtLabel()
        }
    }

    override fun serialize(encoder: Encoder, value: CharacterArtLabel) {
        val output = encoder as? JsonEncoder ?: return encoder.encodeString(value.name)
        val element = JsonInstant.encodeToJsonElement(
            CharacterArtLabelData(value.name, value.definition, value.bottomCover)
        )
        output.encodeJsonElement(element)
    }
}

@Serializable
private data class CharacterArtLabelData(
    val name: String = "",
    val definition: String = "",
    val bottomCover: Boolean = false,
)
