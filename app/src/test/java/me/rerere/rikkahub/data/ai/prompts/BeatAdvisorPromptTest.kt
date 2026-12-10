package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 参谋提示词的形状 + `<StoryPlan>` / `<StorySequence>` 解析。
 */
class BeatAdvisorPromptTest {

    private val context = "【角色设定】沈青璃，剑修。\n【最近对话】她说：「你走吧。」"

    @Test
    fun `system prompt carries the advisor body the sequence section and the context`() {
        val prompt = BeatAdvisorPrompt.buildSystem(context)
        assertTrue(prompt.contains("剧情参谋"))
        assertTrue(prompt.contains("<StoryPlan>"))
        assertTrue(prompt.contains("<StorySequence>"))
        assertTrue(prompt.contains("单句、结果式、可执行"))
        assertTrue(prompt.contains("每次回复只输出其中一种"))
        assertTrue(prompt.contains("绝不能在回复中表述为"))
        assertTrue(prompt.contains("<thinking></thinking>"))
        assertTrue(prompt.contains("拒绝跳步"))
        assertTrue(prompt.contains("流水账"))
        assertTrue(prompt.contains("过程波折"))
        assertTrue(prompt.contains("不要输出 `seed` 字段"))
        assertTrue(prompt.contains("只写正向事实"))
        assertTrue(prompt.contains("绝不写入节拍列表也不注入正文提示词"))
        assertTrue(prompt.contains("【故事上下文】"))
        assertTrue(prompt.contains("沈青璃"))
        assertFalse(prompt.contains("【用户自定义提示词（最高优先级）】"))
    }

    @Test
    fun `custom prompt takes highest priority while locking structured beat format`() {
        val prompt = BeatAdvisorPrompt.buildSystem(
            context = context,
            outlineSection = "【核心梗】\n测试核心梗",
            customPrompt = "  节奏放慢，多写拉扯与修罗场  ",
        )
        assertTrue(prompt.contains("【用户自定义提示词（最高优先级）】"))
        assertTrue(prompt.contains("一律以本段用户要求为准"))
        assertTrue(prompt.contains("唯一不可覆盖的系统功能底线"))
        assertTrue(prompt.contains("<StoryPlan>"))
        assertTrue(prompt.contains("<StorySequence>"))
        assertTrue(prompt.contains("<user_custom_prompt>\n节奏放慢，多写拉扯与修罗场\n</user_custom_prompt>"))
        assertTrue(prompt.indexOf("【用户自定义提示词（最高优先级）】") < prompt.indexOf("【故事上下文】"))
        assertTrue(prompt.indexOf("【故事上下文】") < prompt.indexOf("【核心梗】"))
    }

    @Test
    fun `goal field preserves internal chinese colons while why is omitted from adopted beats`() {
        val text = """
            <StorySequence>
            title: 安慰青梅
            beat: 玩笑破涕
            goal: 主角半开玩笑说：“你要真想要个爸爸，我来当也可以”，青梅听后破涕为笑
            why: 承接前文她父母离婚的低落情绪，主角先顺着她安慰；转折：实则暗扣主角已与她母亲私下在一起的秘密。
            </StorySequence>
        """.trimIndent()
        val beats = BeatAdvisorPrompt.extractBeats(text)
        assertEquals(1, beats.size)
        assertEquals("主角半开玩笑说：“你要真想要个爸爸，我来当也可以”，青梅听后破涕为笑", beats.single().goal)
        assertEquals("", beats.single().why)
    }

    @Test
    fun `parses a story sequence into ordered beats`() {
        val text = """
            好的，我按这个方向排了五拍：
            <StorySequence>
            title: 破门之夜
            beat: 暗处的脚印
            goal: 青璃发现有人跟踪她
            seed: 门口多了一双不属于任何人的鞋
            why: 呼应第三章的伏笔
            beat: 山门对峙
            goal: 跟踪者被逼到山门前现形
            seed: 山道上多了一道新的剑痕
            why: 引出旧门派幸存者
            </StorySequence>
        """.trimIndent()

        val beats = BeatAdvisorPrompt.extractBeats(text)
        assertEquals(2, beats.size)
        assertEquals("暗处的脚印", beats[0].title)
        assertEquals("青璃发现有人跟踪她", beats[0].goal)
        assertEquals("门口多了一双不属于任何人的鞋", beats[0].signal)
        assertEquals("山门对峙", beats[1].title)
        // 每一拍都必须有自己的 goal
        assertTrue(beats.all { it.goal.isNotBlank() })
    }

    @Test
    fun `falls back to the first story plan card`() {
        val text = """
            <StoryPlan>
            title: 旧门派现身
            goal: 幸存者开始暗中跟踪她
            seed: 山道上的陌生脚印
            why: 回收旧门派的伏笔
            </StoryPlan>
        """.trimIndent()

        val beats = BeatAdvisorPrompt.extractBeats(text)
        assertEquals(1, beats.size)
        assertEquals("旧门派现身", beats.single().title)
    }

    @Test
    fun `sequence wins over plan when both are present`() {
        val text = """
            <StoryPlan>
            title: 单卡
            goal: 单卡目标
            </StoryPlan>
            <StorySequence>
            beat: 第一拍
            goal: 第一拍目标
            beat: 第二拍
            goal: 第二拍目标
            </StorySequence>
        """.trimIndent()

        val beats = BeatAdvisorPrompt.extractBeats(text)
        assertEquals(2, beats.size)
        assertEquals("第一拍", beats[0].title)
    }

    @Test
    fun `plain discussion yields no beats`() {
        val text = "我觉得可以先让她沉默两轮，再给一个反转。"
        assertTrue(BeatAdvisorPrompt.extractBeats(text).isEmpty())
        assertFalse(BeatAdvisorPrompt.hasBeats(text))
    }

    @Test
    fun `bullet prefixed fields are accepted`() {
        val text = """
            <StorySequence>
            - beat: 起
            - goal: 目标一
            - beat: 承
            - goal: 目标二
            </StorySequence>
        """.trimIndent()
        val beats = BeatAdvisorPrompt.extractBeats(text)
        assertEquals(2, beats.size)
        assertEquals("起", beats[0].title)
        assertEquals(Beat(title = "x").why, beats[0].why)
    }

    @Test
    fun `multiline goal and seed are preserved while multiline why is ignored in both sequence and plan`() {
        val seqText = """
            <StorySequence>
            title: 长线测试
            beat: 第一拍
            goal: 目标第一行
            目标补充第二行
            seed: 迹象第一行
            迹象补充第二行
            why: 原因与写作指导第一行
            原因与写作指导第二行
            beat: 第二拍
            goal: 第二拍目标
            </StorySequence>
        """.trimIndent()
        val seqBeats = BeatAdvisorPrompt.extractBeats(seqText)
        assertEquals(2, seqBeats.size)
        assertEquals("目标第一行\n目标补充第二行", seqBeats[0].goal)
        assertEquals("迹象第一行\n迹象补充第二行", seqBeats[0].signal)
        assertEquals("", seqBeats[0].why)
        assertEquals("第二拍", seqBeats[1].title)
        assertEquals("第二拍目标", seqBeats[1].goal)
        assertEquals("", seqBeats[1].why)

        val planText = """
            <StoryPlan>
            title: 方案测试
            goal: 方案目标
            seed: 方案迹象第一行
            方案迹象第二行
            why: 方案因果第一行
            方案因果第二行
            </StoryPlan>
        """.trimIndent()
        val planBeats = BeatAdvisorPrompt.extractBeats(planText)
        assertEquals(1, planBeats.size)
        assertEquals("方案目标", planBeats[0].goal)
        assertEquals("方案迹象第一行\n方案迹象第二行", planBeats[0].signal)
        assertEquals("", planBeats[0].why)
    }

    @Test
    fun `buildPendingBeatsSection injects only pending beats for cross-plot handoff and places after story context`() {
        val prevPlan = BeatPlan(
            beats = listOf(
                Beat(title = "坊市初探", goal = "摸清丹坊底细"),
                Beat(title = "当众验丹", goal = "拆穿次品丹药赢得声望"),
                Beat(title = "夜探账房", goal = "潜入账房拿到上游线索并引出拍卖会请帖"),
            ),
            currentIndex = 1, // 刚写完第 2 节拍，第 3 节拍仍为 PENDING
            completed = listOf(0),
            outlinePlotId = "plot-a",
            outlinePlotTitle = "丹坊试药",
        )

        val crossPlotSection = BeatAdvisorPrompt.buildPendingBeatsSection(
            plan = prevPlan,
            currentOutlinePlotId = "plot-b",
        )
        assertTrue(crossPlotSection.contains("【当前待演未落稿节拍（来自上一情节：丹坊试药）】"))
        assertTrue(crossPlotSection.contains("[待演·可调整] 第 3 节拍 · 夜探账房：潜入账房拿到上游线索并引出拍卖会请帖"))
        assertFalse("当前正在演/刚生成的节拍不应混入待演列表", crossPlotSection.contains("当众验丹"))
        assertFalse("已完成节拍不应出现", crossPlotSection.contains("坊市初探"))
        assertTrue(crossPlotSection.contains("【跨情节衔接与统筹调整要求】"))
        assertTrue(crossPlotSection.contains("不是不可修改的既定上文"))
        assertTrue(crossPlotSection.contains("按需调整、不强行重构"))
        assertTrue(crossPlotSection.contains("主动重新规划调整"))

        val samePlotSection = BeatAdvisorPrompt.buildPendingBeatsSection(
            plan = prevPlan,
            currentOutlinePlotId = "plot-a",
        )
        assertTrue(samePlotSection.contains("【当前待演未落稿节拍】"))
        assertTrue(samePlotSection.contains("【待演节拍统筹调整要求】"))
        assertTrue(samePlotSection.contains("不必强行重构"))
        assertFalse(samePlotSection.contains("来自上一情节"))

        // 停在末节拍时没有 PENDING，返回空串
        assertEquals("", BeatAdvisorPrompt.buildPendingBeatsSection(prevPlan.advance(), "plot-b"))

        val fullSystem = BeatAdvisorPrompt.buildSystem(
            context = context,
            outlineSection = "【核心梗】\n测试核心梗",
            pendingPlanSection = crossPlotSection,
        )
        assertTrue(fullSystem.indexOf("【故事上下文】") < fullSystem.indexOf("【核心梗】"))
        assertTrue(fullSystem.indexOf("【核心梗】") < fullSystem.indexOf("【当前待演未落稿节拍"))
    }
}
