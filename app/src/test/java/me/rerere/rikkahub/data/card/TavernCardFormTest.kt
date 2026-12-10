package me.rerere.rikkahub.data.card

import me.rerere.rikkahub.data.model.TavernAsset
import me.rerere.rikkahub.data.model.TavernBookEntry
import me.rerere.rikkahub.data.model.TavernCharacterData
import me.rerere.rikkahub.data.model.TavernEmbeddedBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * `tavernData ↔ 表单` 往返：**字段不丢**是这一层唯一的硬要求。
 *
 * 表单（[TavernCardForm]）只装页面能改的字段，模型（`TavernCharacterData`）还装着
 * spec / extensionsRaw / embeddedBook / 时间戳这些「页面不碰」的东西——
 * 所以往返测试要盯两件事：
 * 1. 表单里有的字段写回去后必须一字不差；
 * 2. 表单里没有的字段（`extensionsRaw` / `embeddedBook` / `spec`）**必须原样保留**。
 */
class TavernCardFormTest {

    private fun sampleEntry(id: Int, keys: List<String> = listOf("key$id")) = TavernBookEntry(
        id = id,
        keys = keys,
        secondaryKeys = listOf("sec$id"),
        comment = "条目 $id",
        content = "内容 $id",
        constant = id % 2 == 0,
        selective = true,
        selectiveLogic = 1,
        group = "组A",
        position = 4,
        priority = 90 + id,
        disable = true,
        caseSensitive = true,
        matchWholeWords = true,
        useRegex = true,
        probability = 80,
        sticky = 2,
        cooldown = 3,
        depth = 5,
        scanDepth = 6,
        role = "assistant",
        groupWeight = 70,
        groupOverride = true,
        delay = 1,
        excludeRecursion = true,
        preventRecursion = true,
        delayUntilRecursion = 2,
        useProbability = true,
        inclusionGroup = "inc",
        useGroupScoring = true,
        groupPriority = false,
        automationId = "auto",
        displayIndex = 3,
        displayPosition = 2,
        triggers = listOf("t1", "t2"),
        extensionsRaw = """{"custom":"keep"}""",
        matchPersonaDescription = true,
        matchCharacterDescription = true,
        matchCharacterPersonality = true,
        matchCharacterDepthPrompt = true,
        matchScenario = true,
        matchCreatorNotes = true,
        ignoreBudget = true,
        outletName = "out",
        vectorized = true,
    )

    private fun sampleCard() = TavernCharacterData(
        spec = "chara_card_v3",
        specVersion = "3.0",
        name = "林青",
        description = "描述",
        personality = "性格",
        scenario = "场景",
        firstMessage = "开场白",
        alternateGreetings = listOf("备选1", "备选2"),
        mesExample = "<START>\n{{user}}: hi\n{{char}}: hello",
        systemPrompt = "系统提示词",
        creator = "作者",
        creatorNotes = "作者备注",
        characterVersion = "1.2.3",
        tags = listOf("标签1", "标签2"),
        postHistoryInstructions = "历史后指令",
        extensions = mapOf("talkativeness" to "0.5"),
        extensionsRaw = """{"talkativeness":"0.5","depth_prompt":{"prompt":"深度提示","depth":3,"role":"user"}}""",
        assets = listOf(
            TavernAsset(type = "image", name = "封面", uri = "assets/cover.png", ext = "png"),
            TavernAsset(type = "audio", name = "语音", uri = "assets/voice.mp3", ext = "mp3"),
        ),
        groupOnlyGreetings = listOf("群聊开场"),
        nickname = "小灯",
        creatorNotesMultilingual = """{"zh":"备注"}""",
        source = listOf("https://example.com/card"),
        creationDate = "1700000000",
        modificationDate = "1700000001",
        depthPrompt = "深度提示",
        depthPromptDepth = 3,
        depthPromptRole = "user",
        embeddedBook = TavernEmbeddedBook(
            name = "内嵌书",
            description = "书的描述",
            extensions = mapOf("book_key" to "1"),
            extensionsRaw = """{"book_key":"1"}""",
            entries = listOf(sampleEntry(0), sampleEntry(1)),
        ),
    )

    @Test
    fun `toForm keeps every editable field`() {
        val data = sampleCard()
        val form = data.toForm()

        assertEquals(data.name, form.name)
        assertEquals(data.description, form.description)
        assertEquals(data.personality, form.personality)
        assertEquals(data.scenario, form.scenario)
        assertEquals(data.firstMessage, form.firstMessage)
        assertEquals(data.mesExample, form.mesExample)
        assertEquals(data.creatorNotes, form.creatorNotes)
        assertEquals(data.systemPrompt, form.systemPrompt)
        assertEquals(data.postHistoryInstructions, form.postHistoryInstructions)
        assertEquals(data.alternateGreetings, form.alternateGreetings)
        assertEquals(data.groupOnlyGreetings, form.groupOnlyGreetings)
        assertEquals(data.tags, form.tags)
        assertEquals(data.creator, form.creator)
        assertEquals(data.characterVersion, form.characterVersion)
        assertEquals(data.depthPrompt, form.depthPrompt)
        assertEquals(data.depthPromptDepth, form.depthPromptDepth)
        assertEquals(data.depthPromptRole, form.depthPromptRole)
        assertEquals(data.assets, form.assets)
    }

    @Test
    fun `form round trips back to the same model`() {
        val data = sampleCard()
        val restored = data.toForm().applyTo(data)

        assertEquals("整张卡必须原样回来", data, restored)
    }

    @Test
    fun `fields outside the form survive a save`() {
        val data = sampleCard()
        val edited = data.toForm().copy(name = "改过的名字").applyTo(data)

        assertEquals("改过的名字", edited.name)
        // 表单管不到的字段必须原样保留
        assertEquals(data.spec, edited.spec)
        assertEquals(data.specVersion, edited.specVersion)
        assertEquals(data.extensionsRaw, edited.extensionsRaw)
        assertEquals(data.embeddedBook, edited.embeddedBook)
        assertEquals(data.nickname, edited.nickname)
        assertEquals(data.source, edited.source)
        assertEquals(data.creationDate, edited.creationDate)
        assertEquals(data.modificationDate, edited.modificationDate)
        assertEquals(data.creatorNotesMultilingual, edited.creatorNotesMultilingual)
    }

    @Test
    fun `alternate greetings can be added updated and removed`() {
        val form = sampleCard().toForm().copy(alternateGreetings = emptyList())

        val added = form.withAlternateGreetingAdded("第一条").withAlternateGreetingAdded("第二条")
        assertEquals(listOf("第一条", "第二条"), added.alternateGreetings)

        val updated = added.withAlternateGreetingUpdated(1, "改过的第二条")
        assertEquals(listOf("第一条", "改过的第二条"), updated.alternateGreetings)

        val removed = updated.withAlternateGreetingRemoved(0)
        assertEquals(listOf("改过的第二条"), removed.alternateGreetings)

        // 越界不动，不能把列表清空
        assertEquals(removed, removed.withAlternateGreetingRemoved(5))
        assertEquals(removed, removed.withAlternateGreetingUpdated(-1, "x"))
    }

    @Test
    fun `group only greetings follow the same operations`() {
        val form = sampleCard().toForm().copy(groupOnlyGreetings = emptyList())
        val added = form.withGroupOnlyGreetingAdded("群聊开场")
        assertEquals(listOf("群聊开场"), added.groupOnlyGreetings)
        assertEquals(listOf("改过"), added.withGroupOnlyGreetingUpdated(0, "改过").groupOnlyGreetings)
        assertEquals(emptyList<String>(), added.withGroupOnlyGreetingRemoved(0).groupOnlyGreetings)
    }

    @Test
    fun `blank greetings and tags are dropped on save like the importer does`() {
        // 导入端 parseStringArray 会过滤空串；保存端用同一规则，导出再导入才对得上
        val form = TavernCardForm(
            alternateGreetings = listOf("有内容", "", "  "),
            groupOnlyGreetings = listOf("", "群聊"),
            tags = listOf("tag", "", "  "),
        )
        val data = form.applyTo(TavernCharacterData())
        assertEquals(listOf("有内容"), data.alternateGreetings)
        assertEquals(listOf("群聊"), data.groupOnlyGreetings)
        assertEquals(listOf("tag"), data.tags)
    }

    @Test
    fun `tags can be replaced added and removed`() {
        val form = TavernCardForm(tags = listOf("a"))
        assertEquals(listOf("a", "b"), form.withTagAdded("b").tags)
        assertEquals(listOf("a"), form.withTagAdded("a").tags) // 去重
        assertEquals(listOf("a"), form.withTagAdded("  ").tags) // 空标签不进
        assertEquals(emptyList<String>(), form.withTagRemoved("a").tags)
        // 中英文逗号都能切，首尾空白丢掉
        assertEquals(listOf("x", "y", "z"), form.withTagsReplaced("x, y，z ").tags)
    }

    @Test
    fun `assets can be added updated and removed`() {
        val form = TavernCardForm()
        val withOne = form.withAssetAdded(TavernAsset(type = "image", name = "a"))
        assertEquals(1, withOne.assets.size)

        val updated = withOne.withAssetUpdated(0, TavernAsset(type = "video", name = "b"))
        assertEquals("video", updated.assets[0].type)

        assertEquals(0, updated.withAssetRemoved(0).assets.size)
        assertEquals(updated, updated.withAssetRemoved(9))
    }

    @Test
    fun `depth role is normalized to the three official values`() {
        assertEquals("system", TavernCardForm.normalizeDepthRole(""))
        assertEquals("system", TavernCardForm.normalizeDepthRole("SYSTEM"))
        assertEquals("user", TavernCardForm.normalizeDepthRole(" User "))
        assertEquals("assistant", TavernCardForm.normalizeDepthRole("assistant"))
        assertEquals("system", TavernCardForm.normalizeDepthRole("developer"))

        val saved = TavernCardForm(depthPromptRole = "ASSISTANT").applyTo(TavernCharacterData())
        assertEquals("assistant", saved.depthPromptRole)
    }

    @Test
    fun `depth grows never negative`() {
        val saved = TavernCardForm(depthPromptDepth = -3).applyTo(TavernCharacterData())
        assertEquals(0, saved.depthPromptDepth)
    }

    @Test
    fun `editing one field does not resurrect another field edit`() {
        // 表单是不可变快照：两次 copy 互不影响（页面靠这个语义做「编辑 → 写回」）
        val form = TavernCardForm(name = "a", description = "d")
        val nameOnly = form.copy(name = "b")
        assertNotEquals(form, nameOnly)
        assertEquals("d", nameOnly.description)
        assertEquals("a", form.name)
    }
}
