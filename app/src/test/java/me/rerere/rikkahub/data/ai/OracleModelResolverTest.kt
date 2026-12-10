package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.DramaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.uuid.Uuid

class OracleModelResolverTest {
    private val chatModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000001"), modelId = "chat-model", displayName = "Chat")
    private val fastModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000005"), modelId = "fast-model", displayName = "Fast")
    private val oracleModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000002"), modelId = "oracle-model", displayName = "Oracle")
    private val socialModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000003"), modelId = "social-model", displayName = "Social")
    private val compressModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000006"), modelId = "compress-model", displayName = "Compress")
    private val assistantChatModel = Model(id = Uuid.parse("00000000-0000-0000-0000-000000000007"), modelId = "assistant-chat", displayName = "AssistantChat")

    private val provider = ProviderSetting.OpenAI(
        name = "Test",
        models = listOf(chatModel, fastModel, oracleModel, socialModel, compressModel, assistantChatModel),
    )

    @Test
    fun `moments and forum fall back to oracle model when unset`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = oracleModel.id,
        )
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.MOMENTS).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.FORUM).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.DIARY).id)
    }

    @Test
    fun `oracle and drama fall back to fast model when oracle model is unset`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = null,
        )
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.MOMENTS).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.FORUM).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.DIARY).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, null).id)
    }

    @Test
    fun `throws instead of falling back to chat model when both oracle and fast models are unset`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = Uuid.parse("00000000-0000-0000-0000-000000000999"),
            advanceModelId = null,
        )
        assertThrows(IllegalStateException::class.java) {
            resolveOracleModel(settings, null)
        }
        assertThrows(IllegalStateException::class.java) {
            resolveOracleModel(settings, DramaType.MOMENTS)
        }
    }

    @Test
    fun `all oracle and drama types uniformly use oracle model even if legacy dramaSocialModelId is set`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = oracleModel.id,
            dramaSocialModelId = socialModel.id,
        )
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.MOMENTS).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.FORUM).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.DIARY).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, DramaType.DANMAKU).id)
        assertEquals(oracleModel.id, resolveOracleModel(settings, null).id)
    }

    @Test
    fun `falls back to fast model when oracle model is unset`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = null,
            dramaSocialModelId = socialModel.id,
        )
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.MOMENTS).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.FORUM).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, DramaType.DIARY).id)
        assertEquals(fastModel.id, resolveOracleModel(settings, null).id)
    }

    @Test
    fun `setting digest prefers compress model over oracle and chat models`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = oracleModel.id,
            compressModelId = compressModel.id,
        )
        val assistant = Assistant(chatModelId = assistantChatModel.id)
        val conversation = Conversation(
            assistantId = assistant.id,
            messageNodes = emptyList(),
            config = ConversationConfig(chatModelId = assistantChatModel.id),
        )
        assertEquals(compressModel.id, resolveDigestModel(settings, assistant, conversation).id)
        assertEquals(compressModel.id, resolveDigestModel(settings, assistant, null).id)
    }

    @Test
    fun `setting digest falls back to conversation then assistant then default chat model when compress model is unset`() {
        val assistant = Assistant(chatModelId = assistantChatModel.id)
        val settings = Settings(
            providers = listOf(provider),
            assistants = listOf(assistant),
            chatModelId = chatModel.id,
            fastModelId = fastModel.id,
            advanceModelId = oracleModel.id,
            compressModelId = null,
        )
        val conversation = Conversation(
            assistantId = assistant.id,
            messageNodes = emptyList(),
            config = ConversationConfig(chatModelId = socialModel.id),
        )
        assertEquals(socialModel.id, resolveDigestModel(settings, assistant, conversation).id)
        assertEquals(assistantChatModel.id, resolveDigestModel(settings, assistant, null).id)
        assertEquals(chatModel.id, resolveDigestModel(settings, Assistant(chatModelId = null), null).id)
    }

    @Test
    fun `setting digest throws when neither compress model nor chat model is configured`() {
        val settings = Settings(
            providers = listOf(provider),
            chatModelId = Uuid.parse("00000000-0000-0000-0000-000000000999"),
            fastModelId = fastModel.id,
            advanceModelId = oracleModel.id,
            compressModelId = null,
        )
        assertThrows(IllegalStateException::class.java) {
            resolveDigestModel(settings, Assistant(chatModelId = null), null)
        }
    }
}
