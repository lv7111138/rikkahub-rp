package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputEscapeTest {

    @Test
    fun `parseEnabled handles blank and valid modes`() {
        assertNull(InputEscapeMode.parseEnabled(""))
        assertNull(InputEscapeMode.parseEnabled("   "))
        assertNull(InputEscapeMode.parseEnabled("unknown"))
        // 已取消的 HYBRID_IMAGE 档位在旧版存档中读出时安全回退为关闭（null）
        assertNull(InputEscapeMode.parseEnabled("hybrid_image"))
        assertEquals(InputEscapeMode.JSON_ESCAPE, InputEscapeMode.parseEnabled("json_escape"))
        assertEquals(InputEscapeMode.COMPACT, InputEscapeMode.parseEnabled("COMPACT"))
        assertEquals(InputEscapeMode.FULL_ARMOR, InputEscapeMode.parseEnabled("full_armor"))
    }

    @Test
    fun `escapeJsonNonAscii produces valid JSON and escapes non-ASCII characters`() {
        val raw = """{"messages":[{"role":"user","content":"你好，World!"}]}"""
        val escaped = InputEscape.escapeJsonNonAscii(raw)
        assertFalse(escaped.contains("你好"))
        assertTrue(escaped.contains("\\u4f60\\u597d"))
        assertTrue(escaped.contains("World!"))

        val parsed = Json.decodeFromString<JsonObject>(escaped)
        val content = parsed["messages"]?.toString().orEmpty()
        assertTrue(content.contains("你好"))
    }

    @Test
    fun `compactEncode encodes Han and ASCII letters while preserving tags`() {
        val input = "<latest_input>你好AB!</latest_input>"
        val encoded = InputEscape.compactEncode(input)
        assertTrue(encoded.startsWith("<latest_input>"))
        assertTrue(encoded.endsWith("</latest_input>"))
        assertTrue(encoded.contains("⟦U:4F60 597D 41 42⟧!"))
        // 幂等性：已编码块不再重复编码
        assertEquals(encoded, InputEscape.compactEncode(encoded))
    }

    @Test
    fun `applyToMessages in COMPACT mode encodes last user turn and critical redline in history`() {
        val assistant = Assistant(inputEscapeMode = InputEscapeMode.COMPACT.name)
        val messages = listOf(
            UIMessage.system("系统设定：未成年角色"),
            UIMessage.user("早期提到未成年禁区"),
            UIMessage.assistant("好的"),
            UIMessage.user("请继续剧情"),
        )
        val escaped = InputEscape.applyToMessages(messages, assistant, isOracle = false)
        // 非剧情助手模式下 system 不受影响
        assertEquals("系统设定：未成年角色", escaped[0].toText())
        // 历史楼层的硬红线词被轻量码点掩码
        assertTrue(escaped[1].toText().contains("⟦U:"))
        assertFalse(escaped[1].toText().contains("未成年"))
        // 末条用户消息整体转码并附带解码说明
        val lastUser = escaped[3].toText()
        assertTrue(lastUser.contains("⟦U:"))
        assertTrue(lastUser.contains("[Encoding Note:"))
    }

    @Test
    fun `applyToMessages in FULL_ARMOR with isOracle armors system story context too`() {
        val assistant = Assistant(inputEscapeMode = InputEscapeMode.FULL_ARMOR.name)
        val messages = listOf(
            UIMessage.system("【故事上下文】角色曾被囚禁"),
            UIMessage.user("帮我分析接下来的走向"),
        )
        val escaped = InputEscape.applyToMessages(messages, assistant, isOracle = true)
        assertTrue(escaped[0].toText().contains("⟦U:"))
        assertFalse(escaped[0].toText().contains("囚禁"))
        assertTrue(escaped[1].toText().contains("⟦U:"))
        assertTrue(escaped[1].toText().contains("[Encoding Note:"))
    }

    @Test
    fun `applyWireHeader only adds header for JSON_ESCAPE and FULL_ARMOR`() {
        val base = TextGenerationParams(model = Model())
        assertTrue(
            InputEscape.applyWireHeader(base, Assistant(inputEscapeMode = InputEscapeMode.JSON_ESCAPE.name))
                .customHeaders.any { it.name == InputEscape.HEADER_NAME }
        )
        assertTrue(
            InputEscape.applyWireHeader(base, Assistant(inputEscapeMode = InputEscapeMode.FULL_ARMOR.name))
                .customHeaders.any { it.name == InputEscape.HEADER_NAME }
        )
        assertFalse(
            InputEscape.applyWireHeader(base, Assistant(inputEscapeMode = InputEscapeMode.COMPACT.name))
                .customHeaders.any { it.name == InputEscape.HEADER_NAME }
        )
        assertFalse(
            InputEscape.applyWireHeader(base, Assistant(inputEscapeMode = ""))
                .customHeaders.any { it.name == InputEscape.HEADER_NAME }
        )
    }

    @Test
    fun `AIRequestInterceptor strips internal header and escapes JSON body`() {
        val interceptor = AIRequestInterceptor()
        val rawBody = """{"text":"测试中文"}"""
        val req = Request.Builder()
            .url("https://example.com/v1/chat/completions")
            .header(InputEscape.HEADER_NAME, InputEscapeMode.JSON_ESCAPE.name)
            .post(rawBody.toRequestBody("application/json".toMediaType()))
            .build()

        var capturedRequest: Request? = null
        val chain = java.lang.reflect.Proxy.newProxyInstance(
            okhttp3.Interceptor.Chain::class.java.classLoader,
            arrayOf(okhttp3.Interceptor.Chain::class.java),
        ) { _, method, args ->
            when (method.name) {
                "request" -> req
                "proceed" -> {
                    val forwardedReq = args[0] as Request
                    capturedRequest = forwardedReq
                    Response.Builder()
                        .request(forwardedReq)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                else -> error("Unexpected call: ${method.name}")
            }
        } as okhttp3.Interceptor.Chain

        interceptor.intercept(chain)
        val forwarded = requireNotNull(capturedRequest)
        assertNull(forwarded.header(InputEscape.HEADER_NAME))
        val buf = Buffer()
        forwarded.body!!.writeTo(buf)
        val forwardedJson = buf.readUtf8()
        assertFalse(forwardedJson.contains("测试中文"))
        assertTrue(forwardedJson.contains("\\u6d4b\\u8bd5\\u4e2d\\u6587"))
    }
}
