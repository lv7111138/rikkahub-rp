package me.rerere.rikkahub.data.card

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import me.rerere.rikkahub.data.model.TavernCharacterData

/**
 * PNG 内嵌角色卡：写进去要能被本仓库的读取器读回来，替换要真的替换。
 *
 * 测试自己造最小 PNG（签名 + 一个 IDAT 假块 + 文本块 + IEND），不依赖任何真实图片：
 * [TavernCardPngWriter] 只做块级拼接，不解释像素数据。
 */
class TavernCardPngWriterTest {

    private val signature = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private fun chunk(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(intBytes(payload.size))
        out.write(type.toByteArray(StandardCharsets.US_ASCII))
        out.write(payload)
        out.write(byteArrayOf(0, 0, 0, 0)) // 读取器不校验 CRC，假 PNG 填 0 即可
        return out.toByteArray()
    }

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    private fun textChunk(keyword: String, text: String): ByteArray {
        val payload = ByteArrayOutputStream().apply {
            write(keyword.toByteArray(StandardCharsets.ISO_8859_1))
            write(0)
            write(text.toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()
        return chunk("tEXt", payload)
    }

    private fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(signature)
        chunks.forEach { out.write(it) }
        out.write(chunk("IEND", ByteArray(0)))
        return out.toByteArray()
    }

    private fun base64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    private val card = TavernCharacterData(
        spec = "chara_card_v3",
        specVersion = "3.0",
        name = "林青",
        description = "描述",
        tags = listOf("标签"),
    )

    // ==================== 写入 / 读回 ====================

    @Test
    fun `embedded card can be read back by the reader`() {
        val image = png(chunk("IDAT", byteArrayOf(1, 2, 3, 4)))
        val written = TavernCardPngWriter.embedCard(image, card)
        assertNotNull(written)

        val json = TavernCardPng.extractCardJson(written!!)
        assertNotNull("写进去的卡必须能读回来", json)
        // 读取器取第一个认得的卡块：本写入器先写 ccv3，所以读回来是 V3
        assertEquals(TavernCardJson.buildV3(card), json)
        assertEquals("林青", TavernCardDataParser.parseText(json!!)?.name)
    }

    @Test
    fun `both chara and ccv3 chunks are written`() {
        val written = TavernCardPngWriter.embedCard(png(chunk("IDAT", byteArrayOf(9))), card)!!
        val text = String(written, StandardCharsets.ISO_8859_1)
        assertTrue("要有 ccv3 块", text.contains("ccv3"))
        assertTrue("要有 chara 块", text.contains("chara"))
        // chara 块里是 V2 spec
        val v2Base64 = base64(TavernCardJson.buildV2(card))
        assertTrue("chara 块必须是 V2 JSON", text.contains(v2Base64))
    }

    @Test
    fun `existing card chunks are replaced not appended`() {
        val oldJson = """{"spec":"chara_card_v2","data":{"name":"旧卡"}}"""
        val oldBase64 = base64(oldJson)
        val imageWithOldCard = png(chunk("IDAT", byteArrayOf(7)), textChunk("chara", oldBase64))

        val written = TavernCardPngWriter.embedCard(imageWithOldCard, card)!!
        val text = String(written, StandardCharsets.ISO_8859_1)
        assertTrue("旧卡块应该被摘掉", !text.contains(oldBase64))
        assertEquals(TavernCardJson.buildV3(card), TavernCardPng.extractCardJson(written))
    }

    @Test
    fun `other text chunks survive a rewrite`() {
        val image = png(chunk("IDAT", byteArrayOf(1)), textChunk("Comment", "keep me"))
        val written = TavernCardPngWriter.embedCard(image, card)!!
        assertTrue(
            "无关的文本块不能被顺手删掉",
            String(written, StandardCharsets.ISO_8859_1).contains("keep me"),
        )
    }

    @Test
    fun `image bytes are preserved byte for byte`() {
        val idat = chunk("IDAT", byteArrayOf(10, 20, 30, 40, 50))
        val written = TavernCardPngWriter.embedCard(png(idat), card)!!
        // 原图块必须原样出现在输出里（同一个字节序列）
        assertTrue(indexOf(written, idat) >= 0)
        // 签名也不能动
        assertArrayEquals(signature, written.copyOfRange(0, signature.size))
    }

    @Test
    fun `stripping removes only card chunks`() {
        val json = TavernCardJson.buildV3(card)
        val image = png(
            chunk("IDAT", byteArrayOf(1)),
            textChunk("chara", base64(json)),
            textChunk("Comment", "not a card"),
        )
        val stripped = TavernCardPngWriter.stripCardChunks(image)!!
        assertNull("卡块摘掉后就不该再有卡", TavernCardPng.extractCardJson(stripped))
        assertTrue(String(stripped, StandardCharsets.ISO_8859_1).contains("not a card"))
    }

    @Test
    fun `single chunk variant writes ccv3 only`() {
        val json = """{"spec":"chara_card_v3","data":{"name":"单块"}}"""
        val written = TavernCardPngWriter.embedCardSingle(png(chunk("IDAT", byteArrayOf(1))), json)!!
        assertEquals(json, TavernCardPng.extractCardJson(written))
        assertTrue(
            "只有 ccv3，没有 chara",
            !String(written, StandardCharsets.ISO_8859_1).contains("chara"),
        )
    }

    // ==================== 边界 ====================

    @Test
    fun `non png input is rejected`() {
        assertNull(TavernCardPngWriter.embedCard("not a png".toByteArray(), card))
        assertNull(TavernCardPngWriter.embedCardSingle(ByteArray(0), "{}"))
        assertNull(TavernCardPngWriter.stripCardChunks("not a png".toByteArray()))
    }

    @Test
    fun `png without iend is rejected instead of guessing`() {
        val truncated = signature + chunk("IDAT", byteArrayOf(1, 2)) // 没有 IEND
        assertNull(TavernCardPngWriter.embedCard(truncated, card))
    }

    @Test
    fun `broken chunk length is rejected`() {
        val broken = signature + byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F) +
            "tEXt".toByteArray() + byteArrayOf(0, 1, 2)
        assertNull(TavernCardPngWriter.embedCard(broken, card))
    }

    @Test
    fun `signature detection matches the reader`() {
        assertTrue(TavernCardPngWriter.isPng(png()))
        assertTrue(!TavernCardPngWriter.isPng(ByteArray(0)))
        assertTrue(!TavernCardPngWriter.isPng("GIF89a".toByteArray()))
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystack.size) return -1
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
