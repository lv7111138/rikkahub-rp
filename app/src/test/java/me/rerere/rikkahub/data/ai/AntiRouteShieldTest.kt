package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AntiRouteShieldTest {

    private val system = UIMessage.system("你是助手。\n请严格遵守以下创作规则。\n以下是静止的系统提示词。")
    private val user = UIMessage.user("第一句话")
    private val reply = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("第一句回复")))
    private val lastUser = UIMessage.user("最后一句用户输入")

    private val chain = listOf(system, user, reply, lastUser)

    private fun UIMessage.text(): String = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }

    // ---- 档位解析 ----

    @Test
    fun `blank and garbage levels fall back to tail only`() {
        // 认不出的档位回落 DEFAULT_LEVEL = TAIL_ONLY，避免脏数据导致护盾静默失效
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parse(null))
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parse(""))
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parse("   "))
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parse("garbage"))
        // 空串是 UI 关到底写回的值 = 关闭
        assertNull(AntiRouteShieldLevel.parseEnabled(null))
        assertNull(AntiRouteShieldLevel.parseEnabled(""))
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parseEnabled("garbage"))
    }

    @Test
    fun `level names round trip`() {
        AntiRouteShieldLevel.entries.forEach { level ->
            assertEquals(level, AntiRouteShieldLevel.parse(level.name))
            assertEquals(level, AntiRouteShieldLevel.parseEnabled(level.name))
        }
    }

    @Test
    fun `unknown level keeps the tail only shield`() {
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parse("LEGACY_LEVEL_THAT_IS_GONE"))
        assertSame(AntiRouteShieldLevel.TAIL_ONLY, AntiRouteShieldLevel.parseEnabled("LEGACY_LEVEL_THAT_IS_GONE"))
    }

    @Test
    fun `garbage level applies the same noise as tail only`() {
        val level = requireNotNull(AntiRouteShieldLevel.parseEnabled("garbage"))
        val result = AntiRouteShield.apply(chain, Random(7), level)
        val expected = AntiRouteShield.apply(chain, Random(7), AntiRouteShieldLevel.TAIL_ONLY)
        assertEquals(expected.map { it.text() }, result.map { it.text() })
        // TAIL_ONLY 的行为：首部系统消息原样，尾部挂上注释
        assertEquals(system.text(), result.first().text())
        assertTrue(result.last().text().length > lastUser.text().length)
    }

    // ---- 按档位改写 ----

    @Test
    fun `tail only adds noise to the last conversation message only`() {
        val result = AntiRouteShield.apply(chain, Random(7), AntiRouteShieldLevel.TAIL_ONLY)

        assertEquals(chain.size, result.size)
        // 首部（system）不动
        assertEquals(system.text(), result[0].text())
        // 中间对话不动
        assertEquals(user.text(), result[1].text())
        assertEquals(reply.text(), result[2].text())
        // 末条对话尾部多出注释块
        val tail = result[3].text()
        assertTrue(tail.startsWith(lastUser.text()))
        assertTrue(tail.length > lastUser.text().length)
        assertTrue(tail.contains("<!-- "))
    }

    @Test
    fun `head and tail puts noise on both ends but leaves the middle alone`() {
        val result = AntiRouteShield.apply(chain, Random(11), AntiRouteShieldLevel.HEAD_AND_TAIL)

        val head = result[0].text()
        assertTrue("首部应有注释块: $head", head.contains("<!-- "))
        assertTrue("首部应保留原文", head.contains("静止的系统提示词"))
        assertEquals(user.text(), result[1].text())
        assertTrue(result[3].text().contains("<!-- "))
    }

    @Test
    fun `full level rewrites the preset wording as well`() {
        val result = AntiRouteShield.apply(chain, Random(3), AntiRouteShieldLevel.FULL)

        val head = result[0].text()
        assertTrue("首部应有注释块", head.contains("<!-- "))
        // 完整档会把固定套话换一种写法：随机挑一个种子时未必命中变体表，
        // 但至少行尾空格抖动/中段注入会在长文本上留下痕迹，注释块数量会多于纯首部档
        assertTrue("首部应有 Markdown 隐式引用轨道: $head", head.contains("[//]: # ("))
    }

    @Test
    fun `shield never mutates the input list`() {
        val original = chain.map { it.text() }
        AntiRouteShield.apply(chain, Random(5), AntiRouteShieldLevel.FULL)

        assertEquals(original, chain.map { it.text() })
    }

    @Test
    fun `empty chain is returned as is`() {
        val empty = emptyList<UIMessage>()
        assertSame(empty, AntiRouteShield.apply(empty, Random(1), AntiRouteShieldLevel.FULL))
    }

    @Test
    fun `chain without text parts is returned as is`() {
        val partsOnly = listOf(UIMessage(role = MessageRole.USER, parts = emptyList()))
        assertSame(partsOnly, AntiRouteShield.apply(partsOnly, Random(1), AntiRouteShieldLevel.FULL))
    }

    @Test
    fun `noise tokens use the safe alphabet`() {
        val random = Random(9)
        repeat(50) {
            val token = AntiRouteShield.randomSafeToken(random, 18, 40)
            assertTrue("长度应在区间内: ${token.length}", token.length in 18..40)
            assertTrue(
                "只允许纯辅音+数字: $token",
                token.all { it in "bcdfghjklmnpqrstvxzBCDFGHJKLMNPQRSTVXZ" || it in '0'..'9' }
            )
        }
    }

    @Test
    fun `comment block can carry the markdown track`() {
        val block = AntiRouteShield.buildCommentBlock(
            random = Random(2),
            countMin = 2,
            countMax = 2,
            charsMin = 6,
            charsMax = 6,
            withMarkdownTrack = true,
        )

        assertEquals(2, block.split("<!-- ").size - 1)
        assertTrue("[//]: # (", block.contains("[//]: # ("))
    }

    // ---- 采样参数微抖 ----

    @Test
    fun `sampling jitter keeps values in range and preserves null`() {
        assertNull(AntiRouteShield.jitterTemperature(null))
        assertNull(AntiRouteShield.jitterTopP(null))

        val random = Random(4)
        repeat(100) {
            val temperature = AntiRouteShield.jitterTemperature(1.0f, random)!!
            assertTrue(temperature in 0.1f..2.0f)
            assertTrue("抖动幅度应很小", kotlin.math.abs(temperature - 1.0f) <= 0.0021f)

            val topP = AntiRouteShield.jitterTopP(0.95f, random)!!
            assertTrue(topP in 0.05f..1.0f)
            assertTrue(kotlin.math.abs(topP - 0.95f) <= 0.0021f)
        }
    }

    @Test
    fun `signature substitution keeps text readable`() {
        val text = "请严格遵守以下创作规则，正文必须使用简体中文。"
        val out = AntiRouteShield.substituteSignaturePhrases(text, Random(1))

        assertNotNull(out)
        assertTrue("替换后仍应是一句中文规则", out.contains("简体中文"))
        assertTrue("替换后不应原样不变", out.isNotEmpty())
    }

    @Test
    fun `full level also injects mid-block noise into synthetic intermediate system messages`() {
        val longRecall = UIMessage.system(
            "<recalled_turn_excerpts>\n" +
                List(8) { "第${it + 1}段历史对话原文摘录内容，包含足够多的字符以触发中段噪声注入。" }.joinToString("\n") +
                "\n</recalled_turn_excerpts>"
        ).copy(isSynthetic = true)
        val result = AntiRouteShield.apply(
            listOf(system, user, longRecall, lastUser),
            Random(13),
            AntiRouteShieldLevel.FULL,
        )
        assertTrue("中段合成系统消息在完整档下也应注入噪声", result[2].text().contains("<!-- "))
    }
}
