package me.rerere.rikkahub.data.card

import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.Inflater

/**
 * 从 PNG 的文本块里挖出角色卡 JSON（纯 Kotlin，无 Android 依赖，可单测）。
 *
 * 酒馆角色卡就是「一张 PNG + 一段塞进文本块的 JSON」。上游原来只认
 * `metadata-extractor` 格式化后的 `[chara:...]` 这一种写法，于是：
 * - v3 规范用的关键字是 **`ccv3`**，上游认不出；
 * - 有些工具写在 **iTXt / zTXt** 块里（可压缩），`metadata-extractor` 的 `tEXt` 过滤直接漏掉；
 * - 少数卡把 `[chara:...]` 整段当文本写进 tEXt（不是标准写法，但真实存在）。
 *
 * 这里按 PNG 规范自己走一遍块结构，四种情况都覆盖，且**不引入第三方依赖**。
 */
object TavernCardPng {

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    /** 角色卡所在的文本块关键字：`chara`（v2 及更早）与 `ccv3`（v3 规范）。 */
    private val CARD_KEYWORDS = setOf("chara", "ccv3")

    /** 这张 PNG 里有没有角色卡文本块（不校验 JSON 是否可解）。 */
    fun hasCardChunk(bytes: ByteArray): Boolean = extractRawChunkText(bytes) != null

    /**
     * 取出卡片的 base64 文本（已去掉 `[chara: … ]` 外壳与换行）。
     *
     * @return null 表示这不是一张带卡片的 PNG
     */
    fun extractCardBase64(bytes: ByteArray): String? {
        val raw = extractRawChunkText(bytes) ?: return null
        return normalizeBase64(raw)
    }

    /**
     * 取出卡片 JSON 文本（base64 已解码）。
     *
     * @return null 表示没有卡片块，或解出来不是 JSON 对象/数组
     */
    fun extractCardJson(bytes: ByteArray): String? {
        val base64 = extractCardBase64(bytes) ?: return null
        val decoded = runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull() ?: return null
        val text = String(decoded, StandardCharsets.UTF_8).trim()
        if (text.isEmpty()) return null
        if (!text.startsWith("{") && !text.startsWith("[")) return null
        return text
    }

    // ==================== PNG 块解析 ====================

    private class PngChunk(val type: String, val data: ByteArray)

    private fun readChunks(bytes: ByteArray): Sequence<PngChunk> = sequence {
        if (bytes.size < PNG_SIGNATURE.size + 12) return@sequence
        if (!bytes.startsWithSignature()) return@sequence

        var offset = PNG_SIGNATURE.size
        while (offset + 8 <= bytes.size) {
            val length = readIntBigEndian(bytes, offset)
            // 长度非法 / 超出文件范围：文件残缺，停止扫描（不抛异常，交给调用方走兜底）
            if (length < 0 || offset + 12 + length > bytes.size) return@sequence
            val type = String(bytes, offset + 4, 4, StandardCharsets.US_ASCII)
            val data = bytes.copyOfRange(offset + 8, offset + 8 + length)
            yield(PngChunk(type, data))
            if (type == "IEND") return@sequence
            offset += 12 + length // 4 长度 + 4 类型 + data + 4 CRC
        }
    }

    /** 依次找 `tEXt` / `zTXt` / `iTXt` 里关键字为 chara/ccv3 的文本。 */
    private fun extractRawChunkText(bytes: ByteArray): String? {
        readChunks(bytes).forEach { chunk ->
            val text = when (chunk.type) {
                "tEXt" -> parseTextChunk(chunk.data)
                "zTXt" -> parseCompressedTextChunk(chunk.data)
                "iTXt" -> parseInternationalTextChunk(chunk.data)
                else -> null
            }
            if (text != null && text.isNotBlank()) return text
        }
        return null
    }

    /** tEXt：keyword \0 text（Latin-1，但 base64 就是 ASCII，按 ISO-8859-1 读安全）。 */
    private fun parseTextChunk(data: ByteArray): String? {
        val separator = data.indexOf(0)
        if (separator <= 0) return null
        val keyword = String(data, 0, separator, StandardCharsets.ISO_8859_1)
        if (keyword !in CARD_KEYWORDS) return null
        return String(data, separator + 1, data.size - separator - 1, StandardCharsets.ISO_8859_1)
    }

    /** zTXt：keyword \0 method(1) compressed——method 0 才是 zlib deflate。 */
    private fun parseCompressedTextChunk(data: ByteArray): String? {
        val separator = data.indexOf(0)
        if (separator <= 0 || separator + 2 > data.size) return null
        val keyword = String(data, 0, separator, StandardCharsets.ISO_8859_1)
        if (keyword !in CARD_KEYWORDS) return null
        if (data[separator + 1].toInt() != 0) return null
        val compressed = data.copyOfRange(separator + 2, data.size)
        return runCatching { inflate(compressed) }.getOrNull()
    }

    /**
     * iTXt：keyword \0 compFlag(1) compMethod(1) languageTag \0 translatedKeyword \0 text。
     * text 是 UTF-8；compFlag=1 时是 zlib deflate。
     */
    private fun parseInternationalTextChunk(data: ByteArray): String? {
        val keywordEnd = data.indexOf(0)
        if (keywordEnd <= 0 || keywordEnd + 3 > data.size) return null
        val keyword = String(data, 0, keywordEnd, StandardCharsets.ISO_8859_1)
        if (keyword !in CARD_KEYWORDS) return null

        val compressed = data[keywordEnd + 1].toInt() != 0
        // keywordEnd + 2 是压缩方法（0 = deflate），这里不校验，交给 inflate 失败兜底
        var cursor = keywordEnd + 3
        cursor = data.indexOf(0, cursor).takeIf { it >= 0 }?.plus(1) ?: return null // languageTag
        cursor = data.indexOf(0, cursor).takeIf { it >= 0 }?.plus(1) ?: return null // translatedKeyword
        if (cursor >= data.size) return null

        val payload = data.copyOfRange(cursor, data.size)
        return runCatching {
            if (compressed) inflate(payload) else String(payload, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    // ==================== 小工具 ====================

    /**
     * 把各种写法的卡片文本收敛成纯 base64：
     * `[chara:BASE64]` / `chara:BASE64` / 带换行的 base64。
     */
    private fun normalizeBase64(raw: String): String? {
        var text = raw.trim()
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length - 1).trim()
        }
        val colon = text.indexOf(':')
        if (colon in 0..12 && text.take(colon).trim().lowercase() in CARD_KEYWORDS) {
            text = text.substring(colon + 1).trim()
        }
        text = text.filterNot { it.isWhitespace() }
        return text.takeIf { it.isNotEmpty() }
    }

    private fun ByteArray.startsWithSignature(): Boolean =
        PNG_SIGNATURE.indices.all { this[it] == PNG_SIGNATURE[it] }

    private fun ByteArray.indexOf(value: Byte, from: Int = 0): Int {
        for (i in from until size) {
            if (this[i] == value) return i
        }
        return -1
    }

    private fun readIntBigEndian(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun inflate(compressed: ByteArray): String {
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val output = java.io.ByteArrayOutputStream(compressed.size * 2)
            val buffer = ByteArray(8 * 1024)
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    continue
                }
                output.write(buffer, 0, read)
            }
            return output.toString(StandardCharsets.UTF_8.name())
        } finally {
            inflater.end()
        }
    }
}
