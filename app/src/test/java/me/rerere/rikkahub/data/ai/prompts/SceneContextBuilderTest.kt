package me.rerere.rikkahub.data.ai.prompts

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.PromptInjection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 设定上下文：用户把设定全放在系统提示词里，只有开场在世界书，
 * 所以两条都必须真的进上下文——尤其不能被几百字的截断削掉。
 *
 * 另外两条是「摘要兜底」与「人设」：助手级摘要 > 全局摘要 > 系统提示词。
 */
class SceneContextBuilderTest {

    private fun message(text: String) = MessageNode(
        messages = listOf(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(text)))),
    )

    private fun conversation(vararg texts: String, customPrompt: String? = null) = Conversation(
        assistantId = Uuid.random(),
        messageNodes = texts.map { message(it) },
        customSystemPrompt = customPrompt,
    )

    @Test
    fun `long system prompt is not truncated away`() {
        val longSetting = "设定".repeat(1500) // 3000 字，远超原来的 900 字上限
        val assistant = Assistant(name = "测试", systemPrompt = longSetting)
        val context = SceneContextBuilder.build(Settings(), conversation("正文"), assistant)
        assertTrue("长设定必须整段进来", context.contains("设定".repeat(400)))
    }

    @Test
    fun `conversation level system prompt is included`() {
        val assistant = Assistant(name = "测试", systemPrompt = "助手设定")
        val context = SceneContextBuilder.build(
            Settings(),
            conversation("正文", customPrompt = "对话级补充设定"),
            assistant,
        )
        assertTrue(context.contains("助手设定"))
        assertTrue(context.contains("对话级补充设定"))
    }

    @Test
    fun `persona nickname is included`() {
        // 目标仓库没有独立 persona 实体：玩家身份取「显示设置 · 用户昵称」
        val context = SceneContextBuilder.build(
            Settings(),
            conversation("正文"),
            Assistant(name = "测试"),
        )
        assertFalse("没填昵称时不该凭空造玩家设定", context.contains("【玩家设定】"))
    }

    @Test
    fun `global snippet is used when assistant has none`() {
        val settings = Settings(advanceContextSnippet = "全局：青岛老城，林若薇是烘焙坊店长")
        val assistant = Assistant(name = "测试", systemPrompt = "助手系统提示词")
        val context = SceneContextBuilder.build(settings, conversation("正文"), assistant)
        assertTrue("助手没填摘要时必须回退全局那份", context.contains("青岛老城"))
        assertFalse("有摘要时不再送整份系统提示词", context.contains("助手系统提示词"))
    }

    @Test
    fun `assistant snippet wins over global snippet`() {
        val settings = Settings(advanceContextSnippet = "全局：这段不该出现")
        val assistant = Assistant(
            name = "测试",
            advanceContextSnippet = "助手：这段该出现",
        )
        val context = SceneContextBuilder.build(settings, conversation("正文"), assistant)
        assertTrue(context.contains("这段该出现"))
        assertFalse(context.contains("这段不该出现"))
    }

    @Test
    fun `triggered lorebook entry is included and untriggered is not`() {
        val hit = PromptInjection.RegexInjection(
            content = "林若薇在市一院做护士，腰有旧伤",
            keywords = listOf("林若薇"),
            enabled = true,
        )
        val miss = PromptInjection.RegexInjection(
            content = "这条不该出现",
            keywords = listOf("从未出现的词"),
            enabled = true,
        )
        val book = Lorebook(name = "世界书", enabled = true, entries = listOf(hit, miss))
        val assistant = Assistant(name = "测试", lorebookIds = setOf(book.id))
        val settings = Settings(lorebooks = listOf(book))
        val context = SceneContextBuilder.build(settings, conversation("林若薇推门进来"), assistant)
        assertTrue(context.contains("腰有旧伤"))
        assertTrue(!context.contains("这条不该出现"))
    }

    @Test
    fun `static setting excludes dynamic lorebook while buildMatchedLorebook extracts triggered entries`() {
        val hit = PromptInjection.RegexInjection(
            content = "林若薇在市一院做护士，腰有旧伤",
            keywords = listOf("林若薇"),
            enabled = true,
        )
        val miss = PromptInjection.RegexInjection(
            content = "这条不该出现",
            keywords = listOf("从未出现的词"),
            enabled = true,
        )
        val book = Lorebook(name = "世界书", enabled = true, entries = listOf(hit, miss))
        val assistant = Assistant(
            name = "测试",
            advanceContextSnippet = "静态人设：烘焙坊店长",
            lorebookIds = setOf(book.id),
        )
        val settings = Settings(lorebooks = listOf(book))
        val conv = conversation("林若薇推门进来")

        val staticPart = SceneContextBuilder.buildStaticSetting(settings, conv, assistant)
        assertTrue(staticPart.contains("【角色设定】"))
        assertTrue(staticPart.contains("烘焙坊店长"))
        assertFalse(staticPart.contains("【世界书"))
        assertFalse(staticPart.contains("腰有旧伤"))

        val lorePart = SceneContextBuilder.buildMatchedLorebook(settings, conv, assistant)
        assertTrue(lorePart.contains("【世界书 · 与当前剧情相关的设定】"))
        assertTrue(lorePart.contains("腰有旧伤"))
        assertFalse(lorePart.contains("这条不该出现"))
    }
}
