package me.rerere.rikkahub.data.ai.prompts

import me.rerere.rikkahub.data.model.DramaType
import me.rerere.rikkahub.ui.components.message.splitDiaryPostscript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 小剧场：四种形态的 SYSTEM/USER 形状 + 宽松解析。
 *
 * 解析必须宽松——模型经常把数组包一层对象、把字段换个名字，
 * 甚至直接给围栏。这些都该能读出来，而不是让用户看到"生成失败"。
 */
class DramaScenePromptTest {

    private val context = "【角色设定】林若薇，烘焙坊店长。\n【最近对话】她关店时发现了那张纸条。"

    @Test
    fun `system prompt holds task spec context and json contract`() {
        DramaType.entries.forEach { type ->
            val system = DramaScenePrompt.buildSystem(type, context, "演一下这事怎么传开的")
            assertTrue(system.contains("小剧场"))
            assertTrue(system.contains("【当前剧情】"))
            assertTrue(system.contains("林若薇"))
            assertTrue(system.contains("知情边界"))
            assertTrue(system.contains("活人感"))
            assertTrue(system.contains("雌小鬼"))
            assertTrue(system.contains("女性"))
            assertFalse(system.contains("杠精"))
            assertFalse(system.contains("路人A"))
            assertFalse(system.contains("杠精B"))
            assertFalse(system.contains("路人C"))
            assertFalse("不应再引导生成 authorRole", system.contains("authorRole"))
            assertFalse("不应包含易诱导复读的示例梗词", system.contains("课代表"))
            assertFalse("不应包含易诱导复读的示例梗词", system.contains("杂鱼"))
            assertFalse("不应包含固定站名死例", system.contains("鹭岛邻里"))
            assertFalse("不应包含固定站名死例", system.contains("一中匿墙"))
            assertFalse("不应包含固定人名死例", system.contains("林晓宇"))
            assertTrue("缺反科普规则", system.contains("科普"))
            assertTrue("缺反清单规则", system.contains("清单"))
            assertTrue("缺反问钩子约束", system.contains("反问"))
            if (type == DramaType.DIARY) {
                assertTrue("日记缺禁斜体约束", system.contains("斜体"))
                assertTrue("日记缺禁文字墙约束", system.contains("文字墙"))
            }
            assertTrue("【当前剧情】应位于形态任务说明之前以利于跨形态复用前缀", system.indexOf("【当前剧情】") in 0 until system.indexOf("本次场景："))
            assertTrue("缺 JSON 契约", system.contains("只输出一个 JSON 对象"))
            // 四种形态各自的输出键名
            assertTrue(
                "$type 缺键名",
                system.contains(
                    when (type) {
                        DramaType.MOMENTS -> "moments"
                        DramaType.FORUM -> "forum"
                        DramaType.DIARY -> "diary"
                        DramaType.DANMAKU -> "danmaku"
                    }
                )
            )
        }
    }

    @Test
    fun `user side only carries the player request`() {
        assertEquals("演一下这事怎么传开的", DramaScenePrompt.buildUser("  演一下这事怎么传开的 "))
        assertEquals("按上面的要求生成这个场景。", DramaScenePrompt.buildUser("   "))
    }

    @Test
    fun `parses moments with nested comments`() {
        val raw = """
            ```json
            {"title":"鹭岛邻里","intro":"小区业主群","moments":[
              {"author":"林若薇","authorRole":"烘焙坊店长","location":"老街南口","photoTag":"随手拍","photoCaption":"半掩的木门与刚熄灯的橱窗",
               "time":"3 分钟前","text":"今天提前打烊。","likes":12,"likedBy":["苏晓","周婶"],
               "comments":[{"author":"邻居A","text":"出什么事了？"},{"author":"邻居B","text":"保重"}]}]}
            ```
        """.trimIndent()
        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        assertEquals("鹭岛邻里", scene.title)
        assertEquals(1, scene.moments.size)
        val first = scene.moments.first()
        assertEquals("林若薇", first.author)
        assertEquals("烘焙坊店长", first.authorRole)
        assertEquals("老街南口", first.location)
        assertEquals("随手拍", first.photoTag)
        assertEquals("半掩的木门与刚熄灯的橱窗", first.photoCaption)
        assertEquals(12, first.likes)
        assertEquals(listOf("苏晓", "周婶"), first.likedBy)
        assertEquals(2, first.comments.size)
        assertEquals("邻居A", first.comments.first().author)
    }

    @Test
    fun `parses forum floors and diary and danmaku`() {
        val forum = DramaScenePrompt.parse(
            """{"title":"一中墙","forum":[{"author":"楼主","floor":0,"text":"主帖"},{"author":"路人","floor":1,"text":"回复"}]}"""
        ).getOrThrow()
        assertEquals(2, forum.forum.size)
        assertEquals(1, forum.forum[1].floor)

        val diary = DramaScenePrompt.parse(
            """{"title":"日记本","diary":[{"date":"9月11日","title":"关门","text":"今天提前打烊。"}]}"""
        ).getOrThrow()
        assertEquals("9月11日", diary.diary.single().date)

        val danmaku = DramaScenePrompt.parse(
            """{"title":"直播间","danmaku":[{"author":"路人","text":"啥情况"},{"author":"土豪","text":"醒目留言","highlight":true}]}"""
        ).getOrThrow()
        assertEquals(2, danmaku.danmaku.size)
        assertTrue(danmaku.danmaku[1].highlight)
    }

    @Test
    fun `tolerates wrapped arrays and renamed fields`() {
        // 模型把数组包进了一层对象，字段名也换成了 posts/name/content
        val raw = """
            {"title":"邻里","moments":{"posts":[
              {"name":"店长","content":"打烊了","like":3}]}}
        """.trimIndent()
        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        assertEquals(1, scene.moments.size)
        assertEquals("店长", scene.moments.first().author)
        assertEquals("打烊了", scene.moments.first().text)
        assertEquals(3, scene.moments.first().likes)
    }

    @Test
    fun `empty content is a failure with a readable message`() {
        val result = DramaScenePrompt.parse("""{"title":"空的","moments":[]}""")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("没有可显示的场景"))
    }

    @Test
    fun `non json output fails instead of silently producing an empty scene`() {
        val result = DramaScenePrompt.parse("抱歉，我无法生成这个场景。")
        assertTrue(result.isFailure)
    }

    @Test
    fun `extracts the json object out of chatter`() {
        val raw = "好的，以下是场景：\n{\"title\":\"x\",\"danmaku\":[{\"author\":\"a\",\"text\":\"b\"}]}\n希望你喜欢。"
        val json = DramaScenePrompt.extractJsonObject(raw)
        assertTrue(json.startsWith("{"))
        assertTrue(json.endsWith("}"))
        assertEquals(1, DramaScenePrompt.parse(raw).getOrThrow().danmaku.size)
    }

    @Test
    fun `rescues scene json wrapped in pseudo tool call with unescaped quotes`() {
        // 模型受 game_content 伪工具提示词干扰输出伪工具调用，且内部 JSON 带有未转义双引号
        val raw = """
            {
              "name": "game_content",
              "args": {
                "content": "{
                  "title": "琴岛一中树洞墙 · 暨老城区街坊闲话板",
                  "intro": "街坊们在议论",
                  "forum": [
                    {
                      "floor": 1,
                      "author": "老周",
                      "text": "听说了吗？今天晓宇推拿去了",
                      "time": "5分钟前",
                      "likes": 12
                    }
                  ]
                }"
              }
            }
        """.trimIndent()

        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        assertEquals("琴岛一中树洞墙 · 暨老城区街坊闲话板", scene.title)
        assertEquals("街坊们在议论", scene.intro)
        assertEquals(1, scene.forum.size)
        assertEquals("老周", scene.forum[0].author)
        assertEquals("听说了吗？今天晓宇推拿去了", scene.forum[0].text)
        assertEquals(12, scene.forum[0].likes)
    }

    @Test
    fun `rescues scene json from properly escaped tool call object`() {
        val raw = """
            {"name": "game_content", "args": {"content": "{\"title\": \"合法测试\", \"moments\": [{\"author\": \"小美\", \"text\": \"今天很开心\"}]}"}}
        """.trimIndent()

        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        assertEquals("合法测试", scene.title)
        assertEquals(1, scene.moments.size)
        assertEquals("小美", scene.moments[0].author)
    }

    @Test
    fun `parses cast diary author mood danmaku badge and nested forum threads`() {
        val raw = """
            {
              "title": "一中树洞",
              "intro": "匿名讨论区",
              "cast": [
                {"name": "林若薇（面包店长）", "role": "当事店主", "relation": "主角"},
                {"name": "老周", "role": "隔壁五金店主", "relation": "爱八卦的邻居"}
              ],
              "threads": [
                {
                  "title": "今天又提前关门了？",
                  "tag": "八卦热议",
                  "author": "路过打酱油",
                  "time": "10分钟前",
                  "text": "刚路过看她拎着冰袋进去，啥情况",
                  "likes": 24,
                  "replies": [
                    {"author": "老周", "text": "少操心，估计老宅那边又作妖", "likes": 7, "comments": [{"author": "路人乙", "text": "细说老宅"}]}
                  ]
                }
              ]
            }
        """.trimIndent()

        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        assertEquals(2, scene.cast.size)
        assertEquals("林若薇", scene.cast[0].name)
        assertEquals("当事店主", scene.cast[0].role)
        assertEquals("主角", scene.cast[0].relation)

        assertEquals(2, scene.forum.size)
        assertEquals(0, scene.forum[0].floor)
        assertEquals("今天又提前关门了？", scene.forum[0].title)
        assertEquals("八卦热议", scene.forum[0].tag)
        assertEquals(1, scene.forum[1].floor)
        assertEquals("老周", scene.forum[1].author)
        assertEquals(1, scene.forum[1].comments.size)

        val diaryRaw = """
            {
              "title": "铁皮本",
              "diary": [
                {"author": "林若薇（店长）", "date": "9月11日 深夜", "mood": "强撑", "title": "关门",
                 "text": "算错账了，~~其实根本没看进去~~。\n\nPS: 冰袋好像化太快了。"}
              ]
            }
        """.trimIndent()
        val diaryScene = DramaScenePrompt.parse(diaryRaw).getOrThrow()
        assertEquals("林若薇", diaryScene.diary.single().author)
        assertEquals("强撑", diaryScene.diary.single().mood)
        val (mainBody, postscripts) = splitDiaryPostscript(diaryScene.diary.single().text)
        assertEquals("算错账了，~~其实根本没看进去~~。", mainBody)
        assertEquals(listOf("PS: 冰袋好像化太快了。"), postscripts)

        val danmakuRaw = """
            {
              "title": "夜宵摊直播",
              "danmaku": [
                {"author": "瓜王", "badge": "课代表", "text": "前排指路", "highlight": false},
                {"author": "大哥", "badge": "榜一", "text": "真敢说啊", "highlight": true}
              ]
            }
        """.trimIndent()
        val danmakuScene = DramaScenePrompt.parse(danmakuRaw).getOrThrow()
        assertEquals("课代表", danmakuScene.danmaku[0].badge)
        assertEquals("榜一", danmakuScene.danmaku[1].badge)
        assertTrue(danmakuScene.danmaku[1].highlight)
    }

    @Test
    fun `parses nested photo object and delimited likedBy string with backward compatibility`() {
        val raw = """
            {
              "title": "青岚传讯录",
              "moments": [
                {
                  "author": "沈清秋",
                  "identity": "外门执事",
                  "place": "竹林小筑",
                  "photo": {"tag": "日常", "caption": "石桌上搁着半盏凉透的清茶"},
                  "text": "今日闭关，诸事勿扰。",
                  "likes": 8,
                  "likedBy": "柳师妹、林若薇（店长）, 阿狸"
                }
              ]
            }
        """.trimIndent()
        val scene = DramaScenePrompt.parse(raw).getOrThrow()
        val post = scene.moments.single()
        assertEquals("外门执事", post.authorRole)
        assertEquals("竹林小筑", post.location)
        assertEquals("日常", post.photoTag)
        assertEquals("石桌上搁着半盏凉透的清茶", post.photoCaption)
        assertEquals(listOf("柳师妹", "林若薇", "阿狸"), post.likedBy)
        assertFalse(post.playerLiked)
    }

    @Test
    fun `builds post reply prompt and parses follow up comments`() {
        val scene = DramaScenePrompt.parse(
            """{"title":"鹭岛邻里","cast":[{"name":"林若薇","role":"店长","relation":"主角"}],"moments":[{"author":"林若薇","text":"今天提前打烊。","comments":[{"author":"我","text":"门没锁好啊"}]}]}"""
        ).getOrThrow()
        val sys = DramaScenePrompt.buildPostReplySystem(DramaType.MOMENTS, context, scene, scene.moments.first())
        val usr = DramaScenePrompt.buildPostReplyUser("小陈", "门没锁好啊")
        assertTrue(sys.contains("林若薇"))
        assertTrue(sys.contains("今天提前打烊。"))
        assertFalse(sys.contains("authorRole"))
        assertTrue(sys.contains("科普"))
        assertTrue(sys.contains("清单"))
        val headerBeforeStory = sys.substringBefore("【当前剧情】")
        assertFalse("续评规则头部不应包含具体作者名", headerBeforeStory.contains("林若薇"))
        assertFalse("续评规则头部不应包含动态载体名", headerBeforeStory.contains(DramaType.MOMENTS.label))
        assertTrue(sys.indexOf("【当前剧情】") in 0 until sys.indexOf("【当前小剧场】"))
        assertTrue(sys.indexOf("【当前小剧场】") < sys.indexOf("【目标动态】"))
        assertTrue(sys.indexOf("【目标动态】") < sys.indexOf("目标动态作者："))
        assertTrue(usr.contains("小陈"))
        assertTrue(usr.contains("门没锁好啊"))

        val objReplies = DramaScenePrompt.parsePostReplies(
            """{"comments":[{"author":"林若薇","text":"……多嘴，刚准备锁。"},{"author":"苏晓","text":"哈哈哈哈被抓包了吧"}]}"""
        ).getOrThrow()
        assertEquals(2, objReplies.size)
        assertEquals("林若薇", objReplies[0].author)

        val arrayReplies = DramaScenePrompt.parsePostReplies(
            """[{"author":"苏晓","text":"别装了店长"}]"""
        ).getOrThrow()
        assertEquals(1, arrayReplies.size)

        val wrappedReplies = DramaScenePrompt.parsePostReplies(
            """{"name":"game_content","args":{"content":"{\"comments\":[{\"author\":\"周婶\",\"text\":\"我也看见了\"}]}"}}"""
        ).getOrThrow()
        assertEquals("周婶", wrappedReplies.single().author)
    }
}
