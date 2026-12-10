package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 层级三态互斥（`AssistantRegexLayers.kt`）。
 *
 * 规则来自官方酒馆：`markdownOnly` 与 `promptOnly` 是同一枚硬币的两面，
 * 界面上「同时打开」没有意义，所以两个 setter 必须互相清掉对方。
 */
class AssistantRegexLayersTest {

    private fun regex() = AssistantRegex(
        id = Uuid.random(),
        name = "正则",
        findRegex = "a",
        replaceString = "b",
        affectingScope = setOf(AssistantAffectScope.ASSISTANT),
    )

    @Test
    fun `turning on visual only clears prompt only`() {
        val updated = regex().withPromptOnly(true).withVisualOnly(true)
        assertTrue(updated.visualOnly)
        assertFalse("三态互斥：不能两个都开", updated.promptOnly)
        assertFalse(updated.bothLayersActive)
    }

    @Test
    fun `turning on prompt only clears visual only`() {
        val updated = regex().withVisualOnly(true).withPromptOnly(true)
        assertTrue(updated.promptOnly)
        assertFalse("三态互斥：不能两个都开", updated.visualOnly)
        assertFalse(updated.bothLayersActive)
    }

    @Test
    fun `turning off one flag leaves the other alone`() {
        val visual = regex().withVisualOnly(true).withVisualOnly(false)
        assertFalse(visual.visualOnly)
        assertFalse(visual.promptOnly)
        assertTrue("两个都关 = 酒馆默认两层生效", visual.bothLayersActive)

        val prompt = regex().withPromptOnly(true).withVisualOnly(false)
        assertTrue("只关视觉不能顺手关掉提示词", prompt.promptOnly)
        assertFalse(prompt.visualOnly)
    }

    @Test
    fun `default regex affects both layers`() {
        assertTrue(regex().bothLayersActive)
    }
}
