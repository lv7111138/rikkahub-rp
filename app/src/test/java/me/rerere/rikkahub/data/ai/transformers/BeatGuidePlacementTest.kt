package me.rerere.rikkahub.data.ai.transformers

import android.content.ContextWrapper
import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.BeatPlanRegistry
import me.rerere.rikkahub.data.ai.KunlunBypass
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatGuidePlacementTest {

    private val conversationId = "test-beat-placement"
    private val dummyContext = ContextWrapper(null)
    private val model = Model(modelId = "test-model")

    @After
    fun tearDown() {
        BeatPlanRegistry.clear(conversationId)
    }

    @Test
    fun `without kunlun carrier beat guide is placed before inline options instruction`() = runTest {
        BeatPlanRegistry.put(
            conversationId,
            BeatPlan(
                beats = listOf(
                    Beat(title = "察觉异样", injection = "先从她的动作里看出不对劲"),
                    Beat(title = "开门对峙", injection = "追问昨晚的真相"),
                ),
                currentIndex = 0,
            ),
        )
        val assistant = Assistant(suggestionsEnabled = true, kunlunBypass = false)
        val messages = listOf(UIMessage.user("她端着茶走进来。"))

        val out = messages.transforms(
            transformers = listOf(BeatGuideTransformer, InlineOptionsInstructionTransformer),
            context = dummyContext,
            model = model,
            assistant = assistant,
            settings = Settings(),
            conversationId = conversationId,
            kunlunCarrierApplied = false,
        )

        val text = out.last().toText()
        val beatPos = text.indexOf(BeatGuideTransformer.MARKER)
        val listPos = text.indexOf("【全部节拍")
        val optionsPos = text.indexOf("<options>")
        assertTrue("应当注入剧情推进目标", beatPos >= 0)
        assertTrue("应当注入全部节拍列表", listPos > beatPos)
        assertTrue("应当注入行动选项指令", optionsPos >= 0)
        assertTrue("剧情推进目标和节拍列表必须位于行动选项前面", listPos < optionsPos)
    }

    @Test
    fun `when kunlun carrier is applied beat guide is not appended to outer continue hint`() = runTest {
        BeatPlanRegistry.put(
            conversationId,
            BeatPlan(
                beats = listOf(
                    Beat(title = "察觉异样", injection = "先从她的动作里看出不对劲"),
                ),
                currentIndex = 0,
            ),
        )
        val assistant = Assistant(suggestionsEnabled = true, kunlunBypass = true)
        val messages = listOf(UIMessage.user(KunlunBypass.CONTINUE_HINT))

        val out = messages.transforms(
            transformers = listOf(BeatGuideTransformer, InlineOptionsInstructionTransformer),
            context = dummyContext,
            model = model,
            assistant = assistant,
            settings = Settings(),
            conversationId = conversationId,
            kunlunCarrierApplied = true,
        )

        val text = out.last().toText()
        assertFalse("开启昆仑且载体生效后，外层消息不应再出现剧情推进目标", text.contains(BeatGuideTransformer.MARKER))
        assertEquals(KunlunBypass.CONTINUE_HINT, text.lineSequence().first())
        assertTrue("行动选项仍保留在外层消息末尾", text.contains("<options>"))
    }

    @Test
    fun `jumping back to a completed beat injects its guide again on regeneration`() = runTest {
        val finished = BeatPlan(
            beats = listOf(
                Beat(title = "第一拍", goal = "拿到旧钥匙"),
                Beat(title = "第二拍", goal = "推开阁楼门"),
            ),
            currentIndex = 0,
        ).advance().advance()
        assertTrue(finished.isFinished)

        val jumpedBack = finished.jumpTo(0)
        BeatPlanRegistry.put(conversationId, jumpedBack)
        val out = listOf(UIMessage.user("重新生成这一轮。")).transforms(
            transformers = listOf(BeatGuideTransformer),
            context = dummyContext,
            model = model,
            assistant = Assistant(kunlunBypass = false),
            settings = Settings(),
            conversationId = conversationId,
            kunlunCarrierApplied = false,
        )
        val text = out.last().toText()
        assertTrue(text.contains(BeatGuideTransformer.MARKER))
        assertTrue(text.contains("拿到旧钥匙"))
        assertTrue(text.contains("当前是第 1 节拍"))
    }

    @Test
    fun `both current target and all beats section inject goal only without why or seed`() {
        val plan = BeatPlan(
            beats = listOf(
                Beat(
                    title = "暗处的脚印",
                    goal = "青璃发现有人跟踪她",
                    signal = "门口多了一双陌生的鞋",
                    why = "呼应第三章伏笔",
                ),
                Beat(
                    title = "山门对峙",
                    injection = "【本节拍目标】跟踪者现形\n【因果与写作指导】旧存档里的写作指导",
                    signal = "山道多了一道新剑痕",
                    why = "引出旧门派幸存者",
                ),
            ),
            currentIndex = 0,
        )

        val guide = BeatGuideTransformer.buildGuide(plan).orEmpty()
        val currentSection = guide.substringBefore("【全部节拍")
        assertTrue(currentSection.contains("青璃发现有人跟踪她"))
        assertTrue(currentSection.contains("【推进强度】"))
        assertFalse(currentSection.contains("【因果与写作指导】"))
        assertFalse(currentSection.contains("呼应第三章伏笔"))
        assertFalse(currentSection.contains("【开端迹象】"))
        assertFalse(currentSection.contains("门口多了一双陌生的鞋"))

        val allBeatsSection = guide.substringAfter("【全部节拍")
        assertTrue(allBeatsSection.contains("1. 暗处的脚印：青璃发现有人跟踪她"))
        assertTrue(allBeatsSection.contains("2. 山门对峙：跟踪者现形"))
        assertFalse(allBeatsSection.contains("【开端迹象】"))
        assertFalse(allBeatsSection.contains("【因果与写作指导】"))
        assertFalse(allBeatsSection.contains("旧存档里的写作指导"))
        assertFalse(allBeatsSection.contains("山道多了一道新剑痕"))
        assertFalse(allBeatsSection.contains("引出旧门派幸存者"))
    }
}
