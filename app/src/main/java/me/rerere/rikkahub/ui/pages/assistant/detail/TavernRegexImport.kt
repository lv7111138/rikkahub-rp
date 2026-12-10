package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.ui.toast.ToastAction
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.ToasterState
import kotlin.time.Duration.Companion.seconds

/**
 * 导入助手（角色卡 / 预设）时，提示「酒馆正则脚本进了哪里、有几条」，并给一个跳转入口。
 *
 * 单独一个文件是为了让 `AssistantImporter.kt` 只改**一处**调用。解析与合并全在
 * `data/export/TavernRegexScriptImporter.kt`（纯数据，可单测）；这里只负责 toast。
 *
 * **只做提示，不做 `onImport`**：`onImport` 会关掉「新建助手」面板、让宿主 Composable
 * 离开组合，所以它必须是导入流程的最后一步（见 `data/card/TavernAssistantImport.kt`）。
 * 旧版本把 `onImport` 放在这个函数里、后面还接着 suspend 落库，于是导入完角色卡立刻
 * 报 `The coroutine scope left the composition`。
 *
 * ## 正则最终落在哪（本项目）
 * `Assistant.regexes`。本项目没有源仓库的「全局正则分组」
 * （`Settings.regexGroups` / `Settings.globalRegexes`），所以提示里给的是助手内的入口：
 * [REGEX_ENTRY_PATH]。
 */
fun notifyRegexImported(
    assistant: Assistant,
    regexCount: Int,
    toaster: ToasterState,
    onOpenRegex: ((Assistant) -> Unit)? = null,
) {
    if (regexCount <= 0) return
    toaster.show(
        message = "已导入 $regexCount 条正则 → 入口：$REGEX_ENTRY_PATH",
        type = ToastType.Success,
        // 有跳转按钮时多留一会儿，让用户来得及点
        duration = 8.seconds,
        action = onOpenRegex?.let { open ->
            ToastAction(label = "去查看") { open(assistant) }
        },
    )
}

/** 正则的实际入口（按本项目的界面写：助手设置 → 提示词 → 消息正则表达式）。 */
const val REGEX_ENTRY_PATH = "设置 → 助手 → 该助手的「提示词」→ 消息正则表达式"
