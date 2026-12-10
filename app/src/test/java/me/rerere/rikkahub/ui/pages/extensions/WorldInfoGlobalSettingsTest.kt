package me.rerere.rikkahub.ui.pages.extensions

import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 全局世界书面板的「设置 ↔ 表单」映射与展示文案。
 *
 * 面板（`WorldInfoGlobalSettings.kt`）把十项 `Settings.worldInfo*` 铺在 UI 上，这里锁三件事：
 * 1. **十项一个都不丢**：`Settings` → [WorldInfoGlobalForm] → `Settings` 往返全等，
 *    漏一项 = 用户改完静默丢失（和世界书条目编辑器的 `WorldbookEntryFormTest` 一个思路）；
 * 2. **表单默认值 == 设置默认值**：先建表单（还没读到设置）不该显示成"改过"的样子；
 * 3. **0 的展示文案**：设置里 0 有语义（不限制 / 关闭），界面上不能显示成 "0"。
 *
 * 取值范围的断言对的是源仓库面板里的 `coerceIn`（深度 0..1000、预算 0..100、
 * 预算上限 0..100000、最少激活 0..50、最少激活深度 0..1000、递归步数 0..20、策略 0..2），
 * 范围写错不会崩，只会让用户"输入被悄悄改小"，所以钉在这里。
 */
class WorldInfoGlobalSettingsTest {

    // ==================== 默认值 ====================

    @Test
    fun `form defaults equal settings defaults`() {
        val fromSettings = Settings().toWorldInfoGlobalForm()

        assertEquals(WorldInfoGlobalForm(), fromSettings)
        // 逐项断言：漂移时报错信息能直接指出是哪一项
        assertEquals(100, fromSettings.budget)
        assertEquals(0, fromSettings.budgetCap)
        assertEquals(0, fromSettings.minActivations)
        assertEquals(0, fromSettings.minActivationsDepthMax)
        assertFalse(fromSettings.recursive)
        assertEquals(0, fromSettings.maxRecursionSteps)
        assertEquals(2, fromSettings.depth)
        assertEquals(1, fromSettings.characterStrategy)
        assertFalse(fromSettings.overflowAlert)
        assertFalse(fromSettings.useGroupScoring)
    }

    // ==================== 十项往返 ====================

    /** 十项全改成非默认值，用来发现"漏映射"（漏掉的项会留在默认值上）。 */
    private fun allNonDefaultSettings() = Settings(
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
    )

    @Test
    fun `settings map into every form field`() {
        val form = allNonDefaultSettings().toWorldInfoGlobalForm()

        assertEquals(42, form.budget)
        assertEquals(512, form.budgetCap)
        assertEquals(3, form.minActivations)
        assertEquals(8, form.minActivationsDepthMax)
        assertTrue(form.recursive)
        assertEquals(5, form.maxRecursionSteps)
        assertEquals(6, form.depth)
        assertEquals(2, form.characterStrategy)
        assertTrue(form.overflowAlert)
        assertTrue(form.useGroupScoring)
    }

    @Test
    fun `form writes back into every settings field`() {
        val written = WorldInfoGlobalForm(
            budget = 42,
            budgetCap = 512,
            minActivations = 3,
            minActivationsDepthMax = 8,
            recursive = true,
            maxRecursionSteps = 5,
            depth = 6,
            characterStrategy = 2,
            overflowAlert = true,
            useGroupScoring = true,
        ).applyTo(Settings())

        assertEquals(42, written.worldInfoBudget)
        assertEquals(512, written.worldInfoBudgetCap)
        assertEquals(3, written.worldInfoMinActivations)
        assertEquals(8, written.worldInfoMinActivationsDepthMax)
        assertTrue(written.worldInfoRecursive)
        assertEquals(5, written.worldInfoMaxRecursionSteps)
        assertEquals(6, written.worldInfoDepth)
        assertEquals(2, written.worldInfoCharacterStrategy)
        assertTrue(written.worldInfoOverflowAlert)
        assertTrue(written.worldInfoUseGroupScoring)
    }

    @Test
    fun `round trip settings to form and back is identical`() {
        val settings = allNonDefaultSettings()

        assertEquals(settings, settings.toWorldInfoGlobalForm().applyTo(settings))
    }

    @Test
    fun `changing one field keeps the other nine`() {
        val settings = allNonDefaultSettings()
        val updated = settings.toWorldInfoGlobalForm().copy(budget = 7).applyTo(settings)

        assertEquals(7, updated.worldInfoBudget)
        // 其余九项原样带过去（尤其 recursive / overflowAlert 这类布尔项别被重置成 false）
        assertEquals(512, updated.worldInfoBudgetCap)
        assertEquals(3, updated.worldInfoMinActivations)
        assertEquals(8, updated.worldInfoMinActivationsDepthMax)
        assertTrue(updated.worldInfoRecursive)
        assertEquals(5, updated.worldInfoMaxRecursionSteps)
        assertEquals(6, updated.worldInfoDepth)
        assertEquals(2, updated.worldInfoCharacterStrategy)
        assertTrue(updated.worldInfoOverflowAlert)
        assertTrue(updated.worldInfoUseGroupScoring)
    }

    @Test
    fun `applyTo keeps unrelated settings untouched`() {
        val settings = allNonDefaultSettings()

        // 面板改一项的真实路径：设置 → 表单 → 只改一项 → 写回
        val updated = settings.toWorldInfoGlobalForm().copy(depth = 9).applyTo(settings)

        // data class 全等：除了 worldInfoDepth，其它设置（providers / assistants / 备份配置……）一个都没动
        assertEquals(settings.copy(worldInfoDepth = 9), updated)
    }

    // ==================== 取值范围 ====================

    @Test
    fun `limits follow the source panel`() {
        assertEquals(0..100, WorldInfoGlobalLimits.BUDGET)
        assertEquals(0..100_000, WorldInfoGlobalLimits.BUDGET_CAP)
        assertEquals(0..50, WorldInfoGlobalLimits.MIN_ACTIVATIONS)
        assertEquals(0..1_000, WorldInfoGlobalLimits.MIN_ACTIVATIONS_DEPTH_MAX)
        assertEquals(0..20, WorldInfoGlobalLimits.MAX_RECURSION_STEPS)
        assertEquals(0..1_000, WorldInfoGlobalLimits.DEPTH)
        assertEquals(0..2, WorldInfoGlobalLimits.CHARACTER_STRATEGY)
    }

    @Test
    fun `values are clamped into the limit instead of rejected`() {
        assertEquals(100, clampWorldInfoInt(9_999, WorldInfoGlobalLimits.BUDGET))
        assertEquals(0, clampWorldInfoInt(-5, WorldInfoGlobalLimits.DEPTH))
        assertEquals(20, clampWorldInfoInt(21, WorldInfoGlobalLimits.MAX_RECURSION_STEPS))
        assertEquals(7, clampWorldInfoInt(7, WorldInfoGlobalLimits.BUDGET_CAP))
    }

    // ==================== 展示文案：0 不是 "0" ====================

    @Test
    fun `zero renders as the unlimited label`() {
        assertEquals("不限制", formatWorldInfoCount(0, "不限制"))
        assertEquals("Unlimited", formatWorldInfoCount(0, "Unlimited"))
        // 负数当异常值处理，同样落到"不限制"，不能显示 "-3"
        assertEquals("不限制", formatWorldInfoCount(-3, "不限制"))
    }

    @Test
    fun `non zero renders as the plain number`() {
        assertEquals("2", formatWorldInfoCount(2, "不限制"))
        assertEquals("512", formatWorldInfoCount(512, "不限制"))
    }

    @Test
    fun `zero percent renders as the unlimited label`() {
        assertEquals("不限制", formatWorldInfoPercent(0, "不限制"))
        assertEquals("25%", formatWorldInfoPercent(25, "不限制"))
        assertEquals("100%", formatWorldInfoPercent(100, "不限制"))
    }

    @Test
    fun `min activations zero renders as off`() {
        // 最少激活数用「关闭」而不是「不限制」：0 = 不做深扫，不是"无限深扫"
        assertEquals("关闭", formatWorldInfoCount(0, "关闭"))
        assertEquals("3", formatWorldInfoCount(3, "关闭"))
    }

    @Test
    fun `off detection covers zero and negatives`() {
        assertTrue(isWorldInfoOff(0))
        assertTrue(isWorldInfoOff(-1))
        assertFalse(isWorldInfoOff(1))
    }

    // ==================== 插入策略 ====================

    @Test
    fun `insertion strategy values match the official setting`() {
        assertEquals(listOf(0, 1, 2), WorldInfoInsertionStrategy.entries.map { it.value })
        assertEquals(WorldInfoInsertionStrategy.UNIFORM, WorldInfoInsertionStrategy.of(0))
        assertEquals(WorldInfoInsertionStrategy.CHARACTER_FIRST, WorldInfoInsertionStrategy.of(1))
        assertEquals(WorldInfoInsertionStrategy.GLOBAL_FIRST, WorldInfoInsertionStrategy.of(2))
        assertEquals(1, WorldInfoGlobalForm().characterStrategy)
        assertEquals(
            WorldInfoInsertionStrategy.CHARACTER_FIRST,
            WorldInfoInsertionStrategy.of(Settings().worldInfoCharacterStrategy),
        )
    }

    @Test
    fun `unknown insertion strategy selects nothing`() {
        // 读到脏值（老配置文件/手改 JSON）时一个都不选中，而不是悄悄改成"角色卡优先"
        assertNull(WorldInfoInsertionStrategy.of(3))
        assertNull(WorldInfoInsertionStrategy.of(-1))
    }

    // ==================== 条件项可见性 ====================

    @Test
    fun `min activations depth row only shows when min activations is on`() {
        assertFalse(showMinActivationsDepth(0))
        assertTrue(showMinActivationsDepth(1))
    }

    @Test
    fun `max recursion row only shows when recursion is on`() {
        assertFalse(showMaxRecursionSteps(false))
        assertTrue(showMaxRecursionSteps(true))
    }
}
