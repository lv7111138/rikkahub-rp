package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.OutlinePlot
import me.rerere.rikkahub.data.model.StoryOutline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineAdvisorPromptTest {

    private fun sampleOutline(currentIndex: Int = 1) = StoryOutline(
        coreHook = "主角能看见万物的隐藏词条，靠低买高卖逆天改命",
        items = listOf(
            OutlinePlot(id = "p1", title = "鬼市捡漏", conflict = "黑心摊主设局坑人", goal = "低价买下藏宝残剑并赚到第一桶金"),
            OutlinePlot(id = "p2", title = "丹坊试药", conflict = "大掌柜暗中压价排挤", goal = "拆穿次品丹药、拿到丹坊三成干股"),
            OutlinePlot(id = "p3", title = "城主拍卖", conflict = "两大家族联手抬价围猎", goal = "反手做局拍下核心灵脉契书"),
        ),
        currentIndex = currentIndex,
    )

    @Test
    fun `extractProposal parses StoryOutline full block and ignores model hook line`() {
        val reply = """
            先帮你规划第一阶段的三个情节：

            <StoryOutline>
            hook: 模型企图覆盖的核心梗
            plot: 初入坊市
            conflict: 被管事克扣月例
            并在暗中散布谣言
            goal: 当众反杀立威并拿到独立摊位
            plot: 灵矿竞标
            conflict: 世家子弟联手压价
            goal: 凭信息差拿下甲等矿脉开采权
            </StoryOutline>
        """.trimIndent()

        val proposal = OutlineAdvisorPrompt.extractProposal(reply)
        assertTrue(proposal is OutlineProposal.Full)
        val full = proposal as OutlineProposal.Full
        assertEquals(2, full.plots.size)
        assertEquals("初入坊市", full.plots[0].title)
        assertEquals("被管事克扣月例\n并在暗中散布谣言", full.plots[0].conflict)
        assertEquals("当众反杀立威并拿到独立摊位", full.plots[0].goal)

        // 应用时绝对保留用户手写核心梗
        val applied = OutlinePatchApplier.apply(sampleOutline(), proposal)
        assertEquals("主角能看见万物的隐藏词条，靠低买高卖逆天改命", applied.coreHook)
        assertEquals(2, applied.items.size)
        assertEquals(0, applied.activeIndex)
    }

    @Test
    fun `append patch adds next stage plots without disturbing existing items or cursor`() {
        val reply = """
            <StoryOutlinePatch>
            mode: append
            plot: 宗门大比
            conflict: 内门天骄处处刁难
            goal: 夺得魁首并解锁藏经阁顶层权限
            </StoryOutlinePatch>
        """.trimIndent()

        val proposal = OutlineAdvisorPrompt.extractProposal(reply)
        assertTrue(proposal is OutlineProposal.Append)

        val current = sampleOutline(currentIndex = 1)
        val preview = OutlinePatchApplier.preview(current, proposal!!)
        assertTrue(preview.headline.contains("追加 1 个"))
        val next = preview.resultingOutline
        assertEquals(current.coreHook, next.coreHook)
        assertEquals(4, next.items.size)
        assertEquals(1, next.activeIndex)
        assertEquals("宗门大比", next.items[3].title)
    }

    @Test
    fun `replace_from patch strictly protects completed plots even if model requests earlier index`() {
        val reply = """
            <StoryOutlinePatch>
            mode: replace_from
            from: 1
            plot: 顺势改写后的新情节
            conflict: 新势力登门施压
            goal: 借势收服城卫军统领
            </StoryOutlinePatch>
        """.trimIndent()

        val proposal = OutlineAdvisorPrompt.extractProposal(reply)
        assertTrue(proposal is OutlineProposal.ReplaceFrom)

        // currentIndex = 2 => 第 1、2 情节已完成（受保护），只能从第 3 情节起替换
        val current = sampleOutline(currentIndex = 2)
        val preview = OutlinePatchApplier.preview(current, proposal!!)
        val next = preview.resultingOutline
        assertEquals(3, next.items.size)
        assertEquals("鬼市捡漏", next.items[0].title)
        assertEquals("丹坊试药", next.items[1].title)
        assertEquals("顺势改写后的新情节", next.items[2].title)
        assertTrue(preview.detail.contains("已自动保护前 2 个已完成情节"))
    }

    @Test
    fun `ops patch updates inserts and removes unwritten plots while skipping completed ones`() {
        val reply = """
            <StoryOutlinePatch>
            op: update 1
            plot: 企图篡改已完成情节
            conflict: 不该生效
            goal: 不该生效
            op: update 3
            plot: 城主密宴
            conflict: 宴无好宴，城主试探底牌
            goal: 反客为主拿到全城商路通行令
            op: insert_after 2
            plot: 暗流过渡
            conflict: 竞争对手买通线人查底细
            goal: 将计就计反挖出对手暗仓位置
            </StoryOutlinePatch>
        """.trimIndent()

        val proposal = OutlineAdvisorPrompt.extractProposal(reply)
        assertTrue(proposal is OutlineProposal.Ops)

        // currentIndex = 1 => 索引 0（第 1 情节）已完成受保护
        val current = sampleOutline(currentIndex = 1)
        val preview = OutlinePatchApplier.preview(current, proposal!!)
        val next = preview.resultingOutline
        assertEquals(4, next.items.size)
        // 第 1 情节受保护原样保留
        assertEquals("鬼市捡漏", next.items[0].title)
        assertEquals("丹坊试药", next.items[1].title)
        // 插在第 2 情节后
        assertEquals("暗流过渡", next.items[2].title)
        // 原第 3 情节被更新并保留原 id
        assertEquals("p3", next.items[3].id)
        assertEquals("城主密宴", next.items[3].title)
        assertTrue(preview.detail.contains("跳过 1 处"))
    }

    @Test
    fun `pure discussion without tags returns null proposal`() {
        assertNull(OutlineAdvisorPrompt.extractProposal("我觉得接下来可以先安排一次坊市交锋，你觉得呢？"))
    }

    @Test
    fun `buildContextForBeatAdvisor injects core hook, focused plot, and upcoming plots while omitting completed ones`() {
        val outline = sampleOutline(currentIndex = 1)
        val section = OutlineAdvisorPrompt.buildContextForBeatAdvisor(outline)
        assertNotNull(section)
        assertTrue(section.contains("【核心梗】"))
        assertTrue(section.contains("主角能看见万物的隐藏词条"))
        // 已完成情节不再注入（剧情参谋已有完整主聊天历史）
        assertFalse(section.contains("鬼市捡漏"))
        assertFalse(section.contains("已完成"))
        // 当前聚焦情节
        assertTrue(section.contains("【本次拆节拍聚焦情节：第 2 情节 · 丹坊试药】"))
        assertTrue(section.contains("目标：拆穿次品丹药、拿到丹坊三成干股"))
        assertTrue(section.contains("矛盾：大掌柜暗中压价排挤"))
        assertTrue(section.indexOf("目标：拆穿次品丹药") < section.indexOf("矛盾：大掌柜暗中压价排挤"))
        // 后续未写情节作为防抢跑边界
        assertTrue(section.contains("【后续未写情节"))
        assertTrue(section.contains("3. 城主拍卖（目标：反手做局拍下核心灵脉契书）"))

        val fullSystem = BeatAdvisorPrompt.buildSystem(context = "测试对话上下文", outlineSection = section)
        assertTrue(fullSystem.contains("【本次拆节拍聚焦情节：第 2 情节 · 丹坊试药】"))
        assertTrue(fullSystem.indexOf("【故事上下文】") < fullSystem.indexOf("【核心梗】"))

        // 最后一个情节时无后续未写情节，不再输出后续列表
        val lastSection = OutlineAdvisorPrompt.buildContextForBeatAdvisor(sampleOutline(currentIndex = 2))
        assertFalse(lastSection.contains("【后续未写情节"))
        assertTrue(lastSection.contains("【本次拆节拍聚焦情节：第 3 情节 · 城主拍卖】"))
    }

    @Test
    fun `outline advisor system prompt enforces progressive pacing and forbids dumping character arcs`() {
        val system = OutlineAdvisorPrompt.buildSystem(
            context = "测试角色设定与对话上下文",
            outline = sampleOutline(currentIndex = 1),
        )
        assertTrue(system.contains("严禁「清库存 / 透支设定」"))
        assertTrue(system.contains("绝不允许把角色资料里埋的深层需求全部翻出来"))
        assertTrue(system.contains("一条人物线必须拆成多个小台阶慢慢走"))
        assertTrue(system.contains("防清库存红线自查"))
        assertTrue(system.contains("用「具体事件 / 外部契机」去承载推进"))
        assertTrue(system.contains("解决矛盾的参考方案（solution）"))
        assertTrue(system.contains("参考方案必须发挥主角的优势"))
        assertTrue(system.contains("参考收获（gain）"))
        assertTrue(system.contains("绝不注入情节列表"))
        assertTrue(system.contains("严禁在事件发生前擅自「提前约好」"))
        assertTrue(system.contains("防「提前约好走过场」自查"))
        assertFalse(system.contains("【用户自定义提示词（最高优先级）】"))
    }

    @Test
    fun `custom prompt takes highest priority while locking outline tags and read-only boundaries`() {
        val system = OutlineAdvisorPrompt.buildSystem(
            context = "测试角色设定与对话上下文",
            outline = sampleOutline(currentIndex = 1),
            customPrompt = "  偏轻松日常甜宠，每阶段推进可以快一些  ",
        )
        assertTrue(system.contains("【用户自定义提示词（最高优先级）】"))
        assertTrue(system.contains("一律以本段用户要求为准"))
        assertTrue(system.contains("唯一不可覆盖的系统功能底线"))
        assertTrue(system.contains("<StoryOutline>"))
        assertTrue(system.contains("<StoryOutlinePatch>"))
        assertTrue(system.contains("不得试图改写只读核心梗或改动 `[已完成]` 情节"))
        assertTrue(system.contains("<user_custom_prompt>\n偏轻松日常甜宠，每阶段推进可以快一些\n</user_custom_prompt>"))
        assertTrue(system.indexOf("【用户自定义提示词（最高优先级）】") < system.indexOf("【故事上下文】"))
        assertTrue(system.indexOf("【故事上下文】") < system.indexOf("【当前大纲状态】"))
        assertTrue(system.indexOf("【用户自定义提示词（最高优先级）】") < system.indexOf("【当前大纲状态】"))
    }

    @Test
    fun `extractProposal ignores solution and gain reference fields including multiline continuations`() {
        val reply = """
            <StoryOutline>
            plot: 夜市摸底
            goal: 试探黑市掌柜是否握有旧案线索
            conflict: 掌柜防备心极重，外人一问就闭口不谈
            solution: 借主角能看穿物件词条的优势，先点破柜台镇店玉佩的暗伤赢得敬畏
            再顺势以修补秘方为筹码换取口风松动
            gain: 拿下一条指向城西货栈的碎片线索
            以及掌柜的一份小人情
            plot: 货栈暗访
            goal: 借人情混进货栈记账房
            conflict: 账房外有护卫轮班盯守
            参考方案: 凭主角过目不忘与词条辨伪的本事假扮验货师父
            收获: 摸清暗仓交接时间，不该覆盖目标
            </StoryOutline>
        """.trimIndent()

        val proposal = OutlineAdvisorPrompt.extractProposal(reply)
        assertTrue(proposal is OutlineProposal.Full)
        val plots = (proposal as OutlineProposal.Full).plots
        assertEquals(2, plots.size)

        assertEquals("夜市摸底", plots[0].title)
        assertEquals("试探黑市掌柜是否握有旧案线索", plots[0].goal)
        assertEquals("掌柜防备心极重，外人一问就闭口不谈", plots[0].conflict)
        assertFalse(plots[0].conflict.contains("玉佩"))
        assertFalse(plots[0].conflict.contains("人情"))
        assertFalse(plots[0].goal.contains("货栈"))

        assertEquals("货栈暗访", plots[1].title)
        assertEquals("借人情混进货栈记账房", plots[1].goal)
        assertEquals("账房外有护卫轮班盯守", plots[1].conflict)
        assertFalse(plots[1].goal.contains("暗仓"))
        assertFalse(plots[1].conflict.contains("验货师父"))

        val applied = OutlinePatchApplier.apply(sampleOutline(), proposal)
        val beatContext = OutlineAdvisorPrompt.buildContextForBeatAdvisor(applied)
        assertFalse(beatContext.contains("玉佩"))
        assertFalse(beatContext.contains("参考方案"))
        assertFalse(beatContext.contains("参考收获"))
    }

    @Test
    fun `forOutlineAdvisorDisplay strips tags and preserves colons inside titles`() {
        val raw = """
            我按你的要求补了一段过渡：
            <StoryOutlinePatch>
            mode: append
            plot: 暗夜交锋：第一回合
            goal: 夺下密信与走私账本
            conflict: 守卫封锁港口
            </StoryOutlinePatch>
        """.trimIndent()
        val display = raw.forOutlineAdvisorDisplay(markdown = true)
        assertFalse(display.contains("<StoryOutlinePatch>"))
        assertFalse(display.contains("</StoryOutlinePatch>"))
        assertTrue(display.contains("追加下一阶段情节"))
        assertTrue(display.contains("- **暗夜交锋：第一回合**"))
        assertTrue(display.contains("目标：夺下密信与走私账本"))
        assertTrue(display.contains("矛盾：守卫封锁港口"))
    }

    @Test
    fun `forOutlineAdvisorDisplay renders reference solution and gain for user viewing`() {
        val raw = """
            给你排了下一段：
            <StoryOutlinePatch>
            mode: append
            plot: 夜市摸底
            goal: 试探黑市掌柜口风
            conflict: 掌柜防备心重不肯多说
            solution: 借主角辨识词条的能力点破镇店玉佩暗伤
            顺势拿修补手法换对方松口
            gain: 获得城西货栈线索与掌柜小人情
            </StoryOutlinePatch>
        """.trimIndent()
        val display = raw.forOutlineAdvisorDisplay(markdown = true)
        assertFalse(display.contains("<StoryOutlinePatch>"))
        assertTrue(display.contains("目标：试探黑市掌柜口风"))
        assertTrue(display.contains("矛盾：掌柜防备心重不肯多说"))
        assertTrue(display.contains("　　参考方案：借主角辨识词条的能力点破镇店玉佩暗伤"))
        assertTrue(display.contains("　　顺势拿修补手法换对方松口"))
        assertTrue(display.contains("　　参考收获：获得城西货栈线索与掌柜小人情"))
    }

    @Test
    fun `buildContextForBeatAdvisor always injects core hook even without plots or when plot linking is off`() {
        // 仅有核心梗、尚无任何情节时，也必须把核心梗注入剧情参谋
        val hookOnlyOutline = StoryOutline(coreHook = "主角能听见古董心声，靠捡漏打脸权贵")
        val hookOnlySection = OutlineAdvisorPrompt.buildContextForBeatAdvisor(hookOnlyOutline)
        assertTrue(hookOnlySection.contains("【核心梗】"))
        assertTrue(hookOnlySection.contains("主角能听见古董心声，靠捡漏打脸权贵"))
        assertTrue(hookOnlySection.contains("【核心梗衔接要求】"))
        assertFalse(hookOnlySection.contains("【本次拆节拍聚焦情节"))

        // 有情节但用户关闭「关联大纲情节」(includePlots = false) 时，仍注入核心梗，但不带具体情节
        val unlinkedSection = OutlineAdvisorPrompt.buildContextForBeatAdvisor(
            outline = sampleOutline(currentIndex = 1),
            includePlots = false,
        )
        assertTrue(unlinkedSection.contains("【核心梗】"))
        assertTrue(unlinkedSection.contains("主角能看见万物的隐藏词条"))
        assertTrue(unlinkedSection.contains("【核心梗衔接要求】"))
        assertFalse(unlinkedSection.contains("丹坊试药"))
        assertFalse(unlinkedSection.contains("城主拍卖"))
        assertFalse(unlinkedSection.contains("【本次拆节拍聚焦情节"))

        // 核心梗为空且未关联情节（或无情节）时返回空串，避免注入多余区块
        assertEquals("", OutlineAdvisorPrompt.buildContextForBeatAdvisor(StoryOutline()))
        assertEquals(
            "",
            OutlineAdvisorPrompt.buildContextForBeatAdvisor(
                outline = sampleOutline(currentIndex = 1).copy(coreHook = "  "),
                includePlots = false,
            ),
        )

        // 拼进 BeatAdvisorPrompt 系统提示词后，核心梗位于故事上下文之后（利于前缀缓存），且推演步骤显式提示核对核心梗
        val fullSystem = BeatAdvisorPrompt.buildSystem(context = "测试对话上下文", outlineSection = unlinkedSection)
        assertTrue(fullSystem.contains("若上下文含「核心梗」"))
        assertTrue(fullSystem.indexOf("【故事上下文】") in 0 until fullSystem.indexOf("【核心梗】"))
    }
}
