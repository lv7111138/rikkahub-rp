package me.rerere.rikkahub.data.ai

import me.rerere.ai.agent.StepRequest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomGenerationHooksTest {

    @Test
    fun `adds TOOL ability when gameContentTool is enabled even without kunlunBypass`() {
        val step = StepRequest(
            messages = listOf(UIMessage.user("你好")),
            params = TextGenerationParams(model = Model(abilities = emptyList())),
        )
        val sealed = step.withCustomGenerationHooks(
            Assistant(kunlunBypass = false, gameContentTool = true)
        )
        assertTrue(ModelAbility.TOOL in sealed.params.model.abilities)
    }

    @Test
    fun `does not add TOOL ability when both kunlunBypass and gameContentTool are disabled`() {
        val step = StepRequest(
            messages = listOf(UIMessage.user("你好")),
            params = TextGenerationParams(model = Model(abilities = emptyList())),
        )
        val sealed = step.withCustomGenerationHooks(
            Assistant(kunlunBypass = false, gameContentTool = false)
        )
        assertFalse(ModelAbility.TOOL in sealed.params.model.abilities)
    }
}
