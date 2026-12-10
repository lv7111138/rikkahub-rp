package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 反路由护盾「两档开关」的适配层单测。
 *
 * 关注三件事（就是移植需求里点名的三条）：
 * 1. 两档互斥；
 * 2. FULL 优先；
 * 3. 档位 → 噪声强度的映射，且映射与 [AntiRouteShield.apply] 的真实行为一致。
 */
class AntiRouteShieldTierTest {

    // ---- 两档互斥 ----

    @Test
    fun `two switches are never on at the same time`() {
        val rawValues = listOf(
            null,
            "",
            "   ",
            AntiRouteShieldLevel.TAIL_ONLY.name,
            AntiRouteShieldLevel.HEAD_AND_TAIL.name,
            AntiRouteShieldLevel.FULL.name,
            AntiRouteShieldLevel.TAIL_ONLY.name.lowercase(),
            "LEGACY_LEVEL_THAT_IS_GONE",
        )

        rawValues.forEach { raw ->
            val switches = AntiRouteShieldTier.switchesOf(raw)
            assertFalse(
                "档位 $raw 反推出来的两个开关同时亮了：$switches",
                switches.tailOnly && switches.full,
            )
        }
    }

    @Test
    fun `tail only switch maps to the tail only level`() {
        val switches = AntiRouteShieldTier.switchesOf(AntiRouteShieldLevel.TAIL_ONLY.name)
        assertTrue(switches.tailOnly)
        assertFalse(switches.full)
        assertTrue(switches.enabled)
    }

    @Test
    fun `full switch maps to the full level`() {
        val switches = AntiRouteShieldTier.switchesOf(AntiRouteShieldLevel.FULL.name)
        assertFalse(switches.tailOnly)
        assertTrue(switches.full)
        assertTrue(switches.enabled)
    }

    @Test
    fun `blank levels show both switches off`() {
        listOf(null, "", "  ").forEach { raw ->
            assertEquals(
                "档位 $raw 应视为关闭",
                AntiRouteShieldTier.Switches(false, false),
                AntiRouteShieldTier.switchesOf(raw),
            )
        }
    }

    @Test
    fun `unknown level falls back to the tail only switch`() {
        // 扩展规范语义：认不出的档位回落 TAIL_ONLY，不是关闭
        assertEquals(
            AntiRouteShieldTier.Switches(tailOnly = true, full = false),
            AntiRouteShieldTier.switchesOf("LEGACY_LEVEL_THAT_IS_GONE"),
        )
    }

    @Test
    fun `turning one tier on turns the other one off`() {
        // 完整 → 只改尾部：只改尾部亮，完整灭
        val toTailOnly = AntiRouteShieldTier.toggle(
            raw = AntiRouteShieldLevel.FULL.name,
            tier = AntiRouteShieldLevel.TAIL_ONLY,
            enabled = true,
        )
        assertEquals(AntiRouteShieldLevel.TAIL_ONLY.name, toTailOnly)
        assertEquals(AntiRouteShieldTier.Switches(tailOnly = true, full = false), AntiRouteShieldTier.switchesOf(toTailOnly))

        // 只改尾部 → 完整：完整亮，只改尾部灭
        val toFull = AntiRouteShieldTier.toggle(
            raw = AntiRouteShieldLevel.TAIL_ONLY.name,
            tier = AntiRouteShieldLevel.FULL,
            enabled = true,
        )
        assertEquals(AntiRouteShieldLevel.FULL.name, toFull)
        assertEquals(AntiRouteShieldTier.Switches(tailOnly = false, full = true), AntiRouteShieldTier.switchesOf(toFull))
    }

    // ---- FULL 优先 ----

    @Test
    fun `full wins when both tiers are requested at once`() {
        assertEquals(AntiRouteShieldLevel.FULL.name, AntiRouteShieldTier.levelFor(tailOnly = true, full = true))
        assertEquals(AntiRouteShieldLevel.FULL.name, AntiRouteShieldTier.levelFor(tailOnly = false, full = true))
        assertEquals(AntiRouteShieldLevel.TAIL_ONLY.name, AntiRouteShieldTier.levelFor(tailOnly = true, full = false))
        assertEquals("", AntiRouteShieldTier.levelFor(tailOnly = false, full = false))
    }

    @Test
    fun `legacy head and tail level is shown and treated as full tier`() {
        val switches = AntiRouteShieldTier.switchesOf(AntiRouteShieldLevel.HEAD_AND_TAIL.name)
        assertFalse("历史档位不应显示成「只改尾部」", switches.tailOnly)
        assertTrue("历史档位应归到完整档（更强的那个）", switches.full)

        // 关掉「完整」开关要把历史档位一起清掉，否则开关点了没反应
        assertEquals(
            "",
            AntiRouteShieldTier.toggle(AntiRouteShieldLevel.HEAD_AND_TAIL.name, AntiRouteShieldLevel.FULL, enabled = false),
        )
    }

    // ---- 一次只写一个字段（原子写入） ----

    @Test
    fun `each toggle writes a single field and keeps the other tier consistent`() {
        val assistant = Assistant(name = "测试助手")

        // 打开「只改尾部」：一次 copy
        val tailOn = assistant.copy(
            antiRouteShieldLevel = AntiRouteShieldTier.toggle(
                raw = assistant.antiRouteShieldLevel,
                tier = AntiRouteShieldLevel.TAIL_ONLY,
                enabled = true,
            )
        )
        assertEquals(AntiRouteShieldLevel.TAIL_ONLY.name, tailOn.antiRouteShieldLevel)

        // 同一份快照上再打开「完整」：FULL 覆盖，不会两次各写一半
        val fullOn = tailOn.copy(
            antiRouteShieldLevel = AntiRouteShieldTier.toggle(
                raw = tailOn.antiRouteShieldLevel,
                tier = AntiRouteShieldLevel.FULL,
                enabled = true,
            )
        )
        assertEquals(AntiRouteShieldLevel.FULL.name, fullOn.antiRouteShieldLevel)
        assertEquals(AntiRouteShieldTier.Switches(false, true), AntiRouteShieldTier.switchesOf(fullOn.antiRouteShieldLevel))

        // 关掉「完整」= 全关；关掉「只改尾部」不会误关「完整」
        assertEquals(
            "",
            AntiRouteShieldTier.toggle(fullOn.antiRouteShieldLevel, AntiRouteShieldLevel.FULL, enabled = false),
        )
        assertEquals(
            AntiRouteShieldLevel.FULL.name,
            AntiRouteShieldTier.toggle(fullOn.antiRouteShieldLevel, AntiRouteShieldLevel.TAIL_ONLY, enabled = false),
        )
        assertEquals(
            "",
            AntiRouteShieldTier.toggle(tailOn.antiRouteShieldLevel, AntiRouteShieldLevel.TAIL_ONLY, enabled = false),
        )
    }

    // ---- 档位 → 噪声强度 ----

    @Test
    fun `intensity mapping follows the level tiers`() {
        assertNull("关闭时没有强度可谈", AntiRouteShieldTier.intensityOf(""))
        assertNull(AntiRouteShieldTier.intensityOf(null))

        val tailOnly = requireNotNull(AntiRouteShieldTier.intensityOf(AntiRouteShieldLevel.TAIL_ONLY.name))
        assertFalse(tailOnly.headCommentBlock)
        assertFalse(tailOnly.signatureSubstitution)
        assertFalse(tailOnly.trailingSpaceJitter)
        assertFalse(tailOnly.midBlockNoise)
        assertFalse(tailOnly.contentsHeadComment)
        assertFalse(tailOnly.samplingJitter)
        assertTrue("只改尾部至少要动尾部", tailOnly.tailCommentBlock)

        val full = requireNotNull(AntiRouteShieldTier.intensityOf(AntiRouteShieldLevel.FULL.name))
        assertTrue(full.headCommentBlock)
        assertTrue(full.signatureSubstitution)
        assertTrue(full.trailingSpaceJitter)
        assertTrue(full.midBlockNoise)
        assertTrue(full.contentsHeadComment)
        assertTrue(full.tailCommentBlock)
        assertTrue(full.samplingJitter)
    }

    @Test
    fun `tail only is strictly weaker than full`() {
        val tailOnly = requireNotNull(AntiRouteShieldTier.intensityOf(AntiRouteShieldLevel.TAIL_ONLY.name))
        val full = requireNotNull(AntiRouteShieldTier.intensityOf(AntiRouteShieldLevel.FULL.name))

        fun AntiRouteShieldTier.Intensity.flags(): List<Boolean> = listOf(
            headCommentBlock,
            signatureSubstitution,
            trailingSpaceJitter,
            midBlockNoise,
            contentsHeadComment,
            tailCommentBlock,
            samplingJitter,
        )

        val tailFlags = tailOnly.flags()
        val fullFlags = full.flags()
        assertEquals(tailFlags.size, fullFlags.size)
        tailFlags.indices.forEach { index ->
            // 完整档的每一项都不弱于只改尾部：尾部档开着的，完整档必然也开着
            if (tailFlags[index]) {
                assertTrue("第 $index 项强度被完整档丢了", fullFlags[index])
            }
        }
        assertTrue("完整档开启的项应严格多于只改尾部", fullFlags.count { it } > tailFlags.count { it })
    }

    /**
     * 映射不能只是"注释里写着"：真的把档位喂给 [AntiRouteShield.apply]，
     * 看首部/尾部是否与 [AntiRouteShieldTier.Intensity] 的声明一致。
     */
    @Test
    fun `intensity mapping matches what apply actually does`() {
        val system = UIMessage.system("你是助手。\n请严格遵守以下创作规则。\n以下是静止的系统提示词。")
        val chain = listOf(
            system,
            UIMessage.user("第一句话"),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("第一句回复"))),
            UIMessage.user("最后一句用户输入"),
        )

        fun UIMessage.text(): String = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }

        AntiRouteShieldLevel.entries.forEach { level ->
            val intensity = requireNotNull(AntiRouteShieldTier.intensityOf(level.name))
            val result = AntiRouteShield.apply(chain, Random(42), level)
            val head = result[0].text()
            val tail = result.last().text()

            if (intensity.headCommentBlock) {
                assertTrue("$level 应给首部挂注释块: $head", head.contains("<!-- "))
                assertTrue("$level 的首部应保留原文", head.contains("静止的系统提示词"))
            } else {
                assertEquals("$level 不该动首部", system.text(), head)
            }

            if (intensity.tailCommentBlock) {
                assertTrue("$level 应给尾部挂注释块: $tail", tail.startsWith(chain.last().text()))
                assertTrue("$level 尾部应多出注释块: $tail", tail.contains("<!-- "))
            }
        }

        // 采样参数微抖只在完整档：与 CustomGenerationHooks 里的 `level == FULL` 判断同源
        AntiRouteShieldLevel.entries.forEach { level ->
            val intensity = requireNotNull(AntiRouteShieldTier.intensityOf(level.name))
            assertEquals(
                "$level 的采样参数微抖开关与实现不一致",
                level == AntiRouteShieldLevel.FULL,
                intensity.samplingJitter,
            )
        }
    }

    @Test
    fun `describe is generated from the intensity table`() {
        assertEquals("", AntiRouteShieldTier.describe(""))

        val tailText = AntiRouteShieldTier.describe(AntiRouteShieldLevel.TAIL_ONLY.name)
        assertTrue(tailText.contains("尾部注释块"))
        assertFalse("只改尾部不该宣传中段注入: $tailText", tailText.contains("中段"))
        assertFalse(tailText.contains("采样参数"))

        val fullText = AntiRouteShieldTier.describe(AntiRouteShieldLevel.FULL.name)
        assertTrue(fullText.contains("中段熵注入"))
        assertTrue(fullText.contains("采样参数微抖"))
        assertTrue(fullText.contains("首部注释块"))
    }
}
