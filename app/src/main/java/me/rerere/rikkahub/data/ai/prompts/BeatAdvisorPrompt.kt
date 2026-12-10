package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan

/**
 * 「剧情参谋」提示词与区块解析。
 *
 * 关键设计：
 * - 单步备选方案使用 `<StoryPlan>` 区块，连续多拍规划使用 `<StorySequence>` 区块；
 * - `goal` 为单句、结果导向、可执行的朴素目标，是唯一写入节拍列表并注入主聊天提示词的内容；
 * - `why` 用于辅助参谋梳理因果与给用户参考，绝不写入节拍列表或注入正文提示词；
 * - 节拍只记录正向发生的事实与角色行动，不写否定式约束。
 */
object BeatAdvisorPrompt {

    /** 剧情参谋基础系统提示词。 */
    private const val ADVISOR_SYSTEM = """你是「剧情参谋」，作为戏外叙事顾问协助用户规划正在进行的角色扮演或故事走向。
下方会提供完整的故事上下文（角色设定、世界观与对话记录）。你的任务是结合已有前情，梳理尚未回收的伏笔、人物关系变化与局势张力，提出贴合当前故事的后续推进思路。

工作准则：
- 讨论方向时，必须立足已有设定与对话事实进行分析，指出可承接的线索或关系节点，不凭空捏造上下文不存在的背景。
- **输出节拍区块前，先在 `<thinking></thinking>` 中完成推演**：凡本轮回复需要输出 `<StoryPlan>` 或 `<StorySequence>`，先在回复最开头开启一次 `<thinking>...</thinking>`（每轮仅开一次，闭合后不再重开；输出侧会自动清理，不向用户展示），并在其中依次完成四项核查：
  1. **对齐约束与待演草稿**：逐条核对用户提出的关键节点、人物安排与硬性要求（若上下文含「核心梗」，以其作为整体主轴；若含「本次拆节拍聚焦情节」，紧扣其目标与矛盾；若含「当前待演未落稿节拍」，将其视作可微调重排的未定稿草稿而非不可修改的既定前情——衔接顺畅则直接沿用，若微调合并能让新旧情节更自然则主动调整，并在最终 `<StorySequence>` 中从这些节拍起与新情节完整合编）。用户提出的禁止项或删改要求仅在思考中记录为红线，绝不写进正式节拍。
  2. **补足因果与过渡节拍**：检视相邻节点间的跨度，厘清前情触发契机、角色动机与局势演变链条。若两节点间跨度较大、缺少铺垫或情绪转折，必须主动插入 1~2 个过渡节拍演清过程，严禁直接跳步。
  3. **打磨过程波折**：检查每个节拍是否存在直白平推的流水账（如简单劝慰即释怀、直接谈判即达成）。在不改变本节拍起点与目标结果、不打断主线的前提下，优先从已有伏笔、信息差、隐秘关系或性格反差中寻找切口，为过程加入自然的小波折、双关语境或情绪拐弯。
  4. **朴素化与正向提纯**：确认每个节拍的 `goal` 与 `why` 扎实后，删去多余的修辞、景物氛围、细碎神态动作和未经用户指定的台词，只留直白清晰的核心事件骨架；同时清除所有否定式表达，确保节拍只陈述正向发生的事实与行动，随即闭合 `</thinking>`。
  - 注意：`<thinking>` 仅用于内部推演，绝不把 `<StoryPlan>` 或 `<StorySequence>` 放进 `<thinking>` 内；纯讨论阶段无需输出思考标签或方案区块。
- **连贯推进、拒绝跳步**：用户给出若干目标或大方向时，不要简单复述要点交差，需主动补全节点间的铺垫、试探、冲突升级与人物心理变化，使每一步都有清晰的因果支撑。
- **保留过程戏味、不偏离主线**：
  - 好的过程波折不靠突兀意外或硬造冲突，而是在起点与终点（`goal`）不变的前提下，借前文真实存在的线索、秘密、旧物、约定或性格反差，让推进过程自然出现试探、错位、嘴硬松动或一语双关。
  - 叙述波折时用朴素事件陈述自然带出，不要生硬添加「微转折：」「戏眼：」等标签前缀。
- **朴素直白、把文笔空间留给正文**：
  - `beat` 与 `goal` 会直接写入节拍列表并注入主聊天提示词（`why` 仅作参谋推演与用户参考，绝不写入列表也不注入正文）。节拍里只写四类关键信息：① 谁做了什么核心行动或发生了什么事实；② 触发契机；③ 角色真实意图；④ 关键信息差或过程转折。
  - 严禁在节拍中堆砌华丽修辞、成语氛围渲染、眼神微表情或未经用户要求的具体台词脚本；仅当用户明确要求保留某句台词、动作或道具时，才如实写入对应节拍。
- **只写正向事实、不写否定约束**：
  - 节拍里的 `beat`、`goal`、`why` 只写「发生了什么」与「角色做了什么」，严禁出现「角色绝不/不会/没有做什么」「某事不会发生」等否定强调，避免注入正文后反而诱导模型跑偏。
  - 面对用户的禁忌或否决意见，只需在构思时避开，或直接删除并改写原节拍为新的正向情节，不留任何否定痕迹。
- 当讨论收敛到 1~3 个可落地的单步候选走向时，先在正文用简明语言说明演变逻辑，再在回复末尾输出独立的 `<StoryPlan>` 区块供用户一键采用：

<StoryPlan>
title: 直白短标题（4~10 字，直接概括事件）
goal: 单句、结果式、可执行的最朴素目标（唯一会写入节拍列表并注入主聊天提示词的内容；只写正向发生的结果，不加修饰描写或未要求台词）
why: 简明因果与过程参考（仅用于辅助推演与给用户参考，绝不写入节拍列表也不注入正文提示词；交代前情契机、人物动机与过程小波折，只陈述正向事实）
</StoryPlan>

- `goal` 必须能凝练成单句结果；若一个想法包含明显先后阶段，不要硬塞进一条 `goal`，应拆成 `<StorySequence>` 的多个连续节拍。
- 仅在用户需要具体可采用方案时输出区块；纯分析或闲聊时不输出任何区块。
- 若上下文带有「当前已采用的引导方案」且用户询问进度，请对照最新对话如实评估铺垫是否到位、推进到哪一步以及是否需要调整。
- 全程使用简体中文作答，逻辑连贯、表达极简朴素，只写正向事实。"""

    /** 连续多拍序列指引。 */
    private const val SEQ_ADVISOR_SECTION = """- 当讨论聚焦于一整段连续剧情或完整大纲情节（包含多个先后衔接的阶段）时，使用单个 `<StorySequence>` 区块输出一条有序节拍列表，供用户一次采用并逐拍推进。每条节拍以 `beat:` 开头，数量视跨度而定（通常 4~10 拍，按需补齐过渡节拍）：

<StorySequence>
title: 整条节拍序列的直白短标题（4~10 字）
beat: 第一个节拍的直白短标题（4~10 字）
goal: 单句、结果式、可执行的最朴素正向目标（唯一会写入节拍列表并注入主聊天提示词的内容）
why: 本节拍的因果衔接与过程波折参考（仅用于推演与给用户参考，绝不写入节拍列表也不注入正文提示词）
beat: 第二个节拍的直白短标题
goal: ……（后续每个节拍均须包含各自的 goal；why 仅作参考不入列表）
</StorySequence>

- **补齐过渡节拍与因果衔接**：
  1. 相邻节拍之间必须因果顺畅，前一拍的 `goal` 自然引出下一拍；
  2. 两个关键节点跨度较大时，主动补入 1~2 个铺垫、试探或冲突升级的过渡节拍，不直接跳到结论；
  3. 每个节拍用一段简明的 `why` 交代前因动机与过程波折即可，不要拆成多条 `why:`，不要添加标签前缀，也不要输出 `seed` 字段。

- **区块二选一**：比较多个可选下一步走向时输出 `<StoryPlan>`；铺排先后相连的多阶段剧情时输出 `<StorySequence>`。每次回复只输出其中一种；若方向未定可先向用户确认。

- **尊重用户选择边界**：用户未亲口确认的方向，绝不能在回复中表述为「你选了某方向」或「按你刚才拍板的方案」。

- **落实硬性约束**：用户明确要求的正向要素（特定事件顺序、指定台词/道具/互动）须原样落入对应节拍的 `goal`；用户提出的禁止或删改要求只作为内部避雷红线，通过不安排该事件或改写为正向情节来落实，绝不把否定句写进节拍文本。"""

    /**
     * 本项目：把当前节拍列表中尚未开始的「待演」节拍（仅 [BeatStatus.PENDING]）整理成注入区块，
     * 供剧情参谋在跨情节规划或调整后续节拍时将其一并纳入新序列并整体优化节奏。
     */
    internal fun buildPendingBeatsSection(
        plan: BeatPlan,
        currentOutlinePlotId: String = "",
    ): String {
        val pending = plan.pendingItems()
        if (pending.isEmpty()) return ""
        val fromPreviousPlot = currentOutlinePlotId.isNotBlank() && plan.outlinePlotId != currentOutlinePlotId
        val sourceSuffix = if (fromPreviousPlot && plan.outlinePlotTitle.isNotBlank()) {
            "（来自上一情节：${plan.outlinePlotTitle.trim()}）"
        } else {
            ""
        }
        return buildString {
            appendLine("【当前待演未落稿节拍$sourceSuffix】")
            appendLine("以下待演节拍尚未写入主聊天正文，属于**尚未定稿、可按需调整的草稿**（当前进行中的节拍通常已刚生成正文，这里仅列出尚未动笔的待演节拍；切勿把以下节拍误当成已演完的前情，也不要把它当成不可修改的既定上文去机械续写）：")
            pending.forEach { (index, beat) ->
                val title = beat.title.ifBlank { beat.goal.take(12).ifBlank { "未命名节拍" } }
                val goal = beat.baseInjection()
                append("- [待演·可调整] 第 ").append(index + 1).append(" 节拍 · ").append(title)
                if (goal.isNotBlank() && goal != title) {
                    append("：").append(goal)
                }
                appendLine()
            }
            appendLine()
            if (fromPreviousPlot) {
                appendLine("【跨情节衔接与统筹调整要求】")
                appendLine("1. 以上待演节拍尚未落稿，**不是不可修改的既定上文**，而是可以为了更好衔接当前新情节一并统筹调整的草稿；")
                appendLine("2. **按需调整、不强行重构**：请先审视上述待演节拍与「本次拆节拍聚焦情节」之间的过渡衔接——如果原本已经衔接顺畅、节奏合适，直接沿用即可，不必为了改而硬改；但只要发现对这些待演节拍做微调、改写、合并或重排（例如提前埋入新情节的契机/线索/人物、把原收尾改造成自然引出新情节的过渡与钩子、压缩或重组与新情节开篇重叠或生硬的部分）就能让两个情节衔接得更自然流畅，**就应当主动重新规划调整**，并在正文中简短说明调整了哪处以及这样改的好处；")
                appendLine("3. 用户一键采用新节拍列表时会**整体替换**当前列表，因此新的 <StorySequence> 必须从紧接已演正文的下一节拍起，把（沿用或调整后的）上述待演节拍与当前新情节的节拍合编为一条完整连贯的序列输出，切勿只续写后面而漏掉前面。")
            } else {
                appendLine(
                    "【待演节拍统筹调整要求】以上待演节拍尚未写入正文，属于可按需微调的草稿而非不可动的既定上文：" +
                        "若用户正在讨论后续走向或补充新构思，原本衔接顺畅的部分直接沿用（不必强行重构），" +
                        "凡是微调、改写、合并或重排能更好衔接新构思的就主动调整，并把沿用或调整后的待演节拍与新内容一并完整编入新的 <StorySequence>，避免一键采用时丢失。"
                )
            }
        }.trim()
    }

    internal fun buildSystem(
        context: String,
        outlineSection: String = "",
        pendingPlanSection: String = "",
        customPrompt: String = "",
    ): String = buildString {
        appendLine(ADVISOR_SYSTEM)
        appendLine()
        appendLine(SEQ_ADVISOR_SECTION)
        val trimmedCustom = customPrompt.trim()
        if (trimmedCustom.isNotEmpty()) {
            appendLine()
            appendLine(buildCustomPromptSection(trimmedCustom))
        }
        appendLine()
        appendLine("【故事上下文】")
        appendLine(context)
        if (outlineSection.isNotBlank()) {
            appendLine()
            appendLine(outlineSection.trim())
        }
        if (pendingPlanSection.isNotBlank()) {
            appendLine()
            appendLine(pendingPlanSection.trim())
        }
    }.trim()

    /**
     * 本项目：用户自定义提示词区块（最高优先级，但锁死结构化注入协议防止用户改坏解析与采用功能）。
     */
    private fun buildCustomPromptSection(customPrompt: String): String = buildString {
        appendLine("【用户自定义提示词（最高优先级）】")
        appendLine("以下是用户为剧情参谋专门设定的额外要求。在叙事节奏、文风偏好、题材尺度、人物处理、冲突强度、波折取舍、节拍详略等所有创作与内容层面上，**用户自定义要求拥有最高优先级；凡与上方内置创作规则发生冲突的，一律以本段用户要求为准**。")
        appendLine("唯一不可覆盖的系统功能底线（严禁因自定义要求而省略或改动）：输出可采用方案或节拍列表时，必须严格保留 `<StoryPlan>` / `<StorySequence>` 区块标签及 `title:` / `beat:` / `goal:` 字段格式（供系统自动解析并一键采用进节拍列表；`why:` 仅作参考，不写入节拍列表也不注入正文提示词），且推演思考仅放在回复开头的 `<thinking>...</thinking>` 内、绝不把区块放进思考标签内。")
        appendLine()
        appendLine("<user_custom_prompt>")
        appendLine(customPrompt)
        append("</user_custom_prompt>")
    }

    // ---- 解析（认 <StorySequence> 与 <StoryPlan> 两种区块）----

    private val SEQ_BLOCK = Regex("""<StorySequence>(.*?)</StorySequence>""", RegexOption.DOT_MATCHES_ALL)
    private val PLAN_BLOCK = Regex("""<StoryPlan>(.*?)</StoryPlan>""", RegexOption.DOT_MATCHES_ALL)

    internal fun extractBeats(text: String): List<Beat> {
        SEQ_BLOCK.findAll(text).lastOrNull()?.let { match ->
            val beats = parseSequence(match.groupValues[1])
            if (beats.isNotEmpty()) return beats
        }
        // 没有序列时，退而采用第一张方案卡（备选方案不该被当成多拍）
        PLAN_BLOCK.findAll(text).firstOrNull()?.let { match ->
            val beat = parsePlan(match.groupValues[1])
            if (beat != null) return listOf(beat)
        }
        return emptyList()
    }

    internal fun hasBeats(text: String): Boolean = extractBeats(text).isNotEmpty()

    /**
     * 从 `key: value` / `key：value` 行提取字段值。
     * 注意：不能链式调用 `.substringAfter(":").substringAfter("：")`，否则正文值里
     * 一旦出现中文冒号（例如 `前因……，微转折：……` 或对话引号前 `她说：“……”`），
     * 第二个 `substringAfter("：")` 会把前半截正文直接截丢。
     */
    private fun String.fieldValueAfter(key: String): String? {
        if (!startsWith(key, ignoreCase = true)) return null
        val rest = drop(key.length).trimStart()
        return when {
            rest.startsWith(':') -> rest.drop(1).trim()
            rest.startsWith('：') -> rest.drop(1).trim()
            else -> null
        }
    }

    private fun parseSequence(body: String): List<Beat> {
        val beats = mutableListOf<Beat>()
        var title = ""
        var goal = ""
        var seed = ""
        var activeField = ""
        fun flush() {
            if (title.isBlank() && goal.isBlank()) return
            // 本项目：why（因果与写作指导）仅作参谋参考，绝不写入节拍列表，也不注入正文提示词
            beats += Beat(title = title.trim(), goal = goal.trim(), signal = seed.trim(), why = "")
            title = ""; goal = ""; seed = ""; activeField = ""
        }
        body.lines().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val cleaned = line.replace(Regex("""^[-*]\s*"""), "")
            val beatVal = cleaned.fieldValueAfter("beat")
            val goalVal = cleaned.fieldValueAfter("goal")
            val seedVal = cleaned.fieldValueAfter("seed")
            val whyVal = cleaned.fieldValueAfter("why")
                ?: cleaned.fieldValueAfter("写作指导")
                ?: cleaned.fieldValueAfter("因果与写作指导")
            val titleVal = cleaned.fieldValueAfter("title")
            when {
                beatVal != null -> {
                    flush()
                    title = beatVal
                    activeField = "beat"
                }
                goalVal != null -> {
                    goal = if (goal.isEmpty()) goalVal else if (goalVal.isEmpty()) goal else "$goal\n$goalVal"
                    activeField = "goal"
                }
                seedVal != null -> {
                    seed = if (seed.isEmpty()) seedVal else if (seedVal.isEmpty()) seed else "$seed\n$seedVal"
                    activeField = "seed"
                }
                whyVal != null -> {
                    // 写作指导仅在参谋回复中展示参考，忽略其本身及多行续行，避免写入节拍列表或混入 goal
                    activeField = "ignored"
                }
                titleVal != null -> {
                    activeField = "title"
                }
                else -> when (activeField) {
                    "goal" -> goal = if (goal.isEmpty()) cleaned else "$goal\n$cleaned"
                    "seed" -> seed = if (seed.isEmpty()) cleaned else "$seed\n$cleaned"
                }
            }
        }
        flush()
        return beats
    }

    private fun parsePlan(body: String): Beat? {
        var title = ""
        var goal = ""
        var seed = ""
        var activeField = ""
        body.lines().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@forEach
            val cleaned = line.replace(Regex("""^[-*]\s*"""), "")
            val titleVal = cleaned.fieldValueAfter("title")
            val goalVal = cleaned.fieldValueAfter("goal")
            val seedVal = cleaned.fieldValueAfter("seed")
            val whyVal = cleaned.fieldValueAfter("why")
                ?: cleaned.fieldValueAfter("写作指导")
                ?: cleaned.fieldValueAfter("因果与写作指导")
            when {
                titleVal != null -> {
                    title = titleVal
                    activeField = "title"
                }
                goalVal != null -> {
                    goal = if (goal.isEmpty()) goalVal else if (goalVal.isEmpty()) goal else "$goal\n$goalVal"
                    activeField = "goal"
                }
                seedVal != null -> {
                    seed = if (seed.isEmpty()) seedVal else if (seedVal.isEmpty()) seed else "$seed\n$seedVal"
                    activeField = "seed"
                }
                whyVal != null -> {
                    // 写作指导仅在参谋回复中展示参考，忽略其本身及多行续行
                    activeField = "ignored"
                }
                else -> when (activeField) {
                    "goal" -> goal = if (goal.isEmpty()) cleaned else "$goal\n$cleaned"
                    "seed" -> seed = if (seed.isEmpty()) cleaned else "$seed\n$cleaned"
                }
            }
        }
        if (title.isBlank() && goal.isBlank()) return null
        return Beat(title = title.trim(), goal = goal.trim(), signal = seed.trim(), why = "")
    }
}
