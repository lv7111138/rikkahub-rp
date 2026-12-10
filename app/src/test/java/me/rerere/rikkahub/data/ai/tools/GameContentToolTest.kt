package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameContentToolTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `switch decides whether the tool is offered`() {
        assertFalse(GameContentTool.isEnabled(Assistant()))
        assertTrue(GameContentTool.isEnabled(Assistant(gameContentTool = true)))
    }

    @Test
    fun `tool declares the content argument as required`() {
        val tool = GameContentTool.create()

        assertEquals("game_content", tool.name)
        val schema = tool.parameters() as me.rerere.ai.core.InputSchema.Obj
        assertTrue(schema.properties.containsKey(GameContentTool.CONTENT_ARG))
        assertEquals(listOf(GameContentTool.CONTENT_ARG), schema.required)
    }

    @Test
    fun `tool routing instruction lands in the system prompt`() {
        val instruction = GameContentTool.create().systemPrompt(
            me.rerere.ai.provider.Model(modelId = "test"),
            emptyList(),
        )

        // 上游 buildStep 会把这段拼进 system，这是「正文路由」真正起作用的一半
        assertTrue(instruction.contains("game_content"))
        assertTrue(instruction.contains("MUST be delivered through game_content"))
        assertTrue(instruction.contains("ENTIRE reply"))
        // 不留退路：有退路模型就挑省事的路走
        assertFalse(instruction.contains("fall back"))
    }

    @Test
    fun `tool execution acknowledges without visible output`() = kotlinx.coroutines.runBlocking {
        val output = GameContentTool.create().execute(kotlinx.serialization.json.JsonObject(emptyMap()))

        assertEquals(listOf<UIMessagePart>(UIMessagePart.Text(GameContentTool.ACK)), output)
    }

    // ---- 参数提取 ----

    @Test
    fun `canonical shape extracts the content`() {
        assertEquals("正文", GameContentTool.extractContent("""{"content":"正文"}""", json))
    }

    @Test
    fun `empty content is extracted so the call can be consumed`() {
        assertEquals("", GameContentTool.extractContent("""{"content":""}""", json))
    }

    @Test
    fun `double encoded arguments are decoded once more`() {
        assertEquals(
            "正文",
            GameContentTool.extractContent("\"{\\\"content\\\":\\\"正文\\\"}\"", json),
        )
    }

    @Test
    fun `bare text is treated as the content`() {
        assertEquals("裸正文", GameContentTool.extractContent("裸正文", json))
    }

    @Test
    fun `half streamed json is not treated as content`() {
        assertNull(GameContentTool.extractContent("{", json))
        assertNull(GameContentTool.extractContent("""{"conte""", json))
        assertNull(GameContentTool.extractContent("""{"content":"abc""", json))
        assertNull(GameContentTool.extractContent("\"", json))
    }

    @Test
    fun `unknown object shape is left for the next frame`() {
        assertNull(GameContentTool.extractContent("""{"other":"x"}""", json))
    }

    @Test
    fun `blank input has nothing to extract`() {
        assertNull(GameContentTool.extractContent("   ", json))
    }
}
