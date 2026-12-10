package me.rerere.rikkahub.data.ai.macros

/**
 * 进程内变量存储：**只给纯 JVM 单测当替身**，生产路径用 [SettingsMacroVars]（落 DataStore）。
 *
 * 语义与生产实现一致（local 按会话 id 隔离、global 全局、inc/dec/add 的数值与非数值行为一致），
 * 差别只有「不落盘」：单测不需要为每个用例起一个 DataStore。
 */
object InMemoryMacroVars : MacroVars {
    private val locals = mutableMapOf<String, MutableMap<String, String>>()
    private val globals = mutableMapOf<String, String>()

    private fun local(chatKey: String): MutableMap<String, String> =
        locals.getOrPut(chatKey) { mutableMapOf() }

    @Synchronized
    override fun get(chatKey: String?, name: String): String? =
        if (chatKey == null) globals[name] else locals[chatKey]?.get(name)

    @Synchronized
    override fun set(chatKey: String?, name: String, value: String) {
        if (chatKey == null) globals[name] = value else local(chatKey)[name] = value
    }

    @Synchronized
    override fun inc(chatKey: String?, name: String): String {
        val next = (get(chatKey, name)?.toLongOrNull() ?: 0L) + 1
        set(chatKey, name, next.toString())
        return next.toString()
    }

    @Synchronized
    override fun dec(chatKey: String?, name: String): String {
        val next = (get(chatKey, name)?.toLongOrNull() ?: 0L) - 1
        set(chatKey, name, next.toString())
        return next.toString()
    }

    @Synchronized
    override fun add(chatKey: String?, name: String, value: String) {
        val current = get(chatKey, name)
        val left = current?.toLongOrNull()
        val right = value.toLongOrNull()
        set(
            chatKey,
            name,
            when {
                left != null && right != null -> (left + right).toString()
                current == null -> value
                else -> current + value
            },
        )
    }

    @Synchronized
    override fun has(chatKey: String?, name: String): Boolean = get(chatKey, name) != null

    @Synchronized
    override fun delete(chatKey: String?, name: String) {
        if (chatKey == null) globals.remove(name) else locals[chatKey]?.remove(name)
    }

    /** 单测用：清空所有变量，避免用例之间互相污染。 */
    @Synchronized
    fun clear() {
        locals.clear()
        globals.clear()
    }
}
