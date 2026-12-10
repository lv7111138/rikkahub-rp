package me.rerere.rikkahub.data.model

import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 角色立绘标签配置的序列化兼容（源实现：data/model/Assistant.kt 里的 CharacterArtConfig /
 * CharacterArtLabel / CharacterArtLabelSerializer）
 */
class CharacterArtConfigTest {

    @Test
    fun `config round trips through json`() {
        val config = CharacterArtConfig(
            characters = listOf("林若薇", "Rikka"),
            labels = listOf(
                CharacterArtLabel(name = "事后", definition = "剧情收尾阶段", bottomCover = true),
                CharacterArtLabel(name = "开心"),
            ),
        )

        val encoded = JsonInstant.encodeToString(CharacterArtConfig.serializer(), config)
        val decoded = JsonInstant.decodeFromString(CharacterArtConfig.serializer(), encoded)

        assertEquals(config, decoded)
        assertEquals("林若薇", decoded.characters.first())
        assertEquals("剧情收尾阶段", decoded.labels.first().definition)
        assertTrue(decoded.labels.first().bottomCover)
        assertFalse(decoded.labels.last().bottomCover)
    }

    @Test
    fun `legacy plain string labels still decode`() {
        // 旧版标签存的是纯字符串，升级后要能读出来
        val json = """{"characters":["Rikka"],"labels":["开心","事后"]}"""

        val config = JsonInstant.decodeFromString(CharacterArtConfig.serializer(), json)

        assertEquals(listOf("开心", "事后"), config.labels.map { it.name })
        assertTrue(config.labels.all { it.definition.isEmpty() && !it.bottomCover })
    }

    @Test
    fun `object labels keep definition and bottom cover`() {
        val json = """{"labels":[{"name":"事后","definition":"收尾","bottomCover":true}]}"""

        val config = JsonInstant.decodeFromString(CharacterArtConfig.serializer(), json)

        assertEquals(CharacterArtLabel(name = "事后", definition = "收尾", bottomCover = true), config.labels.single())
    }

    @Test
    fun `missing fields fall back to defaults`() {
        assertEquals(CharacterArtConfig(), JsonInstant.decodeFromString(CharacterArtConfig.serializer(), "{}"))
        assertEquals(
            CharacterArtLabel(name = "开心", definition = "", bottomCover = false),
            JsonInstant.decodeFromString(CharacterArtLabel.serializer(), "\"开心\""),
        )
        // 对象形式缺字段也走默认值
        assertEquals(
            CharacterArtLabel(name = "开心"),
            JsonInstant.decodeFromString(CharacterArtLabel.serializer(), """{"name":"开心"}"""),
        )
    }

    @Test
    fun `unknown keys and junk entries do not break decoding`() {
        val json = """{"characters":["Rikka"],"labels":[{"name":"开心","extra":1}],"unknownField":true}"""

        val config = JsonInstant.decodeFromString(CharacterArtConfig.serializer(), json)

        assertEquals(listOf("开心"), config.labels.map { it.name })
        assertEquals(listOf("Rikka"), config.characters)
    }

    @Test
    fun `assistant defaults keep the feature off`() {
        val assistant = Assistant()

        assertFalse(assistant.useCharacterBackground)
        assertTrue(assistant.showBackgroundScrim)
        assertEquals(CharacterArtConfig(), assistant.backgroundArtConfig)
    }
}
