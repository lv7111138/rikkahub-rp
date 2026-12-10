package me.rerere.rikkahub.data.ai.macros

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.atomic.AtomicInteger

/**
 * [SettingsMacroVars] 的行为：作用域隔离、dirty/deleted 表、flush 合并写回、读实时 flow。
 *
 * 磁盘用内存替身（[TestDataStore]）：本机（Windows）上同一个 DataStore 文件第二次写入就会
 * 「Unable to rename .tmp」，是 SettingsStoreTest 那 6 例基线失败的同一个环境问题，
 * 跟本节逻辑无关。写入仍走 [SettingsStore.update] → `putSettings` → 字段编码，
 * 所以 JSON 落盘格式照样能验证（只是不真的碰文件）。
 */
class SettingsMacroVarsTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private var scope: CoroutineScope? = null

    @After
    fun tearDown() {
        runBlocking { scope?.coroutineContext?.job?.cancelAndJoin() }
    }

    private fun open(): Pair<SettingsStore, TestDataStore> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scope = it }
        val disk = TestDataStore()
        return SettingsStore(disk, scope) to disk
    }

    @Test
    fun `老数据空 Map：读不到就是 null，不崩`() = runBlocking {
        val (store, _) = open()
        val vars = SettingsMacroVars(store, store.awaitLoaded())

        assertNull(vars.get(null, "missing"))
        assertNull(vars.get("chat-1", "missing"))
        assertFalse(vars.has(null, "missing"))
        assertFalse(vars.has("chat-1", "missing"))
        // 空 Map 上 flush 也是空转
        assertFalse(vars.hasPendingWrites())
        vars.flush()
    }

    @Test
    fun `全局变量与会话变量互相隔离`() = runBlocking {
        val (store, _) = open()
        val vars = SettingsMacroVars(store, store.awaitLoaded())

        vars.set(null, "who", "global")
        vars.set("chat-1", "who", "one")
        vars.set("chat-2", "who", "two")

        assertEquals("global", vars.get(null, "who"))
        assertEquals("one", vars.get("chat-1", "who"))
        assertEquals("two", vars.get("chat-2", "who"))
        // 别的会话看不到 chat-1 的变量
        assertNull(vars.get("chat-3", "who"))

        vars.flush()

        val saved = store.settingsFlow.value
        assertEquals(mapOf("who" to "global"), saved.macroGlobalVariables)
        assertEquals(
            mapOf("chat-1" to mapOf("who" to "one"), "chat-2" to mapOf("who" to "two")),
            saved.macroChatVariables,
        )
    }

    @Test
    fun `inc dec add 都是先读后写`() = runBlocking {
        val (store, _) = open()
        val vars = SettingsMacroVars(store, store.awaitLoaded())

        // 不存在按 0 起算：inc 一次是 1，dec 一次是 -1
        assertEquals("1", vars.inc(null, "counter"))
        assertEquals("2", vars.inc(null, "counter"))
        assertEquals("-1", vars.dec("chat-1", "counter"))
        // 非数字值按 0 起算（与源实现一致）
        vars.set(null, "text", "abc")
        assertEquals("1", vars.inc(null, "text"))

        vars.set(null, "num", "10")
        vars.add(null, "num", "5")          // 都是数字：算术相加
        assertEquals("15", vars.get(null, "num"))
        vars.add(null, "num", "x")          // 有一边不是数字：字符串拼接
        assertEquals("15x", vars.get(null, "num"))
        vars.add(null, "fresh", "hello")    // 原本不存在：直接取新值
        assertEquals("hello", vars.get(null, "fresh"))

        vars.flush()
        val saved = store.settingsFlow.value.macroGlobalVariables
        assertEquals("2", saved["counter"])
        assertEquals("15x", saved["num"])
        assertEquals("hello", saved["fresh"])
        // 会话变量落在自己的分组里
        assertEquals(mapOf("chat-1" to mapOf("counter" to "-1")), store.settingsFlow.value.macroChatVariables)
    }

    @Test
    fun `flush 之前 get 能读到新值但盘上没有`() = runBlocking {
        val (store, disk) = open()
        val settings = store.awaitLoaded()
        val vars = SettingsMacroVars(store, settings)

        vars.set(null, "k", "v")

        // 还没 flush：内存里读得到，设置（内存 state）和盘上都没有
        assertEquals("v", vars.get(null, "k"))
        assertEquals(emptyMap<String, String>(), store.settingsFlow.value.macroGlobalVariables)
        assertNull(disk.data.first()[SettingsStore.MACRO_GLOBAL_VARIABLES])
        assertTrue(vars.hasPendingWrites())

        vars.flush()

        assertEquals(mapOf("k" to "v"), store.settingsFlow.value.macroGlobalVariables)
        // 落盘格式与扩展规范一致：一个 JSON 字符串
        assertEquals("""{"k":"v"}""", disk.data.first()[SettingsStore.MACRO_GLOBAL_VARIABLES])
    }

    @Test
    fun `flush 之前读实时 flow 能看到别的写入`() = runBlocking {
        val (store, _) = open()
        // 模拟 agentic 循环首步：拿生成开始时的快照，写入并落盘
        val first = SettingsMacroVars(store, store.awaitLoaded())
        first.set(null, "step", "1")
        first.set("chat-1", "step", "1")
        first.flush()

        // 后续步骤的 ctx.settings 是旧的（这里直接用空快照，模拟「快照里什么都没有」）
        val next = SettingsMacroVars(store, Settings())

        assertEquals("1", next.get(null, "step"))
        assertEquals("1", next.get("chat-1", "step"))
    }

    @Test
    fun `快照兜底：实时 flow 里没有时回退到 ctx 快照`() = runBlocking {
        val (store, _) = open()
        val snapshot = store.awaitLoaded().copy(
            macroGlobalVariables = mapOf("from" to "snapshot"),
            macroChatVariables = mapOf("chat-1" to mapOf("from" to "snapshot")),
        )

        val vars = SettingsMacroVars(store, snapshot)

        assertEquals("snapshot", vars.get(null, "from"))
        assertEquals("snapshot", vars.get("chat-1", "from"))
    }

    @Test
    fun `delete 之后不会被 flow 里的旧值读回来`() = runBlocking {
        val (store, _) = open()
        store.update {
            it.copy(
                macroGlobalVariables = mapOf("k" to "old"),
                macroChatVariables = mapOf("chat-1" to mapOf("k" to "old")),
            )
        }
        val vars = SettingsMacroVars(store, store.settingsFlow.value)
        assertEquals("old", vars.get(null, "k"))

        vars.delete(null, "k")
        vars.delete("chat-1", "k")

        // deleted 表压住 flow / 快照里的旧值
        assertNull(vars.get(null, "k"))
        assertNull(vars.get("chat-1", "k"))

        vars.flush()

        assertEquals(emptyMap<String, String>(), store.settingsFlow.value.macroGlobalVariables)
        // 会话里的最后一个变量删掉后不留空壳（源实现会留 {"chat-1": {}}）
        assertEquals(emptyMap<String, Map<String, String>>(), store.settingsFlow.value.macroChatVariables)
    }

    @Test
    fun `删掉再写回同一个 key`() = runBlocking {
        val (store, _) = open()
        store.update { it.copy(macroGlobalVariables = mapOf("k" to "old")) }
        val vars = SettingsMacroVars(store, store.settingsFlow.value)

        vars.delete(null, "k")
        vars.set(null, "k", "new")

        assertEquals("new", vars.get(null, "k"))
        vars.flush()
        assertEquals(mapOf("k" to "new"), store.settingsFlow.value.macroGlobalVariables)
    }

    @Test
    fun `一次 flush 只写一次盘，没有待写就不碰设置`() = runBlocking {
        val (store, disk) = open()
        store.awaitLoaded()
        val vars = SettingsMacroVars(store, store.settingsFlow.value)

        vars.set(null, "a", "1")
        vars.set(null, "b", "2")
        vars.set("chat-1", "c", "3")
        vars.delete(null, "gone")

        val writesBefore = disk.writes.get()
        vars.flush()

        // 三个写入 + 一个删除合并成一次 DataStore 写入
        assertEquals(writesBefore + 1, disk.writes.get())
        assertFalse(vars.hasPendingWrites())

        val before = store.settingsFlow.value
        vars.flush()
        assertEquals(writesBefore + 1, disk.writes.get())
        assertSame(before, store.settingsFlow.value)
    }

    @Test
    fun `写盘期间的新写入留在表里等下一次 flush`() = runBlocking {
        val (store, disk) = open()
        store.awaitLoaded()
        val gate = CompletableDeferred<Unit>()
        disk.writeGate = gate
        val vars = SettingsMacroVars(store, store.settingsFlow.value)

        vars.set(null, "k", "v1")
        val flushing = launch(start = CoroutineStart.UNDISPATCHED) { vars.flush() }
        while (disk.writes.get() == 0) delay(1)

        // 盘上这次写的还是 v1，期间引擎又写了 v2：v2 不能被「已落盘」清掉
        vars.set(null, "k", "v2")
        gate.complete(Unit)
        flushing.join()

        assertEquals("v1", store.settingsFlow.value.macroGlobalVariables["k"])
        assertTrue(vars.hasPendingWrites())
        assertEquals("v2", vars.get(null, "k"))

        disk.writeGate = null
        vars.flush()

        assertEquals("v2", store.settingsFlow.value.macroGlobalVariables["k"])
    }

    @Test
    fun `引擎写入按 setvar 会话 setglobalvar 全局落库`() = runBlocking {
        val (store, _) = open()
        val settings = store.awaitLoaded()
        val vars = SettingsMacroVars(store, settings)
        val engine = MacroEngine(DefaultPlaceholderProvider.placeholders, vars)
        val ctx = MacroContext(
            placeholder = PlaceholderCtx(
                settingsStore = store,
                settings = settings,
                model = Model(modelId = "model-1", displayName = "测试模型"),
                assistant = Assistant(name = "char"),
            ),
            // 变量作用域：chatKey = conversationId
            conversationId = "chat-1",
        )

        assertEquals("", engine.substitute("{{setvar::mood::happy}}", ctx))
        assertEquals("happy", engine.substitute("{{getvar::mood}}", ctx))
        assertEquals("", engine.substitute("{{setglobalvar::world::rain}}", ctx))
        assertEquals("rain", engine.substitute("{{getglobalvar::world}}", ctx))
        vars.flush()

        val saved = store.settingsFlow.value
        // 会话变量进 macroChatVariables[conversationId]，全局变量进 macroGlobalVariables，互不串门
        assertEquals(mapOf("mood" to "happy"), saved.macroChatVariables["chat-1"])
        assertEquals(mapOf("world" to "rain"), saved.macroGlobalVariables)
    }
}

/** 内存版 DataStore：数得清写了几次、还能卡住写盘（用来制造「写盘期间又写」的时序）。 */
private class TestDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow<Preferences>(emptyPreferences())
    private val lock = Mutex()

    val writes = AtomicInteger()

    @Volatile
    var writeGate: CompletableDeferred<Unit>? = null

    override val data: Flow<Preferences> = state.asStateFlow()

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        writes.incrementAndGet()
        writeGate?.await()
        return lock.withLock {
            val updated = transform(state.value)
            state.value = updated
            updated
        }
    }
}
