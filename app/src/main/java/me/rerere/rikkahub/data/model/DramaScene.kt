package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 小剧场：让 AI 生成「故事之外」的旁观视角内容——朋友圈、论坛、日记、弹幕。
 *
 * 设计取舍（独立设计实现）：
 * - **不让模型生成 HTML**：那套「AI 现场写个小 App」的做法样式跑偏、点了没反应的概率高，
 *   这里模型只负责**内容**，渲染交给原生 Compose；
 * - 用一个扁平的容器装四种形态，避免多态序列化的麻烦，也方便老数据兼容。
 */
enum class DramaType {
    MOMENTS,   // 朋友圈
    FORUM,     // 论坛
    DIARY,     // 日记
    DANMAKU,   // 弹幕直播
    ;

    val label: String
        get() = when (this) {
            MOMENTS -> "朋友圈"
            FORUM -> "论坛"
            DIARY -> "日记"
            DANMAKU -> "弹幕"
        }
}

@Serializable
data class DramaScene(
    val title: String = "",
    /** 一句话交代这是什么场景（如「烘焙坊员工群」「琴岛一中贴吧」）。 */
    val intro: String = "",
    val moments: List<DramaPost> = emptyList(),
    val forum: List<DramaPost> = emptyList(),
    val diary: List<DramaDiary> = emptyList(),
    val danmaku: List<DramaDanmaku> = emptyList(),
    /** 出场人物：名字 / 身份 / 与主角的关系。让人物"有落点"，不再是纯符号。 */
    val cast: List<DramaCast> = emptyList(),
) {
    fun isEmpty(): Boolean = moments.isEmpty() && forum.isEmpty() && diary.isEmpty() && danmaku.isEmpty()

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
        }
    }
}

/** 朋友圈 / 论坛共用：一条发言。 */
@Serializable
data class DramaPost(
    val author: String = "",
    /** 楼层号（论坛用，0 = 主帖）。 */
    val floor: Int = 0,
    val time: String = "",
    val text: String = "",
    val likes: Int = 0,
    val comments: List<DramaComment> = emptyList(),
    /** 帖子标题（论坛主帖用；朋友圈留空）。 */
    val title: String = "",
    /** 分区/状态标签（如论坛版块标签「八卦/树洞」，朋友圈状态或可见范围）。 */
    val tag: String = "",
    /** 发帖人简短身份/头衔徽章（如「华山派首徒」「烘焙坊店长」，可选）。 */
    val authorRole: String = "",
    /** 地点定位（可选）。 */
    val location: String = "",
    /** 无生图时的图文画面描述框正文（可选）。 */
    val photoCaption: String = "",
    /** 配图框右上角短签（如「日常」「随手拍」，可选）。 */
    val photoTag: String = "",
    /** 具名点赞名单（可选；为空时 UI 回落显示 numeric likes）。 */
    val likedBy: List<String> = emptyList(),
    /** 玩家本地点赞切换态。 */
    val playerLiked: Boolean = false,
)

@Serializable
data class DramaComment(
    val author: String = "",
    val text: String = "",
    /** 标记玩家本人刚发的评论。 */
    val isPlayer: Boolean = false,
)

@Serializable
data class DramaDiary(
    val date: String = "",
    val title: String = "",
    val text: String = "",
    /** 写日记的人物名（多人日记时区分作者）。 */
    val author: String = "",
    /** 当时的心情/表面状态短签（如「烦」「假装没事」）。 */
    val mood: String = "",
)

/** 已留档的一条场景（UI 用，不再带原始 JSON）。 */
data class SavedDramaScene(
    val id: String,
    val type: DramaType,
    val scene: DramaScene,
    val createdAt: Long,
)

@Serializable
data class DramaCast(
    val name: String = "",
    /** 身份，如「烘焙坊店长」「同班同学」。 */
    val role: String = "",
    /** 与主角的关系，如「妈妈」「妹妹」「邻居」。 */
    val relation: String = "",
)

@Serializable
data class DramaDanmaku(
    val author: String = "",
    val text: String = "",
    /** 醒目留言（打赏那种），渲染时用高亮底色。 */
    val highlight: Boolean = false,
    /** 观众身份/阵营短签（如「房管」「课代表」「黑粉」「榜一」，多数留空）。 */
    val badge: String = "",
)
