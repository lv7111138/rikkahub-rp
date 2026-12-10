package me.rerere.rikkahub.data.card

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.CRC32
import me.rerere.rikkahub.data.model.TavernCharacterData

/**
 * 把角色卡 JSON **写进 PNG**（tEXt 块），并可替换已有的内嵌数据。
 *
 * ## 为什么需要它
 * 读的一侧早就有 [TavernCardPng]（认 `chara` / `ccv3`、tEXt / zTXt / iTXt），
 * 写的一侧在源仓库是 `utils/CardExporter.kt` 的 `embedCardToPng` + `injectTextChunk`，
 * 里面掺了 `Bitmap` / `Uri`，只能跑在设备上。这里把**纯字节的那一半**抽出来：
 * 不碰 Android API，JVM 单测能用一段假 PNG 直接验证「写进去 → 读回来」。
 *
 * ## 与源仓库的两处差异（都写清楚，方便对账）
 * 1. **块顺序**：源仓库先写 `chara` 再写 `ccv3`；这里反过来，先 `ccv3` 后 `chara`。
 *    原因是本仓库的读取器 [TavernCardPng.extractRawChunkText] 取「第一个能认出来的卡块」，
 *    先写 V3 才拿得回 `assets` / `group_only_greetings` / `character_book` 这些 V3 独有字段；
 *    SillyTavern 自己按关键字找 `ccv3`，与块的先后无关。
 * 2. **替换语义**：源仓库只往 PNG 里追加，旧卡块会留在文件里（读的时候先遇到的还是旧卡）。
 *    这里先把所有 `chara` / `ccv3` 文本块**摘掉**再写新的，所以「写回/替换元数据」是真替换。
 *
 * 权限位、图片格式转换这些设备侧的事在 `TavernCardExporter`（Android 依赖）。
 */
object TavernCardPngWriter {

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    /** 角色卡使用的文本块关键字（与读取器一致）。 */
    private val CARD_KEYWORDS = setOf("chara", "ccv3")

    fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= PNG_SIGNATURE.size && PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }

    /**
     * 把一张卡写进 PNG：`ccv3` 块放 V3 JSON，`chara` 块放 V2 JSON（官方 PNG 卡的双块写法）。
     *
     * @return null 表示输入不是 PNG（或块结构残缺），调用方应先行转成 PNG
     */
    fun embedCard(pngBytes: ByteArray, v3Json: String, v2Json: String): ByteArray? =
        embedChunks(
            pngBytes = pngBytes,
            // 顺序即优先级：读取器取第一个认得的块
            chunks = listOf("ccv3" to v3Json, "chara" to v2Json),
        )

    /** 直接从卡片数据写：V3 + V2 两份 spec 一次生成。 */
    fun embedCard(pngBytes: ByteArray, data: TavernCharacterData): ByteArray? = embedCard(
        pngBytes = pngBytes,
        v3Json = TavernCardJson.buildV3(data),
        v2Json = TavernCardJson.buildV2(data),
    )

    /**
     * 只写一份（自测/特殊格式用）：关键字用 `ccv3`。
     */
    fun embedCardSingle(pngBytes: ByteArray, cardJson: String): ByteArray? =
        embedChunks(pngBytes, listOf("ccv3" to cardJson))

    /**
     * 摘掉所有角色卡文本块，其余字节原样保留。
     *
     * @return null 表示输入不是 PNG（或块结构残缺）
     */
    fun stripCardChunks(pngBytes: ByteArray): ByteArray? {
        val chunks = splitChunks(pngBytes) ?: return null
        val output = ByteArrayOutputStream(pngBytes.size)
        output.write(PNG_SIGNATURE)
        chunks.forEach { chunk ->
            if (chunk.isCardTextChunk()) return@forEach
            output.write(chunk.raw)
        }
        return output.toByteArray()
    }

    // ==================== PNG 块处理 ====================

    private class RawChunk(val type: String, val data: ByteArray, val raw: ByteArray) {
        fun isCardTextChunk(): Boolean {
            if (type != "tEXt" && type != "zTXt" && type != "iTXt") return false
            val separator = data.indexOf(0)
            if (separator <= 0) return false
            val keyword = String(data, 0, separator, StandardCharsets.ISO_8859_1)
            return keyword in CARD_KEYWORDS
        }
    }

    private fun embedChunks(pngBytes: ByteArray, chunks: List<Pair<String, String>>): ByteArray? {
        if (!isPng(pngBytes)) return null
        val parsed = splitChunks(pngBytes) ?: return null
        val iend = parsed.indexOfFirst { it.type == "IEND" }
        // 没有 IEND 的文件按残缺处理：不猜尾部结构，让调用方走「转成 PNG 重来」
        if (iend < 0) return null

        val output = ByteArrayOutputStream(pngBytes.size + 512)
        output.write(PNG_SIGNATURE)
        // IEND 之前的所有块（顺手摘掉旧的卡块）
        parsed.subList(0, iend).forEach { chunk ->
            if (!chunk.isCardTextChunk()) output.write(chunk.raw)
        }
        // 新的卡块
        chunks.forEach { (keyword, text) ->
            output.write(textChunk(keyword, base64Of(text)))
        }
        // IEND 及其后的字节
        parsed.subList(iend, parsed.size).forEach { output.write(it.raw) }
        return output.toByteArray()
    }

    /**
     * 拆块：只做结构切片，不解释内容。
     *
     * @return null 表示签名不对 / 长度字段非法 / 越界
     */
    private fun splitChunks(bytes: ByteArray): List<RawChunk>? {
        if (!isPng(bytes)) return null
        val chunks = mutableListOf<RawChunk>()
        var offset = PNG_SIGNATURE.size
        while (offset + 8 <= bytes.size) {
            val length = readIntBigEndian(bytes, offset)
            if (length < 0 || offset + 12L + length > bytes.size) return null
            val type = String(bytes, offset + 4, 4, StandardCharsets.US_ASCII)
            val data = bytes.copyOfRange(offset + 8, offset + 8 + length)
            val raw = bytes.copyOfRange(offset, offset + 12 + length)
            chunks.add(RawChunk(type = type, data = data, raw = raw))
            offset += 12 + length
            if (type == "IEND") break
        }
        return chunks.ifEmpty { null }
    }

    private fun textChunk(keyword: String, text: String): ByteArray {
        val keywordBytes = keyword.toByteArray(StandardCharsets.ISO_8859_1)
        val textBytes = text.toByteArray(StandardCharsets.ISO_8859_1)
        val payload = ByteArray(keywordBytes.size + 1 + textBytes.size)
        System.arraycopy(keywordBytes, 0, payload, 0, keywordBytes.size)
        payload[keywordBytes.size] = 0 // keyword 与文本之间的分隔符
        System.arraycopy(textBytes, 0, payload, keywordBytes.size + 1, textBytes.size)

        val typeBytes = "tEXt".toByteArray(StandardCharsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(payload)
        }

        val output = ByteArrayOutputStream(payload.size + 12)
        output.write(intBytes(payload.size))
        output.write(typeBytes)
        output.write(payload)
        output.write(intBytes(crc.value.toInt()))
        return output.toByteArray()
    }

    private fun base64Of(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))

    private fun readIntBigEndian(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )
}

/** PNG 签名（设备侧 `Bitmap` 转换前后判断用）。 */
internal fun ByteArray.looksLikePng(): Boolean = TavernCardPngWriter.isPng(this)
