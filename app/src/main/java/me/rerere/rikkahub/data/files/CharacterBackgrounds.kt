package me.rerere.rikkahub.data.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableLongStateOf
import me.rerere.rikkahub.data.ai.SceneCharacterMatch
import me.rerere.rikkahub.data.ai.canonicalizeVariantToken
import java.io.File

private val CHARACTER_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

// 立绘内容版本号: 导入/删除时递增, 让引用方感知"同路径文件内容变化"(否则缓存会显示旧图)
val characterArtContentVersion = mutableLongStateOf(0L)

/**
 * 角色立绘目录(App 内部存储, 文件归 App 所有):
 * 通过设置页「导入角色立绘」导入, 文件名 = 角色名 + 任意个状态差分标签, 下划线/短横线分隔:
 *   "Rikka.png"                    → <scene>Rikka</scene>
 *   "Rikka_开心.png"               → <scene 开心>Rikka</scene>
 *   "Rikka_事后_欣慰_薄纱睡衣.png" → <scene 事后 欣慰 薄纱睡衣>Rikka</scene>
 * 标签任意自定义; 缺少的差分自动降级回退(最多匹配 → 次匹配 → 普通立绘)。
 */
fun getCharacterArtDir(context: Context): File {
    return File(context.filesDir, FileFolders.CHARACTER_BG).apply { if (!exists()) mkdirs() }
}

// 匹配时忽略大小写与空白/连接符/加粗记号等差异
private fun normalizeCharacterName(name: String): String {
    return name.trim().lowercase().replace(Regex("[\\s\\u3000_\\-~·・*\"'“”‘’「」『』]"), "")
}

private fun listReadableImages(dir: File): List<File> {
    return try {
        dir.listFiles()
            ?.filter { it.isFile && it.canRead() && it.extension.lowercase() in CHARACTER_IMAGE_EXTENSIONS }
            .orEmpty()
    } catch (e: Throwable) {
        emptyList()
    }
}

// 文件名中角色名与差分标签的分隔符
private val VARIANT_SEPARATORS = charArrayOf('_', '-')

/**
 * 解析立绘文件名: 第一个分隔符之前为角色名, 之后全部为差分标签(角色名不含分隔符):
 *   "林若薇_魅魔形态_事前" → (林若薇, [魅魔形态, 事前])
 * 无有效标签时整体视为角色名(普通立绘)。
 */
data class CharacterArtFile(
    val file: File,
    val baseName: String, // 归一化后的角色名
    val variants: List<String>, // 差分标签(归一化), 空列表 = 普通立绘
)

/**
 * 给界面展示与重命名用的解析结果（保留原始角色名和标签文本，不做 lowercase/去符号归一化）。
 */
data class CharacterArtDisplayInfo(
    val file: File,
    val character: String,
    val labels: List<String>,
)

fun parseCharacterArtDisplayInfo(file: File): CharacterArtDisplayInfo {
    val rawName = file.nameWithoutExtension.trim()
    val separatorIndex = rawName.indexOfAny(VARIANT_SEPARATORS)
    if (separatorIndex > 0) {
        val character = rawName.substring(0, separatorIndex).trim()
        val labels = rawName
            .substring(separatorIndex + 1)
            .split(*VARIANT_SEPARATORS)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (character.isNotEmpty()) {
            return CharacterArtDisplayInfo(file = file, character = character, labels = labels)
        }
    }
    return CharacterArtDisplayInfo(file = file, character = rawName, labels = emptyList())
}

fun buildCharacterArtFileName(character: String, labels: Collection<String>): String {
    val cleanCharacter = character.trim().replace(Regex("[\\\\/]"), "_")
    val cleanLabels = labels.map { it.trim().replace(Regex("[\\\\/]"), "_") }.filter { it.isNotEmpty() }
    return (listOf(cleanCharacter) + cleanLabels).joinToString("_")
}

/**
 * 修改已导入立绘的角色名或状态标签（本质是按新命名重命名内部文件并刷新缓存版本号）。
 */
fun renameCharacterArt(file: File, character: String, labels: Collection<String>): Result<File> = runCatching {
    val cleanCharacter = character.trim()
    require(cleanCharacter.isNotEmpty()) { "角色名不能为空" }
    val ext = file.extension.ifBlank { "png" }
    val newName = "${buildCharacterArtFileName(cleanCharacter, labels)}.$ext"
    if (newName == file.name) return@runCatching file
    val parent = file.parentFile ?: error("找不到立绘目录")
    val target = File(parent, newName)
    require(!target.exists()) { "已存在同名立绘：${target.name}" }
    val renamed = file.renameTo(target)
    if (!renamed) {
        file.copyTo(target, overwrite = false)
        if (!file.delete()) {
            target.delete()
            error("重命名失败")
        }
    }
    characterArtContentVersion.value++
    target
}

/**
 * 角色改名时批量同步其名下立绘文件（保留各自的差分标签）。返回成功重命名的数量。
 */
fun renameCharacterArtsForCharacter(context: Context, oldCharacter: String, newCharacter: String): Int {
    val oldNorm = normalizeCharacterName(oldCharacter)
    val cleanNew = newCharacter.trim()
    if (oldNorm.isEmpty() || cleanNew.isEmpty()) return 0
    var count = 0
    for (file in listCharacterArts(context)) {
        val info = parseCharacterArtDisplayInfo(file)
        if (normalizeCharacterName(info.character) != oldNorm) continue
        val ext = file.extension.ifBlank { "png" }
        val newName = "${buildCharacterArtFileName(cleanNew, info.labels)}.$ext"
        if (newName == file.name) continue
        val target = File(file.parentFile ?: continue, newName)
        if (target.exists()) continue
        if (file.renameTo(target)) {
            count++
        }
    }
    if (count > 0) {
        characterArtContentVersion.value++
    }
    return count
}

internal fun buildCharacterArtFile(file: File): CharacterArtFile {
    val rawName = file.nameWithoutExtension
    val separatorIndex = rawName.indexOfAny(VARIANT_SEPARATORS)
    if (separatorIndex > 0) {
        val base = normalizeCharacterName(rawName.substring(0, separatorIndex))
        val variants = rawName
            .substring(separatorIndex + 1)
            .split(*VARIANT_SEPARATORS)
            .mapNotNull { token ->
                canonicalizeVariantToken(normalizeCharacterName(token)).takeIf { label -> label.isNotEmpty() }
            }
        if (base.isNotEmpty() && variants.isNotEmpty()) {
            return CharacterArtFile(file, base, variants)
        }
    }
    return CharacterArtFile(file, normalizeCharacterName(rawName), emptyList())
}

private fun loadCharacterArtFiles(context: Context): List<CharacterArtFile> {
    return listReadableImages(getCharacterArtDir(context)).map { buildCharacterArtFile(it) }
}

// 已知剧情阶段标签, 匹配打平时优先包含它们的文件
private val STAGE_LABELS = setOf("事前", "事中", "事后")

/**
 * 根据角色名与请求的差分标签集查找最匹配的立绘:
 * 1. 角色名强制精确匹配(文件名第一个分隔符之前的部分);
 * 2. 文件的标签必须全部出现在请求里(标签比请求多的图不误用);
 * 3. 命中标签数量多的优先; 打平时优先含剧情阶段标签的文件;
 * 4. 无标签的普通立绘兜底(标签集为空天然满足条件, 得分最低);
 * 5. 精确匹配全部落空时(如回复开场是无差分标记而立绘全是差分命名), 回退到该角色的
 *    任意一张立绘(优先差分最少的), 避免整个场景直接掉到默认背景图。
 */
internal fun matchCharacterArt(
    all: List<CharacterArtFile>,
    characterName: String,
    requestedVariants: List<String> = emptyList(),
): CharacterArtFile? {
    val target = normalizeCharacterName(characterName)
    if (target.isEmpty()) return null
    val requested = requestedVariants
        .map { normalizeCharacterName(it) }
        .filter { it.isNotEmpty() }
        .toSet()

    var best: CharacterArtFile? = null
    var bestScore = Int.MIN_VALUE
    for (art in all) {
        if (art.baseName != target) continue
        if (!art.variants.all { it in requested }) continue
        // 命中标签数为主分; 打平时含剧情阶段标签者优先
        val score = art.variants.size * 10 + if (art.variants.any { it in STAGE_LABELS }) 1 else 0
        if (score > bestScore) {
            bestScore = score
            best = art
        }
    }
    if (best != null) return best
    // 请求无差分(回复开场的普通标记)而库里没有基础立绘时, 回退到该角色任意一张立绘;
    // 请求了具体差分却全部 miss 时保持 NoMatch, 避免误用标签不匹配(如 NSFW)的图
    if (requested.isNotEmpty()) return null
    return all
        .filter { it.baseName == target }
        .minWithOrNull(compareBy({ it.variants.size }, { it.file.name.lowercase() }))
}

sealed interface CharacterArtResult {
    data class Found(val file: File, val variants: List<String>) : CharacterArtResult
    data object NoMatch : CharacterArtResult
    data class Failed(val error: Throwable) : CharacterArtResult
}

/**
 * 解析当前场景标记对应的立绘
 */
fun resolveCharacterArt(context: Context, match: SceneCharacterMatch): CharacterArtResult {
    return try {
        val found = matchCharacterArt(loadCharacterArtFiles(context), match.name, match.variants)
            ?: return CharacterArtResult.NoMatch
        CharacterArtResult.Found(found.file, found.variants)
    } catch (e: Throwable) {
        CharacterArtResult.Failed(e)
    }
}

/**
 * 列出当前所有立绘
 */
fun listCharacterArts(context: Context): List<File> {
    return listReadableImages(getCharacterArtDir(context)).sortedBy { it.name }
}

/**
 * 列出当前立绘文件中实际存在的差分标签(用于注入提示词, 让 AI 知道有哪些可用状态)
 */
fun listCharacterArtVariants(context: Context): List<String> {
    return loadCharacterArtFiles(context)
        .flatMap { it.variants }
        .distinct()
        .sorted()
}

/**
 * 删除立绘文件
 */
fun deleteCharacterArt(file: File): Boolean {
    return try {
        val deleted = file.delete()
        if (deleted) characterArtContentVersion.value++
        deleted
    } catch (e: Throwable) {
        false
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

/**
 * 从系统选择器导入立绘到内部目录并按 角色名_标签... 命名;
 * name 为 null 时使用文件原始显示名
 */
fun importCharacterArt(context: Context, uri: Uri, name: String? = null): Result<String> {
    return runCatching {
        var displayName = name?.trim()?.substringAfterLast('/')?.replace(Regex("[\\\\/]"), "_").orEmpty()
        if (displayName.isEmpty()) {
            displayName = queryDisplayName(context, uri)
                ?.trim()
                ?.substringAfterLast('/')
                ?.replace(Regex("[\\\\/]"), "_")
                .orEmpty()
        }
        if (displayName.isEmpty()) {
            displayName = "character_${System.currentTimeMillis()}"
        }
        val extension = File(displayName).extension.lowercase()
        if (extension !in CHARACTER_IMAGE_EXTENSIONS) {
            val ext = when (context.contentResolver.getType(uri)) {
                "image/jpeg" -> "jpg"
                "image/webp" -> "webp"
                else -> "png"
            }
            displayName = if (extension.isEmpty()) {
                "$displayName.$ext"
            } else {
                displayName.substringBeforeLast('.') + ".$ext"
            }
        }
        val dest = File(getCharacterArtDir(context), displayName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: error("cannot open selected file")
        characterArtContentVersion.value++
        displayName
    }
}
