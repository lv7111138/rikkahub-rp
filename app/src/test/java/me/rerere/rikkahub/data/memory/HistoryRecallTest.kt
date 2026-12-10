package me.rerere.rikkahub.data.memory

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 滚动压缩原文召回的纯逻辑单测：分块、查询构造、W-RRF 融合、阈值门控、实体加成、
 * 预算三连、注入形状、时间序还原。全部无网络、无 Android 依赖。
 *
 * 规则出处：扩展规范 `data/memory/HistoryRecall.kt`（每条规则的行号见实现里的注释）。
 */
class HistoryRecallTest {

    // ---- 分块（400 字 / 10% 重叠 / 边界回退 / 超短文本 / 换行）----

    @Test
    fun `chunks stay within the 400 char cap and keep the head and tail intact`() {
        val text = buildString {
            repeat(200) { appendLine("第${it}行：阿澈走进旧塔，火种在最高一层。") }
        }
        val chunks = chunkMessageText(text)

        assertTrue("长文本必须切出多块", chunks.size > 1)
        assertTrue("块长恒 ≤ 400（源 HistoryRecall.kt:129-155）", chunks.all { it.length <= HISTORY_RECALL_CHUNK_CHARS })
        assertTrue(chunks.all { it.isNotBlank() })
        // 首块完整保留开头；末块完整保留结尾（原文除重叠外不丢）
        assertTrue(chunks.first().startsWith("第0行"))
        assertTrue(chunks.last().trimEnd().endsWith("火种在最高一层。"))
        // 默认口径：400 字块 + 10% 重叠 = 40 字
        assertEquals(400, HISTORY_RECALL_CHUNK_CHARS)
        assertEquals(40, (HISTORY_RECALL_CHUNK_CHARS * HISTORY_RECALL_CHUNK_OVERLAP_RATIO).toInt())
    }

    @Test
    fun `adjacent chunks share about ten percent overlap`() {
        // 没有换行/空格的纯文本：走硬切，第二块从 400-40=360 开始
        val text = "甲".repeat(1_000)
        val chunks = chunkMessageText(text)

        assertEquals(3, chunks.size)
        assertEquals(400, chunks[0].length)
        assertEquals(400, chunks[1].length)
        assertEquals(280, chunks[2].length)
        // 重叠区间：第 360~400 字同时出现在相邻两块里
        assertEquals(text.substring(360, 400), chunks[0].takeLast(40))
        assertEquals(text.substring(360, 400), chunks[1].take(40))
    }

    @Test
    fun `boundary falls back to hard cut when no separator lands past the half window`() {
        // 前 390 字是一整段没有分隔符的长句，最后 10 字才换行：
        // 换行边界落在窗口 390 处（≥ 半窗 200），仍然采用它；而如果整窗无分隔符就必须硬切
        val noSeparators = "乙".repeat(420)
        val chunk = chunkMessageText(noSeparators, maxChars = 100)
        assertTrue(chunk.all { it.length <= 100 })
        assertEquals(100, chunk.first().length)

        // 分隔符全部落在窗口前半段（< 半窗）时不采用，硬切
        val earlyBreak = "丙".repeat(10) + "\n" + "丁".repeat(300)
        val chunks = chunkMessageText(earlyBreak, maxChars = 100)
        assertEquals(100, chunks.first().length)
    }

    @Test
    fun `newline boundaries are preferred when they land in the second half`() {
        val line = "戊".repeat(60)
        val text = List(10) { line }.joinToString("\n")
        val chunks = chunkMessageText(text, maxChars = 100)

        assertTrue(chunks.size > 1)
        // 采用换行边界时块尾就是换行（块长比硬切短），且每块仍 ≤ 100
        assertTrue(chunks.all { it.length <= 100 })
        assertTrue(chunks.first().endsWith("\n"))
    }

    @Test
    fun `short text is a single chunk and blank text produces none`() {
        assertEquals(listOf("只有一句话"), chunkMessageText("只有一句话"))
        assertTrue(chunkMessageText("   ").isEmpty())
        assertTrue(chunkMessageText("").isEmpty())
        // \r\n 归一化：切出来的块里不再有 \r
        val crlf = "第一行\r\n第二行"
        assertEquals(listOf("第一行\n第二行"), chunkMessageText(crlf))
    }

    // ---- 查询构造（scanDepth / 上一条回复截尾 / 前缀只在查询侧）----

    @Test
    fun `scan window keeps the last scanDepth non system messages`() {
        val messages = listOf(
            UIMessage.system("sys"),
            UIMessage.user("u1"),
            UIMessage.assistant("a1"),
            UIMessage.user("u2"),
            UIMessage.assistant("a2"),
            UIMessage.user("u3"),
        )
        assertEquals(2, buildHistoryRecallScanWindow(messages, 2).size)
        assertEquals(
            listOf("a2", "u3"),
            buildHistoryRecallScanWindow(messages, 2).map { it.toText() },
        )
        // 系统消息永不进窗口；深度至少 1
        assertEquals(listOf("u3"), buildHistoryRecallScanWindow(messages, 1).map { it.toText() })
        assertFalse(buildHistoryRecallScanWindow(messages, 100).any { it.role == me.rerere.ai.core.MessageRole.SYSTEM })
    }

    @Test
    fun `query is the last user message plus the previous assistant tail`() {
        val longReply = "回".repeat(1_000)
        val userText = "教A魔法" // 6 字，短于 40 → 走半额场景补白分支
        val query = buildHistoryRecallQuery(
            listOf(
                UIMessage.user("更早的问题"),
                UIMessage.assistant("更早的回答"),
                UIMessage.user("先说点别的"),
                UIMessage.assistant(longReply),
                UIMessage.user(userText),
            )
        )

        val lines = query.split("\n")
        assertEquals(userText, lines.first())
        // 极短输入：回复只补 400 字（HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS），不喧宾夺主
        assertEquals(HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS, lines[1].length)
        assertTrue(lines[1].endsWith("回"))
    }

    @Test
    fun `long user input keeps the assistant tail to half of the user length`() {
        val userText = "问".repeat(1_000) // ≥ 40 字 → 截尾 = min(800, 1000/2) = 500
        val assistantText = "答".repeat(2_000)
        val query = buildHistoryRecallQuery(
            listOf(UIMessage.assistant(assistantText), UIMessage.user(userText))
        )

        val lines = query.split("\n")
        assertEquals(userText, lines.first())
        assertEquals(500, lines[1].length)
        // 用户输入在前：嵌入模型截断时先丢的是场景补白
        assertTrue(query.indexOf(userText) < query.indexOf(lines[1]))
    }

    @Test
    fun `no user message means empty query and no assistant means user only`() {
        assertEquals("", buildHistoryRecallQuery(listOf(UIMessage.assistant("只有回复"))))
        assertEquals("火种在哪", buildHistoryRecallQuery(listOf(UIMessage.user("火种在哪"))))
        assertEquals("火种在哪", buildHistoryRecallIntentQuery(listOf(UIMessage.assistant("答"), UIMessage.user("火种在哪"))))
    }

    @Test
    fun `query construct adds scan depth on top of the same joining rules`() {
        val messages = listOf(
            UIMessage.assistant("上一段回复"),
            UIMessage.user("继续"),
        )
        // scanDepth = 1：窗口里只有最后一条 user，拼不出"上一条回复"
        assertEquals("继续", buildHistoryRecallQueryFromScanWindow(messages, scanDepth = 1))
        // scanDepth = 2：窗口里带上一条回复（极短输入 → 400 字补白上限，这里本来就短）
        assertEquals("继续\n上一段回复", buildHistoryRecallQueryFromScanWindow(messages, scanDepth = 2))
    }

    @Test
    fun `query instruction is only prepended on the query side`() {
        val inputs = buildHistoryRecallQueryInputs(query = "火种在哪", intentQuery = "火种")
        assertEquals(2, inputs.size)
        assertTrue(inputs.all { it.startsWith(HISTORY_RECALL_QUERY_INSTRUCT) })
        // 意图与全查询相同时只嵌一条，省 tokens
        assertEquals(
            listOf(HISTORY_RECALL_QUERY_INSTRUCT + "火种在哪"),
            buildHistoryRecallQueryInputs(query = "火种在哪", intentQuery = "火种在哪"),
        )
        // 碎片侧（chunkMessageText 的产出）不带指令前缀
        val chunk = chunkMessageText("旧塔里的火种").single()
        assertFalse(chunk.startsWith(HISTORY_RECALL_QUERY_INSTRUCT))
        assertTrue(buildHistoryRecallBlock(listOf(fragment(1, "m1", 0, chunk))).startsWith("- 旧塔里的火种"))
    }

    // ---- W-RRF 融合：三通道排序与手工计算一致 ----

    @Test
    fun `weighted rrf order matches the hand computed fusion`() {
        val queryVec = floatArrayOf(1f, 0f)
        val intentVec = floatArrayOf(0f, 1f)
        val fragments = listOf(
            // A：语义最高（dense 0.9），词法命中 1 个 IDF=1 的 token（不够 2.0 准入）→ 只有 D 通道
            HistoryFragmentCandidate(1, "m1", 0, "火种", floatArrayOf(1f, 0f)),
            // B：语义 0.5、词法命中 2 个（准入过）→ D + LF，且 LF 排第一
            HistoryFragmentCandidate(2, "m2", 0, "旧塔 火种", floatArrayOf(0.5f, 0.866f)),
            // C：无向量（换模型旧行）→ 只走词法
            HistoryFragmentCandidate(3, "m3", 0, "旧塔 暗号", null),
        )
        val ranked = rankHistoryRecall(
            query = "火种 旧塔 暗号",
            queryEmbedding = queryVec,
            fragments = fragments,
            semanticFloor = 0.25f,
            intentQuery = "火种",
            intentEmbedding = intentVec,
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )

        // 手算：
        //   dense（≥0.25）：A 1.0 > B 0.5；C 无向量 → 不进语义通道 ⇒ denseRank A=1, B=2
        //   词法准入（baseIdf ≥ 2.0）：B 命中 旧塔/火种 = 2 → 过；C 命中 旧塔/暗号 = 2 → 过；
        //     A 只命中 火种 = 1 → 不过（"只含一个高频词不入道"）
        //   LF（baseIdf 降序）：B 2、C 2（同分按输入顺序，B 在前）→ LF rank B=1, C=2
        //   LI（意图"火种"的 IDF 命中）：B 命中 1、C 命中 0 → LI rank B=1（C 不进意图通道）
        // 融合分：
        //   A = 1.0/(60+1)                          = 0.016393
        //   B = 1.0/(60+2) + 1.0/(60+1) + 0.9/(60+1) = 0.016129 + 0.016393 + 0.014754 = 0.047276
        //   C = 0.9/(60+2)（只有场景词法，没有语义通道）= 0.014516
        // ⇒ B > A > C
        assertEquals(listOf(2L, 1L, 3L), ranked.map { it.id })

        val b = 1.0 / 62 + 1.0 / 61 + 0.9 / 61
        val a = 1.0 / 61
        val c = 0.9 / 62
        assertTrue(b > a && a > c)
    }

    @Test
    fun `intent channel outranks scene channel for the same rank`() {
        // 两个候选都只在词法通道里，一个命中意图、一个不命中：意图词法权重 1.0 > 全查询 0.9
        val ranked = rankHistoryRecall(
            query = "火种 旧塔",
            queryEmbedding = null,
            fragments = listOf(
                HistoryFragmentCandidate(1, "m1", 0, "旧塔 门锁着", null),
                HistoryFragmentCandidate(2, "m2", 0, "火种 在塔顶", null),
            ),
            intentQuery = "火种",
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        // 两者 baseIdf 都是 1（各命中一个 token）→ 都过不了 2.0 准入 ⇒ 一个都不召回
        assertTrue(ranked.isEmpty())

        val rankedWithIdfTwo = rankHistoryRecall(
            query = "火种 旧塔 塔顶",
            queryEmbedding = null,
            fragments = listOf(
                HistoryFragmentCandidate(1, "m1", 0, "旧塔 门锁着", null),
                HistoryFragmentCandidate(2, "m2", 0, "火种 塔顶", null),
            ),
            intentQuery = "火种",
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        // 2 号：baseIdf 2（火种+塔顶）、意图命中 1；1 号：baseIdf 1（旧塔）→ 不过准入
        assertEquals(listOf(2L), rankedWithIdfTwo.map { it.id })
    }

    // ---- 阈值门控 ----

    @Test
    fun `semantic floor rejects 0_24 and accepts 0_26`() {
        fun rankAt(similarity: Float) = rankHistoryRecall(
            query = "火种",
            queryEmbedding = floatArrayOf(1f, 0f),
            fragments = listOf(
                HistoryFragmentCandidate(1, "m1", 0, "火种", floatArrayOf(similarity, kotlin.math.sqrt(1f - similarity * similarity))),
            ),
            semanticFloor = 0.25f,
        )
        assertTrue("0.24 < 0.25 不该入道", rankAt(0.24f).isEmpty())
        assertEquals(1, rankAt(0.26f).size)
    }

    @Test
    fun `lexical hit with a too low dense score is dropped and vector-less rows pass`() {
        val fragments = listOf(
            // 词法命中 2 个但语义只有 0.1 → dense 门控 0.25 拦掉
            HistoryFragmentCandidate(1, "m1", 0, "火种 旧塔", floatArrayOf(0.1f, 0.9949874f)),
            // 无向量的旧行：放行走纯词法
            HistoryFragmentCandidate(2, "m2", 0, "火种 旧塔", null),
        )
        val ranked = rankHistoryRecall(
            query = "火种 旧塔",
            queryEmbedding = floatArrayOf(1f, 0f),
            fragments = fragments,
            semanticFloor = 0.25f,
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        assertEquals(listOf(2L), ranked.map { it.id })
    }

    @Test
    fun `idf floor degenerates to two hits when the dictionary is missing`() {
        assertEquals(1.0f, IdfDictionary.weight("不存在的词"), 1e-6f)
        val single = listOf(HistoryFragmentCandidate(1, "m1", 0, "火种", null))
        assertTrue(
            "词典未加载时 IDF=1 → 命中 1 个 < 2.0 准入线",
            rankHistoryRecall("火种 旧塔", null, single, idf = { 1.0f }).isEmpty(),
        )
        // 命中 2 个就过线
        val two = listOf(HistoryFragmentCandidate(1, "m1", 0, "火种 旧塔", null))
        assertEquals(1, rankHistoryRecall("火种 旧塔", null, two, idf = { 1.0f }).size)
        // IDF 词典加载后稀有词一个就够
        assertEquals(
            1,
            rankHistoryRecall("旧塔", null, listOf(fragment(1, "m1", 0, "旧塔")), idf = { 2.5f }).size,
        )
    }

    // ---- 实体加成 ----

    @Test
    fun `entity bonus changes the order`() {
        // 两个候选都不带向量、词法同分（各命中 2 个 token）；A 命中主角名「阿澈」
        val fragments = listOf(
            HistoryFragmentCandidate(1, "m1", 0, "火种 旧塔", null),
            HistoryFragmentCandidate(2, "m2", 0, "火种 旧塔 阿澈", null),
        )
        val withoutEntity = rankHistoryRecall(
            query = "火种 旧塔",
            queryEmbedding = null,
            fragments = fragments,
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        // 同分时按输入顺序（稳定排序）
        assertEquals(listOf(1L, 2L), withoutEntity.map { it.id })

        val withEntity = rankHistoryRecall(
            query = "火种 旧塔",
            queryEmbedding = null,
            fragments = fragments,
            entities = listOf("阿澈"),
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        // +5 词法加成把 2 号顶到前面（准入只算查询命中，实体只进排序分）
        assertEquals(listOf(2L, 1L), withEntity.map { it.id })
    }

    @Test
    fun `entity bonus alone cannot admit an unrelated fragment`() {
        val fragments = listOf(HistoryFragmentCandidate(1, "m1", 0, "阿澈 走进旧塔", null))
        val ranked = rankHistoryRecall(
            query = "火种",
            queryEmbedding = null,
            fragments = fragments,
            entities = listOf("阿澈"),
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )
        assertTrue("只含主角名、与查询零重叠的碎片不靠 +5 免检入场", ranked.isEmpty())
    }

    @Test
    fun `entity bonus also lifts the dense score`() {
        val queryVec = floatArrayOf(1f, 0f)
        val base = 0.23f // 低于 0.25 底线
        val vector = floatArrayOf(base, kotlin.math.sqrt(1f - base * base))
        val fragments = listOf(HistoryFragmentCandidate(1, "m1", 0, "阿澈 火种", vector))

        assertTrue(
            "0.23 不到底线、没有实体加成时不入道",
            rankHistoryRecall("火种", queryVec, fragments, semanticFloor = 0.25f).isEmpty(),
        )
        assertEquals(
            "命中 1 个实体 +0.03 → 0.26 过线",
            1,
            rankHistoryRecall("火种", queryVec, fragments, semanticFloor = 0.25f, entities = listOf("阿澈")).size,
        )
    }

    // ---- 预算三连 ----

    @Test
    fun `total items budget caps at ten`() {
        val candidates = (1..15).map { fragment(it.toLong(), "m$it", 0, "火种 $it") }
        assertEquals(10, applyRecallBudgets(candidates).size)
        assertEquals(HISTORY_RECALL_MAX_ITEMS, applyRecallBudgets(candidates).size)
    }

    @Test
    fun `per message budget caps at four`() {
        val candidates = (0 until 6).map { fragment(it.toLong() + 1, "m1", it, "火种 块$it") } +
            (0 until 6).map { fragment(it.toLong() + 100, "m2", it, "火种 块$it") }
        val selected = applyRecallBudgets(candidates)
        assertEquals(4, selected.count { it.messageId == "m1" })
        assertEquals(4, selected.count { it.messageId == "m2" })
        assertEquals(8, selected.size)
    }

    @Test
    fun `character budget caps at four thousand`() {
        val block = "火".repeat(HISTORY_RECALL_CHUNK_CHARS)
        val candidates = (0 until 12).map { fragment(it.toLong(), "m${it % 3}", 0, block) }
        val selected = applyRecallBudgets(candidates)
        // 每块 401 字（+1 换行）：10 块 = 4010 > 4000 → 第 10 块被字符预算挡掉
        assertEquals(9, selected.size)
        assertTrue(selected.sumOf { it.content.length + 1 } <= HISTORY_RECALL_MAX_CHARS)
    }

    // ---- 注入形状 / 时间序 ----

    @Test
    fun `injection block is a tagged verbatim excerpt list`() {
        val block = buildHistoryRecallInjectionBlock(
            listOf(fragment(1, "m1", 0, "[user] 火种在旧塔"), fragment(2, "m2", 1, "[assistant] 暗号是 114514"))
        )
        assertTrue(block.startsWith("<$HISTORY_RECALL_TAG>"))
        assertTrue(block.trimEnd().endsWith("</$HISTORY_RECALL_TAG>"))
        assertTrue(block.contains("- [user] 火种在旧塔"))
        assertTrue(block.contains("- [assistant] 暗号是 114514"))
        assertTrue(buildHistoryRecallInjectionBlock(emptyList()).isEmpty())
    }

    @Test
    fun `final injection is restored to original message order`() {
        val items = listOf(
            fragment(3, "m3", 1, "第三条第二块"),
            fragment(1, "m1", 0, "第一条第一块"),
            fragment(4, "m1", 1, "第一条第二块"),
            fragment(2, "m2", 0, "第二条第一块"),
        )
        val sorted = sortByOriginalOrder(items, mapOf("m1" to 0, "m2" to 1, "m3" to 2))
        assertEquals(listOf("m1", "m1", "m2", "m3"), sorted.map { it.messageId })
        assertEquals(listOf(0, 1, 0, 1), sorted.map { it.seq })
    }

    // ---- 当前进行中的章纲/节拍联动 ----

    @Test
    fun `buildBeatRecallQuery extracts only the active current beat without why or directives`() {
        val plan = BeatPlan(
            beats = listOf(
                Beat(title = "已完成一幕", goal = "前一章旧事", why = "不应注入"),
                Beat(
                    title = "拍卖会试探",
                    goal = "主角拿出半块青铜怀表试探沈师兄",
                    signal = "不应写入召回查询的迹象",
                    why = "不应写入召回查询的构思参考",
                ),
                Beat(title = "后续未开始", goal = "下一章阴谋", why = "不应注入"),
            ),
            currentIndex = 1,
        )

        val query = buildBeatRecallQuery(plan)
        assertEquals("拍卖会试探：主角拿出半块青铜怀表试探沈师兄", query)
        assertFalse(query.contains("前一章旧事"))
        assertFalse(query.contains("下一章阴谋"))
        assertFalse(query.contains("不应写入"))
        assertFalse(query.contains("推进"))

        // 标题已包含在正文中时不重复拼接
        val duplicateTitlePlan = BeatPlan(
            beats = listOf(Beat(title = "青铜怀表", goal = "青铜怀表的秘密在沈师兄手中")),
            currentIndex = 0,
        )
        assertEquals("青铜怀表的秘密在沈师兄手中", buildBeatRecallQuery(duplicateTitlePlan))

        // 已全部完成时不传任何内容
        assertEquals("", buildBeatRecallQuery(plan.jumpTo(2).advance()))
        assertEquals("", buildBeatRecallQuery(null))
    }

    @Test
    fun `query places active beat between user input and assistant tail`() {
        val messages = listOf(
            UIMessage.assistant("场景末尾描写".repeat(120)),
            UIMessage.user("继续"),
        )
        val beat = "拍卖会试探：主角拿出半块青铜怀表"
        val query = buildHistoryRecallQueryFromScanWindow(messages, scanDepth = 2, beatQuery = beat)
        val lines = query.split("\n")

        assertEquals("继续", lines[0])
        assertEquals(beat, lines[1])
        assertEquals(HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS, lines[2].length)

        // 即使扫描窗口最后是助手消息且无 user，只要有活跃章纲/节拍仍可触发查询
        val assistantOnlyQuery = buildHistoryRecallQuery(
            messages = listOf(UIMessage.assistant("上一段结尾")),
            beatQuery = beat,
        )
        assertTrue(assistantOnlyQuery.startsWith(beat))
        assertTrue(assistantOnlyQuery.contains("上一段结尾"))
    }

    @Test
    fun `beat embedding and lexical channel lift matching fragments even when user says continue`() {
        // 场景向量被上文稀释（与碎片正交），意图向量只是"继续"（也正交），
        // 只有当前章纲/节拍向量与历史碎片同向 → 仍能过语义底线并精准召回
        val orthogonal = floatArrayOf(1f, 0f)
        val beatDirection = floatArrayOf(0f, 1f)
        val fragments = listOf(
            HistoryFragmentCandidate(1L, "m1", 0, "日常喝茶聊天气", floatArrayOf(0.9f, 0.1f)),
            HistoryFragmentCandidate(2L, "m2", 0, "青州拍卖会 半块青铜怀表 沈师兄", floatArrayOf(0f, 1f)),
        )

        val ranked = rankHistoryRecall(
            query = "继续\n拍卖会试探：主角拿出半块青铜怀表试探沈师兄\n喝茶聊天气",
            queryEmbedding = orthogonal,
            fragments = fragments,
            semanticFloor = 0.25f,
            intentQuery = "继续",
            intentEmbedding = orthogonal,
            beatQuery = "拍卖会试探：主角拿出半块青铜怀表试探沈师兄",
            beatEmbedding = beatDirection,
            tokenize = ::lexicalTokens,
            idf = { 1.0f },
        )

        assertTrue("章纲/节拍匹配的碎片必须进入召回", ranked.any { it.id == 2L })
        assertEquals(2L, ranked.first().id)
    }

    // ---- 社区插件吸收：Embedding 分批规划 + 对话内实时 BM25 ----

    @Test
    fun `planEmbeddingBatches splits by item count and char budget with exact start offsets`() {
        assertTrue(planEmbeddingBatches(emptyList()).isEmpty())

        val items = (0 until 7).map { "文本$it" }
        val byCount = planEmbeddingBatches(items, maxItemsPerBatch = 3, maxCharsPerBatch = 1000)
        assertEquals(listOf(0, 3, 6), byCount.map { it.startIndex })
        assertEquals(listOf(3, 3, 1), byCount.map { it.inputs.size })

        val longItems = listOf("a".repeat(10), "b".repeat(8), "c".repeat(12), "d".repeat(5))
        val byChars = planEmbeddingBatches(longItems, maxItemsPerBatch = 10, maxCharsPerBatch = 18)
        // [0..1]=18 chars -> flush; [2]=12 + [3]=5 = 17 <= 18 -> batch 2
        assertEquals(listOf(0, 2), byChars.map { it.startIndex })
        assertEquals(listOf(2, 2), byChars.map { it.inputs.size })
    }

    @Test
    fun `lexicalTerms keeps multiplicity while lexicalTokens deduplicates`() {
        val terms = lexicalTerms("青霜剑 出鞘 青霜剑")
        assertTrue(terms.count { it == "青霜" } >= 2)
        assertEquals(terms.toSet(), lexicalTokens("青霜剑 出鞘 青霜剑"))
    }

    @Test
    fun `bm25 scoring favors conversation-rare terms, higher term frequency, and compact fragments`() {
        // 20 个片段中 "师兄" 在 17 个里泛滥，而 OOV 专有名词 "赤霄" 只在 2 个片段中出现（占 10%）
        val commonFragments = (1..16).map { idx ->
            HistoryFragmentCandidate(idx.toLong(), "m$idx", 0, "师兄 喝茶 日常 第${idx}幕", null)
        }
        val fragments = commonFragments + listOf(
            // 17 号只在较长段落里提一次赤霄（OOV、IDF=1.0，靠对话内稀缺性过准入但长度惩罚重）
            HistoryFragmentCandidate(17L, "m17", 0, "师兄 " + "铺垫描写 ".repeat(20) + "赤霄 一次", null),
            // 18 号短小紧凑且多次强调 "赤霄"
            HistoryFragmentCandidate(18L, "m18", 0, "赤霄 剑诀 赤霄 剑意", null),
            HistoryFragmentCandidate(19L, "m19", 0, "无关路人甲对话", null),
            HistoryFragmentCandidate(20L, "m20", 0, "无关路人乙对话", null),
        )
        val ranked = rankHistoryRecall(
            query = "师兄 赤霄",
            queryEmbedding = null,
            fragments = fragments,
            tokenize = ::lexicalTokens,
            tokenizeTerms = ::lexicalTerms,
            idf = { 1.0f }, // 即使 OOV 静态 IDF 只有 1.0，对话内 BM25 仍能区分稀缺实体与泛滥词
        )

        assertFalse(ranked.isEmpty())
        assertEquals("高词频且紧凑命中的稀缺线索应排第一", 18L, ranked.first().id)
        val idx18 = ranked.indexOfFirst { it.id == 18L }
        val idx17 = ranked.indexOfFirst { it.id == 17L }
        assertTrue("多次提及且更紧凑的 18 号应高于长铺垫只提一次的 17 号", idx18 in 0 until idx17)
    }

    private fun fragment(id: Long, messageId: String, seq: Int, content: String) =
        HistoryFragmentCandidate(id = id, messageId = messageId, seq = seq, content = content)
}
