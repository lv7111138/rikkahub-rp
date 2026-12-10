package me.rerere.rikkahub.data.ai.macros

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore

/**
 * 变量存储：会话变量（`chatKey` = conversationId）与全局变量，写入 DataStore 持久化。
 *
 * 源实现：扩展规范（`SillyTavern 兼容规范`）
 * `data/ai/transformers/PlaceholderTransformer.kt` 里的 `private class SettingsMacroVars`，
 * 逐函数移植（dirty 表 / deleted 表 / [flush] 合并写回 / [get] 回退实时 flow）。
 *
 * ## 为什么 get 要回退实时 flow
 * `snapshot` 是本次生成开始时的设置快照，看不到上一轮、也看不到本 agentic 循环首步 flush 进
 * DataStore 的值。后续步骤若读不到首步写的变量，`{{getvar}}` 会渲染成空串，
 * 与前一步的提示词前缀分叉、打断供应商前缀缓存。所以读取顺序是：
 * 本实例 dirty → 实时 flow（[SettingsStore.settingsFlow]）→ 快照。
 *
 * ## 写盘策略
 * 所有修改先进内存表（dirty 记写入、deleted 记删除），[flush] 一次性合并写回，
 * 一次渲染只写一次盘。删除必须单独记账：只从 dirty 里抹掉的话，下一次 [get] 会从
 * flow/快照里把旧值读回来。
 *
 * ## 与源实现的两处差异（都是目标仓库 `SettingsStore` 接口更好，语义不变）
 * 1. 源 `settingsStore.update(settings)` 传整份设置，需要自己在外面 `settingsFlow.value` 取「最新」；
 *    目标 [SettingsStore.update] 的 lambda 拿到的就是锁内最新值，所以合并写回挪进 lambda 里，
 *    「读最新 → 合并 → 落盘」成一个原子操作，不会被并发写盖掉。
 * 2. 删掉某个会话的最后一个变量时，顺手把这个会话的空 Map 从 `macroChatVariables` 里摘掉；
 *    源实现会留下 `{"chatId": {}}` 这样的空壳（不影响读取，只是盘上越攒越脏）。
 *
 * 线程模型：实例按次创建（一次渲染一个），表只在渲染线程上读写；
 * [SettingsStore] 的读写本身是并发安全的。
 */
class SettingsMacroVars(
    private val settingsStore: SettingsStore,
    /** 本次生成开始时的设置快照：实时 flow 还没加载出真值（dummy）时的兜底。 */
    private val snapshot: Settings,
) : MacroVars {
    private val globalDirty = mutableMapOf<String, String>()
    private val chatDirty = mutableMapOf<String, MutableMap<String, String>>()
    private val globalDeleted = mutableSetOf<String>()
    private val chatDeleted = mutableMapOf<String, MutableSet<String>>()

    override fun get(chatKey: String?, name: String): String? {
        if (chatKey == null) {
            if (name in globalDeleted) return null
            globalDirty[name]?.let { return it }
        } else {
            if (name in chatDeleted[chatKey].orEmpty()) return null
            chatDirty[chatKey]?.get(name)?.let { return it }
        }
        val live = settingsStore.settingsFlow.value
        return if (chatKey == null) {
            live.macroGlobalVariables[name] ?: snapshot.macroGlobalVariables[name]
        } else {
            live.macroChatVariables[chatKey]?.get(name)
                ?: snapshot.macroChatVariables[chatKey]?.get(name)
        }
    }

    override fun set(chatKey: String?, name: String, value: String) {
        if (chatKey == null) {
            globalDirty[name] = value
            globalDeleted.remove(name)
        } else {
            chatDirty.getOrPut(chatKey) { mutableMapOf() }[name] = value
            chatDeleted[chatKey]?.remove(name)
        }
    }

    override fun inc(chatKey: String?, name: String): String {
        val current = get(chatKey, name)?.toLongOrNull() ?: 0L
        val next = current + 1
        set(chatKey, name, next.toString())
        return next.toString()
    }

    override fun dec(chatKey: String?, name: String): String {
        val current = get(chatKey, name)?.toLongOrNull() ?: 0L
        val next = current - 1
        set(chatKey, name, next.toString())
        return next.toString()
    }

    override fun add(chatKey: String?, name: String, value: String) {
        val current = get(chatKey, name)
        val left = current?.toLongOrNull()
        val right = value.toLongOrNull()
        val next = when {
            left != null && right != null -> (left + right).toString()
            current == null -> value
            else -> current + value
        }
        set(chatKey, name, next)
    }

    override fun has(chatKey: String?, name: String): Boolean = get(chatKey, name) != null

    override fun delete(chatKey: String?, name: String) {
        if (chatKey == null) {
            globalDirty.remove(name)
            globalDeleted.add(name)
        } else {
            chatDirty[chatKey]?.remove(name)
            chatDeleted.getOrPut(chatKey) { mutableSetOf() }.add(name)
        }
    }

    /** 有没有还没落盘的修改（[flush] 的空转判断，也给单测用）。 */
    fun hasPendingWrites(): Boolean =
        globalDirty.isNotEmpty() || chatDirty.isNotEmpty() || globalDeleted.isNotEmpty() || chatDeleted.isNotEmpty()

    /**
     * 把这一轮攒下的修改一次性合并写回 DataStore。
     *
     * 没有待写内容时直接返回（大多数渲染不写变量）；有内容时只写一次盘，
     * 且只把这次真正写出去的条目从内存表里清掉——写盘期间引擎若又写了同名字段，留在表里等下一次。
     */
    suspend fun flush() {
        if (!hasPendingWrites()) return

        // 先取快照：写盘是挂起操作，期间本实例可能继续被读写
        val globalWrites = globalDirty.toMap()
        val chatWrites = chatDirty.mapValues { it.value.toMap() }
        val globalDeletes = globalDeleted.toSet()
        val chatDeletes = chatDeleted.mapValues { it.value.toSet() }

        settingsStore.update { latest ->
            val newGlobal = latest.macroGlobalVariables.toMutableMap()
            globalDeletes.forEach { newGlobal.remove(it) }
            newGlobal.putAll(globalWrites)

            val newChat = latest.macroChatVariables.toMutableMap()
            chatDeletes.forEach { (chatKey, names) ->
                val vars = newChat[chatKey]?.toMutableMap() ?: return@forEach
                names.forEach { vars.remove(it) }
                // 空壳不再留在盘上（源实现会留）
                if (vars.isEmpty()) newChat.remove(chatKey) else newChat[chatKey] = vars
            }
            chatWrites.forEach { (chatKey, vars) ->
                val merged = newChat[chatKey]?.toMutableMap() ?: mutableMapOf()
                merged.putAll(vars)
                newChat[chatKey] = merged
            }

            latest.copy(
                macroGlobalVariables = newGlobal,
                macroChatVariables = newChat,
            )
        }

        // 写盘期间可能又写了新值：只清掉这次写出去的那些
        globalWrites.forEach { (name, value) -> if (globalDirty[name] == value) globalDirty.remove(name) }
        globalDeletes.forEach { globalDeleted.remove(it) }
        chatWrites.forEach { (chatKey, vars) ->
            val dirty = chatDirty[chatKey] ?: return@forEach
            vars.forEach { (name, value) -> if (dirty[name] == value) dirty.remove(name) }
            if (dirty.isEmpty()) chatDirty.remove(chatKey)
        }
        chatDeletes.forEach { (chatKey, names) ->
            val deleted = chatDeleted[chatKey] ?: return@forEach
            names.forEach { deleted.remove(it) }
            if (deleted.isEmpty()) chatDeleted.remove(chatKey)
        }
    }
}
