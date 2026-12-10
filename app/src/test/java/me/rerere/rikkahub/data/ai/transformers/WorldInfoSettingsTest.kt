package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 全局世界书参数（`Settings.worldInfo*`）→ 注入器参数的接线。
 *
 * 两类保护：
 * 1. **不变量**：`Settings` 的字段默认值必须与 [WorldInfoRuntimeDefaults] 逐项相等
 *    ——否则"用户没改过设置"和"直接调 `transformMessages` 的默认参数"会走出两种行为；
 * 2. **真的被消费**：把某个参数改成非默认值，注入结果必须随之变化
 *    （扫描深度、min_activations 递增扫描、递归步数上限、溢出提示）。
 *
 * 注入器本身要 `TransformerContext`（含 Android `Context`），JVM 单测构造不出来，
 * 所以这里走的是生产代码同一条路径：`Settings.toWorldInfoRuntime()` → `transformMessages` 参数。
 */
class WorldInfoSettingsTest {

    // ==================== 工具 ====================

    private fun entry(
        content: String = "注入内容",
        keywords: List<String> = emptyList(),
        scanDepth: Int? = null,
        constantActive: Boolean = false,
    ) = PromptInjection.RegexInjection(
        name = content,
        content = content,
        keywords = keywords,
        scanDepth = scanDepth,
        constantActive = constantActive,
    )

    private fun bookOf(vararg entries: PromptInjection.RegexInjection): Lorebook =
        Lorebook(id = Uuid.random(), name = "测试书", entries = entries.toList())

    private fun chat(vararg lines: String): List<UIMessage> = listOf(
        UIMessage.system("系统提示词"),
        *lines.map { UIMessage.user(it) }.toTypedArray(),
    )

    private fun textOf(message: UIMessage): String =
        message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

    private fun allText(messages: List<UIMessage>): String = messages.joinToString("\n") { textOf(it) }

    /** 与生产路径一致：设置 → `WorldInfoRuntime` → `transformMessages` 参数。 */
    private fun run(
        messages: List<UIMessage>,
        book: Lorebook,
        settings: Settings = Settings(),
        onOverflow: () -> Unit = {},
    ): List<UIMessage> {
        val runtime = settings.toWorldInfoRuntime()
        return transformMessages(
            messages = messages,
            assistant = Assistant(name = "测试助手", lorebookIds = setOf(book.id)),
            modeInjections = emptyList(),
            lorebooks = listOf(book),
            worldInfoBudget = runtime.budget,
            worldInfoBudgetCap = runtime.budgetCap,
            worldInfoMinActivations = runtime.minActivations,
            worldInfoMinActivationsDepthMax = runtime.minActivationsDepthMax,
            worldInfoRecursive = runtime.recursive,
            worldInfoMaxRecursionSteps = runtime.maxRecursionSteps,
            worldInfoDepth = runtime.depth,
            worldInfoCharacterStrategy = runtime.characterStrategy,
            worldInfoOverflowAlert = runtime.overflowAlert,
            worldInfoUseGroupScoring = runtime.useGroupScoring,
            onOverflow = onOverflow,
        )
    }

    // ==================== 默认值不变量 ====================

    @Test
    fun `settings defaults equal runtime default constants`() {
        val runtime = Settings().toWorldInfoRuntime()

        assertEquals(WorldInfoRuntimeDefaults.BUDGET, runtime.budget)
        assertEquals(WorldInfoRuntimeDefaults.BUDGET_CAP, runtime.budgetCap)
        assertEquals(WorldInfoRuntimeDefaults.MIN_ACTIVATIONS, runtime.minActivations)
        assertEquals(WorldInfoRuntimeDefaults.MIN_ACTIVATIONS_DEPTH_MAX, runtime.minActivationsDepthMax)
        assertEquals(WorldInfoRuntimeDefaults.RECURSIVE, runtime.recursive)
        assertEquals(WorldInfoRuntimeDefaults.MAX_RECURSION_STEPS, runtime.maxRecursionSteps)
        assertEquals(WorldInfoRuntimeDefaults.DEPTH, runtime.depth)
        assertEquals(WorldInfoRuntimeDefaults.CHARACTER_STRATEGY, runtime.characterStrategy)
        assertEquals(WorldInfoRuntimeDefaults.OVERFLOW_ALERT, runtime.overflowAlert)
        assertEquals(WorldInfoRuntimeDefaults.USE_GROUP_SCORING, runtime.useGroupScoring)
    }

    @Test
    fun `budget default follows the source repo value`() {
        // 官方 world_info_budget 默认 25；源仓库因为不再按预算裁剪条目改成 100，本仓库跟随源仓库。
        // 这条断言防的是"顺手把常量改回官方 25、忘了设置默认值也是 100"。
        assertEquals(100, Settings().worldInfoBudget)
        assertEquals(100, WorldInfoRuntimeDefaults.BUDGET)
    }

    @Test
    fun `runtime snapshot takes every value from settings`() {
        val runtime = Settings(
            worldInfoBudget = 42,
            worldInfoBudgetCap = 512,
            worldInfoMinActivations = 3,
            worldInfoMinActivationsDepthMax = 8,
            worldInfoRecursive = true,
            worldInfoMaxRecursionSteps = 5,
            worldInfoDepth = 6,
            worldInfoCharacterStrategy = 2,
            worldInfoOverflowAlert = true,
            worldInfoUseGroupScoring = true,
        ).toWorldInfoRuntime()

        assertEquals(42, runtime.budget)
        assertEquals(512, runtime.budgetCap)
        assertEquals(3, runtime.minActivations)
        assertEquals(8, runtime.minActivationsDepthMax)
        assertEquals(true, runtime.recursive)
        assertEquals(5, runtime.maxRecursionSteps)
        assertEquals(6, runtime.depth)
        assertEquals(2, runtime.characterStrategy)
        assertEquals(true, runtime.overflowAlert)
        assertEquals(true, runtime.useGroupScoring)
    }

    // ==================== 改了值，注入行为要跟着变 ====================

    @Test
    fun `smaller scan depth activates fewer entries`() {
        // 关键词只在最旧的那条消息里：全局深度 1 扫不到，深度 3 能扫到
        val book = bookOf(entry(content = "古老设定", keywords = listOf("古老关键词")))
        val messages = chat("古老关键词", "中间发言", "最新发言")

        assertFalse(allText(run(messages, book, Settings(worldInfoDepth = 1))).contains("古老设定"))
        assertTrue(allText(run(messages, book, Settings(worldInfoDepth = 3))).contains("古老设定"))
    }

    @Test
    fun `min activations deepens the scan until enough entries are active`() {
        val book = bookOf(
            entry(content = "最新设定", keywords = listOf("最新关键词")),
            entry(content = "古老设定", keywords = listOf("古老关键词")),
        )
        // 深度 1 只扫最新一条 → 只可能命中"最新设定"
        val messages = chat("古老关键词", "中间发言", "最新关键词")

        val shallow = allText(run(messages, book, Settings(worldInfoDepth = 1)))
        assertTrue(shallow.contains("最新设定"))
        assertFalse(shallow.contains("古老设定"))

        // 要求至少 2 条 → 扫描深度逐级 +1（官方 buffer.advanceScan），走到深度 3 才看到最旧那条
        val deepened = allText(
            run(messages, book, Settings(worldInfoDepth = 1, worldInfoMinActivations = 2))
        )
        assertTrue(deepened.contains("最新设定"))
        assertTrue(deepened.contains("古老设定"))
    }

    @Test
    fun `max recursion steps caps the recursive scan`() {
        val book = bookOf(
            entry(content = "第一层内容甲", keywords = listOf("起始关键词")),
            entry(content = "第二层内容乙", keywords = listOf("第一层内容甲")),
            entry(content = "第三层内容丙", keywords = listOf("第二层内容乙")),
        )
        val messages = chat("起始关键词")

        // 不限步数（0）：一路递归到第三层
        val unlimited = allText(run(messages, book, Settings(worldInfoRecursive = true)))
        assertTrue(unlimited.contains("第二层内容乙"))
        assertTrue(unlimited.contains("第三层内容丙"))

        // 只给 1 步：递归只走一轮，第三层不激活
        val capped = allText(
            run(messages, book, Settings(worldInfoRecursive = true, worldInfoMaxRecursionSteps = 1))
        )
        assertTrue(capped.contains("第一层内容甲"))
        assertTrue(capped.contains("第二层内容乙"))
        assertFalse(capped.contains("第三层内容丙"))
    }

    @Test
    fun `recursive scan is off by default`() {
        val book = bookOf(
            entry(content = "第一层内容甲", keywords = listOf("起始关键词")),
            entry(content = "第二层内容乙", keywords = listOf("第一层内容甲")),
        )

        val text = allText(run(chat("起始关键词"), book, Settings()))

        assertTrue(text.contains("第一层内容甲"))
        assertFalse(text.contains("第二层内容乙"))
    }

    @Test
    fun `overflow alert follows the setting`() {
        val book = bookOf(
            entry(content = "常驻一", constantActive = true),
            entry(content = "常驻二", constantActive = true),
        )
        val messages = chat("随便说说")
        var fired = 0

        // 关着：命中 2 条 > 上限 1，也不提示
        run(messages, book, Settings(worldInfoBudgetCap = 1, worldInfoOverflowAlert = false)) { fired++ }
        assertEquals(0, fired)

        // 打开：同上条件，提示一次
        run(messages, book, Settings(worldInfoBudgetCap = 1, worldInfoOverflowAlert = true)) { fired++ }
        assertEquals(1, fired)
    }

    @Test
    fun `budget never trims activated entries`() {
        // 与源仓库一致：world_info_budget 不参与筛选（只登记不消费），
        // 所以把它改成 1 也不会少注入条目——改回来是"假开关"，这条测试把现状钉住。
        val book = bookOf(
            entry(content = "常驻一", constantActive = true),
            entry(content = "常驻二", constantActive = true),
        )
        val messages = chat("随便说说")

        val tiny = allText(run(messages, book, Settings(worldInfoBudget = 1)))
        val wide = allText(run(messages, book, Settings(worldInfoBudget = 100)))

        assertEquals(wide, tiny)
        assertTrue(tiny.contains("常驻一"))
        assertTrue(tiny.contains("常驻二"))
    }
}
