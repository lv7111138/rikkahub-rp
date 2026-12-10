package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.context.estimateContextTokens
import kotlin.uuid.Uuid

/**
 * 提示词查看器：缓存每次生成实际发送给模型的完整消息列表（按对话隔离，保留上一次与本次），
 * 供聊天抽屉「查看发送的提示词」入口渲染成 HTML 页面。
 * 与 WebViewContentCache 同思路：内存缓存，进程被杀即失效（调试用途，无需持久化）。
 *
 * 本文件逐函数移植自扩展规范仓库 `data/ai/PromptDebugCache.kt`（唯一参考源）。
 * 与源仓库的差异只有两处，都是目标仓库的模型不具备的字段/入口：
 * 1. 目标仓库的 [UIMessage] 没有 `name` 字段，消息标题不再拼发言人名字；
 * 2. 源仓库 `get()` 未把 usage / cumulativeTokens 传进 HTML（字段除了回填就是死的），
 *    这里把它们真正渲染出来——实报 cachedTokens 不落到消息边界上，诊断就少最后一环。
 *
 * 前缀分叉诊断：LLM 供应商的前缀缓存从第一个 token 开始连续匹配，缓存长度停在某个值
 * （如 6.7k / 12.4k 不再增长），意味着该位置存在每轮变化的内容。通过对比上次与本次请求
 * 的消息列表，定位第一条分叉消息并给出估算可命中的前缀 tokens，把「缓存为什么断」变成可观察事实。
 */
object PromptDebugCache {
    /**
     * 单测可见：缓存条目本身不对外暴露，但同模块测试要断言「previous 是否等于上一轮 current」，
     * 靠解析 HTML 太脆，所以数据类给 internal。
     */
    internal data class DebugEntry(
        val current: List<UIMessage>,
        val previous: List<UIMessage>?,
        /** 本轮下发的工具名（`tools` 数组顺序）。工具在前缀区，增删会打断缓存但消息列表看不出来。 */
        val currentTools: List<String> = emptyList(),
        val previousTools: List<String> = emptyList(),
        /** 逐工具签名 `name\0description\0schema`：同名工具的 description/schema 变化在名字列表里不可见。 */
        val currentToolSigs: List<String> = emptyList(),
        val previousToolSigs: List<String> = emptyList(),
        /** 每条消息结尾的累计本地 token 估算——把实报 cachedTokens 映射到消息边界用。 */
        val cumulativeTokens: List<Int> = emptyList(),
        /** 本轮实报 usage（生成结束后由 [recordUsage] 回填）。 */
        val promptTokens: Int = 0,
        val cachedTokens: Int = 0,
    )

    /** 调试缓存上限：每条 entry 保存两份完整请求（含工具输出），不设上限会随会话数无限增长 */
    private const val MAX_ENTRIES = 8

    // LinkedHashMap accessOrder + synchronized 实现 LRU；并发调用仅来自生成与调试页，冲突率低
    private val cache = object : LinkedHashMap<String, DebugEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DebugEntry>): Boolean =
            size > MAX_ENTRIES
    }

    /**
     * 需要在调试页中遮蔽的片段（插件注入的系统提示词等）。
     * 由调用方在构建请求时登记，命中的片段在写入缓存前会被替换为占位说明，
     * 避免「查看发送的提示词」界面成为插件内容的提取入口。
     */
    @Volatile
    private var redactions: List<String> = emptyList()

    /** 登记待遮蔽片段（按长度降序匹配，先长后短避免子串误伤）。 */
    fun setRedactions(fragments: List<String>) {
        redactions = fragments.filter { it.isNotBlank() }.sortedByDescending { it.length }
    }

    fun clearRedactions() {
        redactions = emptyList()
    }

    private const val REDACTED_PLACEHOLDER = "[插件注入内容 · 已遮蔽]"

    /** 把命中片段整体替换为占位符。插件提示词通常整段成块，直接整块抹掉不做局部替换。 */
    private fun redact(text: String): String {
        if (redactions.isEmpty() || text.isBlank()) return text
        var out = text
        for (frag in redactions) {
            if (out.contains(frag)) out = out.replace(frag, REDACTED_PLACEHOLDER)
        }
        return out
    }

    private fun redactMessage(msg: UIMessage): UIMessage {
        if (redactions.isEmpty()) return msg
        return msg.copy(parts = msg.parts.map { part ->
            when (part) {
                is UIMessagePart.Text -> part.copy(text = redact(part.text))
                is UIMessagePart.Reasoning -> part.copy(reasoning = redact(part.reasoning))
                else -> part
            }
        })
    }

    /**
     * 缓存本轮请求的完整提示词。
     *
     * @param toolNames 本轮随请求下发的工具名（按 `tools` 数组顺序）。
     *   `tools` 数组是请求的**前缀区**的一部分（供应商从第一个 token 起逐字节匹配），
     *   它的增删会直接打断缓存，但这个消息列表本身看不出来——因此单独记录并渲染。
     *   传空表示本轮无工具。
     */
    fun store(
        conversationId: Uuid?,
        messages: List<UIMessage>,
        toolNames: List<String> = emptyList(),
        toolSigs: List<String> = emptyList(),
    ) {
        if (messages.isEmpty()) return
        val masked = if (redactions.isEmpty()) messages else messages.map { redactMessage(it) }
        val key = conversationId?.toString() ?: ""
        // 逐消息累计 token 估算：实报 cachedTokens 是「从头算起的 token 前缀长度」，
        // 只有把它映射到消息边界才能回答「命中到底断在第几条」——
        // 这正是"命中 20K = 系统提示词还是系统+摘要"这类争论缺失的最后一环
        var cumulative = 0
        val cumulativeTokens = masked.map { message ->
            cumulative += estimateContextTokens(listOf(message))
            cumulative
        }
        synchronized(cache) {
            val previousEntry = cache[key]
            cache[key] = DebugEntry(
                current = masked,
                previous = previousEntry?.current,
                currentTools = toolNames,
                previousTools = previousEntry?.currentTools ?: emptyList(),
                currentToolSigs = toolSigs,
                previousToolSigs = previousEntry?.currentToolSigs ?: emptyList(),
                cumulativeTokens = cumulativeTokens,
            )
        }
    }

    /**
     * 回填本轮实报 usage（生成结束后调用，与 [store] 同一会话 key）。
     *
     * cachedTokens 是供应商从前缀起算的**实际命中 token 数**；与 store 时记录的
     * 逐消息累计估算对照，即可在查看页把「实报命中 N tokens」定位到具体消息边界，
     * 区分「断点在系统提示词结束处 / 摘要内部 / 历史深处」三种形态。
     */
    fun recordUsage(conversationId: Uuid?, promptTokens: Int, cachedTokens: Int) {
        if (promptTokens <= 0) return
        val key = conversationId?.toString() ?: ""
        synchronized(cache) {
            val entry = cache[key] ?: return
            cache[key] = entry.copy(promptTokens = promptTokens, cachedTokens = cachedTokens)
        }
    }

    fun get(conversationId: Uuid?): String? {
        val entry = synchronized(cache) { cache[conversationId?.toString() ?: ""] } ?: return null
        return buildHtml(
            messages = entry.current,
            previous = entry.previous,
            toolNames = entry.currentTools,
            previousToolNames = entry.previousTools,
            toolSigs = entry.currentToolSigs,
            previousToolSigs = entry.previousToolSigs,
            cumulativeTokens = entry.cumulativeTokens,
            promptTokens = entry.promptTokens,
            cachedTokens = entry.cachedTokens,
        )
    }

    /** 单测用：清空缓存与遮蔽片段（生产不需要——进程内缓存随进程消失） */
    internal fun clearForTest() {
        synchronized(cache) { cache.clear() }
        redactions = emptyList()
    }

    /** 单测用：直接读条目，避免为了断言 previous / usage 去解析 HTML */
    internal fun peekForTest(conversationId: Uuid?): DebugEntry? =
        synchronized(cache) { cache[conversationId?.toString() ?: ""] }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /**
     * 工具清单横幅。
     *
     * 为什么单独显示：`tools` 数组与消息列表**并列**，属于请求前缀区的一部分
     * （供应商从第一个 token 起逐字节匹配）。工具增删会直接打断缓存，但本页此前
     * 只渲染消息，工具变化完全不可见——出现「文字一字未变却断缓存」时无从下手。
     *
     * 与上一次对比后给出明确结论：新增/移除/顺序变化都会点名，顺序也高亮
     * （同名工具换位同样会打断前缀匹配）。
     */
    private fun buildToolBanner(
        toolNames: List<String>,
        previousToolNames: List<String>,
    ): String {
        if (toolNames.isEmpty() && previousToolNames.isEmpty()) return ""

        val chips = if (toolNames.isEmpty()) {
            "<span class=\"hint\">（本轮无工具）</span>"
        } else {
            toolNames.joinToString(" ") { name ->
                val isNew = previousToolNames.isNotEmpty() && name !in previousToolNames
                val style = if (isNew) "color:#b45309;font-weight:700;" else ""
                "<code style=\"$style\">${escapeHtml(name)}</code>"
            }
        }

        val verdict = when {
            previousToolNames.isEmpty() && toolNames.isEmpty() -> null
            // 无 → 有：最容易踩的坑，缓存会从头断掉
            previousToolNames.isEmpty() -> "diag-bad" to
                "本轮从「无工具」变为「有工具」——<b>tools 数组进入了请求前缀区，缓存会整段失效</b>。"
            toolNames.isEmpty() -> "diag-warn" to
                "本轮工具全部移除（上次有 ${previousToolNames.size} 个）。"
            toolNames == previousToolNames -> {
                if (toolNames.isNotEmpty()) "diag-ok" to "工具清单与上次一致（${toolNames.size} 个，顺序相同）。" else null
            }
            // 顺序敏感：同名工具换位也算变化
            toolNames.size == previousToolNames.size && toolNames.toSet() == previousToolNames.toSet() ->
                "diag-bad" to
                    "<b>工具名相同但顺序变了</b>——顺序属于前缀，换位同样打断缓存。" +
                        "上次：${previousToolNames.joinToString("、")}；本次：${toolNames.joinToString("、")}。"
            else -> {
                val added = toolNames - previousToolNames.toSet()
                val removed = previousToolNames - toolNames.toSet()
                "diag-warn" to buildString {
                    append("工具清单变化，缓存会从 tools 处断掉。")
                    if (added.isNotEmpty()) append(" 新增：<b>${added.joinToString("、")}</b>；")
                    if (removed.isNotEmpty()) append(" 移除：<b>${removed.joinToString("、")}</b>；")
                    append("（${previousToolNames.size} → ${toolNames.size}）")
                }
            }
        }

        val body = if (verdict == null) {
            "本轮工具：$chips"
        } else {
            "本轮工具：$chips<br>${verdict.second}"
        }
        val cssClass = verdict?.first ?: "diag-info"
        return """
            <div class="diag $cssClass">
              <b>工具（tools 数组 · 前缀区）</b><br>$body
            </div>
        """.trimIndent()
    }

    private fun roleStyle(role: MessageRole): Pair<String, String> = when (role) {
        MessageRole.SYSTEM -> "system" to "#b45309"   // amber-700
        MessageRole.USER -> "user" to "#1d4ed8"       // blue-700
        MessageRole.ASSISTANT -> "assistant" to "#047857" // emerald-700
        else -> "tool" to "#7c3aed"                   // violet-700
    }

    /** 消息级等价比较：角色 + 文本 + 工具调用签名（token 前缀分叉的近似） */
    @Suppress("DEPRECATION")
    private fun messageSignature(message: UIMessage): String = buildString {
        append(message.role.name)
        append('\u0000')
        message.parts.forEach { part ->
            when (part) {
                is UIMessagePart.Text -> {
                    append('T'); append(part.text)
                }
                is UIMessagePart.Tool -> {
                    append('C'); append(part.toolName); append('\u0000'); append(part.input)
                }
                is UIMessagePart.ToolCall -> {
                    append('K'); append(part.toolName); append('\u0000'); append(part.arguments)
                }
                is UIMessagePart.ToolResult -> {
                    append('R'); append(part.toolCallId); append('\u0000')
                    append(part.content.toString())
                }
                is UIMessagePart.ServerTool -> {
                    append('S'); append(part.toolName); append('\u0000')
                    append(part.input?.toString().orEmpty()); append('\u0000')
                    append(part.output?.toString().orEmpty())
                }
                else -> {}
            }
            append('\u0000')
        }
    }

    /**
     * 返回两次请求的公共前缀长度（消息条数），即第一条分叉消息的下标。
     * provider 的 token 级前缀命中不会少于该消息级近似（消息内部分叉只会更早）。
     */
    private fun commonPrefixCount(previous: List<UIMessage>, current: List<UIMessage>): Int {
        val n = minOf(previous.size, current.size)
        for (i in 0 until n) {
            if (messageSignature(previous[i]) != messageSignature(current[i])) return i
        }
        return n
    }

    private fun excerpt(message: UIMessage, maxChars: Int = 160): String {
        val text = fullText(message)
        return if (text.length <= maxChars) text else text.take(maxChars) + "…"
    }

    private fun fullText(message: UIMessage): String =
        message.parts.filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
            .ifBlank { "（无文本内容）" }

    private fun firstDiffIndex(a: String, b: String): Int {
        val n = minOf(a.length, b.length)
        for (i in 0 until n) {
            if (a[i] != b[i]) return i
        }
        return n
    }

    /** 截取首个差异位置附近的窗口，用 ▶ 标出差异点 */
    private fun diffWindow(text: String, diffAt: Int, before: Int = 60, after: Int = 120): String {
        if (text.isBlank()) return "（空）"
        val start = (diffAt - before).coerceAtLeast(0)
        val end = (diffAt + after).coerceAtMost(text.length)
        val segment = text.substring(start, end)
        val pos = (diffAt - start).coerceIn(0, segment.length)
        return (if (start > 0) "…" else "") +
            segment.substring(0, pos) + "▶" + segment.substring(pos) +
            (if (end < text.length) "…" else "")
    }

    /** 分类分叉原因，返回诊断说明（HTML 已转义由调用方处理） */
    private fun diagnoseDivergence(
        previous: List<UIMessage>,
        current: List<UIMessage>,
        common: Int,
    ): DivergenceInfo {
        if (common >= previous.size && current.size >= previous.size) {
            return DivergenceInfo.AppendOnly
        }
        val changed = common < previous.size && common < current.size &&
            previous[common].role == current[common].role
        if (changed) {
            val oldText = fullText(previous[common])
            val newText = fullText(current[common])
            // 消息级不同但旧文本是 newText 的前缀 → token 缓存命中到追加点，只失效追加部分
            if (oldText.isNotBlank() && newText.startsWith(oldText)) {
                return DivergenceInfo.PrefixAppended(
                    index = common,
                    newText = excerpt(current[common]),
                )
            }
            return DivergenceInfo.ContentChanged(
                index = common,
                oldText = fullText(previous[common]),
                newText = fullText(current[common]),
            )
        }
        // 尝试识别"插入/移位"：previous[common] 在 current 中向后挪了 shift 位
        for (shift in 1..8) {
            val idx = common + shift
            if (idx < current.size && messageSignature(previous[common]) == messageSignature(current[idx])) {
                return DivergenceInfo.Inserted(index = common, inserted = shift)
            }
        }
        return DivergenceInfo.Removed(index = common)
    }

    private sealed interface DivergenceInfo {
        /** 纯追加：上次请求的所有消息原样保留，前缀可全额命中（理想状态） */
        data object AppendOnly : DivergenceInfo

        /** 某条消息在末尾追加了内容（如追加式滚动摘要）：token 前缀命中到追加点，只失效追加部分 */
        data class PrefixAppended(val index: Int, val newText: String) : DivergenceInfo

        /** 第 index 条消息内容变化（每次请求都在变的内容落在了前缀区） */
        data class ContentChanged(val index: Int, val oldText: String, val newText: String) : DivergenceInfo

        /** 第 index 条之前插入了 inserted 条新消息（其后全部缓存失效） */
        data class Inserted(val index: Int, val inserted: Int) : DivergenceInfo

        /** 上次的第 index 条消息本次缺失（截断/分支切换等） */
        data class Removed(val index: Int) : DivergenceInfo
    }

    private fun buildDiagnosticBanner(current: List<UIMessage>, previous: List<UIMessage>?): String {
        if (previous == null) {
            return """
                <div class="diag diag-info">
                  <b>前缀分叉诊断</b>：首次请求（无上次快照可比对）。发送下一轮后再次打开本页即可看到分叉位置。
                </div>
            """.trimIndent()
        }

        val common = commonPrefixCount(previous, current)
        val prefixTokens = estimateContextTokens(current.take(common))
        val totalTokens = estimateContextTokens(current)
        val percent = if (totalTokens > 0) (prefixTokens * 100 / totalTokens).coerceIn(0, 100) else 0

        val (cssClass, detail) = when (val info = diagnoseDivergence(previous, current, common)) {
            is DivergenceInfo.AppendOnly -> "diag-ok" to
                "两次请求之间前缀<b>完全稳定（纯追加）</b>，缓存可全额命中 ✅"
            is DivergenceInfo.PrefixAppended -> "diag-warn" to buildString {
                append("前缀在 <b>#${info.index + 1}</b> 条消息处<b>末尾追加了内容</b>：token 缓存命中到追加点，仅追加部分及其后失效（追加式滚动摘要的正常形态）。")
                append("<br><b>新（含旧前缀）：${escapeHtml(info.newText)}</b>")
            }
            is DivergenceInfo.ContentChanged -> "diag-bad" to buildString {
                val role = previous.getOrNull(info.index)?.role?.name?.lowercase() ?: "?"
                append("前缀在 <b>#${info.index + 1}</b> 条（$role）消息处分叉：<b>该消息每次请求内容都在变化</b>，其后的缓存全部失效。")
                val diffAt = firstDiffIndex(info.oldText, info.newText)
                append("<br>首个差异在第 <b>$diffAt</b> 字符（旧 ${info.oldText.length} 字符 / 新 ${info.newText.length} 字符）：")
                append("<br><s style=\"opacity:.7\">旧：${escapeHtml(diffWindow(info.oldText, diffAt))}</s>")
                append("<br><b>新：${escapeHtml(diffWindow(info.newText, diffAt))}</b>")
                append("<br><span class=\"hint\">▶ 标记处即首个差异字符，两侧为该位置的上下文窗口。</span>")
                append("<br><span class=\"hint\">分叉消息为 system 角色时通常是滚动压缩摘要或注入块被重写；为 user/assistant 时请确认该消息是否被编辑/重新生成过。</span>")
                append("<br><span class=\"hint\">常见原因：{{random}}/{{lastUserMessage}} 等每轮变化的宏写在系统提示/角色卡/世界书锚点区；" +
                    "时间提醒或注入块位置固定。把易变内容移到上下文尾部即可恢复缓存。</span>")
            }
            is DivergenceInfo.Inserted -> "diag-warn" to
                "在 <b>#${info.index + 1}</b> 条消息前插入了 <b>${info.inserted}</b> 条新消息（世界书/作者备注/人设 @depth 注入或新触发的 skill），" +
                "其后的缓存全部失效。位置随对话推进而后移，属注入类机制的正常开销"
            is DivergenceInfo.Removed -> "diag-warn" to
                "上次的 <b>#${info.index + 1}</b> 条消息本次缺失（上下文截断/分支切换/编辑历史），其后的缓存全部失效"
        }

        return """
            <div class="diag $cssClass">
              <b>前缀分叉诊断</b>：公共前缀 <b>$common</b> 条消息（约 <b>$prefixTokens</b> / $totalTokens tokens，估算最高命中率 <b>$percent%</b>）
              <br>$detail
            </div>
        """.trimIndent()
    }

    /**
     * 实报 usage 横幅（本仓库补的一节，源仓库的 usage 字段只回填不展示）。
     *
     * 为什么要有：模型账单上「命中 20K tokens」这类数字，只有在页面上映射到消息边界
     * 才能回答「命中的到底是系统提示词、摘要块，还是历史深处」。
     * 生成结束后 [recordUsage] 回填，这里读 [DebugEntry.cumulativeTokens] 定位断点。
     */
    private fun buildUsageBanner(
        promptTokens: Int,
        cachedTokens: Int,
        cumulativeTokens: List<Int>,
    ): String {
        if (promptTokens <= 0 && cachedTokens <= 0) return ""
        val estimatedTotal = cumulativeTokens.lastOrNull() ?: 0
        val percent = if (promptTokens > 0) (cachedTokens * 100 / promptTokens).coerceIn(0, 100) else 0
        val boundary = cumulativeTokens.indexOfFirst { it > cachedTokens }
        val boundaryText = when {
            cachedTokens <= 0 -> "本轮缓存零命中（provider 没回传 cached，或前缀被整段改写）。"
            boundary < 0 -> "命中量已覆盖<b>全部 ${cumulativeTokens.size}</b> 条消息（实报命中 ≥ 本地估算总量）。"
            boundary == 0 -> "命中量还没走完 <b>#1</b> 条消息——断点在第一条消息内部（多半在系统提示词里）。"
            else -> "命中量覆盖到 <b>#$boundary</b> 条消息，断在 <b>#${boundary + 1}</b> 条之前。"
        }
        return """
            <div class="diag diag-info">
              <b>实报 usage（生成结束后回填）</b>：prompt <b>$promptTokens</b> tokens · cached <b>$cachedTokens</b> tokens（<b>$percent%</b>）· 本地估算共约 $estimatedTotal tokens
              <br>$boundaryText
            </div>
        """.trimIndent()
    }

    /**
     * 展示本轮真正下发的工具定义（名字 + 描述）。
     *
     * 必要性：工具描述是一大块提示词（整段工作区文件就塞在那里），
     * 而原来的视图只列工具名，用户无法核对"到底发出去的是什么"。
     * 签名格式沿用 [DebugEntry.currentToolSigs]：`name\0description\0schema`。
     */
    private fun buildToolDefinitions(
        sigs: List<String>,
        previousSigs: List<String>,
    ): String {
        // 没有工具也要说清楚：什么都不显示会让人以为"工具定义丢了"
        if (sigs.isEmpty()) {
            return """
                <div class="tooldefs">
                  <div class="summary">本轮没有下发任何工具（助手没启用工具 / 模型不支持工具调用 / MCP 未连接）</div>
                </div>
            """.trimIndent()
        }
        val previous = previousSigs.toSet()
        val items = sigs.joinToString("") { sig ->
            val parts = sig.split('\u0000')
            val name = parts.getOrNull(0).orEmpty()
            val description = parts.getOrNull(1).orEmpty()
            val changed = previous.isNotEmpty() && sig !in previous
            val mark = if (changed) " · 本轮有变化" else ""
            """
            <details class="tooldef">
              <summary>工具定义 · ${escapeHtml(name)}${mark}（${description.length} 字符）</summary>
              <pre>${escapeHtml(description)}</pre>
            </details>
            """.trimIndent()
        }
        return """
            <div class="tooldefs">
              <div class="summary">本轮下发的工具定义（含描述，属于提示词的一部分）</div>
              $items
            </div>
        """.trimIndent()
    }

    private fun buildHtml(
        messages: List<UIMessage>,
        previous: List<UIMessage>?,
        toolNames: List<String> = emptyList(),
        previousToolNames: List<String> = emptyList(),
        toolSigs: List<String> = emptyList(),
        previousToolSigs: List<String> = emptyList(),
        cumulativeTokens: List<Int> = emptyList(),
        promptTokens: Int = 0,
        cachedTokens: Int = 0,
    ): String {
        val divergence = commonPrefixCount(previous ?: emptyList(), messages).let { common ->
            if (previous == null) messages.size else common
        }
        val body = StringBuilder()
        var totalChars = 0
        messages.forEachIndexed { index, message ->
            val (roleName, roleColor) = roleStyle(message.role)
            val textParts = message.parts.filterIsInstance<UIMessagePart.Text>()
            val reasoningParts = message.parts.filterIsInstance<UIMessagePart.Reasoning>()
            val toolParts = message.parts.filterIsInstance<UIMessagePart.Tool>()
            val content = textParts.joinToString("\n") { it.text }
            totalChars += content.length
            // 分叉点及之后的消息 = 本轮无法命中缓存的部分，红色标记
            val borderStyle = if (previous != null && index >= divergence) {
                "border-left: 3px solid #dc2626;"
            } else {
                "border-left: 3px solid #16a34a;"
            }
            val tokens = cumulativeTokens.getOrNull(index) ?: 0
            body.append(
                """
                <div class="msg" style="$borderStyle">
                  <div class="head" style="color: $roleColor">#${index + 1} · ${roleName.uppercase()}<span class="tok"> · 累计约 $tokens tokens</span></div>
                  ${if (content.isNotBlank()) """<pre class="text">${escapeHtml(content)}</pre>""" else ""}
                  ${
                    reasoningParts.filter { it.reasoning.isNotBlank() }.joinToString("") { r ->
                        """<details class="reasoning"><summary>思考过程</summary><pre>${escapeHtml(r.reasoning)}</pre></details>"""
                    }
                }
                  ${
                    toolParts.joinToString("") { t ->
                        """<details class="tool"><summary>工具调用 · ${escapeHtml(t.toolName)}</summary><pre>${escapeHtml(t.input)}</pre></details>"""
                    }
                }
                </div>
                """.trimIndent()
            )
        }
        val header = """
            <div class="summary">
              共 ${messages.size} 条消息 · 约 $totalChars 字符 · 本地估算约 ${cumulativeTokens.lastOrNull() ?: 0} tokens
            </div>
            ${buildToolBanner(toolNames, previousToolNames)}
            ${buildDiagnosticBanner(messages, previous)}
            ${buildUsageBanner(promptTokens, cachedTokens, cumulativeTokens)}
            ${buildToolDefinitions(toolSigs, previousToolSigs)}
        """.trimIndent()
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
            <meta charset="utf-8">
            <title>Prompt</title>
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              html, body { margin: 0; padding: 0; background: #f8fafc; }
              body { color: #0f172a; font-family: sans-serif; padding: 12px; }
              .summary { color: #475569; font-size: 13px; padding: 8px 4px; }
              .diag { border-radius: 10px; padding: 10px 12px; font-size: 13px; line-height: 1.6; margin-bottom: 12px; }
              .diag-info { background: #eff6ff; border: 1px solid #bfdbfe; color: #1e40af; }
              .diag-ok { background: #f0fdf4; border: 1px solid #bbf7d0; color: #166534; }
              .diag-warn { background: #fffbeb; border: 1px solid #fde68a; color: #92400e; }
              .diag-bad { background: #fef2f2; border: 1px solid #fecaca; color: #991b1b; }
              .diag .hint { opacity: .75; font-size: 12px; }
              .msg { background: #fff; border: 1px solid #e2e8f0; border-radius: 10px; margin-bottom: 10px; overflow: hidden; }
              .head { font-size: 12px; font-weight: 700; letter-spacing: 0.05em; padding: 8px 12px; background: #f1f5f9; }
              .head .tok { color: #64748b; font-weight: 400; letter-spacing: 0; }
              .text { white-space: pre-wrap; word-break: break-word; font-family: inherit; font-size: 13.5px; line-height: 1.55; margin: 0; padding: 10px 12px; }
              pre { white-space: pre-wrap; word-break: break-word; font-family: inherit; font-size: 12.5px; line-height: 1.5; margin: 0; padding: 8px 12px; color: #334155; }
              details { border-top: 1px dashed #e2e8f0; }
              summary { padding: 8px 12px; font-size: 12px; color: #64748b; cursor: pointer; }
              .reasoning pre { color: #64748b; }
              .tool pre { font-family: monospace; }
              #jumpBottom {
                position: fixed; right: 16px; bottom: 16px; z-index: 999;
                width: 46px; height: 46px; border: none; border-radius: 50%;
                background: #0f172a; color: #fff; font-size: 20px; line-height: 46px;
                text-align: center; cursor: pointer; opacity: .3;
                box-shadow: 0 4px 14px rgba(15, 23, 42, .45);
                -webkit-tap-highlight-color: transparent;
              }
              #jumpBottom:active { transform: scale(.92); opacity: .75; }
            </style>
            </head>
            <body>
            $header
            $body
            <button id="jumpBottom" type="button" title="跳到末尾" aria-label="跳到末尾">&#8659;</button>
            <script>
              (function () {
                var btn = document.getElementById('jumpBottom');
                function doc() { return document.scrollingElement || document.documentElement; }
                function atBottom() {
                  var el = doc();
                  return el.scrollTop + window.innerHeight >= el.scrollHeight - 40;
                }
                btn.addEventListener('click', function () {
                  if (atBottom()) {
                    doc().scrollTo({ top: 0, behavior: 'smooth' });
                  } else {
                    doc().scrollTo({ top: doc().scrollHeight, behavior: 'smooth' });
                  }
                });
                window.addEventListener('scroll', function () {
                  btn.innerHTML = atBottom() ? '&#8657;' : '&#8595;';
                  btn.title = atBottom() ? '回到顶部' : '跳到末尾';
                }, { passive: true });
              })();
            </script>
            </body>
            </html>
        """.trimIndent()
        return html
    }
}
