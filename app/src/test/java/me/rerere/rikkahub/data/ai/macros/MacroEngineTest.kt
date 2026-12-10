package me.rerere.rikkahub.data.ai.macros

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.TavernCharacterData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

/**
 * 宏引擎 2.0 移植件的 JVM 单测（对齐源仓库 `MacroEngineTest` 的核心语义）。
 *
 * 上下文用 `context = null` / `settingsStore = null` 构造：真实管线始终传非空值，
 * 这两个参数可空就是为纯 JVM 单测留的口子（与源仓库同款做法）。
 */
class MacroEngineTest {

    @Before
    fun clearVars() {
        InMemoryMacroVars.clear()
    }

    private fun engine(vars: MacroVars = InMemoryMacroVars): MacroEngine =
        MacroEngine(DefaultPlaceholderProvider.placeholders, vars)

    private fun ctx(
        assistant: Assistant = Assistant(),
        messages: List<UIMessage> = emptyList(),
        conversationId: String? = null,
        settings: Settings = Settings(),
        turnFrozen: TurnMacroSnapshot? = null,
        cacheFriendlyRandomMacros: Boolean = true,
        generationType: String? = null,
    ): MacroContext = MacroContext(
        placeholder = PlaceholderCtx(
            context = null,
            settingsStore = null,
            settings = settings,
            model = Model(modelId = "model-1", displayName = "测试模型"),
            assistant = assistant,
        ),
        messages = messages,
        conversationId = conversationId,
        turnFrozen = turnFrozen,
        cacheFriendlyRandomMacros = cacheFriendlyRandomMacros,
        generationType = generationType,
    )

    // ---------- 目录穷举：每个登记的宏都必须被真正替换 ----------

    @Test
    fun `every engine catalog entry is recognised and replaced`() {
        val engine = engine()
        MacroEngine.macroCatalog.forEach { entry ->
            val text = "{{${entry.syntax}}}"
            val out = engine.substitute(text, ctx())
            assertFalse(
                "目录里的 {{${entry.syntax}}} 没被引擎识别（原样留在了输出里）：$out",
                out.contains("{{"),
            )
        }
    }

    @Test
    fun `every legacy placeholder key is replaced in both brace styles`() {
        val engine = engine()
        DefaultPlaceholderProvider.placeholders.keys.forEach { key ->
            val doubled = engine.substitute("{{$key}}", ctx())
            assertFalse("{{$key}} 没被替换：$doubled", doubled.contains("{{"))
            val single = engine.substitute("{$key}", ctx())
            assertFalse("{$key} 没被替换：$single", single.contains("{$key}"))
        }
    }

    // ---------- 变量 ----------

    @Test
    fun `setvar then getvar returns the stored value`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        assertEquals("1", engine.substitute("{{setvar::x::1}}{{getvar::x}}", c))
        // 会话隔离：另一个会话看不到
        assertEquals("", engine.substitute("{{getvar::x}}", ctx(conversationId = "chat-2")))
    }

    @Test
    fun `variable family inc dec add has delete`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        assertEquals("", engine.substitute("{{getvar::missing}}", c))
        assertEquals("1", engine.substitute("{{incvar::n}}", c))
        assertEquals("2", engine.substitute("{{incvar::n}}", c))
        assertEquals("1", engine.substitute("{{decvar::n}}", c))
        assertEquals("6", engine.substitute("{{addvar::n::5}}{{getvar::n}}", c))
        assertEquals("false", engine.substitute("{{hasvar::ghost}}", c))
        assertEquals("true", engine.substitute("{{hasvar::n}}", c))
        assertEquals("", engine.substitute("{{deletevar::n}}{{getvar::n}}", c))
    }

    @Test
    fun `global and local variables are isolated`() {
        val engine = engine()
        val c1 = ctx(conversationId = "chat-1")
        val c2 = ctx(conversationId = "chat-2")
        engine.substitute("{{setvar::local::1}}{{setglobalvar::shared::9}}", c1)
        assertEquals("", engine.substitute("{{getvar::local}}", c2))
        assertEquals("9", engine.substitute("{{getglobalvar::shared}}", c2))
    }

    @Test
    fun `variable shorthands read write and compare`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        assertEquals("", engine.substitute("{{.name = 小明}}", c))
        assertEquals("小明", engine.substitute("{{.name}}", c))
        assertEquals("1", engine.substitute("{{.counter++}}", c))
        assertEquals("2", engine.substitute("{{.counter++}}", c))
        assertEquals("1", engine.substitute("{{.counter--}}", c))
        assertEquals("匿名", engine.substitute("{{.missing || 匿名}}", c))
        assertEquals("默认", engine.substitute("{{.missing ?? 默认}}", c))
        assertEquals("9", engine.substitute("{{\$g = 9}}{{\$g}}", c))
    }

    @Test
    fun `unicode variable names work`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        assertEquals("", engine.substitute("{{.受伤 = 刀伤}}", c))
        assertEquals("刀伤", engine.substitute("{{.受伤}}", c))
        assertEquals("1", engine.substitute("{{.回合++}}", c))
    }

    // ---------- 条件 ----------

    @Test
    fun `inline and block if with else`() {
        val engine = engine()
        assertEquals("A", engine.substitute("{{if::true::A{{else}}B}}", ctx()))
        assertEquals("B", engine.substitute("{{if::false::A{{else}}B}}", ctx()))
        assertEquals("B", engine.substitute("{{if::0::A{{else}}B}}", ctx()))
        assertEquals("甲", engine.substitute("{{if true}}甲{{else}}乙{{/if}}", ctx()))
        assertEquals("乙", engine.substitute("{{if false}}甲{{else}}乙{{/if}}", ctx()))
        assertEquals("", engine.substitute("{{if false}}甲{{/if}}", ctx()))
    }

    @Test
    fun `if inversion comparison and logic`() {
        val engine = engine()
        assertEquals("B", engine.substitute("{{if::!true::A{{else}}B}}", ctx()))
        val c = ctx(conversationId = "chat-1")
        assertEquals("大", engine.substitute("{{setvar::n::7}}{{if::{{getvar::n}}>=5::大{{else}}小}}", c))
        assertEquals("小", engine.substitute("{{setvar::n::3}}{{if::{{getvar::n}}>=5::大{{else}}小}}", c))
        assertEquals(
            "且",
            engine.substitute(
                "{{setvar::a::1}}{{setvar::b::2}}{{if::{{getvar::a}}==1&&{{getvar::b}}==2::且{{else}}或}}",
                c,
            ),
        )
    }

    @Test
    fun `if only evaluates the chosen branch`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        assertEquals("", engine.substitute("{{if false}}A{{setvar::x::1}}{{/if}}{{getvar::x}}", c))
        assertEquals("A1", engine.substitute("{{if true}}A{{setvar::y::1}}{{/if}}{{getvar::y}}", c))
    }

    @Test
    fun `if bare macro name condition`() {
        val engine = engine()
        val c = ctx(assistant = Assistant(systemPrompt = "有设定"))
        assertEquals("有", engine.substitute("{{if systemPrompt}}有{{else}}无{{/if}}", c))
    }

    // ---------- 功能性宏 ----------

    @Test
    fun `trim removes surrounding newlines and scoped content`() {
        val engine = engine()
        assertEquals("abc", engine.substitute("{{trim}}  abc  {{/trim}}", ctx()))
        // 非作用域 {{trim}}：吃掉自己所在行两侧的换行，正文不动
        assertEquals("前后", engine.substitute("前\n{{trim}}\n后", ctx()))
        assertEquals("前后", engine.substitute("前 {{trim}} 后", ctx()))
    }

    @Test
    fun `random list macro picks a member and is stable per content`() {
        val engine = engine()
        val c = ctx(conversationId = "chat-1")
        val out = engine.substitute("{{random::A::B::C}}", c)
        assertTrue("random 取到了列表外的值：$out", out in listOf("A", "B", "C"))
        assertEquals("同一内容重复渲染必须稳定", out, engine.substitute("{{random::A::B::C}}", c))
        val pick = engine.substitute("{{pick::红::绿::蓝}}", c)
        assertTrue(pick in listOf("红", "绿", "蓝"))
        assertEquals(pick, engine.substitute("{{pick::红::绿::蓝}}", c))
    }

    @Test
    fun `random without args is a stable number in 1 to 100`() {
        val engine = engine()
        val out = engine.substitute("{{random}}", ctx(conversationId = "chat-1"))
        assertTrue("{{random}} 应在 1..100：$out", out.toInt() in 1..100)
        assertEquals(out, engine.substitute("{{random}}", ctx(conversationId = "chat-1")))
    }

    @Test
    fun `roll macro stays in range`() {
        val engine = engine()
        repeat(20) {
            val v = engine.substitute("{{roll 1d6}}", ctx()).toInt()
            assertTrue("1d6 越界：$v", v in 1..6)
        }
        repeat(20) {
            val v = engine.substitute("{{roll::2d6+3}}", ctx()).toInt()
            assertTrue("2d6+3 越界：$v", v in 5..15)
        }
    }

    @Test
    fun `tool macros space newline noop reverse comment`() {
        val engine = engine()
        assertEquals("    ", engine.substitute("{{space::4}}", ctx()))
        assertEquals("\n\n", engine.substitute("{{newline::2}}", ctx()))
        assertEquals("", engine.substitute("{{noop}}", ctx()))
        assertEquals("cba", engine.substitute("{{reverse::abc}}", ctx()))
        assertEquals("", engine.substitute("{{// 这是注释}}", ctx()))
        assertEquals("前后", engine.substitute("前{{// 注释}}后", ctx()))
        assertEquals("", engine.substitute("{{comment 注释}}", ctx()))
    }

    // ---------- 时间 ----------

    @Test
    fun `time macros`() {
        val engine = engine()
        assertTrue(engine.substitute("{{time}}", ctx()).matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(engine.substitute("{{time::UTC+2}}", ctx()).matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(engine.substitute("{{isodate}}", ctx()).matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
        assertTrue(engine.substitute("{{isotime}}", ctx()).matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(engine.substitute("{{weekday}}", ctx()).isNotBlank())
        assertEquals(
            "1天",
            engine.substitute("{{timeDiff::2023-01-01 12:00:00::2023-01-02 12:00:00}}", ctx()),
        )
    }

    @Test
    fun `frozen time is used by time macros`() {
        val engine = engine()
        val frozen = TurnMacroSnapshot(
            frozenTime = LocalDateTime.of(2026, 1, 2, 3, 4, 5),
            frozenLastIndex = 3,
            frozenLastCharText = "冻结的角色消息",
        )
        assertEquals("03:04", engine.substitute("{{time}}", ctx(turnFrozen = frozen)))
        assertEquals("2026-01-02 03:04", engine.substitute("{{datetimeformat::YYYY-MM-DD HH:mm}}", ctx(turnFrozen = frozen)))
    }

    // ---------- 消息 / 环境宏 ----------

    @Test
    fun `message macros read the message list`() {
        val engine = engine()
        val messages = listOf(
            UIMessage.user("第一句"),
            UIMessage.assistant("角色回复"),
            UIMessage.user("最后一句"),
        )
        val c = ctx(messages = messages)
        assertEquals("最后一句", engine.substitute("{{input}}", c))
        assertEquals("最后一句", engine.substitute("{{lastUserMessage}}", c))
        assertEquals("最后一句", engine.substitute("{{original}}", c))
        assertEquals("角色回复", engine.substitute("{{lastCharMessage}}", c))
        assertEquals("最后一句", engine.substitute("{{lastMessage}}", c))
        assertEquals("0-2", engine.substitute("{{allChatRange}}", c))
    }

    @Test
    fun `greeting comes from preset messages`() {
        val engine = engine()
        val assistant = Assistant(
            name = "阿丽娜",
            presetMessages = listOf(
                UIMessage.assistant("你好，旅人。"),
                UIMessage.assistant("备选开场一"),
            ),
        )
        val c = ctx(assistant = assistant)
        assertEquals("你好，旅人。", engine.substitute("{{greeting}}", c))
        assertEquals("你好，旅人。", engine.substitute("{{firstMessage}}", c))
        assertEquals("备选开场一", engine.substitute("{{greeting::1}}", c))
        assertEquals("", engine.substitute("{{greeting::9}}", c))
    }

    @Test
    fun `degraded character macros are empty but replaced`() {
        val engine = engine()
        listOf(
            "description", "personality", "scenario", "mesExamples", "jailbreak",
            "charDepthPrompt", "creatorNotes", "persona", "authorNote",
        ).forEach { key ->
            val out = engine.substitute("A{{$key}}B", ctx())
            assertEquals("{{$key}} 应降级为空串", "AB", out)
        }
        // charPrompt / systemPrompt 降级为 Assistant.systemPrompt
        assertEquals("设定", engine.substitute("{{charPrompt}}", ctx(assistant = Assistant(systemPrompt = "设定"))))
        // 单聊语义：group / charIfNotGroup 返回角色名
        assertEquals("阿丽娜", engine.substitute("{{group}}", ctx(assistant = Assistant(name = "阿丽娜"))))
        assertEquals("阿丽娜", engine.substitute("{{charIfNotGroup}}", ctx(assistant = Assistant(name = "阿丽娜"))))
    }

    @Test
    fun `state macros`() {
        val engine = engine()
        assertEquals("100", engine.substitute("{{maxResponseTokens}}", ctx(assistant = Assistant(maxTokens = 100))))
        assertEquals("true", engine.substitute("{{isMobile}}", ctx()))
        // 本仓库没有 GenerationType 枚举：拿不到真实值时固定 normal
        assertEquals("normal", engine.substitute("{{lastGenerationType}}", ctx()))
        assertEquals("normal", engine.substitute("{{lastGenerationType}}", ctx(generationType = null)))
        assertEquals("continue", engine.substitute("{{lastGenerationType}}", ctx(generationType = "continue")))
        assertEquals("测试模型", engine.substitute("{{model}}", ctx()))
    }

    // ---------- 宿主字段：人设 / 作者备注 / 生成类型 / 群聊（源仓库 PlaceholderTransformer）----------

    @Test
    fun `persona reads the display nickname`() {
        val engine = engine()
        val settings = Settings(displaySetting = DisplaySetting(userNickname = "阿澄"))
        assertEquals("阿澄", engine.substitute("{{persona}}", ctx(settings = settings)))
        // 没填昵称：空串（不凭空造人设）
        assertEquals("", engine.substitute("{{persona}}", ctx()))
    }

    @Test
    fun `author note reads character card creator notes`() {
        val engine = engine()
        val assistant = Assistant(
            tavernData = TavernCharacterData(creatorNotes = "作者说：这位店长腰上有旧伤"),
        )
        assertEquals(
            "作者说：这位店长腰上有旧伤",
            engine.substitute("{{authorNote}}", ctx(assistant = assistant)),
        )
        // 没有角色卡：空串
        assertEquals("", engine.substitute("{{authorNote}}", ctx()))
    }

    @Test
    fun `group macros stay empty because there is no group chat`() {
        val engine = engine()
        val assistant = Assistant(name = "阿丽娜")
        // 本仓库不支持群聊 / 多角色：成员列表不存在，两个宏恒为空串（但会被替换掉）
        assertEquals("AB", engine.substitute("A{{groupNotMuted}}B", ctx(assistant = assistant)))
        assertEquals("AB", engine.substitute("A{{notChar}}B", ctx(assistant = assistant)))
    }

    @Test
    fun `idle duration is human readable`() {
        val engine = engine()
        val messages = listOf(UIMessage.user("刚刚说过话"))
        val out = engine.substitute("{{idleDuration}}", messages.let { ctx(messages = it) })
        assertEquals("刚刚", out)
    }

    // ---------- 未知宏 / 转义 / 自引用保护 ----------

    @Test
    fun `unknown macros are preserved`() {
        val engine = engine()
        assertEquals("{{ message }}", engine.substitute("{{ message }}", ctx()))
        assertEquals("{{role}}", engine.substitute("{{role}}", ctx()))
        assertEquals("前后 {{ unknown::x }} 后", engine.substitute("前后 {{ unknown::x }} 后", ctx()))
        assertEquals("abc {{unclosed", engine.substitute("abc {{unclosed", ctx()))
    }

    @Test
    fun `pebble template syntax survives the engine`() {
        val engine = engine()
        val template = "{{ message }}\n{{role}} {{date}}"
        // {{date}} 是宏（会替换）；{{ message }}/{{role}} 是 Pebble 变量，必须原样保留
        val out = engine.substitute(template, ctx())
        assertTrue(out.contains("{{ message }}"))
        assertTrue(out.contains("{{role}}"))
        assertFalse("{{date}} 应当被宏引擎替换", out.contains("{{date}}"))
    }

    @Test
    fun `escaped macros stay literal`() {
        val engine = engine()
        assertEquals("{{notAMacro}}", engine.substitute("\\{{notAMacro}}", ctx()))
    }

    @Test
    fun `macro values are not rescanned`() {
        // 把宏文档粘进消息：{{input}} 的值就是整段原文（含字面宏），展开必须单遍
        val doc = "DOC {{input}} END"
        val engine = engine()
        val c = ctx(messages = listOf(UIMessage.user(doc)))
        assertEquals("A $doc B", engine.substitute("A {{input}} B", c))
    }

    @Test
    fun `legacy single brace macros still work`() {
        val engine = engine()
        val c = ctx(assistant = Assistant(name = "阿丽娜"))
        assertEquals("阿丽娜", engine.substitute("{char}", c))
        assertEquals("阿丽娜 user", engine.substitute("{char} {user}", ctx(assistant = Assistant(name = "阿丽娜"))))
        assertNotEquals("", engine.substitute("{cur_date}", c))
    }

    @Test
    fun `variable macros do not run when frozen turn reuses snapshot`() {
        val engine = engine()
        val frozen = TurnMacroSnapshot(LocalDateTime.now(), 1, "")
        val reused = MacroContext(
            placeholder = ctx().placeholder,
            conversationId = "chat-1",
            turnFrozen = frozen,
            allowVarMutations = false,
        )
        engine.substitute("{{setvar::z::1}}{{incvar::z}}", reused)
        // 复用冻结快照的步骤不执行副作用：读到的仍是空
        assertEquals("", engine.substitute("{{getvar::z}}", reused))
    }
}
