package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.CharacterArtConfig
import me.rerere.rikkahub.data.model.CharacterArtLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 角色立绘背景的出场角色标记解析（源实现：data/ai/SceneTags.kt）
 */
class SceneTagsTest {

    private fun reply(text: String) = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(UIMessagePart.Text(text)),
    )

    // ── 标记格式 ──

    @Test
    fun `plain tag yields character name`() {
        val match = extractSceneCharacterMatch("<scene>Rikka</scene>\n正文开始")
        assertEquals("Rikka", match?.name)
        assertEquals(true, match?.closed)
        assertEquals(emptyList<String>(), match?.variants)
    }

    @Test
    fun `tag attributes become variant labels`() {
        val match = extractSceneCharacterMatch("<scene 事后 欣慰>林若薇</scene>正文")
        assertEquals("林若薇", match?.name)
        assertEquals(listOf("事后", "欣慰"), match?.variants)
    }

    @Test
    fun `full width angle brackets are accepted`() {
        assertEquals("林若薇", extractSceneCharacterMatch("＜scene＞林若薇＜/scene＞正文")?.name)
        assertEquals(listOf("事后"), extractSceneCharacterMatch("＜scene 事后＞林若薇＜/scene＞")?.variants)
    }

    @Test
    fun `alias tag names are accepted`() {
        assertEquals("Alice", extractSceneCharacterMatch("<character>Alice</character>")?.name)
        assertEquals("小明", extractSceneCharacterMatch("<角色>小明</角色>")?.name)
    }

    @Test
    fun `tag names are case insensitive`() {
        assertEquals("Rikka", extractSceneCharacterMatch("<SCENE>Rikka</SCENE>")?.name)
    }

    @Test
    fun `surrounding whitespace is trimmed`() {
        assertEquals("Rikka", extractSceneCharacterMatch("< scene >  Rikka  < / scene >")?.name)
    }

    // ── 无标记 / 脏输入 ──

    @Test
    fun `text without tag yields nothing`() {
        assertNull(extractSceneCharacterMatch("普通回复，没有任何标记"))
        assertNull(extractSceneCharacter("普通回复"))
        assertNull(extractSceneCharacterMatch(""))
    }

    @Test
    fun `empty tag body yields nothing`() {
        assertNull(extractSceneCharacterMatch("<scene></scene>正文"))
        assertNull(extractSceneCharacterMatch("<scene 事后>   </scene>正文"))
    }

    @Test
    fun `first tag of a reply wins even when more characters appear`() {
        val text = "<scene>林若薇</scene>正文<scene>苏念</scene>另一段"
        assertEquals("林若薇", extractSceneCharacterMatch(text)?.name)
    }

    @Test
    fun `unclosed trailing tag is a temporary match`() {
        val match = extractSceneCharacterMatch("正文<scene>Rik")
        assertEquals("Rik", match?.name)
        assertFalse(match!!.closed)
    }

    @Test
    fun `unclosed tag does not override a closed one`() {
        val text = "<scene>Rikka</scene>正文<scene>林"
        assertEquals("Rikka", extractSceneCharacterMatch(text)?.name)
        assertEquals(true, extractSceneCharacterMatch(text)?.closed)
    }

    @Test
    fun `closed only extraction ignores the streaming tag`() {
        assertNull(extractClosedSceneCharacter("正文<scene>Rik"))
        assertEquals("Rikka", extractClosedSceneCharacter("<scene>Rikka</scene>正文")?.name)
    }

    @Test
    fun `think blocks are not treated as scene markers`() {
        // 思考块标签在源码里拼出来，避免被编辑器当成真标签
        val thinkOpen = "<" + "think>"
        val thinkClose = "</" + "think>"
        val text = thinkOpen + "<scene>内心角色</scene>" + thinkClose + "<scene>Rikka</scene>正文"
        assertEquals("Rikka", extractSceneCharacterMatch(text)?.name)
        // 只有思考块里有标记时不算出场角色
        assertNull(extractSceneCharacterMatch(thinkOpen + "<scene>内心角色</scene>" + thinkClose + "正文"))
    }

    @Test
    fun `garbage tags do not crash and yield nothing`() {
        assertNull(extractSceneCharacterMatch("<scene"))
        assertNull(extractSceneCharacterMatch("</scene>"))
        assertNull(extractSceneCharacterMatch("<scene></character>"))
        assertNull(extractSceneCharacterMatch("<<>>"))
    }

    // ── 差分标签归一化 ──

    @Test
    fun `nsfw stage aliases collapse to chinese stage labels`() {
        assertEquals(listOf("事前"), extractSceneCharacterMatch("<scene 1>A</scene>")?.variants)
        assertEquals(listOf("事中"), extractSceneCharacterMatch("<scene during>B</scene>")?.variants)
        assertEquals(listOf("事后"), extractSceneCharacterMatch("<scene after>C</scene>")?.variants)
        assertEquals(listOf("事前"), extractSceneCharacterMatch("<scene 前戏>A</scene>")?.variants)
        assertEquals(listOf("事中"), extractSceneCharacterMatch("<scene 正戏>B</scene>")?.variants)
        assertEquals(listOf("事后"), extractSceneCharacterMatch("<scene 余韵>C</scene>")?.variants)
    }

    @Test
    fun `nsfw prefix is dropped when other labels follow`() {
        assertEquals(
            listOf("事中", "欣慰"),
            extractSceneCharacterMatch("<scene nsfw=事中 欣慰>A</scene>")?.variants,
        )
        assertEquals(listOf("nsfw"), extractSceneCharacterMatch("<scene nsfw>A</scene>")?.variants)
    }

    @Test
    fun `custom labels are kept as written and deduplicated`() {
        assertEquals(
            listOf("薄纱睡衣"),
            extractSceneCharacterMatch("<scene 薄纱睡衣>A</scene>")?.variants,
        )
        assertEquals(
            listOf("事后", "欣慰"),
            extractSceneCharacterMatch("<scene 事后 事后 欣慰>A</scene>")?.variants,
        )
    }

    @Test
    fun `canonicalize keeps unknown tokens`() {
        assertEquals("薄纱睡衣", canonicalizeVariantToken("薄纱睡衣"))
        assertEquals("事后", canonicalizeVariantToken("事后"))
    }

    // ── 历史扫描 ──

    @Test
    fun `scan uses the latest marked reply`() {
        val messages = listOf(
            reply("<scene>林若薇</scene>第一段"),
            UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("继续"))),
            reply("<scene 事后>苏念</scene>第二段"),
        )
        val match = scanLastSceneCharacter(messages)
        assertEquals("苏念", match?.name)
        assertEquals(listOf("事后"), match?.variants)
    }

    @Test
    fun `scan skips replies without markers`() {
        val messages = listOf(
            reply("<scene>林若薇</scene>第一段"),
            reply("普通回复"),
        )
        assertEquals("林若薇", scanLastSceneCharacter(messages)?.name)
    }

    @Test
    fun `scan falls back to reasoning content`() {
        val messages = listOf(
            UIMessage(
                role = MessageRole.ASSISTANT,
                parts = listOf(
                    UIMessagePart.Reasoning(reasoning = "<scene>林若薇</scene>"),
                    UIMessagePart.Text("正文没有标记"),
                ),
            ),
        )
        assertEquals("林若薇", scanLastSceneCharacter(messages)?.name)
    }

    @Test
    fun `scan returns null when nothing is marked`() {
        assertNull(scanLastSceneCharacter(listOf(reply("普通回复"))))
        assertNull(scanLastSceneCharacter(emptyList()))
    }

    // ── 显示/复制剥离 ──

    @Test
    fun `display strip removes the scene tag and keeps the text`() {
        val stripped = "<scene 事后 欣慰>林若薇</scene>\n第一行\n第二行".removeSceneTags()
        assertFalse(stripped.contains("<scene"))
        assertTrue(stripped.contains("第一行"))
        assertTrue(stripped.contains("第二行"))
    }

    @Test
    fun `display strip removes invented variant tags`() {
        assertEquals("正文", "<scene_log>Rikka</scene_log>正文".removeSceneTags().trim())
    }

    @Test
    fun `display strip removes orphan tags but keeps unrelated text`() {
        assertEquals("正文", "<scene>Rikka</scene>正文".removeSceneTags())
        // 末尾未闭合的标签按"流式标签"整体剥掉（连后面的内容一起），这是源实现的行为
        assertEquals("", "<scene>正文".removeSceneTags().trim())
        assertEquals("A", "A <scene> 和 B".removeSceneTags().trim())
        assertEquals("没有标记", "没有标记".removeSceneTags())
    }

    // ── 注入提示词 ──

    @Test
    fun `instruction lists configured labels and definitions`() {
        val instruction = buildSceneTagInstruction(
            CharacterArtConfig(
                labels = listOf(
                    CharacterArtLabel(name = "事后", definition = "剧情收尾阶段"),
                    CharacterArtLabel(name = "开心", definition = ""),
                )
            )
        )
        assertTrue(instruction.contains("<scene>Character Name</scene>"))
        assertTrue(instruction.contains("Available state labels: 事后, 开心"))
        assertTrue(instruction.contains("事后 = 剧情收尾阶段"))
        assertTrue(instruction.contains("exactly once"))
    }

    @Test
    fun `instruction without labels omits the label bullet`() {
        val instruction = buildSceneTagInstruction(CharacterArtConfig())
        assertFalse(instruction.contains("Available state labels"))
        assertFalse(instruction.contains("Label definitions"))
        assertTrue(instruction.contains("exactly once"))
    }
}
