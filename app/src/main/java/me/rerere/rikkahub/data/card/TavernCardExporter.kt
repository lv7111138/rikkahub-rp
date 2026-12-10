package me.rerere.rikkahub.data.card

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.model.TavernCharacterData

/**
 * 角色卡导出/重导入的**设备侧**薄封装（权限、格式转换、读写 Uri）。
 *
 * 纯数据的两半在别的文件里，方便 JVM 单测：
 * - JSON 构造：[TavernCardJson]
 * - PNG 块写入：[TavernCardPngWriter]
 *
 * 与源仓库 `utils/CardExporter.kt` 的差别：那边一个函数里同时做「解码图片 → 转 PNG →
 * 拼 tEXt → 返回字节」，这里把**格式转换**与**块拼接**拆开，块拼接那半是可测的纯函数。
 * 另外补了源仓库没有的一步：`exportIntoExistingPng` —— 拿一张已经内嵌了卡的 PNG，
 * 把当前编辑的字段写回去（真替换旧块，见 [TavernCardPngWriter] 的注释）。
 */
object TavernCardExporter {

    /**
     * 把任意图片读成 PNG 字节（JPEG / WebP / HEIC 解码后重新编码成 PNG）。
     *
     * @return null 表示读不出来或不是图片
     */
    suspend fun readImageAsPngBytes(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext null

        if (TavernCardPngWriter.isPng(raw)) return@withContext raw

        val bitmap = runCatching {
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        }.getOrNull() ?: return@withContext null
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        bitmap.recycle()
        stream.toByteArray()
    }

    /** 往目标 Uri 写一段文本（导出 JSON）。 */
    suspend fun writeText(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        }.isSuccess
    }

    /** 往目标 Uri 写一段字节（导出 PNG）。 */
    suspend fun writeBytes(context: Context, uri: Uri, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        }.isSuccess
    }

    /**
     * 用一张图 + 当前卡数据生成「内嵌了角色卡的 PNG」字节。
     *
     * @return null 表示图片读不出来
     */
    suspend fun buildCardPng(
        context: Context,
        imageUri: Uri,
        data: TavernCharacterData,
    ): ByteArray? {
        val pngBytes = readImageAsPngBytes(context, imageUri) ?: return null
        return TavernCardPngWriter.embedCard(pngBytes, data)
    }

    /**
     * 写回已有 PNG：保留它的像素，把内嵌角色卡块换成 [data]。
     *
     * 与 [buildCardPng] 的区别只在语义：这里输入必然是一张 PNG（用户选的就是带卡的图），
     * 输出里旧卡块会被摘掉。实现上同一条路径。
     */
    suspend fun exportIntoExistingPng(
        context: Context,
        pngUri: Uri,
        data: TavernCharacterData,
    ): ByteArray? = buildCardPng(context, pngUri, data)

    /**
     * 从用户选中的文件里读出角色卡 JSON：PNG 走块解析，其它按文本读。
     *
     * @return null 表示这个文件里没有卡
     */
    suspend fun readCardJson(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return@withContext null

        if (TavernCardPngWriter.isPng(bytes)) {
            return@withContext TavernCardPng.extractCardJson(bytes)
        }
        val text = runCatching { String(bytes) }.getOrNull() ?: return@withContext null
        text.trim().takeIf { it.startsWith("{") || it.startsWith("[") }
    }
}
