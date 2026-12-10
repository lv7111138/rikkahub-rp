package me.rerere.rikkahub.data.memory

import android.util.Log
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.RerankGenerationParams
import me.rerere.ai.provider.RerankGenerationResult
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.context.RollingDiagnostics
import me.rerere.rikkahub.data.ai.resolveEmbeddingModel
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.HistoryFragmentEntity
import me.rerere.rikkahub.data.repository.HistoryFragmentRepository
import me.rerere.rikkahub.data.repository.toEmbeddingBlob
import me.rerere.rikkahub.data.repository.toEmbeddingVector
import java.security.MessageDigest
import kotlin.uuid.Uuid

private const val TAG = "HistoryRecall"

/**
 * 嵌入 / 精排的调用面（源仓库直接拿 `ProviderManager` 调，这里抽一层是为了让
 * "没有嵌入模型就不召回""rerank 失败自动降级"能在纯 JVM 单测里断言——两类 provider
 * 调用都不需要 Android Context）。
 */
interface HistoryRecallGateway {
    /** 一次批量嵌入；未实现的 provider / 网络失败一律返回 null（调用方降级为纯词法） */
    suspend fun embed(
        providerSetting: ProviderSetting,
        model: Model,
        inputs: List<String>,
    ): List<List<Float>>?

    /** 交叉编码精排；未配置 / 失败返回 null（调用方保持融合排序） */
    suspend fun rerank(
        providerSetting: ProviderSetting,
        model: Model,
        query: String,
        documents: List<String>,
        instruction: String? = null,
    ): List<RerankGenerationResult.RerankItem>?
}

/**
 * 生产实现：走 [ProviderManager]（源 `HistoryFragmentService.kt:156` / `:265` 的那两次调用）。
 *
 * 嵌入参数照抄源仓库：模型、输入、该模型自带的自定义头/自定义体；
 * 查询侧与碎片侧的输入由调用方拼好（查询加检索指令前缀、碎片不加）。
 */
class ProviderManagerHistoryRecallGateway(
    private val providerManager: ProviderManager,
) : HistoryRecallGateway {
    override suspend fun embed(
        providerSetting: ProviderSetting,
        model: Model,
        inputs: List<String>,
    ): List<List<Float>>? = runCatching {
        providerManager.getProviderByType(providerSetting).generateEmbedding(
            providerSetting = providerSetting,
            params = EmbeddingGenerationParams(
                model = model,
                input = inputs,
                customHeaders = model.customHeaders,
                customBody = model.customBodies,
            ),
        ).embeddings
    }.onFailure {
        Log.w(TAG, "embed failed (${inputs.size} inputs); lexical fallback", it)
    }.getOrNull()

    override suspend fun rerank(
        providerSetting: ProviderSetting,
        model: Model,
        query: String,
        documents: List<String>,
        instruction: String?,
    ): List<RerankGenerationResult.RerankItem>? = runCatching {
        providerManager.getProviderByType(providerSetting).generateRerank(
            providerSetting = providerSetting,
            params = RerankGenerationParams(
                model = model.modelId,
                query = query,
                documents = documents,
                topN = documents.size,
                instruction = instruction,
                customHeaders = model.customHeaders,
                customBody = model.customBodies,
            ),
        ).results
    }.onFailure {
        Log.w(TAG, "rerank failed; keeping fused order", it)
    }.getOrNull()
}

/**
 * 滚动压缩原文召回服务：增量给"被跳过的前缀消息"建碎片索引（分块+嵌入），
 * 生成前用当前查询本地召回片段（语义底线=设置页「相似度阈值」+ 词法兜底 + W-RRF 融合）。
 *
 * 移植来源：扩展规范 `data/memory/HistoryFragmentService.kt`（规则/常量见 `HistoryRecall.kt`）。
 * 与源仓库的结构差异只有两处（都不改规则）：
 * 1. DAO 外面包了一层 `HistoryFragmentRepository`（源仓库直接调 DAO），给 DI 与单测留缝；
 * 2. 嵌入/精排调用走 [HistoryRecallGateway]（源仓库直接调 `ProviderManager`）。
 *
 * 设计约束（照抄源仓库）：
 * - 每轮开销 = 至多一次嵌入调用（免费嵌入模型，亚秒级）；不走工具往返；
 * - 只在本轮确有前缀被跳过时工作；
 * - 与记忆系统完全独立：不受 enableMemory 开关影响；
 * - **本仓库不做本地哈希向量兜底**（用户明确要求）：解析不到可用的嵌入模型就直接不召回，
 *   只记一条日志。源仓库的 `/v1/embeddings` 兼容实现保留在同一 gateway 里。
 */
class HistoryFragmentService(
    private val repository: HistoryFragmentRepository,
    private val gateway: HistoryRecallGateway,
    /**
     * jieba 分词入口：生产由 [createJiebaTokenizer] / [createJiebaTermTokenizer]（SQLite `jieba()`）提供，
     * 返回 null / 空集表示不可用，调用方降级为 CJK 二元组（源 `HistoryFragmentService.kt:61-79`）。
     * 与源仓库一样是阻塞调用（SQLite 查询），服务本身跑在 IO 协程里。
     */
    private val jiebaTokenizer: (String) -> Set<String>? = { null },
    private val jiebaTermTokenizer: ((String) -> List<String>?)? = null,
) {

    // 召回复用缓存（小白盒 recall-reuse 同款，源 `HistoryFragmentService.kt:42-45`）：
    // key = 对话+嵌入模型+rerank 模型+三查询+被跳过集合内容指纹。重新生成/续写时这些全没变 →
    // 直接复用上次召回块，省嵌入+精排；新 user 消息/分支切换/编辑旧消息/换模型都会改变 key 自然失效。
    private val recallReuseCache = object : LinkedHashMap<String, String>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > 8
    }

    // jieba 分词词序缓存（保留重复词频，供 BM25 与 Set 去重共用）：最多缓存 512 段文本
    private val termCache = object : LinkedHashMap<String, List<String>>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>): Boolean =
            size > 512
    }

    // 对话内 BM25 语料缓存（参考社区插件 T10 思路）：碎片集未变化时复用 df / avgdl，最多留 4 个对话
    private val bm25CorpusCache = object : LinkedHashMap<String, HistoryBm25Corpus>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, HistoryBm25Corpus>): Boolean =
            size > 4
    }

    private fun tokenizeTermsForRecall(text: String): List<String> {
        synchronized(termCache) { termCache[text] }?.let { return it }
        val terms = runJiebaOrFallback(text)
        synchronized(termCache) { termCache[text] = terms }
        return terms
    }

    private fun tokenizeForRecall(text: String): Set<String> = tokenizeTermsForRecall(text).toSet()

    private fun runJiebaOrFallback(text: String): List<String> {
        val separatedTerms = jiebaTermTokenizer?.let { tokenizer ->
            runCatching { tokenizer(text) }.getOrNull()
        }
        if (separatedTerms != null && (separatedTerms.isNotEmpty() || text.isBlank())) {
            return separatedTerms
        }
        val separatedSet = runCatching { jiebaTokenizer(text) }.getOrNull()
        if (separatedSet != null && (separatedSet.isNotEmpty() || text.isBlank())) {
            return separatedSet.toList()
        }
        return lexicalTerms(text)
    }

    private fun getOrBuildBm25Corpus(
        conversationId: String,
        fragments: List<HistoryFragmentCandidate>,
    ): HistoryBm25Corpus {
        val key = buildString {
            append(conversationId).append('|').append(fragments.size).append('|')
            fragments.forEach { append(it.id).append(':').append(it.content.length).append(':') }
            // 带上碎片 id 与内容哈希前缀，任何替换或分支变化都能立刻区分
            var contentSig = 17L
            for (fragment in fragments) {
                contentSig = contentSig * 31L + fragment.id
                contentSig = contentSig * 31L + fragment.content.hashCode()
            }
            append(contentSig)
        }
        synchronized(bm25CorpusCache) { bm25CorpusCache[key] }?.let { return it }
        val built = buildHistoryBm25Corpus(fragments) { tokenizeTermsForRecall(it) }
        synchronized(bm25CorpusCache) { bm25CorpusCache[key] = built }
        return built
    }

    /**
     * 计算本轮的召回块；无碎片/无命中/未跳过任何消息/没有可用嵌入模型返回 null（调用方不注入）。
     * 源 `HistoryFragmentService.recallBlockForGeneration`（`HistoryFragmentService.kt:90-243`）。
     *
     * @param droppedMessages 当前请求被跳过的原文消息（currentMessages.take(startIndex)）
     * @param activeMessageIds 当前分支选中消息集——碎片按它过滤，分支切换/重新生成自动休眠
     * @param query 全查询（最近 N 条非系统消息 + 当前进行中的章纲/节拍 + 上一条回复截尾 + 指令前缀），见
     *              [buildHistoryRecallQuery]
     * @param intentQuery 纯用户最后一条消息（意图查询，同样带指令前缀）；与全查询一起打进
     *                    同一次批量嵌入，多出的意图向量防止用户意图被上一条回复的场景语义淹没
     * @param beatQuery 当前进行中的章纲/节拍正文（同样带指令前缀）；单独打进同一次批量嵌入与词法通路，
     *                  防止用户输入极短或上文较长时剧情目标被稀释
     * @param entities 实体名单（助手/角色卡/用户人设名）——命中者在打分中获实体加成
     */
    suspend fun recallBlockForGeneration(
        settings: Settings,
        conversationId: Uuid,
        droppedMessages: List<UIMessage>,
        activeMessageIds: Set<Uuid>,
        query: String,
        intentQuery: String = "",
        entities: List<String> = emptyList(),
        beatQuery: String = "",
    ): String? {
        // 开关语义照旧（源 Settings.kt:133 `vectorStorageEnabled`）：关着就不索引也不召回
        if (!settings.vectorStorageEnabled) return null
        val cleanBeat = beatQuery.trim()
        val effectiveQuery = query.ifBlank { cleanBeat }
        if (droppedMessages.isEmpty() || effectiveQuery.isBlank() || activeMessageIds.isEmpty()) return null
        val startedAt = System.currentTimeMillis()
        val cid = conversationId.toString()
        val activeDroppedMessages = droppedMessages.filter { message ->
            runCatching { Uuid.parse(message.id.toString()) in activeMessageIds }.getOrDefault(false)
        }
        if (activeDroppedMessages.isEmpty()) return null
        val droppedIds = activeDroppedMessages.map { it.id.toString() }.toSet()

        // ── 0. 复用检查（分块/嵌入之前）：resolveEmbeddingModel 只是设置解析，零网络开销 ──
        val resolvedEmbedding = settings.resolveRecallEmbeddingModel() ?: run {
            Log.i(TAG, "no embedding model available; recall skipped for $cid")
            RollingDiagnostics.record("recall", "skip:noEmbeddingModel conv=${cid.take(8)}")
            return null
        }
        val (providerSetting, model) = resolvedEmbedding
        val modelId: String = model.id.toString()
        val reuseKey = buildString {
            append(cid).append('|').append(modelId).append('|')
            // rerank 模型也进 key：改设置立即失效重算，否则命中的还是旧排序的块
            append(settings.rerankModelId ?: "").append('|')
            append(effectiveQuery).append('|').append(intentQuery.trim()).append('|')
            append(cleanBeat).append('|')
            append(droppedContentFingerprint(activeDroppedMessages))
        }
        synchronized(recallReuseCache) { recallReuseCache[reuseKey] }?.let { cached ->
            Log.i(TAG, "recall reused for $cid")
            RollingDiagnostics.record("recall", "cacheHit conv=${cid.take(8)} chars=${cached.length}")
            return cached
        }

        // ── 1. 增量分块 & 变更同步：未入库 / 正文被编辑 / 缺向量或换模型 ──
        val existingRows = repository.fragments(cid)
        val plan = collectPendingUpdates(
            conversationId = cid,
            messages = activeDroppedMessages,
            existingRows = existingRows,
            modelId = modelId,
        )

        // ── 2. 分批嵌入：查询向量与增量碎片向量（≤32 条 / ≤16K 字，有界并发）；失败退词法 ──
        val queryPlan = buildHistoryRecallQueryPlan(effectiveQuery, intentQuery, cleanBeat)
        val embedded = embedInBatches(
            providerSetting = providerSetting,
            model = model,
            modelId = modelId,
            plan = plan,
            queryPlan = queryPlan,
        )

        val currentRows = if (embedded.didMutateDb) repository.fragments(cid) else existingRows

        // ── 3. 召回：本对话 + 被跳过且活跃的碎片；换模型的旧向量按词法处理 ──
        val fragments = currentRows
            .filter { it.messageId in droppedIds }
            .map { row ->
                HistoryFragmentCandidate(
                    id = row.id,
                    messageId = row.messageId,
                    seq = row.seq,
                    content = row.content,
                    embedding = row.embedding
                        ?.takeIf { row.embeddingModelId == modelId }
                        ?.toEmbeddingVector(),
                )
            }
        if (fragments.isEmpty()) {
            RollingDiagnostics.record("recall", "skip:noFragments conv=${cid.take(8)}")
            return null
        }

        val bm25Corpus = getOrBuildBm25Corpus(cid, fragments)
        val ranked = rankHistoryRecall(
            query = effectiveQuery,
            queryEmbedding = embedded.query.queryVector,
            fragments = fragments,
            // 与世界书向量激活共用设置页「相似度阈值」（默认 25%，社区同款）
            semanticFloor = settings.vectorStorageThreshold,
            intentQuery = intentQuery,
            intentEmbedding = embedded.query.intentVector,
            entities = entities,
            tokenize = { tokenizeForRecall(it) },
            beatQuery = cleanBeat,
            beatEmbedding = embedded.query.beatVector,
            tokenizeTerms = { tokenizeTermsForRecall(it) },
            precomputedCorpus = bm25Corpus,
        )
        // ── rerank 精排（可选；交叉编码非生成调用；候选未超预算自动跳过；任何失败降级为融合排序）──
        val rerankOutcome = rerankIfConfigured(settings, effectiveQuery, ranked)
        val selected = applyRecallBudgets(rerankOutcome.candidates)
        if (selected.isEmpty()) {
            val elapsed = System.currentTimeMillis() - startedAt
            RollingDiagnostics.record(
                "recall",
                "empty pool=${fragments.size} ranked=${ranked.size} rerank=${rerankOutcome.status} " +
                    "queryVec=${embedded.query.queryVector != null} batches=${embedded.totalBatches} " +
                    "failedBatches=${embedded.failedBatches} beat=${cleanBeat.isNotEmpty()} ms=$elapsed",
            )
            return null
        }
        // 时间序还原后再成块：相关度只用来选、不用来排，剧情原文读起来连贯
        val messageOrder = droppedMessages.withIndex().associate { (i, m) -> m.id.toString() to i }
        val block = buildHistoryRecallInjectionBlock(sortByOriginalOrder(selected, messageOrder))
        // 本轮未发生嵌入失败且查询向量可用才写入复用缓存，避免瞬时网络抖动把降级结果锁进缓存
        if (embedded.failedBatches == 0 && (queryPlan.inputs.isEmpty() || embedded.query.queryVector != null)) {
            synchronized(recallReuseCache) { recallReuseCache[reuseKey] = block }
        }
        val elapsed = System.currentTimeMillis() - startedAt
        RollingDiagnostics.record(
            "recall",
            "selected=${selected.size}/${ranked.size}/${fragments.size} chars=${block.length} " +
                "rerank=${rerankOutcome.status} queryVec=${embedded.query.queryVector != null} " +
                "indexed=${plan.totalChunks} batches=${embedded.totalBatches} failed=${embedded.failedBatches} " +
                "beat=${cleanBeat.isNotEmpty()} ms=$elapsed",
        )
        Log.i(TAG, "recalled ${selected.size}/${fragments.size} fragments for $cid (beat=${cleanBeat.isNotEmpty()})")
        return block
    }

    /**
     * 预索引：把刚被摘要覆盖掉的原文提前碎片化（后台路径，压缩成功之后调用）。
     *
     * 源仓库的索引发生在 [recallBlockForGeneration] 里（请求路径上增量补）；本仓库多这条
     * 预索引入口，好处是压缩刚结束就把存量大头分轮吃进库，请求路径只需补漏。
     *
     * 分批限流（≤32 条 / ≤16K 字，有界并发）且单轮上限 [HISTORY_RECALL_MAX_INDEX_CHUNKS_PER_TURN] 块。
     * 没有可用嵌入模型时直接返回 0（不写任何空向量行）。
     *
     * @return 这次实际写入的分块数
     */
    suspend fun indexMessages(
        settings: Settings,
        conversationId: Uuid,
        messages: List<UIMessage>,
    ): Int {
        if (!settings.vectorStorageEnabled) return 0
        if (messages.isEmpty()) return 0
        val resolvedEmbedding = settings.resolveRecallEmbeddingModel() ?: run {
            Log.i(TAG, "no embedding model available; indexing skipped")
            return 0
        }
        val (providerSetting, model) = resolvedEmbedding
        val modelId = model.id.toString()
        val cid = conversationId.toString()
        val existingRows = repository.fragments(cid)
        val plan = collectPendingUpdates(
            conversationId = cid,
            messages = messages,
            existingRows = existingRows,
            modelId = modelId,
        )
        if (plan.updates.isEmpty() && plan.clearedMessageIds.isEmpty()) return 0
        val embedded = embedInBatches(
            providerSetting = providerSetting,
            model = model,
            modelId = modelId,
            plan = plan,
            queryPlan = HistoryRecallQueryPlan(emptyList()),
        )
        RollingDiagnostics.record(
            "recall-index",
            "indexed=${embedded.writtenChunks}/${plan.totalChunks} batches=${embedded.totalBatches} failed=${embedded.failedBatches}",
        )
        return embedded.writtenChunks
    }

    /** 会话级清理（源 DAO 的手动清理入口；外键 CASCADE 是兜底） */
    suspend fun clearConversation(conversationId: Uuid) {
        repository.deleteByConversation(conversationId.toString())
        synchronized(recallReuseCache) { recallReuseCache.clear() }
        synchronized(bm25CorpusCache) { bm25CorpusCache.clear() }
    }

    private fun extractMessageBody(message: UIMessage): String =
        message.parts
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
            .trim()

    private fun droppedContentFingerprint(messages: List<UIMessage>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (message in messages) {
            digest.update(message.id.toString().toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(extractMessageBody(message).toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 增量分块与变更比对：
     * - 未入库或正文被用户编辑过的消息（内容指纹不同）→ 按新正文重建分块并替换旧行；
     * - 正文被清空的消息 → 删除旧行；
     * - 正文未变但缺向量或换了嵌入模型的消息 → 排队补算新向量（成功拿到完整新向量才替换）；
     * - 按完整消息原子累计，单轮总量不超过 [HISTORY_RECALL_MAX_INDEX_CHUNKS_PER_TURN]。
     */
    private fun collectPendingUpdates(
        conversationId: String,
        messages: List<UIMessage>,
        existingRows: List<HistoryFragmentEntity>,
        modelId: String,
    ): PendingUpdatePlan {
        val existingByMsg = existingRows
            .groupBy { it.messageId }
            .mapValues { (_, list) -> list.sortedBy { it.seq } }
        val clearedIds = mutableListOf<String>()
        val updates = mutableListOf<PendingMessageUpdate>()
        var totalChunks = 0

        for (message in messages) {
            val msgId = message.id.toString()
            val body = extractMessageBody(message)
            val existing = existingByMsg[msgId].orEmpty()
            if (body.isEmpty()) {
                if (existing.isNotEmpty()) clearedIds += msgId
                continue
            }
            val tag = if (message.role == MessageRole.USER) "user" else "assistant"
            val expectedChunks = chunkMessageText(body).mapIndexed { seq, chunk ->
                PendingChunk(
                    conversationId = conversationId,
                    messageId = msgId,
                    seq = seq,
                    content = "[$tag] $chunk",
                )
            }
            if (expectedChunks.isEmpty()) {
                if (existing.isNotEmpty()) clearedIds += msgId
                continue
            }
            val textChanged = existing.isEmpty() ||
                existing.size != expectedChunks.size ||
                existing.indices.any { i -> existing[i].content != expectedChunks[i].content }
            val vectorStale = !textChanged &&
                existing.any { it.embedding == null || it.embeddingModelId != modelId }
            if (!textChanged && !vectorStale) continue

            if (totalChunks > 0 && totalChunks + expectedChunks.size > HISTORY_RECALL_MAX_INDEX_CHUNKS_PER_TURN) {
                break
            }
            updates += PendingMessageUpdate(
                messageId = msgId,
                hasExistingRows = existing.isNotEmpty(),
                textChanged = textChanged,
                chunks = expectedChunks,
            )
            totalChunks += expectedChunks.size
        }

        return PendingUpdatePlan(
            conversationId = conversationId,
            updates = updates,
            clearedMessageIds = clearedIds,
            totalChunks = totalChunks,
        )
    }

    /**
     * 嵌入与增量落库：
     * - 小批量（分块 + 查询总计 ≤ [HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS] 且 ≤ [HISTORY_RECALL_EMBED_BATCH_MAX_CHARS]）
     *   合并进单次请求（零额外往返）；
     * - 大批量自动按条数/字符上限拆批并限定并发（最多 [HISTORY_RECALL_EMBED_BATCH_CONCURRENCY] 并发），
     *   查询向量单独成批优先拿取；单批内局部缺失向量会补发一次仅含缺失项的恢复请求。
     */
    private suspend fun embedInBatches(
        providerSetting: ProviderSetting,
        model: Model,
        modelId: String,
        plan: PendingUpdatePlan,
        queryPlan: HistoryRecallQueryPlan,
    ): EmbedExecutionOutcome {
        val allChunks = plan.updates.flatMap { it.chunks }
        val chunkTexts = allChunks.map { it.content }
        val queryTexts = queryPlan.inputs
        val combinedTotalChars = chunkTexts.sumOf { it.length } + queryTexts.sumOf { it.length }
        val fitsSingleBatch = (chunkTexts.size + queryTexts.size) <= HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS &&
            combinedTotalChars <= HISTORY_RECALL_EMBED_BATCH_MAX_CHARS

        val chunkVectors = arrayOfNulls<FloatArray>(chunkTexts.size)
        val queryVectors = arrayOfNulls<FloatArray>(queryTexts.size)
        var totalBatches = 0
        var failedBatches = 0

        if (fitsSingleBatch) {
            if (chunkTexts.isNotEmpty() || queryTexts.isNotEmpty()) {
                totalBatches = 1
                val single = requestBatchWithRecovery(providerSetting, model, chunkTexts + queryTexts)
                if (single.failed) failedBatches += 1
                for (i in chunkTexts.indices) {
                    chunkVectors[i] = single.vectors[i]
                }
                for (i in queryTexts.indices) {
                    queryVectors[i] = single.vectors[chunkTexts.size + i]
                }
            }
        } else {
            val chunkBatches = planEmbeddingBatches(chunkTexts)
            val queryBatches = planEmbeddingBatches(queryTexts)
            totalBatches = chunkBatches.size + queryBatches.size
            val semaphore = Semaphore(HISTORY_RECALL_EMBED_BATCH_CONCURRENCY)
            coroutineScope {
                val queryJobs = queryBatches.map { batch ->
                    async {
                        val res = semaphore.withPermit {
                            requestBatchWithRecovery(providerSetting, model, batch.inputs)
                        }
                        Triple(true, batch.startIndex, res)
                    }
                }
                val chunkJobs = chunkBatches.map { batch ->
                    async {
                        val res = semaphore.withPermit {
                            requestBatchWithRecovery(providerSetting, model, batch.inputs)
                        }
                        Triple(false, batch.startIndex, res)
                    }
                }
                (queryJobs + chunkJobs).awaitAll().forEach { (isQuery, startIdx, res) ->
                    if (res.failed) failedBatches += 1
                    val target = if (isQuery) queryVectors else chunkVectors
                    res.vectors.forEachIndexed { offset, vec ->
                        if (startIdx + offset < target.size) {
                            target[startIdx + offset] = vec
                        }
                    }
                }
            }
        }

        val idsToDelete = plan.clearedMessageIds.toMutableList()
        val entitiesToInsert = mutableListOf<HistoryFragmentEntity>()
        val now = System.currentTimeMillis()
        var chunkCursor = 0
        for (update in plan.updates) {
            val count = update.chunks.size
            val slice = (0 until count).map { chunkVectors[chunkCursor + it] }
            chunkCursor += count
            val shouldWrite = update.textChanged || slice.all { it != null }
            if (!shouldWrite) continue
            if (update.hasExistingRows) {
                idsToDelete += update.messageId
            }
            update.chunks.forEachIndexed { index, chunk ->
                val vec = slice[index]
                entitiesToInsert += HistoryFragmentEntity(
                    conversationId = chunk.conversationId,
                    messageId = chunk.messageId,
                    seq = chunk.seq,
                    content = chunk.content,
                    embedding = vec?.toEmbeddingBlob(),
                    embeddingModelId = modelId.takeIf { vec != null },
                    embeddingDimension = vec?.size,
                    createdAt = now,
                )
            }
        }

        val didMutateDb = idsToDelete.isNotEmpty() || entitiesToInsert.isNotEmpty()
        if (idsToDelete.isNotEmpty()) {
            repository.deleteByMessageIds(plan.conversationId, idsToDelete)
        }
        if (entitiesToInsert.isNotEmpty()) {
            repository.insertAll(entitiesToInsert)
        }

        val queryVector = if (queryVectors.isNotEmpty()) queryVectors[0] else null
        val intentVector = queryPlan.intentIndex?.let { queryVectors.getOrNull(it) }
        val beatVector = queryPlan.beatIndex?.let { queryVectors.getOrNull(it) }
        return EmbedExecutionOutcome(
            query = EmbeddedQuery(
                queryVector = queryVector,
                intentVector = intentVector,
                beatVector = beatVector,
            ),
            totalBatches = totalBatches,
            failedBatches = failedBatches,
            didMutateDb = didMutateDb,
            writtenChunks = entitiesToInsert.size,
        )
    }

    private suspend fun requestBatchWithRecovery(
        providerSetting: ProviderSetting,
        model: Model,
        inputs: List<String>,
    ): BatchEmbedResult {
        if (inputs.isEmpty()) return BatchEmbedResult(emptyList(), failed = false)
        val raw = gateway.embed(providerSetting, model, inputs)
            ?: return BatchEmbedResult(List(inputs.size) { null }, failed = true)

        val vectors = MutableList<FloatArray?>(inputs.size) { index ->
            raw.getOrNull(index)
                ?.takeIf { it.isNotEmpty() && it.all(Float::isFinite) }
                ?.toFloatArray()
        }
        // 单批内若有少数下标返回缺失/空向量，只针对缺失子集做一次窄批次补发
        val missingIndices = vectors.indices.filter { vectors[it] == null }
        if (missingIndices.isNotEmpty() && missingIndices.size < inputs.size) {
            val retryInputs = missingIndices.map { inputs[it] }
            val recovered = gateway.embed(providerSetting, model, retryInputs)
            if (recovered != null) {
                missingIndices.forEachIndexed { retryIdx, originalIdx ->
                    val vec = recovered.getOrNull(retryIdx)
                        ?.takeIf { it.isNotEmpty() && it.all(Float::isFinite) }
                        ?.toFloatArray()
                    if (vec != null) vectors[originalIdx] = vec
                }
            }
        }
        return BatchEmbedResult(vectors, failed = false)
    }

    /**
     * rerank 精排（设置页选了重排模型 [ModelType.RERANK] 才启用）：
     * - 全部融合候选都未超预算上限（全部都会入选、重排不会改变最终注入集合）→ 直接跳过请求省延迟/额度；
     * - 否则取前 [HISTORY_RECALL_RERANK_POOL] 交给交叉编码模型重排，附带引导指令；
     * - 未配置/请求失败/provider 不支持一律降级为融合排序，绝不阻塞召回。
     */
    private suspend fun rerankIfConfigured(
        settings: Settings,
        query: String,
        ranked: List<HistoryFragmentCandidate>,
    ): RerankOutcome {
        val rerankModelId = settings.rerankModelId ?: return RerankOutcome(ranked, "not_configured")
        if (ranked.size < 2) return RerankOutcome(ranked, "skipped_too_few")
        val (providerSetting, rerankModel) = settings.providers
            .filter { it.enabled }
            .firstNotNullOfOrNull { provider ->
                provider.models.firstOrNull { it.id == rerankModelId && it.type == ModelType.RERANK }
                    ?.let { provider to it }
            } ?: return RerankOutcome(ranked, "model_not_found")
        if (applyRecallBudgets(ranked).size >= ranked.size) {
            return RerankOutcome(ranked, "skipped_within_budget")
        }
        val pool = ranked.take(HISTORY_RECALL_RERANK_POOL)
        val results = gateway.rerank(
            providerSetting = providerSetting,
            model = rerankModel,
            query = query,
            documents = pool.map { it.content },
            instruction = HISTORY_RECALL_RERANK_INSTRUCTION,
        ) ?: return RerankOutcome(ranked, "failed")
        if (results.isEmpty()) return RerankOutcome(ranked, "empty")
        val kept = results
            .sortedByDescending { it.relevanceScore }
            .mapNotNull { item -> pool.getOrNull(item.index) }
            .distinctBy { it.id }
        val keptIds = kept.mapTo(HashSet()) { it.id }
        // 被重排模型省略的条目按原序补在池子尾部，并保留 pool 之外的候选以防单消息上限留空
        val reordered = kept + pool.filterNot { it.id in keptIds } + ranked.drop(pool.size)
        return RerankOutcome(reordered, "applied(${pool.size})")
    }

    private data class PendingChunk(
        val conversationId: String,
        val messageId: String,
        val seq: Int,
        val content: String,
    )

    private data class PendingMessageUpdate(
        val messageId: String,
        val hasExistingRows: Boolean,
        val textChanged: Boolean,
        val chunks: List<PendingChunk>,
    )

    private data class PendingUpdatePlan(
        val conversationId: String,
        val updates: List<PendingMessageUpdate>,
        val clearedMessageIds: List<String>,
        val totalChunks: Int,
    )

    private data class BatchEmbedResult(
        val vectors: List<FloatArray?>,
        val failed: Boolean,
    )

    private data class EmbeddedQuery(
        val queryVector: FloatArray?,
        val intentVector: FloatArray?,
        val beatVector: FloatArray?,
    )

    private data class EmbedExecutionOutcome(
        val query: EmbeddedQuery,
        val totalBatches: Int,
        val failedBatches: Int,
        val didMutateDb: Boolean,
        val writtenChunks: Int,
    )

    private data class RerankOutcome(
        val candidates: List<HistoryFragmentCandidate>,
        val status: String,
    )
}

/** 查询侧嵌入计划：保证同批嵌入的输入与各通道向量槽位精确对齐（零重复嵌入）。 */
data class HistoryRecallQueryPlan(
    val inputs: List<String>,
    val intentIndex: Int? = null,
    val beatIndex: Int? = null,
)

/**
 * 构造查询侧的嵌入计划：全查询在前，意图与当前章纲/节拍按需附在后面，**全部加检索指令前缀**，
 * 碎片（库）侧永不加（源 `HistoryFragmentService.kt:147-153` 的 `queryInputs`）。
 * 内容相同的通道复用同一槽位，省 tokens 且语义等价。
 */
fun buildHistoryRecallQueryPlan(
    query: String,
    intentQuery: String = "",
    beatQuery: String = "",
): HistoryRecallQueryPlan {
    val cleanBeat = beatQuery.trim()
    if (query.isBlank() && cleanBeat.isBlank()) {
        return HistoryRecallQueryPlan(emptyList())
    }
    val primary = if (query.isNotBlank()) query else cleanBeat
    val intent = intentQuery.trim()
    val inputs = mutableListOf(HISTORY_RECALL_QUERY_INSTRUCT + primary)
    val intentIndex = when {
        intent.isBlank() -> null
        intent == primary -> 0
        else -> {
            inputs += HISTORY_RECALL_QUERY_INSTRUCT + intent
            inputs.lastIndex
        }
    }
    val beatIndex = when {
        cleanBeat.isBlank() -> null
        cleanBeat == primary -> 0
        cleanBeat == intent -> intentIndex
        else -> {
            inputs += HISTORY_RECALL_QUERY_INSTRUCT + cleanBeat
            inputs.lastIndex
        }
    }
    return HistoryRecallQueryPlan(
        inputs = inputs,
        intentIndex = intentIndex,
        beatIndex = beatIndex,
    )
}

/**
 * 查询侧的嵌入输入（全查询 + 意图 + 可选章纲/节拍），保留兼容入口，委托 [buildHistoryRecallQueryPlan]。
 */
fun buildHistoryRecallQueryInputs(
    query: String,
    intentQuery: String,
    beatQuery: String = "",
): List<String> = buildHistoryRecallQueryPlan(query, intentQuery, beatQuery).inputs

/**
 * 召回用的嵌入模型解析：解析不到返回 null —— **本轮直接不召回**，绝不退到本地哈希向量
 * （用户明确要求；源仓库这里会退词法，但不退"假向量"）。
 */
fun Settings.resolveRecallEmbeddingModel(): Pair<ProviderSetting, Model>? = resolveEmbeddingModel()

/**
 * 生产 jieba 词频分词入口：走 SQLite 的 `jieba()` 函数，保留重复词频供 BM25 使用。
 * 函数不存在或返回异常时返回 null，服务内降级为 CJK 二元组。
 */
fun createJiebaTermTokenizer(database: AppDatabase): (String) -> List<String>? = { text ->
    runCatching {
        database.openHelper.readableDatabase
            .query("SELECT jieba(?)", arrayOf(text))
            .use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.split(Regex("\\s+"))?.filter { it.isNotBlank() }
                } else {
                    null
                }
            }
    }.onFailure {
        Log.w(TAG, "jieba() unavailable; falling back to CJK bigrams", it)
    }.getOrNull()
}

/**
 * 生产 jieba 去重分词入口（兼容保留）：复用 [createJiebaTermTokenizer]。
 */
fun createJiebaTokenizer(database: AppDatabase): (String) -> Set<String>? {
    val termTokenizer = createJiebaTermTokenizer(database)
    return { text -> termTokenizer(text)?.toSet() }
}
