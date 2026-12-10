package me.rerere.rikkahub.data.card

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.export.TavernPresetImporter
import me.rerere.rikkahub.data.export.TavernRegexScriptImporter
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.ToasterState

/**
 * 导入助手（角色卡 / 预设）的执行顺序 —— **回归保护的约定**。
 *
 * ## 为什么顺序不能反
 * 角色卡导入入口长在「新建助手」的 BottomSheet 里（`AssistantPage` 的
 * `AssistantCreationSheet`），`onImport` 一被调用，宿主就 `state.confirm()` 关掉面板，
 * 于是这个 Composable 离开组合，它 `rememberCoroutineScope()` 出来的 scope 会被 Compose
 * 用 `LeftCompositionCancellationException("The coroutine scope left the composition")`
 * 取消。旧代码先回调 `onImport`、再 `importAssistantWithCharacterBook`（suspend，要写
 * DataStore）和 toast，所以导入完角色卡立刻弹出这条取消异常 —— 用户看到的就是
 * 「rememberCoroutineScope left the composition」。
 *
 * 因此固定为：**纯数据合并 → suspend 落库 → 提示 → 最后才把助手交回 UI**。
 * 单测见 `TavernImportOrderTest`。
 *
 * @param persist 需要 suspend 的落库（角色卡内嵌世界书 → 全局世界书）
 * @param notify 给用户的提示（正则条数等）
 * @param onImport 交回 UI 的回调：它可能关闭当前面板/页面，必须是最后一步
 */
suspend fun importTavernAssistant(
    assistant: Assistant,
    json: JsonObject,
    persist: suspend (Assistant) -> Unit = {},
    notify: (Assistant, Int) -> Unit = { _, _ -> },
    onImport: (Assistant) -> Unit,
): Assistant {
    // 1) 纯数据：同一份 JSON 里的酒馆正则脚本并进助手（解析见 TavernRegexScriptImporter）
    val merged = TavernRegexScriptImporter.mergeInto(assistant = assistant, json = json)
    // 2) suspend 落库：必须在面板关掉之前跑完
    persist(merged.assistant)
    // 3) 提示
    notify(merged.assistant, merged.imported)
    // 4) 最后一步才交回 UI（会关面板）
    onImport(merged.assistant)
    return merged.assistant
}

/**
 * 预设 → 助手：提示词进系统提示词、正则进消息正则，并提示落点。
 *
 * 本项目没有源仓库的全局正则分组（`Settings.regexGroups`），`Assistant.regexes` 是正则
 * 唯一的落点，所以预设走「按预设建助手」这条路才能让提示词与正则都真正生效。
 */
fun importPresetAsAssistant(
    preset: TavernPresetImporter.ParsedPreset,
    onImport: (Assistant) -> Unit,
    toaster: ToasterState,
) {
    val assistant = preset.toAssistant()
    toaster.show(
        message = buildString {
            append("已按预设「${preset.name}」导入：")
            append("提示词 ${preset.prompts.size} 条 → 系统提示词")
            if (preset.regexes.isNotEmpty()) {
                append("；正则 ${preset.regexes.size} 条 → 消息正则")
            }
            append("（入口：${TavernImportLanding.ASSISTANT.path}）")
        },
        type = ToastType.Success,
    )
    // 关面板放最后：见本文件顶部「为什么顺序不能反」
    onImport(assistant)
}

/**
 * 组合离开时的取消不是「导入失败」。
 *
 * Compose 在 Composable 离开组合时用 [CancellationException] 取消 `rememberCoroutineScope`，
 * 它的 message 是 `The coroutine scope left the composition`。旧代码用
 * `catch (Exception)` / `runCatching` 把它当普通错误弹 toast，用户就看到了那句话。
 * 导入流程里凡是 catch 到异常的地方都先过这个判断：是取消就往上抛，交给协程自己收尾。
 */
fun Throwable.rethrowIfCancellation() {
    if (this is CancellationException) throw this
}
