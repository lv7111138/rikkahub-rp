package me.rerere.rikkahub.data.card

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入顺序回归：角色卡导入后立刻报 `rememberCoroutineScope left the composition`。
 *
 * 根因不是「协程写错了」，而是顺序：`onImport` 会关掉「新建助手」面板，面板离开组合后
 * Compose 会取消 `rememberCoroutineScope`（`LeftCompositionCancellationException`），
 * 旧代码却把 `onImport` 放在中间，后面还接着 suspend 落库 + toast，于是那条取消异常被
 * `catch (Exception)` 当成导入失败弹出来。
 *
 * 这里用纯逻辑守住顺序：落库与提示必须在 `onImport` 之前。
 */
class TavernImportOrderTest {

    private val cardJson = Json.parseToJsonElement(
        """
        {
          "spec": "chara_card_v2",
          "data": {"name": "角色"},
          "extensions": {"regex_scripts": [{"scriptName": "清理", "findRegex": "/x/g", "replaceString": ""}]}
        }
        """.trimIndent()
    ).jsonObject

    @Test
    fun `persist and notify run before the ui callback`() = runBlocking {
        val events = mutableListOf<String>()

        importTavernAssistant(
            assistant = Assistant(name = "角色"),
            json = cardJson,
            persist = { events += "persist" },
            notify = { _, count -> events += "notify:$count" },
            onImport = { events += "onImport" },
        )

        // onImport 关面板 → 必须在最后；正则 1 条也说明合并先于提示
        assertEquals(listOf("persist", "notify:1", "onImport"), events)
    }

    @Test
    fun `ui callback is skipped when persisting fails`() = runBlocking {
        val events = mutableListOf<String>()

        var failure: IllegalStateException? = null
        try {
            importTavernAssistant(
                assistant = Assistant(name = "角色"),
                json = cardJson,
                persist = {
                    events += "persist"
                    error("写库失败")
                },
                notify = { _, _ -> events += "notify" },
                onImport = { events += "onImport" },
            )
        } catch (exception: IllegalStateException) {
            failure = exception
        }

        assertEquals("写库失败", failure?.message)
        assertEquals("落库失败就不该关面板/交回 UI", listOf("persist"), events)
    }

    @Test
    fun `merged regexes reach the assistant`() = runBlocking {
        var imported: Assistant? = null

        importTavernAssistant(
            assistant = Assistant(name = "角色"),
            json = cardJson,
            onImport = { imported = it },
        )

        val regex = requireNotNull(imported).regexes.single()
        assertEquals("清理", regex.name)
    }

    @Test
    fun `composition cancellation is rethrown, not reported as a failed import`() {
        val cancellation = CancellationException("The coroutine scope left the composition")
        var rethrown = false
        try {
            cancellation.rethrowIfCancellation()
        } catch (expected: CancellationException) {
            rethrown = true
        }
        assertTrue("取消必须往上抛，不能再被当成导入失败 toast", rethrown)

        // 普通异常照旧交给入口去提示
        runCatching { IllegalStateException("坏文件").rethrowIfCancellation() }
            .onFailure { assertEquals("坏文件", it.message) }
    }
}
