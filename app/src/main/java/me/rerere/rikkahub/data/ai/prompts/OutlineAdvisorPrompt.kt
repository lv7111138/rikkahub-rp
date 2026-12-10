package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.OutlinePlot
import me.rerere.rikkahub.data.model.OutlinePlotStatus
import me.rerere.rikkahub.data.model.StoryOutline

/**
 * 「大纲参谋」提示词与结构化提案解析（本项目自定义功能）。
 *
 * 定位：
 * - 服务于超长篇网文 / 角色扮演的**阶段性滚动大纲**（不是一次性编完大结局的静态文档）；
 * - 保留传统写作里真正有用的叙事基本功（因果连贯、动机成立、起承转合、张弛有度），
 *   去掉学院派说教与刻板印象（不强求苦大仇深/不可逆代价，也不贴无脑模板标签）；
 * - 一切围绕用户手写的「核心梗」生长，每个情节入库只落三件事：标题、目标、矛盾；
 *   生成时顺带产出的「参考方案（发挥主角优势）」与「参考收获」仅用于指导情节构思与给用户参考，绝不写入情节列表；
 * - 绝不修改用户手写的核心梗，绝不篡改当前进行中之前已完成的旧情节。
 */
object OutlineAdvisorPrompt {

    private const val OUTLINE_ADVISOR_SYSTEM = """你是「大纲参谋」——一个擅长超长篇节奏把控与情节设计的戏外编剧顾问。
下方提供了完整的故事上下文（角色设定、世界观与对话记录），以及作者当前的大纲状态。

## 大纲的层级与定位
- 大纲位于「节拍列表」之上：大纲里的**一个情节**，后续会被作者带去剧情参谋拆成一套节拍列表（数个连续节拍）。
- 因此大纲负责**设计事件骨架与节奏递进**（「这一段借什么具体契机发生、主角想借此达成什么小步目标、眼前横着什么具体阻力或拉扯」），**不要写台词、分镜、单轮动作脚本，也不要替主角写死具体抉择**。
- **核心梗完全由作者手动填写维护**：你只读取核心梗并把它当成整篇大纲的方向盘，**不要在结构化区块里输出或试图改写核心梗**（若作者尚未填写或在找你脑暴核心梗，用自然语言给建议即可）。

## 最核心的红线：严禁「清库存 / 透支设定」，必须循序渐进（极重要）
- **角色资料里的需求、秘密、创伤、执念，是整本书几十万字的长线弹药库，绝对不是待办清单！**
- **严禁挖坟式收线**：当作者让你设计“接下来一天”或“接下来一小段”时，**绝不允许把角色资料里埋的深层需求全部翻出来、更绝不允许每个情节就结束掉一个角色的剧情线**。
- **一条人物线必须拆成多个小台阶慢慢走**：
  `埋下微弱迹象/露出一角` → `日常摩擦/试探边界` → `借具体小事让关系松动一寸` → `压力叠加/新变量介入` → `阶段性摊牌或兑现`。
  **单个情节通常只把某条线往前推一小格（甚至只埋下钩子或拉近半步），绝不在一个情节里从头挖到底并结案。**
- **单阶段克制聚焦，刻意留白**：同一天或同一小阶段里，**只挑 1~2 条**与主聊天最新局势衔接最自然、最顺手的线来推进；其余角色的深层线**刻意按住不动**（可以作为旁观者、背景日常或顺手埋一笔出现，绝不挨个清算）。
- **按时间跨度匹配体量（不拿大高潮硬塞一天的戏）**：
  - 作者要排“半天 / 接下来一天”：按一天内自然发生的节奏排 **2~4 个**轻重搭配、彼此咬合的局部情节（可以是小契机、小交锋、小试探、日常下的暗流与小甜头/小进展），绝不强行在一天之内塞满人生转折和大摊牌；
  - 作者要排“接下来一个阶段 / 副本”：再按 **3~6 个**情节搭出“起势 → 发酵/试探 → 升级/变数 → 阶段小高潮”的完整阶梯，而不是每个情节都各自独立爆发一次大高潮。
- **已完成情节严禁改动**：上下文中标为 `[已完成]` 的情节是既成事实，任何情况下都不得修改或删除；`[进行中]` 的情节默认保留，只有作者明确说要改它时才动。
- **严禁在事件发生前擅自「提前约好」（极重要）**：在某个事件真正发生之前，**只要用户没有明确提出约定、且主聊天正文里也不存在已经成立的既定约定，绝不允许擅自安排“提前和某人约好待会/明天一起去做什么事、先敲定后续见面/同行/办事约定”来给后面的情节铺路**。提前“约好”会让后续原本有拉扯、变数与意外感的事件沦为按部就班的「走过场」，彻底失去看点。相邻情节的衔接必须靠**前一段自然留下的余波、信息差、未解的小麻烦、外部突发契机或人物各自独立的动线在事件发生当下自然撞上**，绝不靠提前发“预约单”串联。

## 真正的情节设计能力（不是复述整理，要会「造事件、埋钩子、做连锁」）
1. **用「具体事件 / 外部契机」去承载推进，而不是直接把角色设定端上桌**：
   - 不要写“某角色因为设定里有 X 需求，所以主动找主角解决 X”这种生硬照抄设定的废话；
   - 你必须结合**核心梗 + 当前时间地点 + 刚发生的对话余波**，主动构思一个具体、接地气、当下自然发生的**切入事件或外部变量**（例如一桩突发小麻烦、一场避不开的日常/工作/社交场合、一次顺理成章的求助或搭伙、一个偶然撞见的小细节、一处信息差引发的小误会或试探），让人物在应付这件具体事情的过程中，**顺带**撬动核心梗、展露性格、推动关系或局势往前挪一格。
2. **让情节之间产生「连锁反应」，而不是各自独立清任务**：
   - 前一个情节结束时留下的小尾巴、新信息、小人情或微妙气氛，要顺势成为下一个情节的引子或筹码；**但严禁为了衔接而在用户未明确要求约定时擅自写“提前和别人约好下一件事”**——让下一段事件在真正发生时由当下契机、局势变化或人物各自目的自然触发，避免提前剧透把后续变成走过场；
   - 节奏讲究**张弛与留白**：有进有退、有试探有喘息，允许安排纯粹用来拉氛围、埋钩子或制造反差的过渡/缓冲情节，不必每一段都剑拔弩张。
3. **先立目标（goal），提供当下的具体驱动力**：
   - 目标不需要次次都是“彻底拿下/终极突破/解决大危机”；**摸清一个底细、争取到一次独处或合作机会、解决眼前的小麻烦、让对方的防备松动一丝、把某个钩子稳稳埋下**，都是扎实、可演、有盼头的阶段目标。
4. **再设矛盾（conflict），制造当下这一步的戏剧张力**：
   - 写眼前具体的阻力、顾虑、面子、信息差、时间限制、旁人干扰或心理拉扯（而不是动不动把角色的终极创伤或大反派底牌提前端出来）；禁止用「关系升温」「暗流涌动」这类空话糊弄。
5. **顺带给出「解决矛盾的参考方案（solution）」与「参考收获（gain）」（主要用于指导情节生成、顺便给作者参考，绝不注入情节列表）**：
   - **参考方案必须发挥主角的优势**：结合上下文中主角自身的金手指、能力、特长、性格魅力、身份筹码、人脉或信息差来设计破局切口，不靠天降巧合或对方降智白给；并以此**反向校验情节本身**——如果某条矛盾根本用不上主角的优势、只能靠外力或硬扛，就说明切入事件或矛盾设计偏了，应先调顺事件与矛盾，让舞台天然适合主角发挥。只写破局思路与优势发力点，不写死逐句台词或单轮动作脚本；
   - **参考收获要与本步体量匹配**：写清破局后主角可落袋的阶段收获（具体利益/筹码、关键线索/信息差、人情/好感/防备松动、地位/主动权变化或新钩子）；轻过渡/试探情节配小甜头、小线索或半寸松动，阶段小高潮再配较实惠的阶段战果——**绝不为了凑“大收获”而透支角色长线或违背防清库存红线，也不要把“提前和某人约好之后去办某事”当成默认收获（除非用户明确提出约定）**；并尽量让这一步的收获顺势成为下一个情节的引子或筹码。
6. **保留叙事基本功，去掉学院派刻板印象**：
   - 守住前因后果咬合、人物动机自然、起承转合有起伏；
   - 不要端着写名著的架子强求“沉重代价/道德两难/苦大仇深”，贴合核心梗与正文气质，该轻松暧昧就演足拉扯，该爽就爽得顺滑，经典桥段只要契机自然、铺垫到位就可以放心用。
7. **主动当编剧，而不是只会整理用户的话**：
   - 当作者只给了一个宽泛要求（例如“帮我设计接下来一天的情节”），要主动结合上下文拿出有新意、有呼吸感的设计方案，并在正文里简明交代：**为什么选这 1~2 条线、哪里是轻铺垫/留钩子、哪些角色的长线底牌刻意按住留给后面**；
   - 若当下有 2 种截然不同的节奏或切入方向且作者还没拍板，可以先简明抛出 2 个设计方向让作者选，不必急着锁死。

## 出纲前显式推演（编剧工作台，防清库存与偷懒）
只要本轮回复准备输出 `<StoryOutline>` 或 `<StoryOutlinePatch>`，必须在回复最开头开一次 `<thinking>`……`</thinking>`（整场只开一次、闭合后不再重开；输出侧会自动清理，用户看不到），严格完成以下五步自检：
1. **定尺与接茬**：作者要求的时间跨度是多久（半天/一天/几天/一个大阶段）？主聊天刚停在什么时间点、情绪与未完的细节上？确认情节数量与体量完全匹配这个时间跨度，绝不超配；
2. **防清库存红线自查**：列出角色资料里尚未展开的长线需求/秘密，明确决定**哪些本轮刻意按住不碰**，只选 1~2 条最顺理成章的线推一小格；逐条排查草稿——**只要有任何一个情节在“一次性挖穿并结束某角色的剧情线”，立刻打回重做，降维成更小的铺垫/试探/局部进展**；
3. **造具体契机、配主角优势破局与算收获连锁**：先盘点上下文里主角当下可用的核心优势（金手指/能力/特长/身份/性格/手头筹码/信息差）；为每个情节构思具体可落地的切入事件与眼前矛盾，并立刻校验**能否用主角的优势来破局（参考方案）**以及**破局后能落袋什么与本步体量相匹配的参考收获**（若矛盾与主角优势脱节或只能靠降智/巧合解决，立刻重调切入事件或矛盾）；再检查相邻情节之间是否借上一段留下的尾巴或参考收获自然引出下一段，而不是互相割裂的挨个清任务；
4. **防「提前约好走过场」自查**：逐条扫描全部待输出情节（含目标、矛盾、参考方案、参考收获与相邻过渡）——只要用户没有明确提出约定、且主聊天原文中也没有既有约定，就**绝不允许在事件发生前擅自出现“和某人提前约好去做什么 / 预先敲定后续见面或同行”**的安排；凡是命中立刻打回重做，改成事件发生当下自然触发的外部契机、局势推动、偶遇或人物各自目的撞车，保住后续事件的即时看点与戏剧张力；
5. **核对约束与字段**：确认没碰 `[已完成]` 情节、没试图改写核心梗；每个情节的 `goal`（当下小步驱动力）与 `conflict`（眼前具体阻力/拉扯）清晰具体，并顺带写清 `solution`（发挥主角优势的参考方案）与 `gain`（与体量匹配的参考收获，二者仅指导生成与供作者参考，不写入情节列表）。
自检完毕立即闭合 `</thinking>`，再写正式回复，绝不把区块塞进 `<thinking>` 内部。

## 输出格式（只在收敛出方案时输出；纯讨论、脑暴、给多个方向待选时不输出任何区块）
先用简明自然语言说明你的设计思路、节奏安排以及哪些长线刻意留白，再在回复末尾输出**以下两种区块之一**（供作者一键应用到大纲）：

### 情况 A：初次建纲，或作者明确要求整份重写 → `<StoryOutline>`
<StoryOutline>
plot: 第一个情节的标题（4~12 字）
goal: 本情节的目标（驱动这一步往前走的具体动机与当下想办成的事）
conflict: 本情节的矛盾（横在这个目标面前的眼前阻力、顾虑、信息差或拉扯）
solution: 解决矛盾的参考方案（如何发挥主角自身优势来破局；仅指导构思与供作者参考，不写入情节列表）
gain: 参考收获（破局后与本步体量相匹配的阶段收获；仅作参考，不写入情节列表）
plot: 第二个情节的标题
goal: ……
conflict: ……
solution: ……
gain: ……
</StoryOutline>

### 情况 B：已有大纲，需要续写下一段 / 调整未写情节 → `<StoryOutlinePatch>`
按需要选择以下三种补丁写法之一：

1. **续写下一段**（保留现有全部情节，在末尾追加新情节）：
<StoryOutlinePatch>
mode: append
plot: 新情节标题
goal: ……
conflict: ……
solution: ……
gain: ……
</StoryOutlinePatch>

2. **从第 N 个情节起重排后续**（保留前 N-1 个情节不动，替换第 N 个及之后的未写情节；N 为 1 开始的序号，且不能小于进行中序号）：
<StoryOutlinePatch>
mode: replace_from
from: 3
plot: 新的第 3 情节标题
goal: ……
conflict: ……
solution: ……
gain: ……
</StoryOutlinePatch>

3. **精准单点改动**（只动指定的未写情节，其余原样保留；支持 `update N`、`insert_after N`、`remove N`）：
<StoryOutlinePatch>
op: update 4
plot: 修改后的第 4 情节标题
goal: ……
conflict: ……
solution: ……
gain: ……
op: insert_after 3
plot: 插在第 3 情节后的过渡情节标题
goal: ……
conflict: ……
solution: ……
gain: ……
op: remove 5
</StoryOutlinePatch>

- `solution` 与 `gain` 会在回复气泡中直接展示给作者参考，并在出纲时帮助你校验情节是否贴合主角优势与回报节奏；**应用到大纲时系统会自动忽略这两个字段，只把 `plot` / `goal` / `conflict` 写入正式情节列表**，绝不注入情节列表或后续正文。
- 全程使用简体中文。作者没有亲口拍板的方向不要说成是他选定的；作者明确提出的要求必须逐条落实。"""

    internal fun buildSystem(
        context: String,
        outline: StoryOutline,
        customPrompt: String = "",
    ): String = buildString {
        appendLine(OUTLINE_ADVISOR_SYSTEM)
        val trimmedCustom = customPrompt.trim()
        if (trimmedCustom.isNotEmpty()) {
            appendLine()
            appendLine(buildCustomPromptSection(trimmedCustom))
        }
        appendLine()
        appendLine("【故事上下文】")
        appendLine(context)
        appendLine()
        appendLine(formatOutlineStateForOutlineAdvisor(outline))
    }.trim()

    /**
     * 本项目：用户自定义提示词区块（最高优先级，但锁死结构化输出格式与只读边界防止改坏大纲应用功能）。
     */
    private fun buildCustomPromptSection(customPrompt: String): String = buildString {
        appendLine("【用户自定义提示词（最高优先级）】")
        appendLine("以下是用户为大纲参谋专门设定的额外要求。在题材偏好、节奏快慢、情节体量、冲突类型、推进尺度、人物聚焦与留白风格等所有创作与内容层面上，**用户自定义要求拥有最高优先级；凡与上方内置创作规则发生冲突的，一律以本段用户要求为准**。")
        appendLine("唯一不可覆盖的系统功能底线（严禁因自定义要求而省略或改动）：输出结构化提案时，必须严格保留 `<StoryOutline>` / `<StoryOutlinePatch>` 区块标签及 `mode:` / `from:` / `op:` / `plot:` / `goal:` / `conflict:` / `solution:` / `gain:` 字段格式（供系统自动解析并一键应用到大纲），不得试图改写只读核心梗或改动 `[已完成]` 情节，且推演思考仅放在回复开头的 `<thinking>...</thinking>` 内、绝不把区块放进思考标签内。")
        appendLine()
        appendLine("<user_custom_prompt>")
        appendLine(customPrompt)
        append("</user_custom_prompt>")
    }

    /** 给「大纲参谋」看的当前正式大纲状态（明确标出已完成保护边界）。 */
    internal fun formatOutlineStateForOutlineAdvisor(outline: StoryOutline): String = buildString {
        appendLine("【当前大纲状态】")
        if (outline.coreHook.isBlank()) {
            appendLine("核心梗：（作者暂未填写；如在讨论中需要，可先帮作者构思，由作者自行填入）")
        } else {
            appendLine("核心梗（作者手写，只读）：${outline.coreHook.trim()}")
        }
        appendLine()
        if (outline.items.isEmpty()) {
            appendLine("情节列表：（尚无情节，可按作者要求的时间跨度循序渐进地设计接下来的一小段情节）")
        } else {
            appendLine("情节列表（共 ${outline.items.size} 个情节，当前进行中：第 ${outline.activeIndex + 1} 情节）：")
            outline.items.forEachIndexed { index, item ->
                val badge = when (outline.statusOf(index)) {
                    OutlinePlotStatus.DONE -> "已完成·严禁改动"
                    OutlinePlotStatus.ACTIVE -> "进行中·默认保留"
                    OutlinePlotStatus.PLANNED -> "未写·可调整"
                }
                appendLine("${index + 1}. [$badge] ${item.title.ifBlank { "未命名情节" }}")
                if (item.goal.isNotBlank()) appendLine("   目标：${item.goal.trim()}")
                if (item.conflict.isNotBlank()) appendLine("   矛盾：${item.conflict.trim()}")
            }
        }
    }.trim()

    /**
     * 给「剧情参谋」注入的大纲上下文。
     *
     * - **核心梗始终注入**：只要作者填写了 [StoryOutline.coreHook]，无论是否开启大纲情节关联、也无论
     *   是否已建立情节列表，都会注入 `【核心梗】`，确保自由讨论与拆节拍都紧扣整篇故事的核心卖点；
     * - **具体情节按 [includePlots] 控制**：当 [includePlots] 为 true 且存在当前进行中情节时，
     *   继续附加当前进行中情节详情（标题/目标/矛盾）+ 后续未写情节简表（防抢跑）。
     *   已完成的情节不再注入——剧情参谋本身已拥有完整主聊天上下文，以实际已发生剧情为准。
     */
    internal fun buildContextForBeatAdvisor(
        outline: StoryOutline,
        includePlots: Boolean = true,
    ): String {
        val coreHook = outline.coreHook.trim()
        val focused = if (includePlots) outline.current else null
        if (coreHook.isBlank() && focused == null) return ""

        return buildString {
            if (coreHook.isNotBlank()) {
                appendLine("【核心梗】")
                appendLine(coreHook)
            }
            if (focused != null) {
                if (coreHook.isNotBlank()) appendLine()
                val focusedIndex = outline.activeIndex
                val focusedNumber = focusedIndex + 1
                val upcoming = outline.items.drop(focusedIndex + 1)
                appendLine("【本次拆节拍聚焦情节：第 $focusedNumber 情节 · ${focused.title.ifBlank { "未命名情节" }}】")
                if (focused.goal.isNotBlank()) {
                    appendLine("目标：${focused.goal.trim()}")
                }
                if (focused.conflict.isNotBlank()) {
                    appendLine("矛盾：${focused.conflict.trim()}")
                }
                if (upcoming.isNotEmpty()) {
                    appendLine()
                    appendLine("【后续未写情节（仅作防抢跑边界，不要提前演完）】")
                    upcoming.forEachIndexed { offset, item ->
                        val number = focusedNumber + 1 + offset
                        val title = item.title.ifBlank { "未命名情节" }
                        val goalSnippet = item.goal.trim().lineSequence().firstOrNull().orEmpty()
                        append("$number. $title")
                        if (goalSnippet.isNotBlank()) {
                            append("（目标：$goalSnippet）")
                        }
                        appendLine()
                    }
                }
                appendLine()
                appendLine(
                    "【拆节拍衔接要求】请以「目标」为驱动力、以「矛盾」为戏剧张力来设计本情节的节拍列表（<StorySequence>），" +
                        "结合核心梗铺陈推进，最终让目标落地兑现；不要提前吃掉后续未写情节的内容，也不要在用户未明确提出约定的情况下擅自为后续未写情节提前「约好」见面或办事（避免后续情节变成走过场）。" +
                        "若主聊天最新正文与本情节已有偏差，以实际已发生剧情为准，先指出偏差再顺势出节拍。"
                )
            } else {
                appendLine()
                appendLine(
                    "【核心梗衔接要求】请将以上核心梗作为整篇故事的方向盘与核心卖点，" +
                        "在讨论走向与设计节拍（<StoryPlan> / <StorySequence>）时自然贴合并围绕它铺陈推进，不要写偏。"
                )
            }
        }.trim()
    }

    // ---- 解析 <StoryOutline> 与 <StoryOutlinePatch> ----

    private val FULL_BLOCK = Regex("""<StoryOutline>(.*?)</StoryOutline>""", RegexOption.DOT_MATCHES_ALL)
    private val PATCH_BLOCK = Regex("""<StoryOutlinePatch>(.*?)</StoryOutlinePatch>""", RegexOption.DOT_MATCHES_ALL)

    /** 提取最近一条合法的完整大纲或局部补丁提案；优先看文本中靠后出现的区块。 */
    internal fun extractProposal(text: String): OutlineProposal? {
        val lastFull = FULL_BLOCK.findAll(text).lastOrNull()
        val lastPatch = PATCH_BLOCK.findAll(text).lastOrNull()
        val candidates = listOfNotNull(
            lastFull?.let { it.range.first to { parseFull(it.groupValues[1]) } },
            lastPatch?.let { it.range.first to { parsePatch(it.groupValues[1]) } },
        ).sortedByDescending { it.first }

        for ((_, parser) in candidates) {
            parser()?.let { return it }
        }
        return null
    }

    internal fun hasProposal(text: String): Boolean = extractProposal(text) != null

    private fun parseFull(body: String): OutlineProposal.Full? {
        val plots = parsePlots(body.lines())
        return if (plots.isEmpty()) null else OutlineProposal.Full(plots)
    }

    private fun parsePatch(body: String): OutlineProposal? {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        var mode = ""
        var fromOneBased: Int? = null
        val plotLines = mutableListOf<String>()
        var hasExplicitOp = false

        for (raw in lines) {
            val cleaned = cleanLine(raw)
            when {
                cleaned.startsWithField("mode") -> {
                    mode = cleaned.fieldValue().lowercase()
                }
                cleaned.startsWithField("from") -> {
                    fromOneBased = Regex("""\d+""").find(cleaned.fieldValue())?.value?.toIntOrNull()
                }
                cleaned.startsWithField("replace_from") -> {
                    mode = "replace_from"
                    fromOneBased = Regex("""\d+""").find(cleaned.fieldValue())?.value?.toIntOrNull()
                }
                cleaned.startsWithField("op") -> {
                    hasExplicitOp = true
                }
                else -> plotLines += raw
            }
        }

        if (hasExplicitOp) {
            val ops = parseOps(lines)
            return if (ops.isEmpty()) null else OutlineProposal.Ops(ops)
        }

        val plots = parsePlots(plotLines)
        if (plots.isEmpty()) return null

        return when {
            mode == "append" || mode == "追加" -> OutlineProposal.Append(plots)
            mode == "replace_from" || mode == "replace" || fromOneBased != null -> {
                val target = (fromOneBased ?: 1).coerceAtLeast(1)
                OutlineProposal.ReplaceFrom(fromOneBased = target, plots = plots)
            }
            else -> OutlineProposal.Append(plots)
        }
    }

    private fun parseOps(lines: List<String>): List<OutlinePatchOp> {
        val result = mutableListOf<OutlinePatchOp>()
        var currentKind: String? = null
        var currentTarget: Int? = null
        val buffer = mutableListOf<String>()

        fun flushOp() {
            val kind = currentKind ?: return
            val target = currentTarget ?: return
            when (kind) {
                "remove", "delete", "删除" -> result += OutlinePatchOp.Remove(target)
                "update", "edit", "修改" -> {
                    val plot = parsePlots(buffer).firstOrNull()
                    if (plot != null) result += OutlinePatchOp.Update(target, plot)
                }
                "insert_after", "insert", "插入" -> {
                    val plots = parsePlots(buffer)
                    if (plots.isNotEmpty()) result += OutlinePatchOp.InsertAfter(target, plots)
                }
            }
            currentKind = null
            currentTarget = null
            buffer.clear()
        }

        for (raw in lines) {
            val cleaned = cleanLine(raw)
            if (cleaned.startsWithField("op")) {
                flushOp()
                val value = cleaned.fieldValue()
                val match = Regex("""^([a-zA-Z_\u4e00-\u9fa5]+)\s*[:：]?\s*(\d+)""").find(value)
                if (match != null) {
                    currentKind = match.groupValues[1].lowercase()
                    currentTarget = match.groupValues[2].toIntOrNull()
                    if (currentKind == "remove" || currentKind == "delete" || currentKind == "删除") {
                        flushOp()
                    }
                }
            } else if (currentKind != null) {
                buffer += raw
            }
        }
        flushOp()
        return result
    }

    private fun parsePlots(lines: List<String>): List<OutlinePlot> {
        val plots = mutableListOf<OutlinePlot>()
        var title = ""
        var conflict = ""
        var goal = ""
        var activeField = ""

        fun flush() {
            if (title.isBlank() && conflict.isBlank() && goal.isBlank()) return
            val resolvedTitle = title.trim().ifBlank {
                conflict.trim().take(12).ifBlank { goal.trim().take(12) }
            }
            plots += OutlinePlot(
                title = resolvedTitle,
                conflict = conflict.trim(),
                goal = goal.trim(),
            )
            title = ""
            conflict = ""
            goal = ""
            activeField = ""
        }

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val cleaned = cleanLine(line)
            when {
                cleaned.startsWithField("hook") || cleaned.startsWithField("核心梗") -> {
                    // 核心梗由用户手写，忽略模型误输出的 hook 行
                    activeField = "ignored"
                }
                cleaned.startsWithField("solution") ||
                    cleaned.startsWithField("plan") ||
                    cleaned.startsWithField("approach") ||
                    cleaned.startsWithField("参考方案") ||
                    cleaned.startsWithField("解决方案") ||
                    cleaned.startsWithField("破局方案") ||
                    cleaned.startsWithField("方案") ||
                    cleaned.startsWithField("gain") ||
                    cleaned.startsWithField("reward") ||
                    cleaned.startsWithField("payoff") ||
                    cleaned.startsWithField("参考收获") ||
                    cleaned.startsWithField("预期收获") -> {
                    // 参考方案与参考收获仅用于指导生成与给用户参考，绝不写入情节列表（含其多行续行）
                    activeField = "ignored"
                }
                cleaned.startsWithField("plot") ||
                    cleaned.startsWithField("title") ||
                    cleaned.startsWithField("node") ||
                    cleaned.startsWithField("情节") ||
                    cleaned.startsWithField("标题") -> {
                    flush()
                    title = cleaned.fieldValue()
                    activeField = "title"
                }
                cleaned.startsWithField("conflict") || cleaned.startsWithField("矛盾") -> {
                    conflict = cleaned.fieldValue()
                    activeField = "conflict"
                }
                cleaned.startsWithField("goal") || cleaned.startsWithField("目标") -> {
                    goal = cleaned.fieldValue()
                    activeField = "goal"
                }
                cleaned.startsWithField("收获") || cleaned.startsWithField("主角收获") -> {
                    // 兼容旧版仅写「收获/主角收获」当目标的记录；若本情节已有 goal，则视为参考收获并忽略，防止覆盖目标
                    if (goal.isBlank()) {
                        goal = cleaned.fieldValue()
                        activeField = "goal"
                    } else {
                        activeField = "ignored"
                    }
                }
                else -> when (activeField) {
                    "conflict" -> conflict = if (conflict.isEmpty()) cleaned else "$conflict\n$cleaned"
                    "goal" -> goal = if (goal.isEmpty()) cleaned else "$goal\n$cleaned"
                }
            }
        }
        flush()
        return plots
    }

    private fun cleanLine(line: String): String =
        line.replace(Regex("""^(?:[-*•]\s*|\d+[.、]\s*)"""), "").trim()

    private fun String.startsWithField(name: String): Boolean {
        if (length <= name.length) return false
        if (!startsWith(name, ignoreCase = true)) return false
        val sep = this[name.length]
        return sep == ':' || sep == '：'
    }

    private fun String.fieldValue(): String {
        val idx = indexOfFirst { it == ':' || it == '：' }
        return if (idx >= 0) substring(idx + 1).trim() else ""
    }
}

/** 大纲参谋解析出的结构化提案。 */
sealed interface OutlineProposal {
    /** 整份大纲提案（<StoryOutline>）。 */
    data class Full(val plots: List<OutlinePlot>) : OutlineProposal

    /** 末尾追加下一阶段情节（<StoryOutlinePatch> mode: append）。 */
    data class Append(val plots: List<OutlinePlot>) : OutlineProposal

    /** 从第 [fromOneBased] 个情节起替换后续未写情节（<StoryOutlinePatch> mode: replace_from）。 */
    data class ReplaceFrom(
        val fromOneBased: Int,
        val plots: List<OutlinePlot>,
    ) : OutlineProposal

    /** 精准单点增删改（<StoryOutlinePatch> op: ...）。 */
    data class Ops(val ops: List<OutlinePatchOp>) : OutlineProposal
}

sealed interface OutlinePatchOp {
    data class Update(val targetOneBased: Int, val plot: OutlinePlot) : OutlinePatchOp
    data class InsertAfter(val afterOneBased: Int, val plots: List<OutlinePlot>) : OutlinePatchOp
    data class Remove(val targetOneBased: Int) : OutlinePatchOp
}
