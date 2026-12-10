package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 拍列表状态机。
 *
 * 这几条都是踩过的坑：末拍点「完成」不能越界、跳过不能算完成、
 * 「整排全跳过」的脏存档要自愈（否则一进去就显示「全部演完」）。
 */
class BeatPlanTest {

    private fun plan(vararg titles: String) = BeatPlan(
        beats = titles.map { Beat(title = it, goal = "$it 的目标") }
    )

    @Test
    fun `advance marks current done and moves the pointer`() {
        val next = plan("一", "二", "三").advance()
        assertEquals(1, next.currentIndex)
        assertEquals(listOf(0), next.completed)
        assertEquals(BeatStatus.DONE, next.statusOf(0))
        assertEquals(BeatStatus.CURRENT, next.statusOf(1))
        assertEquals("第 2 / 3 节拍", next.progressLabel)
    }

    @Test
    fun `advancing past the last beat stops at size and reports finished`() {
        var current = plan("一", "二")
        current = current.advance().advance().advance()
        assertEquals(2, current.currentIndex)
        assertTrue(current.isFinished)
        assertEquals("已完成 2 个节拍", current.progressLabel)
        // 不再往上加
        assertEquals(2, current.advance().currentIndex)
    }

    @Test
    fun `status strictly follows currentIndex regardless of stale completed or skipped lists`() {
        val legacyDirty = plan("一", "二", "三").copy(
            currentIndex = 0,
            completed = listOf(1, 2),
            skipped = listOf(2),
        )
        assertEquals(BeatStatus.CURRENT, legacyDirty.statusOf(0))
        assertEquals(BeatStatus.PENDING, legacyDirty.statusOf(1))
        assertEquals(BeatStatus.PENDING, legacyDirty.statusOf(2))
        assertEquals(listOf(1, 2), legacyDirty.pendingItems().map { it.first })
    }

    @Test
    fun `jump moves the pointer and resets trailing beats back to pending immediately`() {
        val next = plan("一", "二", "三").jumpTo(2)
        assertEquals(2, next.currentIndex)
        assertEquals(listOf(0, 1), next.completed)
        assertEquals(BeatStatus.DONE, next.statusOf(0))
        assertEquals(BeatStatus.DONE, next.statusOf(1))
        assertEquals(BeatStatus.CURRENT, next.statusOf(2))
        // 越界不生效
        assertEquals(2, next.jumpTo(99).currentIndex)

        // 聊天页点完最后一拍「完成」（全部已完成）后，再把前面第 1 拍设为当前拍：
        // 第 1 拍变为进行中，后面的第 2、3 拍必须立刻变回待演
        val finished = plan("一", "二", "三").advance().advance().advance()
        assertTrue(finished.isFinished)
        assertEquals(BeatStatus.DONE, finished.statusOf(0))
        assertEquals(BeatStatus.DONE, finished.statusOf(1))
        assertEquals(BeatStatus.DONE, finished.statusOf(2))

        val jumpedToFirst = finished.jumpTo(0)
        assertFalse(jumpedToFirst.isFinished)
        assertEquals(0, jumpedToFirst.currentIndex)
        assertTrue(jumpedToFirst.completed.isEmpty())
        assertEquals(BeatStatus.CURRENT, jumpedToFirst.statusOf(0))
        assertEquals(BeatStatus.PENDING, jumpedToFirst.statusOf(1))
        assertEquals(BeatStatus.PENDING, jumpedToFirst.statusOf(2))
        assertEquals(listOf(1, 2), jumpedToFirst.pendingItems().map { it.first })

        // 再把第 2 拍设为当前拍：第 1 拍自动已完成，第 2 拍进行中，第 3 拍待演
        val jumpedToSecond = finished.jumpTo(1)
        assertFalse(jumpedToSecond.isFinished)
        assertEquals(1, jumpedToSecond.currentIndex)
        assertEquals(listOf(0), jumpedToSecond.completed)
        assertEquals(BeatStatus.DONE, jumpedToSecond.statusOf(0))
        assertEquals(BeatStatus.CURRENT, jumpedToSecond.statusOf(1))
        assertEquals(BeatStatus.PENDING, jumpedToSecond.statusOf(2))
        assertEquals(listOf(2), jumpedToSecond.pendingItems().map { it.first })
    }

    @Test
    fun `restart keeps the beats and clears progress`() {
        val restarted = plan("一", "二").advance().restart()
        assertEquals(2, restarted.beats.size)
        assertEquals(0, restarted.currentIndex)
        assertTrue(restarted.completed.isEmpty())
        assertTrue(restarted.skipped.isEmpty())
        assertFalse(restarted.isFinished)
    }

    @Test
    fun `healed turns an all-skipped save into a fresh start`() {
        val dirty = BeatPlan(
            beats = listOf(Beat(title = "一"), Beat(title = "二")),
            currentIndex = 2,
            completed = emptyList(),
            skipped = listOf(0, 1),
        )
        val healed = dirty.healed()
        assertEquals(0, healed.currentIndex)
        assertTrue(healed.skipped.isEmpty())
    }

    @Test
    fun `healed leaves a normal plan alone`() {
        val normal = plan("一", "二").advance()
        assertEquals(normal, normal.healed())
    }

    @Test
    fun `status of unseen beats is pending`() {
        val current = plan("一", "二", "三")
        assertEquals(BeatStatus.CURRENT, current.statusOf(0))
        assertEquals(BeatStatus.PENDING, current.statusOf(1))
        assertEquals(BeatStatus.PENDING, current.statusOf(2))
    }

    @Test
    fun `intensity directive is appended to the injected goal`() {
        val beat = Beat(title = "暗处的脚印", goal = "青璃发现有人跟踪她")
        val normal = beat.effectiveInjection(INTENSITY_NORMAL)
        // goal 原样注入，强度另起一句
        assertTrue(normal.startsWith("青璃发现有人跟踪她"))
        assertTrue(normal.contains(intensityDirective(INTENSITY_NORMAL)))

        val seed = beat.effectiveInjection(INTENSITY_SEED)
        assertTrue(seed.contains("铺垫与细节暗示"))
        val push = beat.effectiveInjection(INTENSITY_PUSH)
        assertTrue(push.contains("当前或下一轮交互内"))
    }

    @Test
    fun `baseInjection includes goal only while omitting why and seed`() {
        val beat = Beat(
            title = "暗处的脚印",
            goal = "青璃发现有人跟踪她",
            signal = "门口多了一双不属于任何人的鞋",
            why = "呼应第三章伏笔并制造危机感",
        )
        val base = beat.baseInjection()
        assertEquals("青璃发现有人跟踪她", base)
        assertFalse(base.contains("【因果与写作指导】"))
        assertFalse(base.contains("呼应第三章伏笔"))
        assertFalse(base.contains("【开端迹象】"))
        assertFalse(base.contains("门口多了一双不属于任何人的鞋"))
        val effective = beat.effectiveInjection(INTENSITY_NORMAL)
        assertTrue(effective.startsWith("青璃发现有人跟踪她"))
        assertFalse(effective.contains("【因果与写作指导】"))
        assertFalse(effective.contains("呼应第三章伏笔"))
        assertFalse(effective.contains("【开端迹象】"))
        assertTrue(effective.contains("【推进强度】${intensityDirective(INTENSITY_NORMAL)}"))

        // 仅有历史 why 而无 goal 时也不注入写作指导
        val whyOnly = Beat(title = "旧拍", why = "仅残留写作指导")
        assertEquals("", whyOnly.baseInjection())
        assertEquals("", whyOnly.effectiveInjection(INTENSITY_NORMAL))
    }

    @Test
    fun `hand written injection wins over goal but still carries intensity`() {
        val beat = Beat(title = "t", goal = "g", injection = "手写的幕后指令")
        val text = beat.effectiveInjection(INTENSITY_PUSH)
        assertTrue(text.startsWith("手写的幕后指令"))
        assertTrue(text.contains(intensityDirective(INTENSITY_PUSH)))
    }

    @Test
    fun `blank beat injects nothing`() {
        assertEquals("", Beat().effectiveInjection())
    }

    @Test
    fun `plan round trips through json`() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val original = plan("一", "二").advance()
        val decoded = json.decodeFromString<BeatPlan>(json.encodeToString(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `add update remove and move beat keep pointer and status aligned`() {
        var current = BeatPlan()
            .addBeat(Beat(title = "一", goal = "目标一", why = "指导一"))
            .addBeat(Beat(title = "二", goal = "目标二", why = "指导二"))
            .addBeat(Beat(title = "三", goal = "目标三", why = "指导三"))
        assertEquals(0, current.currentIndex)
        assertEquals(3, current.beats.size)

        // 推进第 1 拍为 DONE，当前停在第 2 拍（下标 1）
        current = current.advance()
        assertEquals(1, current.currentIndex)
        assertEquals(BeatStatus.DONE, current.statusOf(0))
        assertEquals(BeatStatus.CURRENT, current.statusOf(1))

        // 把当前进行中的「二」拖到末尾（1 → 2）
        val moved = current.moveBeat(1, 2)
        assertEquals(listOf("一", "三", "二"), moved.beats.map { it.title })
        assertEquals(2, moved.currentIndex)
        assertEquals(BeatStatus.DONE, moved.statusOf(0))
        assertEquals(BeatStatus.CURRENT, moved.statusOf(2))

        // 按两字段更新「二」并清空历史写作指导与手写 injection
        val updated = moved.updateBeat(2, "新二", "新目标二")
        assertEquals("新二", updated.beats[2].title)
        assertEquals("新目标二", updated.beats[2].goal)
        assertEquals("", updated.beats[2].why)
        assertEquals("", updated.beats[2].injection)

        // 删除已完成的「一」（下标 0）→ 当前指针跟着移到新下标 1，前面「三」为已完成
        val removed = updated.removeBeat(0)
        assertEquals(listOf("三", "新二"), removed.beats.map { it.title })
        assertEquals(1, removed.currentIndex)
        assertEquals(listOf(0), removed.completed)
        assertEquals(BeatStatus.DONE, removed.statusOf(0))
        assertEquals(BeatStatus.CURRENT, removed.statusOf(1))

        // 全部删空回到初始空计划
        val emptied = removed.removeBeat(0).removeBeat(0)
        assertFalse(emptied.isActive)
        assertTrue(emptied.beats.isEmpty())
    }

    @Test
    fun `editableFields and baseInjection strip legacy writing guidance cleanly`() {
        val legacy = Beat(
            title = "旧拍",
            injection = "【本节拍目标】旧目标\n【因果与写作指导】旧指导",
        )
        assertEquals("旧目标", legacy.baseInjection())
        assertEquals(Pair("旧拍", "旧目标"), legacy.editableFields())

        val manual = Beat(title = "手写拍", injection = "纯手写指令")
        assertEquals("纯手写指令", manual.baseInjection())
        assertEquals(Pair("手写拍", "纯手写指令"), manual.editableFields())
    }

    @Test
    fun `isOnLast and pendingItems distinguish last item and strictly exclude current done and skipped`() {
        assertFalse(BeatPlan().isOnLast)
        assertTrue(BeatPlan().pendingItems().isEmpty())

        val initial = plan("一", "二", "三", "四")
        assertFalse(initial.isOnLast)
        assertEquals(listOf(1, 2, 3), initial.pendingItems().map { it.first })

        // 停在第 3 拍（下标 2，通常刚生成第 3 拍正文）：待演只剩第 4 拍（下标 3），不含当前第 3 拍
        val onThird = initial.advance().advance()
        assertFalse(onThird.isOnLast)
        assertEquals(listOf(3 to onThird.beats[3]), onThird.pendingItems())

        // 停在末拍（下标 3）：isOnLast 为 true，且不再有待演条目
        val onLast = onThird.advance()
        assertTrue(onLast.isOnLast)
        assertTrue(onLast.pendingItems().isEmpty())

        // 全部完成后 isOnLast 为 false，待演为空
        val finished = onLast.advance()
        assertFalse(finished.isOnLast)
        assertTrue(finished.pendingItems().isEmpty())

        // 全部完成后点回第 2 拍设为当前拍：后面的第 3、4 拍立即恢复为待演
        val reopened = finished.jumpTo(1)
        assertFalse(reopened.isOnLast)
        assertEquals(listOf(2, 3), reopened.pendingItems().map { it.first })
    }
}
