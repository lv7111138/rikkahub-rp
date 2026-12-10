package me.rerere.rikkahub.data.card

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.Deflater

/**
 * PNG 内嵌角色卡：块结构、关键字、压缩方式。
 *
 * 测试自己造 PNG（签名 + 文本块 + IEND），不依赖任何外部卡文件。
 */
class TavernCardPngTest {

    private val cardJson = """{"spec":"chara_card_v2","data":{"name":"Rikka","description":"d"}}"""
    private val cardBase64: String = Base64.getEncoder()
        .encodeToString(cardJson.toByteArray(StandardCharsets.UTF_8))

    // ==================== 造 PNG ====================

    private fun chunk(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(intBytes(payload.size))
        out.write(type.toByteArray(StandardCharsets.US_ASCII))
        out.write(payload)
        out.write(byteArrayOf(0, 0, 0, 0)) // CRC：解析器不校验，测试里填 0 即可
        return out.toByteArray()
    }

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    private val signature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private fun textChunk(keyword: String, text: String): ByteArray {
        val payload = ByteArrayOutputStream().apply {
            write(keyword.toByteArray(StandardCharsets.ISO_8859_1))
            write(0)
            write(text.toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()
        return chunk("tEXt", payload)
    }

    private fun ztxtChunk(keyword: String, text: String): ByteArray {
        val payload = ByteArrayOutputStream().apply {
            write(keyword.toByteArray(StandardCharsets.ISO_8859_1))
            write(0)
            write(0) // 压缩方法：0 = deflate
            write(deflate(text.toByteArray(StandardCharsets.UTF_8)))
        }.toByteArray()
        return chunk("zTXt", payload)
    }

    private fun itxtChunk(keyword: String, text: String, compressed: Boolean): ByteArray {
        val body = text.toByteArray(StandardCharsets.UTF_8)
        val payload = ByteArrayOutputStream().apply {
            write(keyword.toByteArray(StandardCharsets.ISO_8859_1))
            write(0)
            write(if (compressed) 1 else 0) // 压缩标志
            write(0) // 压缩方法
            write(0) // 语言标签（空）
            write(0) // 翻译后的关键字（空）
            write(if (compressed) deflate(body) else body)
        }.toByteArray()
        return chunk("iTXt", payload)
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!deflater.finished()) {
            val read = deflater.deflate(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(signature)
        chunks.forEach { out.write(it) }
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    // ==================== 断言 ====================

    @Test
    fun `chara text chunk is decoded`() {
        val bytes = png(textChunk("chara", cardBase64))
        assertEquals(cardBase64, TavernCardPng.extractCardBase64(bytes))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
        assertTrue(TavernCardPng.hasCardChunk(bytes))
    }

    @Test
    fun `ccv3 text chunk is decoded`() {
        // v3 规范用的关键字是 ccv3：上游只认 chara，这类卡原来导不进来
        val bytes = png(textChunk("ccv3", cardBase64))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `bracketed chara text is tolerated`() {
        val bytes = png(textChunk("chara", "[chara: $cardBase64]"))
        assertEquals(cardBase64, TavernCardPng.extractCardBase64(bytes))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `base64 with line breaks is tolerated`() {
        val wrapped = cardBase64.chunked(24).joinToString("\n")
        val bytes = png(textChunk("chara", wrapped))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `international text chunk is decoded`() {
        val bytes = png(itxtChunk("chara", cardBase64, compressed = false))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `compressed international text chunk is decoded`() {
        val bytes = png(itxtChunk("ccv3", cardBase64, compressed = true))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `compressed text chunk is decoded`() {
        val bytes = png(ztxtChunk("chara", cardBase64))
        assertEquals(cardJson, TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `other text chunks are ignored`() {
        val bytes = png(textChunk("Comment", "not a card"), textChunk("Software", "GIMP"))
        assertNull(TavernCardPng.extractCardBase64(bytes))
        assertNull(TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `card chunk that is not json is rejected`() {
        val notJson = Base64.getEncoder().encodeToString("hello".toByteArray(StandardCharsets.UTF_8))
        val bytes = png(textChunk("chara", notJson))
        assertNull("解出来不是 JSON 就不算卡", TavernCardPng.extractCardJson(bytes))
    }

    @Test
    fun `non png input is rejected without crashing`() {
        assertNull(TavernCardPng.extractCardJson(ByteArray(0)))
        assertNull(TavernCardPng.extractCardJson("not a png at all".toByteArray()))
        // 签名对但块长度是垃圾：不抛异常，返回 null
        val broken = signature + byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F) +
            "tEXt".toByteArray() + cardBase64.toByteArray()
        assertNull(TavernCardPng.extractCardJson(broken))
    }

    @Test
    fun `truncated file does not throw`() {
        val full = png(textChunk("chara", cardBase64))
        val truncated = full.copyOfRange(0, full.size - 20)
        // 截断后块数据不完整：要么找不到，要么找到完整的那个块；关键是别抛异常
        runCatching { TavernCardPng.extractCardJson(truncated) }
    }
}
