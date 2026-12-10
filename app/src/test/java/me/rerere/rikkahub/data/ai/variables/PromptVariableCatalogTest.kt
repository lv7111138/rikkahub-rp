package me.rerere.rikkahub.data.ai.variables

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.macros.InMemoryMacroVars
import me.rerere.rikkahub.data.ai.macros.MacroContext
import me.rerere.rikkahub.data.ai.macros.MacroEngine
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「可用变量」目录的诚实性检查。
 *
 * 目录只应该列**插进提示词后真的会被替换**的 key：列一个客户端不认的 `{{xxx}}`，
 * 用户插进去只会看到字面量，然后怀疑整个功能坏了。所以这里逐个 key 过一遍真实引擎。
 */
class PromptVariableCatalogTest {

    private val engine = MacroEngine(DefaultPlaceholderProvider.placeholders, InMemoryMacroVars)

    private fun ctx() = MacroContext(
        placeholder = PlaceholderCtx(
            context = null,
            settingsStore = null,
            settings = Settings(),
            model = Model(modelId = "model-1", displayName = "测试模型"),
            assistant = Assistant(),
        ),
        messages = emptyList(),
    )

    @Test
    fun `目录里每个变量都能被引擎替换`() {
        assertTrue("目录不能是空的", PromptVariableCatalog.variables.isNotEmpty())
        PromptVariableCatalog.variables.forEach { variable ->
            val literal = variable.insertion
            val out = engine.substitute(literal, ctx())
            assertFalse(
                "目录里的 $literal 没被替换（原样留在输出里）：$out",
                out.contains(literal),
            )
        }
    }

    @Test
    fun `模板变量不出现在提示词目录里`() {
        // {{message}} / {{role}} / {{time}} / {{date}} 只在助手的「消息模板」里生效，
        // 插进系统提示词是字面量，所以不能出现在这个目录里。
        // 注意 `time` / `date` 同时也是宏引擎的宏（{{time}} 取当前时间），那一条是有效的，
        // 这里只要求「模板变量」这一组不产出任何条目。
        assertTrue(
            "模板变量组不该有条目",
            PromptVariableCatalog.variables.none { it.group == PromptVariableGroup.MACRO },
        )
        assertTrue(
            "空分组要自动隐藏",
            PromptVariableCatalog.groups.none { it.first == PromptVariableGroup.MACRO },
        )
        assertTrue(
            "消息正文变量只该出现在消息模板里",
            PromptVariableCatalog.find("message") == null && PromptVariableCatalog.find("role") == null,
        )
    }
}
