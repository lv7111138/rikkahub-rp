package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.InjectionPosition
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.SelectiveLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 世界书注入行为（从扩展规范搬过来的那 1117 行注入器）。
 *
 * 每个用例对应源仓库 `PromptInjectionTransformer` 里的一条分支：
 * 常驻 / 关键词 / selective + selectiveLogic / probability / sticky / group / scanDepth /
 * 递归与 delayUntilRecursion / triggers。
 */
class WorldbookInjectionBehaviorTest {

    // ==================== 工具 ====================

    private fun entry(
        id: Uuid = Uuid.random(),
        name: String = "条目",
        content: String = "注入内容",
        keywords: List<String> = emptyList(),
        secondaryKeys: List<String> = emptyList(),
        constantActive: Boolean = false,
        selective: Boolean = false,
        selectiveLogic: SelectiveLogic = SelectiveLogic.AND_ANY,
        probability: Int = 100,
        useProbability: Boolean = true,
        scanDepth: Int? = null,
        sticky: Int = 0,
        cooldown: Int = 0,
        delay: Int = 0,
        group: String = "",
        groupWeight: Int = 100,
        groupOverride: Boolean = false,
        triggers: List<String> = emptyList(),
        enabled: Boolean = true,
        priority: Int = 0,
        delayUntilRecursion: Int = 0,
        excludeRecursion: Boolean = false,
        preventRecursion: Boolean = false,
        matchWholeWords: Boolean = false,
        position: InjectionPosition = InjectionPosition.AFTER_SYSTEM_PROMPT,
        injectDepth: Int = 4,
        role: MessageRole = MessageRole.USER,
    ) = PromptInjection.RegexInjection(
        id = id,
        name = name,
        content = content,
        keywords = keywords,
        secondaryKeys = secondaryKeys,
        constantActive = constantActive,
        selective = selective,
        selectiveLogic = selectiveLogic,
        probability = probability,
        useProbability = useProbability,
        scanDepth = scanDepth,
        sticky = sticky,
        cooldown = cooldown,
        delay = delay,
        group = group,
        groupWeight = groupWeight,
        groupOverride = groupOverride,
        triggers = triggers,
        enabled = enabled,
        priority = priority,
        delayUntilRecursion = delayUntilRecursion,
        excludeRecursion = excludeRecursion,
        preventRecursion = preventRecursion,
        matchWholeWords = matchWholeWords,
        position = position,
        injectDepth = injectDepth,
        role = role,
    )

    private fun book(vararg entries: PromptInjection.RegexInjection): Lorebook =
        Lorebook(id = Uuid.random(), name = "测试书", entries = entries.toList())

    private fun assistant(lorebook: Lorebook) = Assistant(
        name = "测试助手",
        lorebookIds = setOf(lorebook.id),
    )

    private fun run(
        messages: List<UIMessage>,
        lorebook: Lorebook,
        sticky: MutableMap<Uuid, Int> = mutableMapOf(),
        cooldown: MutableMap<Uuid, Int> = mutableMapOf(),
        tickState: Boolean = true,
        recursive: Boolean = false,
        maxRecursionSteps: Int = 0,
        generationType: String = PromptInjectionTransformer.GENERATION_TYPE_NORMAL,
        worldInfoDepth: Int = WorldInfoRuntimeDefaults.DEPTH,
    ): List<UIMessage> = transformMessages(
        messages = messages,
        assistant = assistant(lorebook),
        modeInjections = emptyList(),
        lorebooks = listOf(lorebook),
        activeStickyEntries = sticky,
        cooldownEntries = cooldown,
        tickState = tickState,
        worldInfoRecursive = recursive,
        worldInfoMaxRecursionSteps = maxRecursionSteps,
        worldInfoDepth = worldInfoDepth,
        generationType = generationType,
    )

    private fun text(message: UIMessage): String =
        message.parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

    private fun systemText(messages: List<UIMessage>): String = messages.joinToString("\n") { text(it) }

    private fun chat(vararg lines: String): List<UIMessage> = listOf(
        UIMessage.system("系统提示词"),
        *lines.map { UIMessage.user(it) }.toTypedArray(),
    )

    // ==================== 常驻 / 关键词 ====================

    @Test
    fun `constant entry is always injected`() {
        val lorebook = book(entry(content = "常驻设定", constantActive = true))
        val result = run(chat("今天天气不错"), lorebook)
        assertTrue(systemText(result).contains("常驻设定"))
    }

    @Test
    fun `constant entry is injected without any message at all`() {
        val lorebook = book(entry(content = "常驻设定", constantActive = true))
        val result = run(listOf(UIMessage.system("系统提示词")), lorebook)
        assertTrue(systemText(result).contains("常驻设定"))
    }

    @Test
    fun `keyword hit injects and miss does not`() {
        val lorebook = book(entry(content = "魔法体系说明", keywords = listOf("魔法")))

        assertTrue(systemText(run(chat("讲讲魔法"), lorebook)).contains("魔法体系说明"))
        assertFalse(systemText(run(chat("讲讲科学"), lorebook)).contains("魔法体系说明"))
    }

    @Test
    fun `matchWholeWords requires a whole word`() {
        val lorebook = book(entry(content = "整词命中", keywords = listOf("cat"), matchWholeWords = true))

        assertTrue(systemText(run(chat("a cat here"), lorebook)).contains("整词命中"))
        assertFalse(
            "concatenate 里虽然含 cat，但不是整词",
            systemText(run(chat("concatenate"), lorebook)).contains("整词命中"),
        )
    }

    @Test
    fun `disabled entry is never injected`() {
        val lorebook = book(entry(content = "不该出现", keywords = listOf("魔法"), enabled = false))
        assertFalse(systemText(run(chat("讲讲魔法"), lorebook)).contains("不该出现"))
    }

    // ==================== selective + selectiveLogic ====================

    @Test
    fun `selective and_any needs the primary plus any secondary`() {
        val lorebook = book(
            entry(
                content = "AND_ANY 命中",
                keywords = listOf("主角"),
                secondaryKeys = listOf("剑", "盾"),
                selective = true,
                selectiveLogic = SelectiveLogic.AND_ANY,
            )
        )

        // 主关键词 + 一个二级词 → 命中
        assertTrue(systemText(run(chat("主角拿起了剑"), lorebook)).contains("AND_ANY 命中"))
        // 只有主关键词、没有二级词 → 不命中（这就是 AND_ANY 与"只看主词"的差别）
        assertFalse(systemText(run(chat("主角在发呆"), lorebook)).contains("AND_ANY 命中"))
        // 只有二级词、没有主关键词 → 同样不命中
        assertFalse(systemText(run(chat("旁边有一把剑"), lorebook)).contains("AND_ANY 命中"))
    }

    @Test
    fun `selective and_all needs every secondary keyword`() {
        val lorebook = book(
            entry(
                content = "AND_ALL 命中",
                keywords = listOf("主角"),
                secondaryKeys = listOf("剑", "盾"),
                selective = true,
                selectiveLogic = SelectiveLogic.AND_ALL,
            )
        )

        assertTrue(systemText(run(chat("主角剑盾齐备"), lorebook)).contains("AND_ALL 命中"))
        assertFalse(
            "只有一个二级词时 AND_ALL 不命中（与 AND_ANY 的差别就在这里）",
            systemText(run(chat("主角只有剑"), lorebook)).contains("AND_ALL 命中"),
        )
    }

    @Test
    fun `selective not_any needs the primary and no secondary`() {
        val lorebook = book(
            entry(
                content = "NOT_ANY 命中",
                keywords = listOf("主角"),
                secondaryKeys = listOf("剑"),
                selective = true,
                selectiveLogic = SelectiveLogic.NOT_ANY,
            )
        )

        assertTrue(systemText(run(chat("主角在发呆"), lorebook)).contains("NOT_ANY 命中"))
        assertFalse(systemText(run(chat("主角拿起剑"), lorebook)).contains("NOT_ANY 命中"))
    }

    // ==================== probability ====================

    @Test
    fun `probability zero never fires`() {
        val lorebook = book(
            entry(content = "概率零", keywords = listOf("魔法"), probability = 0, useProbability = true)
        )
        repeat(20) {
            assertFalse("probability=0 必须永不命中", systemText(run(chat("讲讲魔法"), lorebook)).contains("概率零"))
        }
    }

    @Test
    fun `probability hundred always fires`() {
        val lorebook = book(
            entry(content = "概率满", keywords = listOf("魔法"), probability = 100, useProbability = true)
        )
        repeat(20) {
            assertTrue(systemText(run(chat("讲讲魔法"), lorebook)).contains("概率满"))
        }
    }

    @Test
    fun `useProbability false ignores probability value`() {
        val lorebook = book(
            entry(content = "无视概率", keywords = listOf("魔法"), probability = 0, useProbability = false)
        )
        assertTrue(systemText(run(chat("讲讲魔法"), lorebook)).contains("无视概率"))
    }

    // ==================== sticky / cooldown / delay ====================

    @Test
    fun `sticky keeps the entry alive after the keyword is gone`() {
        val stickyEntries = mutableMapOf<Uuid, Int>()
        val cooldownEntries = mutableMapOf<Uuid, Int>()
        val lorebook = book(entry(content = "粘性条目", keywords = listOf("魔法"), sticky = 2))

        // 第 1 轮：关键词命中 → 激活，sticky 计数 2 → 本轮结束推进到 1
        val first = run(chat("讲讲魔法"), lorebook, stickyEntries, cooldownEntries)
        assertTrue(systemText(first).contains("粘性条目"))
        assertEquals(1, stickyEntries.values.single())

        // 第 2 轮：关键词已经不在上下文里，但粘性还在 → 仍然注入
        val second = run(chat("说点别的"), lorebook, stickyEntries, cooldownEntries)
        assertTrue("粘性期间无需关键词", systemText(second).contains("粘性条目"))
        assertTrue("sticky=2 走完两轮后清空", stickyEntries.isEmpty())

        // 第 3 轮：粘性过期 → 不再注入
        val third = run(chat("说点别的"), lorebook, stickyEntries, cooldownEntries)
        assertFalse(systemText(third).contains("粘性条目"))
    }

    @Test
    fun `cooldown blocks a re-trigger for the given turns`() {
        val stickyEntries = mutableMapOf<Uuid, Int>()
        val cooldownEntries = mutableMapOf<Uuid, Int>()
        val lorebook = book(entry(content = "冷却条目", keywords = listOf("魔法"), cooldown = 2))

        // 第 1 轮：命中 → 进入冷却（2 → 推进到 1）
        assertTrue(systemText(run(chat("讲讲魔法"), lorebook, stickyEntries, cooldownEntries)).contains("冷却条目"))
        // 第 2 轮：冷却中 → 即使关键词还在也不注入
        assertFalse(
            "冷却期间不重复注入",
            systemText(run(chat("讲讲魔法"), lorebook, stickyEntries, cooldownEntries)).contains("冷却条目"),
        )
    }

    @Test
    fun `delay waits for enough messages`() {
        val lorebook = book(entry(content = "延迟条目", keywords = listOf("魔法"), delay = 3))

        // 只有 1 条非系统消息 → 还没到 delay
        assertFalse(systemText(run(chat("讲讲魔法"), lorebook)).contains("延迟条目"))
        // 3 条非系统消息 → 满足 delay
        assertTrue(systemText(run(chat("一", "二", "讲讲魔法"), lorebook)).contains("延迟条目"))
    }

    // ==================== group 竞争 ====================

    @Test
    fun `only one entry survives a group`() {
        val lorebook = book(
            entry(name = "A", content = "组内 A", keywords = listOf("魔法"), group = "魔法组"),
            entry(name = "B", content = "组内 B", keywords = listOf("魔法"), group = "魔法组"),
        )
        val result = run(chat("讲讲魔法"), lorebook)
        val injected = listOf("组内 A", "组内 B").count { systemText(result).contains(it) }
        assertEquals("同组只激活一条", 1, injected)
    }

    @Test
    fun `group override picks the highest priority entry`() {
        val lorebook = book(
            entry(name = "普通", content = "普通条目", keywords = listOf("魔法"), group = "魔法组", priority = 50),
            entry(
                name = "覆盖",
                content = "覆盖条目",
                keywords = listOf("魔法"),
                group = "魔法组",
                priority = 10,
                groupOverride = true,
            ),
        )
        val result = run(chat("讲讲魔法"), lorebook)
        assertTrue("group_override 的条目胜出", systemText(result).contains("覆盖条目"))
        assertFalse(systemText(result).contains("普通条目"))
    }

    @Test
    fun `entries without group are not affected by group selection`() {
        val lorebook = book(
            entry(name = "A", content = "组内 A", keywords = listOf("魔法"), group = "魔法组"),
            entry(name = "无组", content = "无组条目", keywords = listOf("魔法")),
        )
        val result = run(chat("讲讲魔法"), lorebook)
        assertTrue("不在组里的条目照常注入", systemText(result).contains("无组条目"))
    }

    // ==================== scanDepth ====================

    @Test
    fun `scanDepth limits the scanned window`() {
        // 关键词只在最早那条用户消息里；scanDepth=1 只看最新一条 → 不命中
        val shallow = book(entry(content = "浅扫描", keywords = listOf("古老"), scanDepth = 1))
        assertFalse(systemText(run(chat("古老传说", "闲聊", "最近的话"), shallow)).contains("浅扫描"))

        // 同一个关键词、scanDepth=3 覆盖整段 → 命中
        val deep = book(entry(content = "深扫描", keywords = listOf("古老"), scanDepth = 3))
        assertTrue(systemText(run(chat("古老传说", "闲聊", "最近的话"), deep)).contains("深扫描"))
    }

    @Test
    fun `null scanDepth follows the global depth`() {
        val lorebook = book(entry(content = "全局深度", keywords = listOf("古老"), scanDepth = null))

        // 全局深度默认 2：最早那条看不到
        assertFalse(systemText(run(chat("古老传说", "闲聊", "最近的话"), lorebook)).contains("全局深度"))
        // 全局深度放大到 3：能扫到
        assertTrue(
            systemText(run(chat("古老传说", "闲聊", "最近的话"), lorebook, worldInfoDepth = 3)).contains("全局深度"),
        )
    }

    // ==================== 递归 ====================

    @Test
    fun `recursion activates entries whose keywords appear in injected content`() {
        val trigger = entry(name = "触发者", content = "这里提到了龙族", constantActive = true)
        val target = entry(name = "被递归", content = "龙族设定详情", keywords = listOf("龙族"))
        val lorebook = book(trigger, target)

        // 递归关：target 永远没机会命中（聊天里没有"龙族"）
        assertFalse(systemText(run(chat("随便聊聊"), lorebook, recursive = false)).contains("龙族设定详情"))
        // 递归开：触发者注入的内容里含"龙族" → 二次扫描命中 target
        assertTrue(
            systemText(run(chat("随便聊聊"), lorebook, recursive = true)).contains("龙族设定详情"),
        )
    }

    @Test
    fun `preventRecursion keeps its content out of the recursion buffer`() {
        val trigger = entry(
            name = "触发者",
            content = "这里提到了龙族",
            constantActive = true,
            preventRecursion = true,
        )
        val target = entry(name = "被递归", content = "龙族设定详情", keywords = listOf("龙族"))
        val lorebook = book(trigger, target)

        assertFalse(
            "prevent_recursion 的条目内容不进递归缓冲",
            systemText(run(chat("随便聊聊"), lorebook, recursive = true)).contains("龙族设定详情"),
        )
    }

    @Test
    fun `delayUntilRecursion entry only fires in recursion scans`() {
        val trigger = entry(name = "触发者", content = "这里提到了龙族", constantActive = true)
        val target = entry(
            name = "延迟到递归",
            content = "只该在递归里出现",
            keywords = listOf("龙族"),
            delayUntilRecursion = 1,
        )
        val lorebook = book(trigger, target)

        // 首次扫描（INITIAL）跳过 delay_until_recursion 条目
        val firstOnly = run(chat("这里也提到了龙族"), lorebook, recursive = false)
        assertFalse(systemText(firstOnly).contains("只该在递归里出现"))

        // 递归开：层级开放后才会激活
        assertTrue(
            systemText(run(chat("随便聊聊"), lorebook, recursive = true)).contains("只该在递归里出现"),
        )
    }

    @Test
    fun `maxRecursionSteps limits recursion rounds`() {
        // 三级链：A（常驻）内容含"甲" → B（关键词甲）内容含"乙" → C（关键词乙）
        val a = entry(name = "A", content = "这里提到甲", constantActive = true)
        val b = entry(name = "B", content = "这里提到乙", keywords = listOf("甲"))
        val c = entry(name = "C", content = "第三层内容", keywords = listOf("乙"))
        val lorebook = book(a, b, c)

        // 不限步数：一轮递归一层，三层都激活
        val unlimited = systemText(run(chat("随便聊聊"), lorebook, recursive = true))
        assertTrue("第 1 层递归", unlimited.contains("这里提到乙"))
        assertTrue("第 2 层递归", unlimited.contains("第三层内容"))

        // max_recursion_steps=1：只允许 1 轮递归 → B 能进，C 进不来
        val limited = systemText(run(chat("随便聊聊"), lorebook, recursive = true, maxRecursionSteps = 1))
        assertTrue(limited.contains("这里提到乙"))
        assertFalse("步数上限挡掉第 2 层递归", limited.contains("第三层内容"))
    }

    // ==================== triggers ====================

    @Test
    fun `triggers filter skips entries for other generation types`() {
        val lorebook = book(
            entry(content = "只在 swipe 时出现", keywords = listOf("魔法"), triggers = listOf("swipe"))
        )
        assertFalse(
            "普通发送（normal）不该命中 swipe 专用条目",
            systemText(run(chat("讲讲魔法"), lorebook)).contains("只在 swipe 时出现"),
        )
        assertTrue(
            "swipe 生成时命中",
            systemText(run(chat("讲讲魔法"), lorebook, generationType = "swipe")).contains("只在 swipe 时出现"),
        )
    }

    // ==================== 位置与正则转换器 ====================

    @Test
    fun `at depth entry lands at the requested depth`() {
        val lorebook = book(
            entry(
                content = "深度注入",
                constantActive = true,
                position = InjectionPosition.AT_DEPTH,
                injectDepth = 1,
            )
        )
        val messages = listOf(
            UIMessage.system("系统提示词"),
            UIMessage.user("一"),
            UIMessage.assistant("二"),
            UIMessage.user("三"),
        )
        val result = run(messages, lorebook)
        assertEquals("注入插在最后一条之前", 5, result.size)
        assertTrue(text(result[3]).contains("深度注入"))
    }

    @Test
    fun `regex depth only applies to messages inside the window`() {
        val assistant = Assistant(
            name = "助手",
            regexes = listOf(
                AssistantRegex(
                    id = Uuid.random(),
                    name = "只改最新一条",
                    findRegex = "旧",
                    replaceString = "新",
                    affectingScope = setOf(AssistantAffectScope.ASSISTANT),
                    minDepth = 1,
                    maxDepth = 1,
                )
            ),
        )
        val messages = listOf(
            UIMessage.user("你好"),
            UIMessage.assistant("旧的回答"),
            UIMessage.user("继续"),
            UIMessage.assistant("也是旧的"),
        )

        val prompt = messages.replaceRegexesForDisplay(assistant, conversationId = null, visual = false)
        // depth=1 是"最新一条"：只有最后那条 assistant 消息（depth=1）被替换
        assertEquals("旧的回答", text(prompt[1]))
        assertEquals("也是新的", text(prompt[3]))
    }

    @Test
    fun `promptOnly regex leaves the display layer untouched`() {
        val assistant = Assistant(
            name = "助手",
            regexes = listOf(
                AssistantRegex(
                    id = Uuid.random(),
                    name = "对 AI 隐藏",
                    findRegex = "隐藏内容",
                    replaceString = "",
                    affectingScope = setOf(AssistantAffectScope.ASSISTANT),
                    promptOnly = true,
                )
            ),
        )
        val messages = listOf(UIMessage.user("你好"), UIMessage.assistant("可见 隐藏内容"))

        val prompt = messages.replaceRegexesForDisplay(assistant, conversationId = null, visual = false)
        assertEquals("提示词层被替换", "可见 ", text(prompt[1]))

        val display = messages.replaceRegexesForDisplay(assistant, conversationId = null, visual = true)
        assertEquals("显示层保留原文", "可见 隐藏内容", text(display[1]))
    }

    @Test
    fun `visualOnly regex only touches the display layer`() {
        val assistant = Assistant(
            name = "助手",
            regexes = listOf(
                AssistantRegex(
                    id = Uuid.random(),
                    name = "仅显示",
                    findRegex = "原文",
                    replaceString = "展示",
                    affectingScope = setOf(AssistantAffectScope.ASSISTANT),
                    visualOnly = true,
                )
            ),
        )
        val messages = listOf(UIMessage.user("你好"), UIMessage.assistant("原文"))

        val promptLayer = messages.replaceRegexesForDisplay(assistant, conversationId = null, visual = false)
        assertEquals("原文", text(promptLayer[1]))
        val displayLayer = messages.replaceRegexesForDisplay(assistant, conversationId = null, visual = true)
        assertEquals("展示", text(displayLayer[1]))
    }

    @Test
    fun `message role of the injection decides who speaks`() {
        val lorebook = book(
            entry(
                content = "以助手身份说话",
                constantActive = true,
                position = InjectionPosition.TOP_OF_CHAT,
                role = MessageRole.ASSISTANT,
            )
        )
        val result = run(chat("你好"), lorebook)
        assertTrue(result.any { it.role == MessageRole.ASSISTANT && text(it).contains("以助手身份说话") })
    }
}
