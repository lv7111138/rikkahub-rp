package me.rerere.rikkahub.data.card

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.utils.ImageUtils

/**
 * 从用户选中的 PNG 里读角色卡（Android 侧薄封装）。
 *
 * 先走 [TavernCardPng]（纯 Kotlin，认 `chara`/`ccv3`、tEXt/zTXt/iTXt）；
 * 认不出来再退回上游原来的 `metadata-extractor` 实现，保证以前能导入的卡
 * 现在一样能导入（它的 `[chara:...]` 处理是另一条码路）。
 */
object TavernCardPngReader {

    /**
     * @return base64 形式的卡片数据（不含 `[chara: … ]` 外壳），可直接 `Base64.decode`
     */
    suspend fun readCardBase64(context: Context, uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()

        if (bytes != null) {
            TavernCardPng.extractCardBase64(bytes)?.let { return@withContext Result.success(it) }
        }
        // 退回上游实现：它认得 metadata-extractor 格式化出来的 `[chara:...]`
        ImageUtils.getTavernCharacterMeta(context, uri)
    }
}
