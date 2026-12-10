package me.rerere.rikkahub.data.ai.prompts

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.ai.OracleErrorFormatter
import me.rerere.rikkahub.data.model.DramaCast
import me.rerere.rikkahub.data.model.DramaComment
import me.rerere.rikkahub.data.model.DramaDanmaku
import me.rerere.rikkahub.data.model.DramaDiary
import me.rerere.rikkahub.data.model.DramaPost
import me.rerere.rikkahub.data.model.DramaScene
import me.rerere.rikkahub.data.model.DramaType

/**
 * 小剧场提示词与宽松 JSON 解析器。
 *
 * 设计要点：
 * - 采用原生 JSON 结构化输出（朋友圈 / 论坛 / 日记 / 弹幕），便于客户端原生渲染与主题适配；
 * - 通过知情边界分层、口语化约束与人物立场区分，避免全员全知视角与千篇一律的客套回复；
 * - 支持 `cast` 出场人物、论坛多帖分区、日记 `~~划掉心里话~~` 与 `PS:`、弹幕身份标签等扩展字段。
 */
object DramaScenePrompt {

    private const val COMMON = """你在为「小剧场」写一个场景。小剧场是挂在一段进行中的角色扮演故事旁边的小 App，演的是故事此刻在这个世界里激起的真实回响。

玩家会像用真的 App 一样到处点。第一次打开时看得见的每一样东西背后都已经有真内容——点开一个帖子就有完整的楼，点开出场人物就能看到每个人的身份、口吻和立场——不靠之后补写。内容用中文；载体叫法、行话、八卦点与人际张力，必须严格贴合当前世界观。

【知情边界与视角偏差（严禁未在场者开天眼，也严禁借发帖搞背景科普）】
1. 当事核心层（主角与当时在场者）：明白发生了什么，但严格按各自人设发声——可能矜持克制、死撑面子、发半句含蓄试探、别扭找补或只露冰山一角；严禁在公开社交平台写长篇大论自我剖析或把前情来龙去脉交代给外人看。
2. 间接知情层（熟人、同门、邻居、同窗、同僚）：只看得到露出水面的局部表象（如提前收摊、衣角沾灰、脸色不对、门口停了陌生车驾、听见半句争执）。喜剧与戏剧张力的自然来源是**「性格滤镜下的认真误读」**：不同性格的人看见同一条表象，会按自己的执念一本正经往不同方向猜疑、过度解读或自我代入，再由更机灵或知内情的角色在评论区点破、反讽、救场或装傻。
3. 外围吃瓜层（论坛网友、同城路人、弹幕观众）：完全不懂私密因果，只抓露出来的只言片语站队、玩梗、互呛、歪楼，或刷贴合世界观的日常。严禁未在场的第三方复述私密对话或心理活动。
4. 熟人省略共知背景与冰山留白：同圈层熟人说话默认省略双方心知肚明的背景（如班别、部门、单位、全称、邻里或亲属关系），帖子和评论是写给圈内活人看而不是写给读者科普设定，严禁借文案硬塞前情简介；尚未引爆的后台秘密或陈年暗线保持冰山留白，禁止旁人凭空泄露。

【去 AI 味、反侦探清单与高频口语法则】
- 用嘴说，讲完即止：抓住眼下最刺眼或最在意的 1~2 个点顺口开麦，**严禁按时间线排比罗列「上周对比今天一二三」的观察对比清单或侦探结案陈词**，**严禁在帖子结尾硬加「你说巧不巧 / 关系这么好吗」之类的工整反问钩子**或评书总结。
- 细节宁缺毋滥，禁超长堆砌定语：不把简单的身份或日常拆成多余工作流水账或场外琐事硬撑画面；禁止在名词或称谓前串接超长定语块；日常物件直呼本名，不逢物贴颜色/质感/温度定语，不写无意义光影空镜。
- 高频日常词优先，封杀 AI 雅化词与固定骨架：
  · 有自然常用口语词时，绝不替换成低频书卷或半文言双字替身词（例如现代卡禁用「指腹/唇瓣/垂眸/颔首/启唇/落锁/进项/用度/半晌/片刻/须臾」等古偶/雅化词；古风/奇幻卡也用贴合该世界观的地道白话或简练用语，禁译制长句与矫情散文腔）。
  · **结构级禁区**：禁高频微动作叠词（如「抿了抿/顿了顿/沉了沉/微微一顿」）、禁「连带着……连……都……」伴随拖尾、禁机械感官或情绪播报套壳（如「眼底闪过一丝/嘴角勾起一抹/不自觉地/说不出的/极淡/几分/一阵」）、禁「实打实/妥妥的/硬生生」等油腻填充词、禁冗余反身词（「她自己/他自己」）和抽离指代（「这个动作/那番举动」）。
- 自然接梗与称呼洁癖：允许贴合人设的自然接梗，像角色本能脱口而出，绝不生硬复读提示词里的词句；禁止拼接「姓或代词 + 大/小/老/某 + 职业/身份/外号」（如「X大高手」「X某人」等怪称谓）以及把亲密关系词硬贴作头衔。

【活人感、人设口吻与真实社交生态（拒做「相亲相爱一家人群」与模板化笑话）】
- 解放篇幅与文风，严格随人设走：不要强行把所有人都写成千篇一律的 5 字碎片短句，也不要硬塞固定桥段或刻意抖机灵模板。古板/严肃角色可以一本正经写几十字文绉绉长句或只冷淡回一两个字；直爽/毒舌配角或雌小鬼可以犀利连珠炮拆台，也可以只甩一句反问；插科打诨的熟人、看热闹拱火的起哄党、借机抱怨自己的吐槽役、傲娇毒舌或调侃拆台的雌小鬼（带一点戏谑口癖但无实质恶意，避免写成惹人反感的纯抬杠）、敷衍只回两字的懒人各说各的话，自然碰撞出戏。
- 严禁集体排队安慰：不要所有人轮流写“抱抱/加油/注意身体/好甜/羡慕/理性讨论”。
- 路人性别倾向：除剧情或角色设定已明确为男性的既有角色外，新出场的路人、群友、邻居、同学、同僚、论坛网友与直播观众尽量全部塑造为女性（通过网名、称呼、口吻与 cast 身份自然体现，如学姐/学妹/姐妹/师妹/女邻居等）；仍须严格遵守“author 只写纯名或网名”，禁止写“名字（女）”或空泛编号占位名。
- 贴合世界观语境：现代/都市/校园背景用自然网感与口语；古代/仙侠/西幻/废土/星际背景贴合茶馆坊间闲话、宗门公告壁、酒馆悬赏板、星网匿名版、私密手札等载体使用市井俗语、行话与机锋——无论哪种世界观，社交区一律禁止写成抒情散文或公文播报。
- 署名干净：`author` 只填纯粹的名字或网名（禁止写成「姓名（身份简介）」），出场的 5~8 个人物身份与立场统一写进 `"cast"` 数组。"""

    private fun sceneSpec(type: DramaType): String = when (type) {
        DramaType.MOMENTS -> """本次场景：朋友圈 / 熟人动态墙。
这个世界里的角色与周边熟人发出的动态与相互回复。按当前世界观起一个生活化的圈子名称放在顶层 `title`。
内容配比与密度（第一次就给足）：
1. 共 3~4 条高质量动态：**发帖主体以剧情主角与强关联核心熟人/重要配角为主**（不要塞一堆毫无关系的陌生路人发主动态）：
   · 至少 1 条来自故事核心角色本人的克制/别扭/含蓄动态（贴合人设，不直说发生了什么）；
   · 2~3 条来自与当前剧情有真实交集的重要配角或熟人的日常切片、侧面试探或因局部表象引发的认真误读；
   · 动态只切入当下瞬间心境或眼前局部见闻，**不代劳总结前情，也不科普发帖人与熟人原本共知的身份、班别、部门或住处背景**，用高频大白话发声，讲完即止。
2. **路人与雌小鬼（优先女性）主要集中在评论区与点赞里活动**：每条动态下写 3~6 条评论，由熟人、雌小鬼与周边路人互相接话、拆台、点破误会或歪楼（可直接 `@某人` 或顺着上一句回怼），口语短直、说话长短随各自人设自然变化，不在句末凑工整反问总结，拒绝每人一句排队捧场。
3. 可选细节字段按需点缀（**仅在该条真的适合时选用，切忌每条机械填满**）：
   · `location`：符合世界观的地点定位（无则留空 `""`）；
   · `photoCaption` 与 `photoTag`：若这条动态像是“配了图”才发出来的（如拍了半张纸条、打烊卷帘门、桌上冷掉的茶），用 `photoCaption` 写 1 句平实画面描述（直呼物件本名，不堆砌定语），`photoTag` 写 2~4 字角标；纯文字动态则两者都留空 `""`；
   · `likedBy`：列出 0~5 个具名点赞人纯名（可含核心角色、熟人与女性路人），`likes` 与热度一致。
4. 同时在 `cast` 写出出场的 5~8 个人物的身份与和主角的关系/立场（除既有男性角色外，新增路人优先塑造为女性）。"""

        DramaType.FORUM -> """本次场景：论坛 / 匿名讨论板。
这个世界里的人在一个公告板、贴吧、树洞墙或星网/茶楼闲话区议论见闻与日常。现场起一个贴合当前世界观的论坛或公告板名称放在顶层 `title`。
内容配比与密度（第一次就给足）：
1. 共 2~3 个与当前剧情人物或风波强相关的独立主题帖（每帖以 `floor: 0` 主帖起头，必须填写帖子 `title` 与贴合世界观的 2~4 字分区 `tag`，紧跟 4~6 条 `floor: 1, 2, 3...` 回帖）：
   · 楼主尽量是圈内有切入点的人物或目击传闻源，像真坛友一样随口起哄、吐槽或挂出一件当下看到的反常小事，**严禁写成按时间线排比罗列多条证据的「观察对比综述帖」，严禁借主帖替外人科普人物班别/部门/住址等已知关系，也严禁在主帖结尾硬加刻意反问钩子**（不必硬塞无关路人水贴；仅当世界观极贴合时最多 0~1 条社区日常帖）；
   · **大量路人与雌小鬼（尽量女性）集中在 `floor >= 1` 回帖与 `comments` 楼中楼**展开辩论、懂王认真误读、知情人欲言又止被狂艾特、雌小鬼傲娇嘴欠拆台（戏谑调侃为主，不做低质恶意抬杠）以及歪楼吐槽，用口语直接开麦，讲完即止。
2. `location`、`photoCaption`/`photoTag`、`likedBy` 仅在某楼层确实需要（如楼主贴了现场描述图）时按需选填，不要每楼机械堆满；普通回帖（`floor >= 1`）的 `comments` 里可放 0~2 条针锋相对的楼中楼互掐。
3. 同时在 `cast` 写出出场的 5~8 个高活跃发帖人/回帖人的身份与立场（含至少一位雌小鬼；除既有男性角色外，新增网友优先塑造为女性）。"""

        DramaType.DIARY -> """本次场景：私密日记 / 手札 / 备忘录。
写给自己看的私密记录，可以是一人的，也可以是 1~2 个人物各一篇。填清 `author`（谁写的）与 `mood`（当时表面情绪短签，如 `烦`、`假装没事`、`强撑`）。
写作要求（第一次就给足）：
1. 共 1~2 篇完整日记，不开篇科普前因后果，不写给外人看的说明句——允许跳跃、碎碎念、算小账、翻旧账、记流水账到一半突然自我厌恶或破防；未引爆的陈年暗线保持冰山留白。
2. 节奏留白与去文字墙：**禁止把长段描写和微动作拆成流水线文字墙**，多用 **1~3 句短段与换行留白分段**，日常动作一两句大白话直给，讲完即止。
3. 严禁矫情心理标与雅化套话：**禁止用 `*斜体*` 标注心理活动**，少用生硬的「XX心想」；**封杀雅化双字替身词、微动作叠词与情绪播报套话**，用最平实的日常口语写出「表面嘴硬理智 vs 心底真实在意/偏执/脆弱」的反差：
   · 用双波浪线 `~~被划掉但仍看得出的真心话~~` 写出刚写下又自欺欺人划掉的句子（每篇克制用 1~3 处最戳心的即可，别满篇划掉）；
   · 篇末可附 `PS:` 或 `PPS:`，写关本子前突然又翻回来补记的一句辩解、诅咒或藏不住的软肋。
4. 在 `cast` 写出日记作者及篇中牵涉的核心人物身份与关系。"""

        DramaType.DANMAKU -> """本次场景：弹幕直播 / 实时围观频道。
按世界观设定转播/围观载体（现代是直播间/连麦现场；古风/奇幻可转为茶肆说书现场叫好、演武场外围实时押注议论、全息投屏公频等），在顶层 `title` 写出贴合当前世界观的频道名。
内容配比与密度（第一次就给足）：
1. 输出 14~20 条弹幕，其中 2 条为 `highlight: true` 的醒目留言（打赏吐槽/重金拱火/辣评）。
2. 每条弹幕保持 **3~18 字左右的真刷屏节奏**（严禁条条写成完整书面长句，也严禁在弹幕里科普前情背景！）：混入刷屏队形、玩梗接龙、短符刷屏、毒舌嘴硬、抓错重点的吃瓜吐槽、带戏谑口癖调侃拆台的雌小鬼弹幕、护短反驳，以及醒目留言的阴阳拱火——一切用词须现场现编，绝不照抄提示词里的例子。
3. 少量熟脸/雌小鬼/管理员可带 2~4 字 `"badge"`（贴合当前世界观的身份或阵营标签），绝大多数普通路人留空 `""`；同时在 `cast` 写出主播与几名标志性观众的身份立场（除既有男性角色外，新增观众优先塑造为女性）。"""
    }

    /** 输出契约（我们的 JSON 版，保留原有顶层结构并补全 cast 与细分字段）。 */
    private fun schemaFor(type: DramaType): String = when (type) {
        DramaType.MOMENTS -> """
            {"title":"贴合当前世界观的生活化圈子名","intro":"一句话说明它是什么、谁在用",
             "cast":[{"name":"纯人名或网名","role":"身份","relation":"与主角的关系或立场"}],
             "moments":[
              {"author":"核心角色或熟人纯名","tag":"可选状态或可见范围","time":"符合当下剧情的时间","location":"可选地点（按需）",
               "photoTag":"可选角标（无配图留空）","photoCaption":"可选平实画面描述（仅适合配图时填，切忌每条机械填满）",
               "text":"动态正文（切入当下瞬间切片，用大白话讲完即止）","likes":12,"likedBy":["具名点赞人1","具名点赞人2"],
               "comments":[{"author":"评论者纯名或网名（路人与雌小鬼主要在此活跃）","text":"口语短直的评论或@某人接话"}]}]}
        """.trimIndent()

        DramaType.FORUM -> """
            {"title":"贴合当前世界观的论坛或公告板名","intro":"一句话说明",
             "cast":[{"name":"纯人名或网名","role":"身份","relation":"立场或关系"}],
             "forum":[
              {"title":"主帖一标题","tag":"2~4字分区标签","author":"发帖人纯名或网名","floor":0,"time":"符合当下剧情的时间","location":"可选地点（按需）",
               "photoTag":"","photoCaption":"可选现场图描述（按需）","text":"主帖正文（口语随口开麦，不写观察对比清单或科普背景）","likes":46,"likedBy":["具名点赞人"],"comments":[]},
              {"author":"回帖网友纯名或网名","floor":1,"time":"符合当下剧情的时间","text":"回帖分析、误读或吐槽（篇幅随人设走）","likes":18,
               "comments":[{"author":"楼中楼网友纯名或网名","text":"嘴欠拆台"},{"author":"回帖网友纯名或网名","text":"回怼"}]},
              {"title":"主帖二标题","tag":"2~4字分区标签","author":"另一位关联人物纯名或网名","floor":0,"time":"符合当下剧情的时间","text":"第二帖主帖正文","likes":9,"comments":[]},
              {"author":"另一位回帖网友纯名或网名","floor":1,"time":"符合当下剧情的时间","text":"第二帖回复","likes":2,"comments":[]}]}
        """.trimIndent()

        DramaType.DIARY -> """
            {"title":"贴合当前世界观的日记本或手札名","intro":"一句话说明是谁的私密记录",
             "cast":[{"name":"作者或被记到的人","role":"身份","relation":"与主角的关系"}],
             "diary":[
              {"author":"日记作者纯名","date":"符合当下剧情的时间","mood":"表面情绪短签","title":"小标题",
               "text":"1~3句短段与换行留白的大白话正文，可夹带1~3处 ~~划掉的真心话~~。\n\nPS: 掉头补记的一句嘴硬或在意"}]}
        """.trimIndent()

        DramaType.DANMAKU -> """
            {"title":"贴合当前世界观的频道或围观场名","intro":"一句话说明正在转播或围观的画面",
             "cast":[{"name":"相关人物或活跃观众","role":"身份","relation":"立场或阵营"}],
             "danmaku":[
              {"author":"观众昵称","badge":"可选2~4字身份标签，多数留空","text":"3~18字短句弹幕","highlight":false},
              {"author":"打赏观众昵称","badge":"可选2~4字身份标签","text":"醒目留言吐槽或拱火","highlight":true}]}
        """.trimIndent()
    }

    /**
     * 组装 SYSTEM 侧内容：统一将任务提示词与上下文放在 SYSTEM，USER 仅承载玩家当次要求。
     */
    internal fun buildSystem(
        type: DramaType,
        context: String,
        hint: String,
    ): String = buildString {
        appendLine(COMMON)
        appendLine()
        appendLine("【当前剧情】")
        appendLine(context)
        appendLine()
        appendLine(sceneSpec(type))
        appendLine()
        appendLine("【输出格式】")
        appendLine("- title 写这个世界对它的叫法（不要直接叫「朋友圈/论坛」）；intro 一句话说明它是什么、谁在用。")
        appendLine("- 人物本人在场：故事里的角色可以自己发一条或暗中回一句，但必须符合各自知情边界与性格；旁观者的猜测与歪楼占大头。")
        appendLine("- 网名与出场人物名字须按当前世界观现场起名，禁止照抄 JSON 示例里的提示占位字样，且路人角色尽量以女性为主。")
        appendLine("- 只输出一个 JSON 对象，键名与下面结构一致。示例里是数组的字段，输出时也必须是数组：")
        appendLine(schemaFor(type))
    }.trim()

    /** USER 侧：只放玩家这次的文字要求；没写就给一句中性的任务句。 */
    internal fun buildUser(hint: String): String =
        hint.trim().ifBlank { "按上面的要求生成这个场景。" }

    // ---- 互动续评（玩家在某条动态/主帖下评论后，现场补生成 1~3 条角色反应）----

    internal fun buildPostReplySystem(
        type: DramaType,
        context: String,
        scene: DramaScene,
        targetPost: DramaPost,
    ): String = buildString {
        appendLine("你正在为「小剧场」的一条既有动态续写评论区后续反应。玩家刚刚在这条动态下发表了一条新评论。")
        appendLine()
        appendLine("【续评规则】")
        appendLine("1. 严格守住知情边界与各自人设：原发帖人可以按性格尴尬找补、嘴硬掩饰、顺势接话或装傻；知情配角、熟人或雌小鬼网友（新增路人仍优先女性）可以顺着玩家的话继续起哄、拆台或歪楼。")
        appendLine("2. 直入话题、用嘴接茬：默认省略发帖人与熟人原本共知的身份与前情背景，严禁科普设定、罗列观察对比清单或凑工整反问总结；用高频日常大白话发声，禁用雅化双字替身词与微动作叠词，禁止拼接「姓/代词+大/小/老/某+身份外号」怪称谓，短直自然收尾，只写 1~3 条后续反应。")
        appendLine("3. `author` 只填纯人名或网名（禁止附带括号身份说明），不要冒充玩家本人发言。")
        appendLine()
        appendLine("【当前剧情】")
        appendLine(context)
        appendLine()
        appendLine("【当前小剧场】")
        if (scene.title.isNotBlank()) appendLine("场景：${scene.title}")
        appendLine("载体：${type.label}")
        if (scene.cast.isNotEmpty()) {
            appendLine(
                "出场人物：" + scene.cast.joinToString("；") { member ->
                    listOf(member.name, member.role, member.relation)
                        .filter { it.isNotBlank() }
                        .joinToString("·")
                }
            )
        }
        appendLine()
        appendLine("【目标动态】")
        appendLine("目标动态作者：${targetPost.author.ifBlank { "匿名" }}")
        if (targetPost.title.isNotBlank()) appendLine("帖子标题：${targetPost.title}")
        if (targetPost.location.isNotBlank()) appendLine("地点：${targetPost.location}")
        if (targetPost.photoCaption.isNotBlank()) appendLine("配图画面：${targetPost.photoCaption}")
        appendLine("动态正文：${targetPost.text}")
        if (targetPost.comments.isNotEmpty()) {
            appendLine("已有评论（含玩家刚发的最新一条）：")
            targetPost.comments.forEach { c ->
                appendLine("- ${c.author.ifBlank { "路人" }}：${c.text}")
            }
        }
        appendLine()
        appendLine("【输出格式】")
        appendLine("只输出一个 JSON 对象，不要解释文字：")
        appendLine("""{"comments":[{"author":"纯名或网名","text":"回复内容"}]}""")
    }.trim()

    internal fun buildPostReplyUser(playerName: String, commentText: String): String {
        val speaker = playerName.trim().ifBlank { "我" }
        return "玩家「$speaker」刚刚评论了这条动态：${commentText.trim()}\n请紧接这条评论，生成 1~3 条最贴合人设的后续评论反应。"
    }

    internal fun parsePostReplies(raw: String): Result<List<DramaComment>> = runCatching {
        val trimmed = raw.trim()
        val unwrappedFence = if (trimmed.startsWith("```")) {
            trimmed.removePrefix("```").lines().drop(1).joinToString("\n").removeSuffix("```").trim()
        } else {
            trimmed
        }
        val parsedComments: List<DramaComment> = if (unwrappedFence.startsWith("[")) {
            val arr = DramaScene.json.parseToJsonElement(unwrappedFence) as? JsonArray
                ?: error("AI 返回的评论数组格式有误")
            arr.mapNotNull { it.toComment() }
        } else {
            val block = extractJsonObject(raw)
            var root = DramaScene.json.parseToJsonElement(block).jsonObject
            if (!root.containsKey("comments") && !root.containsKey("replies")) {
                val nestedContent = root["args"]?.let { (it as? JsonObject)?.str("content") }
                    ?: root["arguments"]?.let { (it as? JsonObject)?.str("content") }
                    ?: root.str("content")
                if (nestedContent.isNotBlank()) {
                    val innerTrimmed = nestedContent.trim()
                    if (innerTrimmed.startsWith("[")) {
                        val arr = DramaScene.json.parseToJsonElement(innerTrimmed) as? JsonArray
                        if (arr != null) {
                            return@runCatching arr.mapNotNull { it.toComment() }.also {
                                require(it.isNotEmpty()) { "AI 没有生成有效回复，请重试" }
                            }
                        }
                    }
                    val innerBlock = runCatching { extractJsonObject(nestedContent) }.getOrNull()
                    if (innerBlock != null) {
                        val innerObj = runCatching { DramaScene.json.parseToJsonElement(innerBlock).jsonObject }.getOrNull()
                        if (innerObj != null) root = innerObj
                    }
                }
            }
            val (_, _, items) = unwrap(root, "comments", "replies", "reply", "items", "list", "回复")
            items.mapNotNull { it.toComment() }
        }
        require(parsedComments.isNotEmpty()) { "AI 没有生成有效回复，请重试" }
        parsedComments
    }

    // ---- 解析（宽松取字段，模型形状跑偏也能用）----

    internal fun parse(raw: String): Result<DramaScene> = runCatching {
        val block = extractJsonObject(raw)
        var root = DramaScene.json.parseToJsonElement(block).jsonObject

        // 兜底外层是合法 tool_call / game_content JSON 的情况：
        // {"name": "game_content", "args": {"content": "{\"title\":...}"}}
        if (!root.hasSceneContainerKey()) {
            val nestedContent = root["args"]?.let { (it as? JsonObject)?.str("content") }
                ?: root["arguments"]?.let { (it as? JsonObject)?.str("content") }
                ?: root.str("content")
            if (nestedContent.isNotBlank()) {
                val innerBlock = runCatching { extractJsonObject(nestedContent) }.getOrNull()
                if (innerBlock != null) {
                    val innerObj = runCatching { DramaScene.json.parseToJsonElement(innerBlock).jsonObject }.getOrNull()
                    if (innerObj != null) root = innerObj
                }
            }
        }

        var title = root.str("title")
        var intro = root.str("intro")
        val posts = mutableListOf<DramaPost>()
        val diary = mutableListOf<DramaDiary>()
        val danmaku = mutableListOf<DramaDanmaku>()
        val cast = mutableListOf<DramaCast>()

        (root["cast"] ?: root["characters"] ?: root["people"] ?: root["roles"] ?: root["出场人物"] ?: root["人物"])
            ?.let { element ->
                val (_, _, items) = unwrap(element, "cast", "characters", "people", "roles", "list", "items")
                items.mapNotNullTo(cast) { it.toCast() }
            }

        root["moments"]?.let { element ->
            val (t, i, items) = unwrap(element, "moments", "posts", "items", "list")
            if (title.isBlank()) title = t
            if (intro.isBlank()) intro = i
            items.forEach { posts += it.toPost() }
        }
        (root["forum"] ?: root["threads"])?.let { element ->
            val (t, i, items) = unwrap(element, "forum", "threads", "posts", "replies", "items", "list", "floors")
            if (title.isBlank()) title = t
            if (intro.isBlank()) intro = i
            items.forEach { posts.addAll(it.toForumPosts()) }
        }
        root["diary"]?.let { element ->
            val (t, i, items) = unwrap(element, "diary", "entries", "items", "list")
            if (title.isBlank()) title = t
            if (intro.isBlank()) intro = i
            items.forEach { diary += it.toDiary() }
        }
        root["danmaku"]?.let { element ->
            val (t, i, items) = unwrap(element, "danmaku", "messages", "items", "list")
            if (title.isBlank()) title = t
            if (intro.isBlank()) intro = i
            items.forEach { danmaku += it.toDanmaku() }
        }

        var scene = if (root.containsKey("moments")) {
            DramaScene(title = title, intro = intro, moments = posts, cast = cast)
        } else {
            DramaScene(title = title, intro = intro, forum = posts, diary = diary, danmaku = danmaku, cast = cast)
        }
        require(!scene.isEmpty()) { "AI 掉格式了，模型返回的内容里没有可显示的场景，请重试" }
        // 结构认出来了但每条都取不到正文（模型换了我们没覆盖的字段名）：
        // 与其显示一排空卡片，不如把模型原文摊出来——至少能看到内容，再决定重生成
        if (!scene.hasVisibleText()) {
            scene = DramaScene(
                title = title,
                intro = intro,
                forum = listOf(DramaPost(author = "原文", text = raw.trim())),
                cast = cast,
            )
        }
        scene
    }

    /** 条目都取到了，但一条正文都没有（字段名没对上，或模型只给了壳）。 */
    private fun DramaScene.hasVisibleText(): Boolean =
        moments.any { it.text.isNotBlank() } ||
            forum.any { it.text.isNotBlank() } ||
            diary.any { it.text.isNotBlank() } ||
            danmaku.any { it.text.isNotBlank() }

    internal fun extractJsonObject(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            val withoutFence = text.removePrefix("```").lines().drop(1).joinToString("\n")
            text = withoutFence.removeSuffix("```").trim()
        }

        // 优先在全文中寻找最内层「真正包含场景字段」的合法 JSON 对象。
        // 应对模型受到抗截断(game_content)或工具指令带偏，在正文输出伪工具调用的情况：
        //   {"name": "game_content", "args": {"content": "{\n  \"title\": ...
        // 外层 JSON 由于内层双引号未转义会在 offset 50+ 报错，但内层场景 JSON 是完整的。
        val innerScene = findSceneJsonObject(text)
        if (innerScene != null) {
            return innerScene
        }

        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) {
            if (OracleErrorFormatter.looksLikeRefusalOrApology(raw)) {
                error("AI 道歉并拒绝了本次请求（未生成场景）：${raw.trim().take(80)}")
            }
            val preview = raw.trim().replace(Regex("\\s+"), " ").take(60)
            error(
                if (preview.isBlank()) {
                    "AI 空回了，未输出场景内容，请重试"
                } else {
                    "AI 掉格式了，未按要求输出场景 JSON（返回了：$preview），请重试"
                }
            )
        }
        return text.substring(start, end + 1)
    }

    private val SCENE_START_REGEX = Regex(
        """\{\s*"(?:title|intro|cast|moments|forum|threads|diary|danmaku)"""",
        RegexOption.IGNORE_CASE,
    )

    private fun JsonObject.hasSceneContainerKey(): Boolean =
        containsKey("moments") ||
            containsKey("forum") ||
            containsKey("threads") ||
            containsKey("diary") ||
            containsKey("danmaku")

    private fun findSceneJsonObject(text: String): String? {
        val matches = SCENE_START_REGEX.findAll(text).toList()
        if (matches.isEmpty()) return null

        var fallback: String? = null
        // 从后往前尝试：跳过前缀废话/伪工具外框，同时只优先认含场景容器键的根对象
        // （论坛单帖也可能含 "title"，避免误选中内层帖子导致外层场景丢失）。
        for (match in matches.reversed()) {
            val start = match.range.first
            val candidate = extractBalancedBraces(text, start) ?: continue
            val element = runCatching { DramaScene.json.parseToJsonElement(candidate) }.getOrNull()
            if (element is JsonObject) {
                if (element.hasSceneContainerKey()) return candidate
                if (fallback == null) fallback = candidate
            }
        }
        return fallback
    }

    private fun extractBalancedBraces(text: String, startIndex: Int): String? {
        var depth = 0
        var inString = false
        var escape = false
        for (i in startIndex until text.length) {
            val c = text[i]
            if (escape) {
                escape = false
                continue
            }
            if (c == '\\') {
                escape = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') {
                    depth++
                } else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        return text.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun unwrap(
        element: JsonElement,
        vararg childrenKeys: String,
    ): Triple<String, String, List<JsonElement>> {
        when (element) {
            is JsonArray -> return Triple("", "", element.toList())
            is JsonObject -> {
                val title = element.str("title")
                val intro = element.str("intro").ifBlank { element.str("desc") }
                for (key in childrenKeys) {
                    val child = element[key]
                    if (child is JsonArray && child.isNotEmpty()) return Triple(title, intro, child.toList())
                }
                // 有的模型把同一批内容写成对象：{"floor1": {...}, "floor2": {...}}
                val nestedObjects = element.values.filter { it is JsonObject }
                if (nestedObjects.isNotEmpty() && !element.containsKey("text") && !element.containsKey("content")) {
                    return Triple(title, intro, nestedObjects)
                }
                return Triple(title, intro, listOf(element))
            }
            else -> return Triple("", "", emptyList())
        }
    }

    private fun JsonObject.str(key: String): String {
        val element = this[key] ?: return ""
        return if (element is JsonPrimitive) runCatching { element.content }.getOrNull().orEmpty().trim() else ""
    }

    /** 依次尝试多个键，取第一个非空字符串（模型有时会换字段名，甚至写中文键）。 */
    private fun JsonObject.firstStr(vararg keys: String): String {
        for (key in keys) {
            val value = str(key)
            if (value.isNotBlank()) return value
        }
        return ""
    }

    private fun JsonElement?.intOrZero(): Int =
        (this as? JsonPrimitive)?.let { it.content.trim().toIntOrNull() ?: 0 } ?: 0

    private fun JsonElement?.boolOrFalse(): Boolean =
        (this as? JsonPrimitive)?.let { it.content.trim().equals("true", true) || it.content.trim() == "1" } ?: false

    /**
     * 论坛条目解析：既兼容平铺楼层数组（floor=0 后紧跟 floor=1,2...），
     * 也兼容模型把一个主题打包成 `{"title":..., "author":..., "text":..., "replies":[...]}` / `"floors":[...]` 的嵌套帖。
     */
    private fun JsonElement.toForumPosts(): List<DramaPost> {
        val obj = runCatching { jsonObject }.getOrNull() ?: return emptyList()
        val nestedFloors = (obj["floors"] ?: obj["replies"]) as? JsonArray
        val basePost = toPost(includeRepliesAsComments = nestedFloors == null)
        if (nestedFloors == null) return listOf(basePost)

        val result = mutableListOf(basePost.copy(floor = 0))
        nestedFloors.forEachIndexed { idx, child ->
            val reply = child.toPost()
            val fixedFloor = if (reply.floor > 0) reply.floor else idx + 1
            result += reply.copy(floor = fixedFloor)
        }
        return result
    }

    private fun JsonElement.toPost(includeRepliesAsComments: Boolean = true): DramaPost {
        val obj = runCatching { jsonObject }.getOrNull() ?: return DramaPost()
        val commentsSource = obj["comments"] as? JsonArray
            ?: if (includeRepliesAsComments) {
                (obj["replies"] ?: obj["reply"] ?: obj["回复"]) as? JsonArray
            } else {
                null
            }
        val photoObj = obj["photo"] as? JsonObject
        val resolvedPhotoCaption = obj.firstStr(
            "photoCaption", "imageDesc", "imageCaption", "picDesc", "photoDesc", "配图", "图片描述", "配图描述",
        ).ifBlank {
            photoObj?.firstStr("caption", "text", "desc", "description", "正文", "描述").orEmpty()
        }.ifBlank {
            obj.str("photo")
        }
        val resolvedPhotoTag = obj.firstStr("photoTag", "picTag", "imageTag", "角标", "图片标签").ifBlank {
            photoObj?.firstStr("tag", "label", "角标", "标签").orEmpty()
        }
        val likedByList: List<String> = when (val rawLiked = obj["likedBy"] ?: obj["likers"] ?: obj["likesList"] ?: obj["点赞名单"] ?: obj["点赞人"]) {
            is JsonArray -> rawLiked.mapNotNull { item ->
                when (item) {
                    is JsonPrimitive -> runCatching { item.content }.getOrNull()?.trim()?.bareName()?.takeIf { it.isNotBlank() }
                    is JsonObject -> item.firstStr("name", "author", "nickname", "昵称", "名字").bareName().takeIf { it.isNotBlank() }
                    else -> null
                }
            }
            is JsonPrimitive -> runCatching { rawLiked.content }.getOrNull()
                ?.split('、', ',', '，', '·')
                ?.map { it.trim().bareName() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            else -> emptyList()
        }
        return DramaPost(
            author = obj.firstStr("author", "name", "user", "username", "nickname", "昵称", "作者", "发言人", "楼主").bareName(),
            floor = (obj["floor"] ?: obj["lou"] ?: obj["layer"] ?: obj["楼层"] ?: obj["楼数"]).intOrZero(),
            time = obj.firstStr("time", "at", "date", "时间"),
            text = obj.firstStr("text", "content", "body", "message", "正文", "内容", "帖子内容"),
            likes = (obj["likes"] ?: obj["like"] ?: obj["赞"] ?: obj["点赞"]).intOrZero(),
            comments = commentsSource?.mapNotNull { it.toComment() }.orEmpty(),
            title = obj.firstStr("title", "subject", "topic", "threadTitle", "标题", "帖子标题"),
            tag = obj.firstStr("tag", "board", "category", "badge", "label", "status", "分区", "标签", "状态"),
            authorRole = obj.firstStr("authorRole", "role", "identity", "titleBadge", "身份", "头衔"),
            location = obj.firstStr("location", "place", "loc", "定位", "地点"),
            photoCaption = resolvedPhotoCaption,
            photoTag = resolvedPhotoTag,
            likedBy = likedByList,
        )
    }

    private fun JsonElement.toCast(): DramaCast? {
        val obj = runCatching { jsonObject }.getOrNull() ?: return null
        val name = obj.firstStr("name", "author", "nickname", "昵称", "名字", "人物").bareName()
        if (name.isBlank()) return null
        return DramaCast(
            name = name,
            role = obj.firstStr("role", "identity", "bio", "desc", "身份", "简介"),
            relation = obj.firstStr("relation", "relationship", "stance", "关系", "立场"),
        )
    }

    private fun JsonElement.toComment(): DramaComment? {
        val obj = runCatching { jsonObject }.getOrNull() ?: return null
        val text = obj.firstStr("text", "content", "body", "message", "评论", "内容", "回复")
        if (text.isBlank()) return null
        return DramaComment(
            author = obj.firstStr("author", "name", "user", "username", "昵称", "作者", "回复者").bareName(),
            text = text,
        )
    }

    private fun JsonElement.toDiary(): DramaDiary {
        val obj = runCatching { jsonObject }.getOrNull() ?: return DramaDiary()
        return DramaDiary(
            date = obj.firstStr("date", "日期"),
            title = obj.firstStr("title", "标题"),
            text = obj.firstStr("text", "content", "body", "正文", "内容"),
            author = obj.firstStr("author", "writer", "by", "name", "日记主人", "作者", "人物").bareName(),
            mood = obj.firstStr("mood", "feeling", "emotion", "status", "心情", "情绪", "状态"),
        )
    }

    private fun JsonElement.toDanmaku(): DramaDanmaku {
        val obj = runCatching { jsonObject }.getOrNull() ?: return DramaDanmaku()
        return DramaDanmaku(
            author = obj.firstStr("author", "name", "user", "username", "昵称", "观众").bareName(),
            text = obj.firstStr("text", "content", "body", "弹幕", "内容"),
            highlight = (obj["highlight"] ?: obj["pin"] ?: obj["醒目"] ?: obj["醒目留言"]).boolOrFalse(),
            badge = obj.firstStr("badge", "tag", "role", "identity", "camp", "头衔", "阵营", "身份", "标签"),
        )
    }
}
