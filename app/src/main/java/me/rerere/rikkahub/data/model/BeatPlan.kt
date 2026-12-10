package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * 节拍列表：将一段长线剧情拆解为有序节拍，逐拍引导主聊天推进。
 *
 * 核心机制：
 * 1. 当前节拍的目标指令通过注入管线附带给主模型；
 * 2. 换拍由用户手动点击推进，不产生额外模型调用。
 */
@Serializable
data class BeatPlan(
    val beats: List<Beat> = emptyList(),
    /** 当前正在引导的拍（下标）。 */
    val currentIndex: Int = 0,
    /** 已完成的拍下标。 */
    val completed: List<Int> = emptyList(),
    /** 已跳过的拍下标。 */
    val skipped: List<Int> = emptyList(),
    /**
     * 承载注入文本的那条导演备注 id。
     * 拍列表不新建注入通道——换拍只是改这条备注的 content。
     */
    val noteId: String = "",
    /**
     * 引导强度三档：seed=铺垫酝酿 / normal=自然推进 / push=加快落地。
     */
    val intensity: String = INTENSITY_NORMAL,
    /** 可选：该节拍列表关联的大纲情节 ID（仅用于界面展示关联关系，不影响正文注入）。 */
    val outlinePlotId: String = "",
    /** 可选：该节拍列表关联的大纲情节标题快照。 */
    val outlinePlotTitle: String = "",
) {
    val current: Beat? get() = beats.getOrNull(currentIndex)
    val isActive: Boolean get() = beats.isNotEmpty()

    /** 是否已跑完最后一节拍。 */
    val isFinished: Boolean get() = beats.isNotEmpty() && currentIndex >= beats.size

    /** 本项目：是否正停在最后一节拍（末节拍点按钮是「完成」，此前是「下一节拍」）。 */
    val isOnLast: Boolean get() = beats.isNotEmpty() && currentIndex == beats.lastIndex

    /**
     * 本项目：筛选尚未开始的「待演」节拍（严格仅含 [BeatStatus.PENDING]，不含 [BeatStatus.CURRENT]——
     * 当前进行中的节拍通常已刚生成正文，用户往往等到准备推进下一节拍时才点「下一节拍」）。
     */
    fun pendingItems(): List<Pair<Int, Beat>> =
        beats.mapIndexedNotNull { index, beat ->
            if (statusOf(index) == BeatStatus.PENDING) index to beat else null
        }

    /** 「第 2 / 5 节拍」；跑完后是「已完成 5 个节拍」。 */
    val progressLabel: String
        get() = when {
            beats.isEmpty() -> ""
            isFinished -> "已完成 ${beats.size} 个节拍"
            else -> "第 ${(currentIndex + 1).coerceAtMost(beats.size)} / ${beats.size} 节拍"
        }

    /**
     * 本项目：节拍状态完全由当前进行中游标 [currentIndex] 判定——
     * 前面一律为已完成（[BeatStatus.DONE]），当前为进行中（[BeatStatus.CURRENT]），
     * 后面一律为待演（[BeatStatus.PENDING]），随用户重设当前拍灵活联动。
     */
    fun statusOf(index: Int): BeatStatus = when {
        index < currentIndex -> BeatStatus.DONE
        index == currentIndex -> BeatStatus.CURRENT
        else -> BeatStatus.PENDING
    }

    /** 推进到下一拍：游标后移一格，前面全部为已完成，后面全部为待演。 */
    fun advance(): BeatPlan {
        if (beats.isEmpty()) return this
        val nextIndex = (currentIndex + 1).coerceAtMost(beats.size)
        return copy(
            // 末拍点「完成」后停在 size（= 已跑完），不要继续往上加
            currentIndex = nextIndex,
            completed = (0 until nextIndex).toList(),
            skipped = emptyList(),
        )
    }

    /** 跳过当前拍（兼容入口，行为等同推进游标）。 */
    fun skipCurrent(): BeatPlan = advance()

    /** 重新开始：保留拍，清空进度。跑完之后想再演一遍用它，不用重贴列表。 */
    fun restart(): BeatPlan = copy(
        currentIndex = 0,
        completed = emptyList(),
        skipped = emptyList(),
    )

    /**
     * 脏状态自愈：曾经出现过"整排全是跳过、又没有任何完成"的存档，
     * 一进去就显示「全部演完」，每次都得重贴列表。
     * 这种状态没有任何信息量，直接当作"还没开始"。
     */
    fun healed(): BeatPlan {
        if (beats.isEmpty()) return this
        val allSkipped = skipped.size >= beats.size && completed.isEmpty()
        return if (allSkipped) restart() else this
    }

    /** 设为当前拍（点列表里的任意一行）：游标落到该拍，前面自动已完成，后面自动变回待演。 */
    fun jumpTo(index: Int): BeatPlan =
        if (index !in beats.indices) {
            this
        } else {
            copy(
                currentIndex = index,
                completed = (0 until index).toList(),
                skipped = emptyList(),
            )
        }

    /** 本项目：新增一个节拍（参考大纲列表的新增情节交互）。 */
    fun addBeat(beat: Beat): BeatPlan {
        val updated = beats + beat
        val nextIdx = if (beats.isEmpty()) 0 else currentIndex.coerceIn(0, updated.size)
        return copy(
            beats = updated,
            currentIndex = nextIdx,
            completed = (0 until nextIdx).toList(),
            skipped = emptyList(),
        )
    }

    /** 本项目：按两字段更新指定下标节拍（标题 / 目标），并清空历史写作指导与手写注入。 */
    fun updateBeat(index: Int, title: String, goal: String): BeatPlan {
        if (index !in beats.indices) return this
        val t = title.trim()
        val g = goal.trim()
        val existing = beats[index]
        val updated = beats.toMutableList().apply {
            this[index] = existing.copy(
                title = t.ifBlank { g.take(12) },
                goal = g,
                why = "",
                injection = "",
            )
        }
        return copy(beats = updated)
    }

    /** 本项目：删除指定下标节拍，并按 Beat.id 重映射当前游标，同时同步已完成集合。 */
    fun removeBeat(index: Int): BeatPlan {
        if (index !in beats.indices) return this
        val remaining = beats.toMutableList().apply { removeAt(index) }
        if (remaining.isEmpty()) return BeatPlan()
        val currentId = beats.getOrNull(currentIndex)?.id
        val nextIdx = when {
            currentIndex >= beats.size -> remaining.size
            currentId != null -> remaining.indexOfFirst { it.id == currentId }
                .takeIf { it >= 0 }
                ?: index.coerceAtMost(remaining.lastIndex)
            else -> index.coerceAtMost(remaining.lastIndex)
        }
        return copy(
            beats = remaining,
            currentIndex = nextIdx,
            completed = (0 until nextIdx).toList(),
            skipped = emptyList(),
        )
    }

    /** 本项目：长按拖动调序，按 Beat.id 跟随当前进行拍并同步前后状态。 */
    fun moveBeat(fromIndex: Int, toIndex: Int): BeatPlan {
        if (fromIndex !in beats.indices || toIndex !in beats.indices || fromIndex == toIndex) return this
        val currentId = beats.getOrNull(currentIndex)?.id
        val reordered = beats.toMutableList().apply {
            val item = removeAt(fromIndex)
            add(toIndex, item)
        }
        val nextIdx = when {
            currentIndex >= beats.size -> reordered.size
            currentId != null -> reordered.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
            else -> currentIndex.coerceIn(0, reordered.lastIndex)
        }
        return copy(
            beats = reordered,
            currentIndex = nextIdx,
            completed = (0 until nextIdx).toList(),
            skipped = emptyList(),
        )
    }
}

const val INTENSITY_SEED = "seed"
const val INTENSITY_NORMAL = "normal"
const val INTENSITY_PUSH = "push"

/** 推进强度对应的引导说明。 */
internal fun intensityDirective(intensity: String): String = when (intensity) {
    INTENSITY_SEED -> "当前阶段仅做铺垫与细节暗示（如细微异样、潜台词或环境征兆），暂不正面触发核心事件，也不提前揭晓真相。"
    INTENSITY_PUSH -> "加快叙事节奏，在当前或下一轮交互内促成目标事件正面落地，但仍需承接前文铺垫以保持逻辑顺滑。"
    else -> "循序渐进地向本节拍目标靠近，随对话发展自然过渡并在时机成熟时促成落地，既不刻意拖沓也不生硬赶进度。"
}

@Serializable
data class Beat(
    val id: String = Uuid.random().toString(),
    /** 节拍短标题，用于列表展示。 */
    val title: String = "",
    /** 本节拍需要达成的推进目标。 */
    val goal: String = "",
    /** 可选的起始迹象（历史兼容字段，不注入正文）。 */
    val signal: String = "",
    /** 可选的因果说明（仅作参考，不注入正文）。 */
    val why: String = "",
    /** 节拍唯一短码。 */
    val nonce: String = Uuid.random().toString().take(8),
    /**
     * 实际注入主聊天的幕后指令。可手改；
     * 为空时回退成「目标 + 起始迹象」的简单拼装。
     */
    val injection: String = "",
) {
    /**
     * 这一拍自己要注入的内容，**不含强度指令**。
     *
     * 只注入「目标」，不再注入 `why`（因果与写作指导）或 `signal`（开端迹象），把发挥空间留给正文模型：
     * - 若存在历史手写 [injection]：含旧标记 `【本节拍目标】`/`【因果与写作指导】` 时只保留目标段并剔除写作指导；
     *   纯手写指令则原样保留；
     * - 否则直接返回 `goal.trim()`。
     */
    fun baseInjection(): String {
        val manual = injection.trim()
        if (manual.isNotEmpty()) {
            val goalMarker = "【本节拍目标】"
            val whyMarker = "【因果与写作指导】"
            if (manual.contains(goalMarker) || manual.contains(whyMarker)) {
                val gBuf = mutableListOf<String>()
                var active = ""
                manual.lines().forEach { line ->
                    when {
                        line.startsWith(goalMarker) -> {
                            active = "g"
                            gBuf += line.removePrefix(goalMarker).trim()
                        }
                        line.startsWith(whyMarker) -> {
                            active = "w"
                        }
                        active == "g" -> gBuf += line
                    }
                }
                return gBuf.joinToString("\n").trim().ifEmpty { goal.trim() }
            }
            return manual
        }
        return goal.trim()
    }

    fun effectiveInjection(intensity: String = INTENSITY_NORMAL): String {
        val body = baseInjection()
        if (body.isBlank()) return ""
        // 强度是计划级开关：手写了注入内容也照样带上，否则切档位会看起来没反应
        return listOf(body, "【推进强度】${intensityDirective(intensity)}").joinToString("\n")
    }

    /**
     * 提取编辑框预填的两字段 `(title, goal)`。
     * 兼容历史手写或带旧标记 `injection` 的存档：仅提取目标内容，丢弃旧版写作指导。
     */
    fun editableFields(): Pair<String, String> {
        val manual = injection.trim()
        if (manual.isEmpty()) return title to goal
        return title to baseInjection().ifBlank { goal }
    }
}

/** 参谋会话的一条消息（只存在对话里，不参与正文）。 */
@Serializable
data class AdvisorMessage(
    /** "user" / "advisor"。 */
    val role: String = "user",
    /** 当前选中版本的原文（供上下文组装、节拍/大纲解析与老数据兼容直接读取）。 */
    val text: String = "",
    /** 本项目：同条消息的多个候选版本（重新生成回复时追加，支持像主聊天一样 `< 1/2 >` 切换）；老数据为空列表。 */
    val versions: List<String> = emptyList(),
    /** 当前选中的版本下标（[versions] 为空时恒为 0）。 */
    val selectedVersion: Int = 0,
) {
    /** 规范化后的全部候选版本（至少包含当前 [text]）。 */
    fun allVersions(): List<String> =
        if (versions.isEmpty()) listOf(text) else versions

    /** 规范化后的当前版本下标。 */
    fun activeVersionIndex(): Int {
        val list = allVersions()
        return selectedVersion.coerceIn(0, list.lastIndex)
    }

    /** 在本消息上追加一个新版本并切换到该版本（用于参谋回复的重新生成）。 */
    fun appendVersion(newText: String): AdvisorMessage {
        val list = allVersions() + newText
        return copy(
            text = newText,
            versions = list,
            selectedVersion = list.lastIndex,
        )
    }

    /** 切换到指定版本并同步 [text]。 */
    fun selectVersion(index: Int): AdvisorMessage {
        val list = allVersions()
        if (index !in list.indices) return this
        return copy(
            text = list[index],
            versions = list,
            selectedVersion = index,
        )
    }

    /** 就地编辑当前选中版本的文案（保留其他历史分支不动）。 */
    fun editCurrentText(newText: String): AdvisorMessage {
        if (versions.isEmpty()) {
            return copy(text = newText)
        }
        val idx = activeVersionIndex()
        val updated = versions.toMutableList().apply { this[idx] = newText }
        return copy(
            text = newText,
            versions = updated,
            selectedVersion = idx,
        )
    }
}

enum class BeatStatus { DONE, CURRENT, PENDING, SKIPPED }
