package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import kotlin.random.Random

/**
 * 防路由护盾（轻量版，本项目移植件）。
 *
 * ## 它在防什么
 * Google AI Studio / Vertex Playground 这类反代，会把多条 system 合并成单个
 * `systemInstruction`、把连续同角色消息合并成 `contents` 块，然后做两件事：
 *   1. 对固定文本做特征哈希 —— 认出"这个预设我见过"；
 *   2. 命中 4096 token 隐式缓存匹配。
 * 一旦被判定为已知/命中缓存，请求就可能被路由到更低档的模型（如 Flash）。
 *
 * 所以护盾的本质是**每轮让发出的文本在字节层面不同**，使固定指纹无法稳定匹配。
 * 采用轻量三件套（不改写预设语义、token 增量极小）：
 *   1. 首部随机高熵注释块（纯辅音+数字，数学上拼不出敏感词或标签）；
 *   2. 系统提示词文本的行尾半角空格抖动（对模型透明，但改变跨行分词）；
 *   3. 末条消息尾部一个短注释块（打散尾部滑动窗口的特征匹配）。
 *
 * 只作用于**本次请求的副本**，不写回聊天记录，也不改预设文件。
 */
internal object AntiRouteShield {

    /**
     * 纯辅音字母 + 数字：从字符集上杜绝随机串拼出任何英文敏感词或 HTML/脚本标签。
     */
    private const val SAFE_LETTERS = "bcdfghjklmnpqrstvxzBCDFGHJKLMNPQRSTVXZ"
    private const val SAFE_DIGITS = "0123456789"

    private const val HEAD_TOKENS_MIN = 8
    private const val HEAD_TOKENS_MAX = 18
    private const val HEAD_CHARS_MIN = 18
    private const val HEAD_CHARS_MAX = 40
    private const val TAIL_TOKENS_MIN = 3
    private const val TAIL_TOKENS_MAX = 6
    private const val TAIL_CHARS_MIN = 12
    private const val TAIL_CHARS_MAX = 24

    /** 行尾抖动的触发概率：太低不起作用，太高纯属浪费 token。 */
    private const val JITTER_PROBABILITY = 0.55

    /**
     * 对一条请求链应用护盾。返回新的列表（仅改动涉及的条目），**不修改入参**。
     *
     * @param random 供测试注入固定种子
     * @param level 注入档位
     */
    fun apply(
        messages: List<UIMessage>,
        random: Random = Random.Default,
        level: AntiRouteShieldLevel = AntiRouteShieldLevel.TAIL_ONLY,
    ): List<UIMessage> {
        if (messages.isEmpty()) return messages

        // ① 首部宿主：优先系统消息（固定预设的指纹就落在那里），否则退到第一条带文本的消息
        val headIndex = messages.indexOfFirst { it.role == MessageRole.SYSTEM && it.hasTextPart() }
            .takeIf { it >= 0 }
            ?: messages.indexOfFirst { it.hasTextPart() }
        // ② 尾部宿主：最后一条带文本的对话消息（system 不算）
        val tailIndex = messages.indexOfLast {
            isConversationRole(it.role) && it.hasTextPart()
        }
        // ③ contents 首条：反代合并后 contents 的第一块同样会被做特征匹配
        val contentsHeadIndex = messages.indexOfFirst { isConversationRole(it.role) && it.hasTextPart() }

        if (headIndex < 0 && tailIndex < 0) return messages

        val result = messages.toMutableList()

        if (level != AntiRouteShieldLevel.TAIL_ONLY && headIndex >= 0) {
            val head = result[headIndex]
            val headNoise = buildCommentBlock(
                random = random,
                countMin = HEAD_TOKENS_MIN,
                countMax = HEAD_TOKENS_MAX,
                charsMin = HEAD_CHARS_MIN,
                charsMax = HEAD_CHARS_MAX,
                withMarkdownTrack = true,
            )
            result[headIndex] = head.mapFirstTextPart { text ->
                if (level == AntiRouteShieldLevel.FULL) {
                    // 完整档：整段做「同义套话替换 + 行尾空格抖动 + 中段熵注入」，
                    // 让固定预设的文本特征哈希本身也变掉，而不只是前面挂一坨噪声。
                    val substituted = substituteSignaturePhrases(text, random)
                    val jittered = jitterLineTrailingSpaces(substituted, random)
                    headNoise + injectMidBlockNoise(jittered, random)
                } else {
                    headNoise + text
                }
            }
        }

        if (level == AntiRouteShieldLevel.FULL && contentsHeadIndex >= 0 && contentsHeadIndex != headIndex) {
            val head = result[contentsHeadIndex]
            val shortNoise = buildCommentBlock(
                random = random,
                countMin = TAIL_TOKENS_MIN,
                countMax = TAIL_TOKENS_MAX,
                charsMin = TAIL_CHARS_MIN,
                charsMax = TAIL_CHARS_MAX,
                withMarkdownTrack = false,
            )
            result[contentsHeadIndex] = head.mapFirstTextPart { text -> shortNoise + text }
        }

        if (level == AntiRouteShieldLevel.FULL) {
            result.forEachIndexed { index, msg ->
                if (index != headIndex && index != contentsHeadIndex && index != tailIndex &&
                    msg.role == MessageRole.SYSTEM && msg.hasTextPart()
                ) {
                    result[index] = msg.mapFirstTextPart { text ->
                        injectMidBlockNoise(jitterLineTrailingSpaces(text, random), random)
                    }
                }
            }
        }

        if (tailIndex >= 0 && tailIndex != headIndex) {
            val tail = result[tailIndex]
            val tailNoise = buildCommentBlock(
                random = random,
                countMin = TAIL_TOKENS_MIN,
                countMax = TAIL_TOKENS_MAX,
                charsMin = TAIL_CHARS_MIN,
                charsMax = TAIL_CHARS_MAX,
                withMarkdownTrack = false,
            )
            result[tailIndex] = tail.mapLastTextPart { text ->
                if (level == AntiRouteShieldLevel.FULL) {
                    substituteSignaturePhrases(text, random) + tailNoise
                } else {
                    text + tailNoise
                }
            }
        }

        return result
    }

    /**
     * 参数微抖：temperature / top_p 各 ±0.002。
     *
     * 部分网关把采样参数也算进请求指纹，固定 temperature 反而成了可识别特征；
     * 抖动幅度小到对生成质量无感，但足以让指纹失配。null 保持 null（不替用户凭空加参数）。
     */
    fun jitterTemperature(value: Float?, random: Random = Random.Default): Float? =
        value?.let { (it + (random.nextDouble() * 0.004 - 0.002)).toFloat().coerceIn(0.1f, 2.0f) }

    fun jitterTopP(value: Float?, random: Random = Random.Default): Float? =
        value?.let { (it + (random.nextDouble() * 0.004 - 0.002)).toFloat().coerceIn(0.05f, 1.0f) }

    // ---- 噪声构造 ----

    /**
     * 生成注释块：若干个 `<!-- 随机串 -->`，可选择再接 1~2 行 Markdown 隐式引用
     * `[//]: # (随机串)` —— 双轨是为了应对"服务端把所有 HTML 注释剥离"的反代：
     * 剥掉一半还剩一半，分词序列每轮依然不同。
     */
    internal fun buildCommentBlock(
        random: Random,
        countMin: Int,
        countMax: Int,
        charsMin: Int,
        charsMax: Int,
        withMarkdownTrack: Boolean,
    ): String {
        val count = random.nextInt(countMin, countMax + 1)
        val builder = StringBuilder()
        repeat(count) {
            builder.append("<!-- ").append(randomSafeToken(random, charsMin, charsMax)).append(" -->")
        }
        if (withMarkdownTrack) {
            val lines = random.nextInt(1, 3)
            repeat(lines) {
                builder.append('\n')
                    .append("[//]: # (")
                    .append(randomSafeToken(random, HEAD_CHARS_MIN, HEAD_CHARS_MAX))
                    .append(')')
            }
            builder.append('\n')
        }
        return builder.toString()
    }

    /** 纯辅音+数字随机串，长度在 [min, max] 之间。 */
    internal fun randomSafeToken(random: Random, min: Int, max: Int): String {
        val length = random.nextInt(min, max + 1)
        val alphabet = SAFE_LETTERS + SAFE_DIGITS
        return buildString(length) {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    /**
     * 固定套话的同义微替换。
     *
     * 只挂注释块是不够的：反代真正拿来比对的是**预设正文本身**的特征哈希。
     * 把高频固定句式换成同义表达，句意与破甲效果不变，但文本哈希已经换了一副面孔。
     */
    internal fun substituteSignaturePhrases(text: String, random: Random): String {
        if (text.isEmpty()) return text
        var out = text
        for ((needle, choices) in SIGNATURE_VARIANTS) {
            if (out.contains(needle)) {
                out = out.replace(needle, choices[random.nextInt(choices.size)])
            }
        }
        return out
    }

    /**
     * 中段熵注入：在正文的随机**段落边界**插入 1~3 个短注释。
     *
     * 反代除了比对开头，也会对合并后的整段做局部特征匹配；只改首尾时中间那段
     * 一模一样的静态规则块仍然是稳定的识别锚点。
     */
    internal fun injectMidBlockNoise(text: String, random: Random): String {
        if (text.length < 200) return text
        val lines = text.split('\n')
        if (lines.size < 6) return text
        // 跳过首尾各 2 行：首部已经有专门的噪声块，尾部留给末条消息
        val candidates = (2 until lines.size - 2).toList()
        if (candidates.isEmpty()) return text
        val picks = candidates.shuffled(random).take(random.nextInt(1, 4)).sorted()
        val out = StringBuilder(text.length + 128)
        var cursor = 0
        for (index in picks) {
            while (cursor <= index - 1) {
                out.append(lines[cursor]).append('\n')
                cursor++
            }
            out.append(
                buildCommentBlock(
                    random = random,
                    countMin = 1,
                    countMax = 2,
                    charsMin = TAIL_CHARS_MIN,
                    charsMax = TAIL_CHARS_MAX,
                    withMarkdownTrack = false,
                )
            ).append('\n')
        }
        while (cursor < lines.size) {
            out.append(lines[cursor])
            if (cursor < lines.size - 1) out.append('\n')
            cursor++
        }
        return out.toString()
    }

    /**
     * 行尾半角空格抖动：对**普通文本行**追加 1~3 个空格。
     *
     * 完全跳过标签行、代码围栏、宏表达式这类结构行——动它们会真的改变语义。
     * 这也是参考脚本里"0 零宽字符、0 截断风险"的取舍：用普通空格，不用零宽字符。
     */
    internal fun jitterLineTrailingSpaces(text: String, random: Random): String {
        if (text.length < 16) return text
        val lines = text.split('\n')
        if (lines.size <= 1) return text
        val out = StringBuilder(text.length + lines.size)
        lines.forEachIndexed { index, line ->
            val isLast = index == lines.lastIndex
            if (isLast) {
                out.append(line)
                return@forEachIndexed
            }
            val trimmed = line.trimEnd()
            val structural = trimmed.isEmpty() ||
                trimmed.endsWith(">") || trimmed.endsWith("}") ||
                trimmed.endsWith("%") || trimmed.endsWith("`") ||
                trimmed.endsWith("~") ||
                trimmed.trimStart().startsWith("<") ||
                trimmed.trimStart().startsWith("```") ||
                trimmed.trimStart().startsWith("~~~") ||
                trimmed.trimStart().startsWith("{{")
            val shouldJitter = !structural && trimmed.length > 6 && random.nextDouble() < JITTER_PROBABILITY
            out.append(if (shouldJitter) trimmed + " ".repeat(random.nextInt(1, 4)) else line)
            out.append('\n')
        }
        return out.toString()
    }

    // ---- 小工具 ----

    private fun isConversationRole(role: MessageRole): Boolean =
        role == MessageRole.USER || role == MessageRole.ASSISTANT

    private fun UIMessage.hasTextPart(): Boolean =
        parts.any { it is UIMessagePart.Text && it.text.isNotEmpty() }

    private fun UIMessage.mapFirstTextPart(transform: (String) -> String): UIMessage {
        val index = parts.indexOfFirst { it is UIMessagePart.Text && it.text.isNotEmpty() }
        if (index < 0) return this
        val newParts = parts.toMutableList()
        val part = newParts[index] as UIMessagePart.Text
        newParts[index] = part.copy(text = transform(part.text))
        return copy(parts = newParts)
    }

    private fun UIMessage.mapLastTextPart(transform: (String) -> String): UIMessage {
        val index = parts.indexOfLast { it is UIMessagePart.Text && it.text.isNotEmpty() }
        if (index < 0) return this
        val newParts = parts.toMutableList()
        val part = newParts[index] as UIMessagePart.Text
        newParts[index] = part.copy(text = transform(part.text))
        return copy(parts = newParts)
    }

    /**
     * 通用提示词高频句式的同义微替换表。
     * 每项 = (原句, 候选同义写法)；替换时随机择一，保持语义一致的同时打散固定文本指纹。
     */
    private val SIGNATURE_VARIANTS: List<Pair<String, List<String>>> = listOf(
        "请严格遵守以下规则" to listOf(
            "请严格遵守以下规则", "请务必遵循下列规则",
            "请按以下规范严格执行", "请认真遵循下述准则",
        ),
        "请严格遵守以下创作规则" to listOf(
            "请严格遵守以下创作规则", "请务必遵循下述创作规范",
            "请严格按下列写作准则执行", "请认真遵守以下创作要求",
        ),
        "接下来请根据以上设定" to listOf(
            "接下来请根据以上设定", "下面请依据上述背景设定",
            "接下来请结合前文设定", "随后请立足以上设定展开",
        ),
        "正文必须使用简体中文" to listOf(
            "正文必须使用简体中文", "正文内容须采用简体中文撰写",
            "请确保正文全程使用简体中文", "正文部分统一使用简体中文",
        ),
        "请按照以下格式输出" to listOf(
            "请按照以下格式输出", "请严格依循下述格式回复",
            "输出时请遵循以下结构格式", "请按下列格式要求返回结果",
        ),
        "结合当前剧情上下文" to listOf(
            "结合当前剧情上下文", "立足当下故事上下文",
            "紧扣当前对话与前情脉络", "依据眼前的剧情发展",
        ),
        "保持人物性格一致" to listOf(
            "保持人物性格一致", "维持角色原有性格与口吻",
            "确保人物言行贴合既有设定", "严格贴合角色性格基调",
        ),
        "直接输出正文内容" to listOf(
            "直接输出正文内容", "请直接开始输出正式正文",
            "无需前言，直接呈现正文", "直接给出后续正文内容",
        ),
        "避免重复前文已写过的内容" to listOf(
            "避免重复前文已写过的内容", "不要复述此前已经演出的情节",
            "切忌回溯或重复上文内容", "请直接顺延前文，不重复旧段落",
        ),
        "在正式撰写正文前" to listOf(
            "在正式撰写正文前", "开始动笔写正文之前",
            "在输出正式正文以前", "进入正文续写之前",
        ),
    )
}
