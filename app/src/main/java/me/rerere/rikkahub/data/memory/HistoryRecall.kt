package me.rerere.rikkahub.data.memory

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.BeatPlan
import java.io.File
import kotlin.math.ln

/**
 * 滚动压缩原文召回（纯逻辑，无 Android/网络依赖，全部可单测）。
 *
 * 摘要只保情节脉络——被压缩掉的原文碎片（[user]/[assistant] 前缀的分块）按
 * 语义（余弦，底线=设置页「相似度阈值」，默认25%）+ 词法（jieba 分词 + jieba IDF
 * 加权，词典缺失退化为 CJK 二元组计数）双通道召回，W-RRF 融合排序
 * 取 top-k 注入 `<history_context_recall>`。只在本轮确有前缀被跳过时发生。
 *
 * 语义用**双查询向量**：全查询（用户输入+上一条回复截尾）给场景语境，
 * 纯用户输入给意图。实测教训：全查询里 800 字的上一条回复会把十几个字的
 * 用户意图稀释掉——"教A魔法"召回出来的全是 A 的出场剧情，教魔法的原文反而
 * 过不了底线。语义分取两者 max，意图向量单独把意图相关碎片捞上来。
 *
 * 移植来源：扩展规范 `data/memory/HistoryRecall.kt`（逐条规则见各常量/函数注释里的
 * `源 HistoryRecall.kt:行号`）。
 */

// 分块目标：ST Vector Storage 默认 400 字（原 800 是自定值，社区实测口径 400~768）。
// 源 HistoryRecall.kt:22
const val HISTORY_RECALL_CHUNK_CHARS = 400
// 块间重叠比例（ST "Chunk overlap" 同款）：跨界语义不断裂。源 HistoryRecall.kt:24
const val HISTORY_RECALL_CHUNK_OVERLAP_RATIO = 0.1
// 注入预算三连——用户实测"偏少，加一倍"：10 块 / 同一消息 4 块 / 4000 字符。
// 400 字新块口径下最多 10×400≈4K 字符 ≈3.5K token，占 150K 阈值 ~2.5%，可忽略；
// 同消息 4 块允许连读一条长消息的连续段（块间仅 10% 重叠，读起来是连贯的）。
// 源 HistoryRecall.kt:28-30
const val HISTORY_RECALL_MAX_ITEMS = 10
const val HISTORY_RECALL_MAX_CHARS = 4000
const val HISTORY_RECALL_MAX_PER_MESSAGE = 4
// 语义准入底线：生产取设置页「相似度阈值」(vectorStorageThreshold)——与世界书向量
// 激活共用同一个旋钮（用户要求），其默认 0.25 = ST/vectors-enhanced 社区同款；
// 本常量只作纯逻辑的默认值（与设置默认一致）。词法 dense 门控(0.25)与之同值：
// 设置调低时门控不跟着降，天然给词法通道留一条精度下限。源 HistoryRecall.kt:35
const val HISTORY_RECALL_SEMANTIC_FLOOR = 0.25f
// ── W-RRF 融合参数（小白盒 W-RRF 同款骨架 k=60, dense 1.0 / lexical 0.9）──
// 三通道:语义 D / 意图词法 LI / 全查询词法 LF。意图词法与语义同权(1.0)、高于
// 场景词法(0.9)——"用户意图一票领先"从旧的词法主键平移进融合权重。源 HistoryRecall.kt:39-42
const val HISTORY_RECALL_RRF_K = 60
const val HISTORY_RECALL_RRF_DENSE_WEIGHT = 1.0f
const val HISTORY_RECALL_RRF_INTENT_LEXICAL_WEIGHT = 1.0f
const val HISTORY_RECALL_RRF_BEAT_LEXICAL_WEIGHT = 1.0f
const val HISTORY_RECALL_RRF_FULL_LEXICAL_WEIGHT = 0.9f
// 词法准入 = IDF 加权分下限（jieba IDF 高频词≈2~4、稀有词≈10+；词典未加载时
// IDF=1，退化为"命中数≥2"与旧口径一致）。源 HistoryRecall.kt:45
const val HISTORY_RECALL_IDF_FLOOR = 2.0f
// 词法候选的 dense 门控（小白盒同款）：有向量却语义太远的词法命中丢弃；
// 无向量（换嵌入模型的旧行）放行走纯词法。源 HistoryRecall.kt:48
const val HISTORY_RECALL_LEXICAL_DENSE_GATE = 0.25f
// 实体加成（yuzuki 同款）：碎片命中对话主角名等实体时语义+0.03/个、词法+5/个。
// 源 HistoryRecall.kt:50-51
const val HISTORY_RECALL_ENTITY_DENSE_BONUS = 0.03f
const val HISTORY_RECALL_ENTITY_LEXICAL_BONUS = 5.0f
// rerank 精排池：按融合分取前 N 交给重排模型（小白盒 top20 同量级），排完再走预算。
// 源 HistoryRecall.kt:53
const val HISTORY_RECALL_RERANK_POOL = 20
// BM25 参数（与主流混合检索及社区插件口径一致：k1=1.5 控制词频饱和，b=0.75 控制长度归一化）
const val HISTORY_RECALL_BM25_K1 = 1.5f
const val HISTORY_RECALL_BM25_B = 0.75f
// 至少有 N 个碎片时启用对话内真实文档频率 (df) 计算 BM25 IDF，压低当前小说里泛滥的高频词
const val HISTORY_RECALL_BM25_LOCAL_IDF_MIN_CORPUS = 4
// 至少有 N 个碎片时让长尾专有名词凭对话内稀缺性通过词法准入（防 OOV 角色/招式名因默认 IDF=1 被拒）
const val HISTORY_RECALL_BM25_ADMISSION_MIN_CORPUS = 8
// Embedding 分批限流：单批至多 32 条 / 16K 字符，最多 3 并发（避免 500 块单次直发触发服务商 413/超限）
const val HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS = 32
const val HISTORY_RECALL_EMBED_BATCH_MAX_CHARS = 16_000
const val HISTORY_RECALL_EMBED_BATCH_CONCURRENCY = 3
// 重排指令（Qwen3-Reranker 等指令型交叉编码器可用）
const val HISTORY_RECALL_RERANK_INSTRUCTION =
    "根据当前对话意图和正在进行的剧情目标，判断早期对话片段的相关性，优先选择包含直接相关人物、物品、伏笔、地点或能承接当前意图的片段。"
// 查询前缀：给检索型嵌入模型一句指令引导方向；只给查询加、碎片(库)不加
const val HISTORY_RECALL_QUERY_INSTRUCT = "检索与当前上下文相关的早期对话片段: "
// 首次压缩的存量前缀很大：分轮索引，避免一次几十个嵌入批次阻塞请求。源 HistoryRecall.kt:58
const val HISTORY_RECALL_MAX_INDEX_CHUNKS_PER_TURN = 500
// 查询里拼接的上一条回复的截尾长度：用户输入常是几个字("继续")，
// 单独撑不起语义检索；带上上一条回复的尾部(最贴近当前的语境)补上下文。源 HistoryRecall.kt:61
const val HISTORY_RECALL_QUERY_ASSISTANT_CHARS = 800
// 用户输入短于该值时"占大头"在占比上没有意义，转场景补白分支。源 HistoryRecall.kt:63
const val HISTORY_RECALL_QUERY_SHORT_USER_CHARS = 40
// 极短输入分支的场景补白上限：原 800 砍半——回复只是辅助，不该喧宾夺主。源 HistoryRecall.kt:65
const val HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS = 400
// 注入块标记（已去指纹化改写，避开预设特征词）：insertHistoryRecallAtDepth 按世界书 @D=4 深度插入
const val HISTORY_RECALL_TAG = "recalled_turn_excerpts"

/**
 * 提取当前进行中的章纲/节拍正文，供向量召回与词法检索一并传入查询。
 *
 * 只取当前未完成的活跃项（`!plan.isFinished` 且 `plan.current != null`），
 * 只保留标题与纯净目标正文（经 `baseInjection()` 过滤参考/指导字段，
 * 不含【推进节奏】/【推进强度】等指令壳），避免模版词稀释检索向量与词法权重。
 */
fun buildBeatRecallQuery(plan: BeatPlan?): String {
    if (plan == null || plan.isFinished) return ""
    val current = plan.current ?: return ""
    val title = current.title.trim()
    val body = current.baseInjection().trim()
    return when {
        body.isEmpty() -> title
        title.isEmpty() || body.contains(title) -> body
        else -> "$title：$body"
    }
}

/**
 * 召回查询 = 用户最后一条消息 + 当前进行中的章纲/节拍（可选） + 之前最近的助手回复（截尾）。
 * 源 HistoryRecall.kt:79-98
 *
 * **用户输入必须占大头（≥2/3）**：回复只是辅助语境，截尾 = min(上限, 用户长度/2)。
 * 实测教训：截尾固定 800 字时回复主导查询向量，"教A魔法"召回出来的全是 A 的
 * 出场剧情。极短输入（"继续"级，<[HISTORY_RECALL_QUERY_SHORT_USER_CHARS]）占比
 * 没有意义，走半额场景补白分支——这类输入的意图本身由独立的意图/章纲向量兜着。
 * 没有 user 消息且没有活跃章纲/节拍时返回空串（调用方按无查询处理）。
 *
 * **用户输入与当前章纲/节拍在前**：嵌入模型或精排器若有 token 截断，
 * 截掉的是尾部的场景补白而不是用户意图与当前剧情目标。
 */
fun buildHistoryRecallQuery(
    messages: List<UIMessage>,
    assistantTailChars: Int = HISTORY_RECALL_QUERY_ASSISTANT_CHARS,
    beatQuery: String = "",
): String {
    val cleanBeat = beatQuery.trim()
    val userIndex = messages.indexOfLast { it.role == MessageRole.USER }
    if (userIndex < 0) {
        if (cleanBeat.isEmpty()) return ""
        val fallbackLimit = minOf(assistantTailChars, HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS)
        val fallbackTail = messages
            .lastOrNull { it.role == MessageRole.ASSISTANT }
            ?.toText()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { if (it.length > fallbackLimit) it.takeLast(fallbackLimit) else it }
            .orEmpty()
        return listOf(cleanBeat, fallbackTail).filter { it.isNotBlank() }.joinToString("\n")
    }
    val userText = messages[userIndex].toText().trim()
    val tailLimit = if (userText.length >= HISTORY_RECALL_QUERY_SHORT_USER_CHARS) {
        minOf(assistantTailChars, userText.length / 2)
    } else {
        minOf(assistantTailChars, HISTORY_RECALL_QUERY_SHORT_SCENE_CHARS)
    }
    val assistantText = messages.take(userIndex)
        .lastOrNull { it.role == MessageRole.ASSISTANT }
        ?.toText()?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let { if (it.length > tailLimit) it.takeLast(tailLimit) else it }
        .orEmpty()
    return listOfNotNull(
        userText.takeIf { it.isNotBlank() },
        cleanBeat.takeIf { it.isNotBlank() && it != userText },
        assistantText.takeIf { it.isNotBlank() },
    ).joinToString("\n")
}

/**
 * 意图查询 = 纯用户最后一条消息（不带上一条回复）。源 HistoryRecall.kt:106-110
 *
 * 作为第二条嵌入输入与全查询打进同一次批量调用（零额外往返），供
 * [rankHistoryRecall] 的意图向量用——见文件头"双查询向量"的说明。
 */
fun buildHistoryRecallIntentQuery(messages: List<UIMessage>): String {
    val userIndex = messages.indexOfLast { it.role == MessageRole.USER }
    if (userIndex < 0) return ""
    return messages[userIndex].toText().trim()
}

/**
 * 分块索引的检索查询：最近 N 条非系统消息（`vectorStorageScanDepth`）+ 当前进行中的章纲/节拍（可选）+ 上一条回复截尾。
 * **指令前缀不在这里加**——它属于"嵌入输入"的一步（BGE 类 query/passage 用法，只给查询加、
 * 碎片不加），由 [me.rerere.rikkahub.data.memory.buildHistoryRecallQueryInputs] 统一拼，
 * 保证"预览里的查询"和"真正嵌进去的字符串"是同一段文字。
 *
 * 源对应物：源仓库的查询构造分两步——`ChatService.kt:1736` 用
 * [buildHistoryRecallQuery]（=最后一条 user + 上一条 assistant 截尾）当查询，
 * `HistoryFragmentService.kt:148` 给查询（且只给查询）加 [HISTORY_RECALL_QUERY_INSTRUCT]；
 * 本仓库的入参是"整轮消息"，所以这里先按 `scanDepth` 裁出扫描窗口再套同一套拼接规则
 * （见 [buildHistoryRecallScanWindow]）。
 */
fun buildHistoryRecallQueryFromScanWindow(
    messages: List<UIMessage>,
    scanDepth: Int,
    beatQuery: String = "",
): String = buildHistoryRecallQuery(
    messages = buildHistoryRecallScanWindow(messages, scanDepth),
    beatQuery = beatQuery,
)

/**
 * 扫描窗口：从末尾往前取 [scanDepth] 条非系统消息（保持原顺序）。源 HistoryRecall.kt 的
 * 对应行为在 `PromptInjectionTransformer.kt:186` 的 `.takeLast(settings.vectorStorageScanDepth)`；
 * 这里按召回场景实现同一口径（系统消息不进窗口，工具消息保留原位置）。
 */
fun buildHistoryRecallScanWindow(messages: List<UIMessage>, scanDepth: Int): List<UIMessage> {
    val depth = scanDepth.coerceAtLeast(1)
    val nonSystem = messages.filter { it.role != MessageRole.SYSTEM }
    if (nonSystem.size <= depth) return nonSystem
    return nonSystem.takeLast(depth)
}

/** 召回候选（与 DB 实体解耦便于测试）。content 含 "[user] "/"[assistant] " 前缀。源 HistoryRecall.kt:113 */
data class HistoryFragmentCandidate(
    val id: Long,
    val messageId: String,
    val seq: Int,
    val content: String,
    val embedding: FloatArray? = null,
)

/**
 * 按 SillyTavern Vector Storage 的分块规则切分。源 HistoryRecall.kt:129-155
 * - 边界优先级 段落(空行) > 换行 > 空格（空格边界保证拉丁词不被切半），
 *   窗口内找不到"过半位置"的合适边界才按长度硬切；
 * - 相邻块共享约 [HISTORY_RECALL_CHUNK_OVERLAP_RATIO]×上限 的重叠文本
 *   （跨界长句两边都能拿全语义）；
 * - 原文除重叠外不丢，块长恒 ≤ maxChars，无空块。
 */
fun chunkMessageText(text: String, maxChars: Int = HISTORY_RECALL_CHUNK_CHARS): List<String> {
    val normalized = text.replace("\r\n", "\n")
    if (normalized.isBlank()) return emptyList()
    val overlap = (maxChars * HISTORY_RECALL_CHUNK_OVERLAP_RATIO).toInt().coerceAtMost(maxChars - 1)
    // 边界至少要落在窗口过半处，否则宁可硬切，避免切出病态小块
    val minBoundary = maxChars / 2
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < normalized.length) {
        val hardEnd = (start + maxChars).coerceAtMost(normalized.length)
        var end = hardEnd
        if (hardEnd < normalized.length) {
            fun boundary(marker: String, markerLen: Int): Int {
                val index = normalized.lastIndexOf(marker, hardEnd - markerLen)
                val candidate = index + markerLen
                return if (index >= 0 && candidate - start >= minBoundary) candidate else -1
            }
            end = sequenceOf(boundary("\n\n", 2), boundary("\n", 1), boundary(" ", 1))
                .firstOrNull { it > 0 } ?: hardEnd
        }
        chunks += normalized.substring(start, end)
        if (end >= normalized.length) break
        // 重叠回退：下一块从上一块结尾前 overlap 处开始；progress 由 start+1 保证
        start = (end - overlap).coerceAtLeast(start + 1)
    }
    return chunks
}

fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    if (a.isEmpty() || a.size != b.size) return 0f
    var dot = 0.0
    var na = 0.0
    var nb = 0.0
    for (i in a.indices) {
        dot += a[i].toDouble() * b[i]
        na += a[i].toDouble() * a[i]
        nb += b[i].toDouble() * b[i]
    }
    if (na <= 0.0 || nb <= 0.0) return 0f
    return (dot / (Math.sqrt(na) * Math.sqrt(nb))).toFloat().coerceIn(-1f, 1f)
}

data class EmbeddingBatch(
    val startIndex: Int,
    val inputs: List<String>,
)

/**
 * 将一批待嵌入文本按「最大条数 + 最大字符预算」拆分成小批，保留全局起始偏移。
 * 防止首次滚动压缩积攒数百块时一次性发出触发服务商条数或 token 上限报错。
 */
fun planEmbeddingBatches(
    inputs: List<String>,
    maxItemsPerBatch: Int = HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS,
    maxCharsPerBatch: Int = HISTORY_RECALL_EMBED_BATCH_MAX_CHARS,
): List<EmbeddingBatch> {
    if (inputs.isEmpty()) return emptyList()
    val maxItems = maxItemsPerBatch.coerceAtLeast(1)
    val maxChars = maxCharsPerBatch.coerceAtLeast(1)
    val batches = mutableListOf<EmbeddingBatch>()
    var currentStart = 0
    val current = mutableListOf<String>()
    var currentChars = 0

    for (index in inputs.indices) {
        val text = inputs[index]
        if (current.isNotEmpty() && (current.size >= maxItems || currentChars + text.length > maxChars)) {
            batches += EmbeddingBatch(currentStart, current.toList())
            current.clear()
            currentStart = index
            currentChars = 0
        }
        current += text
        currentChars += text.length
    }
    if (current.isNotEmpty()) {
        batches += EmbeddingBatch(currentStart, current.toList())
    }
    return batches
}

private val CJK_WORD_FALLBACK = Regex("[a-z0-9]{2,}")

/**
 * 提取保留重复词频的词法序列：小写拉丁词（≥2 字符）+ CJK 连续串的二元组。
 * 供 BM25 词频统计与去重集合共用，避免逻辑重复。
 */
internal fun lexicalTerms(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val terms = mutableListOf<String>()
    val lower = text.lowercase()
    CJK_WORD_FALLBACK.findAll(lower).forEach { terms += it.value }
    val cjk = StringBuilder()
    fun flushCjk() {
        if (cjk.length >= 2) {
            for (i in 0 until cjk.length - 1) terms += cjk.substring(i, i + 2)
        } else if (cjk.length == 1) {
            terms += cjk.toString()
        }
        cjk.clear()
    }
    for (ch in lower) {
        if (ch in '一'..'鿿' || ch in '㐀'..'䶿') {
            cjk.append(ch)
        } else {
            flushCjk()
        }
    }
    flushCjk()
    return terms
}

/** 词法 token（去重集合）：复用 [lexicalTerms]。源 HistoryRecall.kt:172-194 */
internal fun lexicalTokens(text: String): Set<String> = lexicalTerms(text).toSet()

internal val DEFAULT_LEXICAL_TOKENIZER: (String) -> Set<String> = ::lexicalTokens

/** 词法命中数：查询 token 落在内容里的个数（≥2 才算命中，防单字噪音）。源 HistoryRecall.kt:197-203 */
internal fun historyLexicalMatches(query: String, content: String): Int {
    if (query.isBlank() || content.isBlank()) return 0
    val queryTokens = lexicalTokens(query)
    if (queryTokens.isEmpty()) return 0
    val contentTokens = lexicalTokens(content)
    return queryTokens.count { it in contentTokens }
}

/**
 * jieba IDF 词典（app 上下文无关，文件 IO）：`idf.utf8` 每行 `词 权重`。
 * 由 `AppDatabaseFactory` / `DataSourceModule` 在词典解压后加载一次；
 * 未加载（或词不在表里）返回 1.0——词法分退化为"命中数"，与旧口径一致。
 * 源 HistoryRecall.kt:210-240
 */
object IdfDictionary {
    private const val OOV_WEIGHT = 1.0f

    @Volatile
    private var table: Map<String, Float>? = null

    fun ensureLoaded(dictDir: File) {
        if (table != null) return
        synchronized(this) {
            if (table != null) return
            val file = File(dictDir, "idf.utf8")
            if (!file.exists()) return
            runCatching {
                val map = HashMap<String, Float>(1 shl 16)
                file.forEachLine(Charsets.UTF_8) { line ->
                    val split = line.lastIndexOf(' ')
                    if (split > 0) {
                        val word = line.substring(0, split)
                        val weight = line.substring(split + 1).toFloatOrNull()
                        if (weight != null) map[word] = weight
                    }
                }
                table = map
            }.onFailure {
                // 词法退化为二元组计数，召回仍可用
            }
        }
    }

    fun weight(token: String): Float = table?.get(token) ?: OOV_WEIGHT
}

data class HistoryBm25Document(
    val fragmentId: Long,
    val termFreqs: Map<String, Int>,
    val length: Int,
)

data class HistoryBm25Corpus(
    val documentsById: Map<Long, HistoryBm25Document>,
    val docFreq: Map<String, Int>,
    val avgDocLength: Float,
    val docCount: Int,
)

/**
 * 构建当前对话片段集的 BM25 语料统计（文档频率 df + 词频 tf + 平均长度 avgdl）。
 * 语料不变时可由服务层按指纹 LRU 缓存复用。
 */
fun buildHistoryBm25Corpus(
    fragments: List<HistoryFragmentCandidate>,
    tokenizeTerms: (String) -> List<String> = ::lexicalTerms,
): HistoryBm25Corpus {
    val docFreq = HashMap<String, Int>()
    val docsById = HashMap<Long, HistoryBm25Document>(fragments.size)
    var totalLength = 0L

    for (fragment in fragments) {
        val terms = tokenizeTerms(fragment.content)
        val freqs = HashMap<String, Int>()
        for (term in terms) {
            freqs[term] = (freqs[term] ?: 0) + 1
        }
        for (uniqueTerm in freqs.keys) {
            docFreq[uniqueTerm] = (docFreq[uniqueTerm] ?: 0) + 1
        }
        val doc = HistoryBm25Document(
            fragmentId = fragment.id,
            termFreqs = freqs,
            length = terms.size,
        )
        docsById[fragment.id] = doc
        totalLength += terms.size
    }

    val avg = if (fragments.isNotEmpty()) totalLength.toFloat() / fragments.size else 0f
    return HistoryBm25Corpus(
        documentsById = docsById,
        docFreq = docFreq,
        avgDocLength = avg,
        docCount = fragments.size,
    )
}

internal fun scoreBm25(
    queryTokens: Set<String>,
    document: HistoryBm25Document,
    corpus: HistoryBm25Corpus,
    fallbackIdf: (String) -> Float,
): Float {
    if (queryTokens.isEmpty() || corpus.docCount == 0 || document.length == 0) return 0f
    val avgdl = corpus.avgDocLength.coerceAtLeast(1f).toDouble()
    val useCorpusIdf = corpus.docCount >= HISTORY_RECALL_BM25_LOCAL_IDF_MIN_CORPUS
    val docLenRatio = document.length.toDouble() / avgdl
    val lengthNorm = 1.0 - HISTORY_RECALL_BM25_B + HISTORY_RECALL_BM25_B * docLenRatio
    var score = 0.0
    for (token in queryTokens) {
        val tf = document.termFreqs[token] ?: 0
        if (tf <= 0) continue
        val weight = if (useCorpusIdf) {
            val df = corpus.docFreq[token] ?: 0
            ln(1.0 + (corpus.docCount - df + 0.5) / (df + 0.5))
        } else {
            fallbackIdf(token).toDouble()
        }
        score += weight * ((tf * (HISTORY_RECALL_BM25_K1 + 1.0)) / (tf + HISTORY_RECALL_BM25_K1 * lengthNorm))
    }
    return score.toFloat()
}

/**
 * 融合排序（W-RRF 方案的骨架）——返回**未做预算**的候选序列。源 HistoryRecall.kt:258-341
 *
 * 各通道各自按分降序排位，再做加权倒数排名融合（k=60）：
 * - **D（语义）**：max(场景余弦, 意图余弦, 章纲/节拍余弦) + 实体加成，≥[semanticFloor] 才入道
 * - **LI（意图词法）**：意图查询的 BM25 分；须先过全查询词法准入
 * - **LB（章纲/节拍词法）**：当前进行中的章纲/节拍的 BM25 分；须先过全查询词法准入，避免被上文截尾淹没
 * - **LF（全查询词法）**：查询命中的 IDF 和 ≥ [HISTORY_RECALL_IDF_FLOOR] 准入（支持对话内稀有实体直通），
 *   通道内使用 BM25（对话内 df + TF 饱和 + 长度归一化）+ 实体加成排序；
 *   有向量时还须过 dense 门控（[HISTORY_RECALL_LEXICAL_DENSE_GATE]），无向量放行
 *
 * 融合分 = 1.0/(60+rankD) + 1.0/(60+rankLI) + 1.0/(60+rankLB) + 0.9/(60+rankLF)，缺通道不计。
 * 意图/章纲通道与语义同权、高于场景词法——"当前目标一票领先"从旧的词法主键平移进权重。
 * 生产路径在排序与预算之间插入可选 rerank 精排（见 HistoryFragmentService）；
 * 调用方最终按原文时间序还原。[tokenize]/[tokenizeTerms]/[idf] 可注入（生产：jieba SQL + IDF 词典，
 * 测试：CJK 二元组 + IDF=1）。
 */
fun rankHistoryRecall(
    query: String,
    queryEmbedding: FloatArray?,
    fragments: List<HistoryFragmentCandidate>,
    semanticFloor: Float = HISTORY_RECALL_SEMANTIC_FLOOR,
    intentQuery: String = "",
    intentEmbedding: FloatArray? = null,
    entities: List<String> = emptyList(),
    tokenize: (String) -> Set<String> = DEFAULT_LEXICAL_TOKENIZER,
    idf: (String) -> Float = { IdfDictionary.weight(it) },
    beatQuery: String = "",
    beatEmbedding: FloatArray? = null,
    tokenizeTerms: ((String) -> List<String>)? = null,
    precomputedCorpus: HistoryBm25Corpus? = null,
): List<HistoryFragmentCandidate> {
    if (fragments.isEmpty() || (query.isBlank() && beatQuery.isBlank())) return emptyList()

    val effectiveTermTokenizer: (String) -> List<String> = tokenizeTerms
        ?: if (tokenize === DEFAULT_LEXICAL_TOKENIZER) ::lexicalTerms else { text -> tokenize(text).toList() }
    val corpus = precomputedCorpus ?: buildHistoryBm25Corpus(fragments, effectiveTermTokenizer)

    val queryTokens = if (query.isBlank()) emptySet() else tokenize(query)
    val intentTokens = if (intentQuery.isBlank()) emptySet() else tokenize(intentQuery)
    val beatTokens = if (beatQuery.isBlank()) emptySet() else tokenize(beatQuery)
    val allQueryTokens = queryTokens + beatTokens
    val entityNames = entities.map(String::trim).filter { it.length >= 2 }

    fun admissionWeight(token: String): Float {
        val globalWeight = idf(token)
        if (corpus.docCount >= HISTORY_RECALL_BM25_ADMISSION_MIN_CORPUS && token.length >= 2) {
            val df = corpus.docFreq[token] ?: 0
            val localWeight = ln(1.0 + (corpus.docCount - df + 0.5) / (df + 0.5)).toFloat()
            return maxOf(globalWeight, localWeight)
        }
        return globalWeight
    }

    data class FragmentScore(
        val fragment: HistoryFragmentCandidate,
        val dense: Float?,
        val baseIdf: Float,
        val fullBm25: Float,
        val intentBm25: Float,
        val beatBm25: Float,
    )

    val scored = fragments.map { f ->
        val vec = f.embedding
        val scene = if (vec != null && queryEmbedding != null) cosineSimilarity(queryEmbedding, vec) else null
        val intent = if (vec != null && intentEmbedding != null) cosineSimilarity(intentEmbedding, vec) else null
        val beat = if (vec != null && beatEmbedding != null) cosineSimilarity(beatEmbedding, vec) else null
        val entityHits = if (entityNames.isEmpty()) 0
        else entityNames.count { f.content.contains(it, ignoreCase = true) }
        val dense = listOfNotNull(scene, intent, beat).maxOrNull()
            ?.plus(HISTORY_RECALL_ENTITY_DENSE_BONUS * entityHits)
        val doc = corpus.documentsById[f.id] ?: HistoryBm25Document(f.id, emptyMap(), 0)
        val contentTokens = doc.termFreqs.keys
        // 准入只认查询命中的 IDF（baseIdf）；实体加成只进排序分——否则"只含主角名、
        // 与查询零重叠"的碎片会靠 +5 直接过 2.0 的准入线，塞进无关候选
        val baseIdf = allQueryTokens
            .sumOf { t -> if (t in contentTokens) admissionWeight(t).toDouble() else 0.0 }
            .toFloat()
        val fullBm25 = scoreBm25(allQueryTokens, doc, corpus, idf) +
            HISTORY_RECALL_ENTITY_LEXICAL_BONUS * entityHits
        val intentBm25 = scoreBm25(intentTokens, doc, corpus, idf)
        val beatBm25 = scoreBm25(beatTokens, doc, corpus, idf)
        FragmentScore(f, dense, baseIdf, fullBm25, intentBm25, beatBm25)
    }

    // 语义通道：实体加成后的 max 余弦过底线才入道
    val denseRank = scored
        .filter { it.dense != null && it.dense >= semanticFloor }
        .sortedByDescending { it.dense }
        .mapIndexed { index, s -> s.fragment.id to index + 1 }
        .toMap()
    // 词法准入：查询命中的 IDF 分过底线（实体加成不参与准入，只进排序）；
    // 有向量的再过 dense 门控，无向量（换模型旧行）放行
    val lexicalQualified = scored.filter {
        it.baseIdf >= HISTORY_RECALL_IDF_FLOOR &&
            (it.dense == null || it.dense >= HISTORY_RECALL_LEXICAL_DENSE_GATE)
    }
    val intentLexRank = lexicalQualified
        .filter { it.intentBm25 > 0f }
        .sortedByDescending { it.intentBm25 }
        .mapIndexed { index, s -> s.fragment.id to index + 1 }
        .toMap()
    val beatLexRank = lexicalQualified
        .filter { it.beatBm25 > 0f }
        .sortedByDescending { it.beatBm25 }
        .mapIndexed { index, s -> s.fragment.id to index + 1 }
        .toMap()
    val fullLexRank = lexicalQualified
        .sortedByDescending { it.fullBm25 }
        .mapIndexed { index, s -> s.fragment.id to index + 1 }
        .toMap()

    // W-RRF 融合：缺通道不计分
    val fused = scored.mapNotNull { s ->
        var score = 0f
        denseRank[s.fragment.id]?.let {
            score += HISTORY_RECALL_RRF_DENSE_WEIGHT / (HISTORY_RECALL_RRF_K + it)
        }
        intentLexRank[s.fragment.id]?.let {
            score += HISTORY_RECALL_RRF_INTENT_LEXICAL_WEIGHT / (HISTORY_RECALL_RRF_K + it)
        }
        beatLexRank[s.fragment.id]?.let {
            score += HISTORY_RECALL_RRF_BEAT_LEXICAL_WEIGHT / (HISTORY_RECALL_RRF_K + it)
        }
        fullLexRank[s.fragment.id]?.let {
            score += HISTORY_RECALL_RRF_FULL_LEXICAL_WEIGHT / (HISTORY_RECALL_RRF_K + it)
        }
        if (score > 0f) s.fragment to score else null
    }.sortedByDescending { it.second }.map { it.first }
    return fused
}

/**
 * 预算三连：每消息≤4 / 总数≤10 / 总长≤4000字符。源 HistoryRecall.kt:347-367
 * 稳定排序，同分（或 rerank 后）保持传入顺序。
 */
fun applyRecallBudgets(
    candidates: List<HistoryFragmentCandidate>,
    maxItems: Int = HISTORY_RECALL_MAX_ITEMS,
    maxChars: Int = HISTORY_RECALL_MAX_CHARS,
    maxPerMessage: Int = HISTORY_RECALL_MAX_PER_MESSAGE,
): List<HistoryFragmentCandidate> {
    val selected = mutableListOf<HistoryFragmentCandidate>()
    val perMessage = mutableMapOf<String, Int>()
    var chars = 0
    for (candidate in candidates) {
        if (selected.size >= maxItems) break
        val count = perMessage.getOrDefault(candidate.messageId, 0)
        if (count >= maxPerMessage) continue
        val cost = candidate.content.length + 1
        if (selected.isNotEmpty() && chars + cost > maxChars) continue
        selected += candidate
        perMessage[candidate.messageId] = count + 1
        chars += cost
    }
    return selected
}

/** 组合入口（默认/测试路径）：融合排序 → 预算。生产路径在中间插入 rerank 精排。源 HistoryRecall.kt:370-398 */
fun selectHistoryRecall(
    query: String,
    queryEmbedding: FloatArray?,
    fragments: List<HistoryFragmentCandidate>,
    maxItems: Int = HISTORY_RECALL_MAX_ITEMS,
    maxChars: Int = HISTORY_RECALL_MAX_CHARS,
    maxPerMessage: Int = HISTORY_RECALL_MAX_PER_MESSAGE,
    semanticFloor: Float = HISTORY_RECALL_SEMANTIC_FLOOR,
    intentQuery: String = "",
    intentEmbedding: FloatArray? = null,
    entities: List<String> = emptyList(),
    tokenize: (String) -> Set<String> = DEFAULT_LEXICAL_TOKENIZER,
    idf: (String) -> Float = { IdfDictionary.weight(it) },
    beatQuery: String = "",
    beatEmbedding: FloatArray? = null,
    tokenizeTerms: ((String) -> List<String>)? = null,
    precomputedCorpus: HistoryBm25Corpus? = null,
): List<HistoryFragmentCandidate> = applyRecallBudgets(
    candidates = rankHistoryRecall(
        query = query,
        queryEmbedding = queryEmbedding,
        fragments = fragments,
        semanticFloor = semanticFloor,
        intentQuery = intentQuery,
        intentEmbedding = intentEmbedding,
        entities = entities,
        tokenize = tokenize,
        idf = idf,
        beatQuery = beatQuery,
        beatEmbedding = beatEmbedding,
        tokenizeTerms = tokenizeTerms,
        precomputedCorpus = precomputedCorpus,
    ),
    maxItems = maxItems,
    maxChars = maxChars,
    maxPerMessage = maxPerMessage,
)

/** 注入块正文：每行一个片段，空列表返回空串（调用方不注入）。源 HistoryRecall.kt:401-402 */
fun buildHistoryRecallBlock(items: List<HistoryFragmentCandidate>): String =
    items.joinToString("\n") { "- " + it.content.trim() }

/**
 * 注入块的完整形状（含标记与说明）：源仓库在 `GenerationLoop.kt:1085` 拼
 * `<history_context_recall>` 包裹 [buildHistoryRecallBlock] 的正文，这里等价地收成一个函数，
 * 好让注入点（insertHistoryRecallAtDepth，世界书 @D=4 深度插入）只拿一段成品文本。
 */
fun buildHistoryRecallInjectionBlock(items: List<HistoryFragmentCandidate>): String {
    if (items.isEmpty()) return ""
    return buildString {
        append("<$HISTORY_RECALL_TAG>")
        appendLine()
        appendLine("【前文检索到的原始轮次片段｜按时间先后排列，属于逐字摘录而非概括，可直接核对或引用】")
        appendLine()
        append(buildHistoryRecallBlock(items))
        appendLine()
        append("</$HISTORY_RECALL_TAG>")
    }
}

/**
 * 召回结果按原文时间序还原（vectors-enhanced/ST 同款）：相关度只用来**选**，
 * 不用来**排**——注入的剧情原文按消息顺序+分块序排列，读起来是连贯剧情，
 * 而不是被相关度打乱的乱跳引用。[messageOrder] = messageId → 消息时间序号。源 HistoryRecall.kt:409-414
 */
fun sortByOriginalOrder(
    items: List<HistoryFragmentCandidate>,
    messageOrder: Map<String, Int>,
): List<HistoryFragmentCandidate> = items.sortedWith(
    compareBy({ messageOrder[it.messageId] ?: Int.MAX_VALUE }, { it.seq })
)
