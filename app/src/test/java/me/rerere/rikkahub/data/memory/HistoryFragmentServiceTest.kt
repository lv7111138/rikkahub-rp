package me.rerere.rikkahub.data.memory

import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.RerankGenerationResult
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.context.RollingDiagnostics
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.dao.HistoryFragmentDAO
import me.rerere.rikkahub.data.db.entity.HistoryFragmentEntity
import me.rerere.rikkahub.data.repository.HistoryFragmentRepository
import me.rerere.rikkahub.data.repository.toEmbeddingBlob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 召回服务的接线单测（DAO / 嵌入 / 精排全部用假实现，无网络无 Android）：
 * - 没有可用的嵌入模型 → 直接不召回、也不写任何行（用户要求：不用本地哈希向量凑数）；
 * - `vectorStorageEnabled` 关着 → 不索引也不召回；
 * - 增量索引（同一条消息只索引一次）+ 分轮上限；
 * - 只召回活跃分支的碎片；
 * - 指令前缀只加在查询侧（嵌入输入的最后两条），碎片侧不带；
 * - rerank 失败 → 降级为融合排序，召回照常返回。
 */
class HistoryFragmentServiceTest {

    // ---- 无嵌入模型：直接不召回 ----

    @Test
    fun `recall is skipped without any embedding model`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val settings = settingsWithoutEmbedding()

        val block = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("旧塔的火种埋在第三层", Message.USER)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "火种在哪",
        )

        assertNull("没有嵌入模型时必须直接不召回", block)
        assertEquals("一次嵌入调用都不许发", 0, gateway.embedCalls)
        assertTrue("也不许写空向量行", dao.rows.isEmpty())
    }

    @Test
    fun `indexing is skipped without any embedding model`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)

        val indexed = service.indexMessages(
            settings = settingsWithoutEmbedding(),
            conversationId = CONVERSATION,
            messages = listOf(message("旧塔的火种埋在第三层", Message.USER)),
        )

        assertEquals(0, indexed)
        assertEquals(0, gateway.embedCalls)
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `switch off means no recall and no indexing`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val off = settingsWithEmbedding().copy(vectorStorageEnabled = false)

        assertNull(
            service.recallBlockForGeneration(
                settings = off,
                conversationId = CONVERSATION,
                droppedMessages = listOf(message("旧塔的火种埋在第三层", Message.USER)),
                activeMessageIds = setOf(MESSAGE_ID),
                query = "火种在哪",
            )
        )
        assertEquals(0, service.indexMessages(off, CONVERSATION, listOf(message("旧塔的火种埋在第三层", Message.USER))))
        assertEquals(0, gateway.embedCalls)
    }

    // ---- 索引：分块 / 向量落库 / 增量 ----

    @Test
    fun `indexing writes one row per chunk with vector and model signature`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val longText = "旧塔的火种埋在第三层。".repeat(80) // 11 字 × 80 ≈ 880 字 → 3 块

        val indexed = service.indexMessages(
            settings = settingsWithEmbedding(),
            conversationId = CONVERSATION,
            messages = listOf(message(longText, Message.ASSISTANT)),
        )

        assertTrue("长消息必须切多块", indexed > 1)
        assertEquals(indexed, dao.rows.size)
        assertTrue(dao.rows.all { it.content.startsWith("[assistant] ") })
        assertTrue(dao.rows.all { it.embedding != null && it.embeddingDimension == 2 })
        assertTrue(dao.rows.all { it.embeddingModelId == EMBEDDING_MODEL_ID.toString() })
        assertTrue(dao.rows.all { it.content.length <= HISTORY_RECALL_CHUNK_CHARS + "[assistant] ".length })
        // 碎片侧不带查询指令前缀
        assertTrue(dao.rows.none { it.content.contains(HISTORY_RECALL_QUERY_INSTRUCT) })
    }

    @Test
    fun `already indexed messages are not indexed twice`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val message = message("旧塔的火种埋在第三层", Message.USER)

        val first = service.indexMessages(settingsWithEmbedding(), CONVERSATION, listOf(message))
        val second = service.indexMessages(settingsWithEmbedding(), CONVERSATION, listOf(message))

        assertTrue(first > 0)
        assertEquals("第二次不该再写行", 0, second)
        assertEquals(first, dao.rows.size)
        assertEquals("第二次也不该再调嵌入", 1, gateway.embedCalls)
    }

    // ---- 召回：活跃分支过滤 + 前缀只在查询侧 ----

    @Test
    fun `recall only returns fragments of the active branch`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val active = message("火种 旧塔 第三层", Message.USER)
        val dropped = message("火种 旧塔 被丢在别的分支", Message.ASSISTANT, id = OTHER_MESSAGE_ID)

        val block = service.recallBlockForGeneration(
            settings = settingsWithEmbedding(),
            conversationId = CONVERSATION,
            droppedMessages = listOf(active, dropped),
            // 只有 active 在当前分支上：dropped 是另一个分支的消息
            activeMessageIds = setOf(active.id),
            query = "火种在哪",
        )

        assertNotNull(block)
        assertTrue(block!!.contains("火种 旧塔 第三层"))
        assertTrue("不在当前分支的消息不注入", !block.contains("被丢在别的分支"))
    }

    @Test
    fun `query instruction prefix only lands on the query side of the embedding batch`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)

        service.recallBlockForGeneration(
            settings = settingsWithEmbedding(),
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("旧塔的火种埋在第三层", Message.USER)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "火种在哪",
            intentQuery = "火种",
        )

        val inputs = gateway.embedInputs.single()
        // 碎片输入 + 两条查询输入（全查询、意图）
        assertEquals(3, inputs.size)
        assertTrue(inputs.take(inputs.size - 2).none { it.startsWith(HISTORY_RECALL_QUERY_INSTRUCT) })
        assertEquals(HISTORY_RECALL_QUERY_INSTRUCT + "火种在哪", inputs[inputs.size - 2])
        assertEquals(HISTORY_RECALL_QUERY_INSTRUCT + "火种", inputs[inputs.size - 1])
    }

    @Test
    fun `beat query is sent with instruction prefix in the same batch and invalidates reuse cache`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = BeatDirectionalGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val settings = settingsWithEmbedding()
        val dropped = listOf(
            message("当年青州拍卖会上留下的半块青铜怀表线索", Message.USER, id = MESSAGE_ID),
            message("旧塔顶层的机关密码图", Message.ASSISTANT, id = OTHER_MESSAGE_ID),
        )
        val active = setOf(MESSAGE_ID, OTHER_MESSAGE_ID)

        val firstBlock = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = dropped,
            activeMessageIds = active,
            query = "继续\n拍卖会试探：青铜怀表",
            intentQuery = "继续",
            beatQuery = "拍卖会试探：青铜怀表",
        )

        assertNotNull(firstBlock)
        assertTrue(firstBlock!!.contains("青铜怀表线索"))
        assertEquals("应一次批量传入碎片(2)+全查询+意图+章纲/节拍(3)共5条", 1, gateway.embedCalls)
        val inputs = gateway.embedInputs.single()
        assertEquals(5, inputs.size)
        assertTrue(inputs.take(2).none { it.startsWith(HISTORY_RECALL_QUERY_INSTRUCT) })
        assertEquals(HISTORY_RECALL_QUERY_INSTRUCT + "继续\n拍卖会试探：青铜怀表", inputs[2])
        assertEquals(HISTORY_RECALL_QUERY_INSTRUCT + "继续", inputs[3])
        assertEquals(HISTORY_RECALL_QUERY_INSTRUCT + "拍卖会试探：青铜怀表", inputs[4])

        // 推进到下一拍/下一章后，复用缓存必须失效并按新章纲/节拍重新召回
        val secondBlock = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = dropped,
            activeMessageIds = active,
            query = "继续\n旧塔机关密码",
            intentQuery = "继续",
            beatQuery = "旧塔机关密码",
        )
        assertNotNull(secondBlock)
        assertTrue(secondBlock!!.contains("机关密码图"))
        assertEquals(2, gateway.embedCalls)
    }

    @Test
    fun `recall block carries the tag and is reused for an identical query`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val settings = settingsWithEmbedding()
        val dropped = listOf(message("火种 旧塔 第三层", Message.USER))

        val first = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = dropped,
            activeMessageIds = setOf(dropped.single().id),
            query = "火种在哪",
        )
        val second = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = dropped,
            activeMessageIds = setOf(dropped.single().id),
            query = "火种在哪",
        )

        assertNotNull(first)
        assertTrue(first!!.startsWith("<$HISTORY_RECALL_TAG>"))
        assertEquals("相同查询应命中复用缓存", first, second)
        assertEquals("复用不再调嵌入", 1, gateway.embedCalls)
    }

    // ---- rerank：失败降级 ----

    @Test
    fun `rerank failure degrades to the fused order`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway(rerankFails = true)
        val rerankModel = Model(modelId = "bge-reranker", displayName = "rerank", type = ModelType.RERANK)
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        // 超过 10 条预算上限时才会发出精排请求，失败后需优雅降级而非丢失召回
        val messages = (1..12).map { message("火种 旧塔 第${it}层", Message.USER, id = Uuid.random()) }
        val settings = settingsWithEmbedding(rerankModel = rerankModel)

        val block = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = messages,
            activeMessageIds = messages.map { it.id }.toSet(),
            query = "火种 旧塔",
        )

        assertEquals("精排请求确实发过", 1, gateway.rerankCalls)
        assertEquals(HISTORY_RECALL_RERANK_INSTRUCTION, gateway.lastRerankInstruction)
        assertNotNull("精排失败不能连召回一起丢掉", block)
        assertTrue(block!!.contains("第1层"))
    }

    @Test
    fun `rerank skips network call when all fused candidates fit inside budget`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway(rerankFails = false)
        val rerankModel = Model(modelId = "bge-reranker", displayName = "rerank", type = ModelType.RERANK)
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val settings = settingsWithEmbedding(rerankModel = rerankModel)

        val block = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(
                message("火种 旧塔 第三层", Message.USER, id = MESSAGE_ID),
                message("火种 旧塔 第五层", Message.ASSISTANT, id = OTHER_MESSAGE_ID),
            ),
            activeMessageIds = setOf(MESSAGE_ID, OTHER_MESSAGE_ID),
            query = "火种 旧塔",
        )

        assertNotNull(block)
        assertEquals("候选全部都能进预算且最终按时间序还原时应跳过无效精排请求", 0, gateway.rerankCalls)
    }

    @Test
    fun `rerank pool is capped before budgeting`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway(rerankFails = false)
        val rerankModel = Model(modelId = "bge-reranker", displayName = "rerank", type = ModelType.RERANK)
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val messages = (1..25).map { message("火种 旧塔 第${it}层", Message.USER, id = Uuid.random()) }
        val settings = settingsWithEmbedding(rerankModel = rerankModel)

        val block = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = messages,
            activeMessageIds = messages.map { it.id }.toSet(),
            query = "火种 旧塔",
        )

        assertEquals(HISTORY_RECALL_RERANK_POOL, gateway.lastRerankDocuments.size)
        assertEquals(HISTORY_RECALL_RERANK_INSTRUCTION, gateway.lastRerankInstruction)
        assertNotNull(block)
        // 预算三连之后最多 10 块
        assertTrue(block!!.lines().count { it.startsWith("- ") } <= HISTORY_RECALL_MAX_ITEMS)
    }

    @Test
    fun `large chunk sets split into bounded batches and recover missing vectors`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = BatchTrackingGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val messages = (1..40).map { message("火种 旧塔 第${it}幕 记录", Message.USER, id = Uuid.random()) }
        val settings = settingsWithEmbedding()

        val block = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = messages,
            activeMessageIds = messages.map { it.id }.toSet(),
            query = "火种 旧塔",
        )

        assertNotNull(block)
        assertTrue("超过单批 32 条上限时必须拆成多批请求", gateway.batchSizes.size >= 3)
        assertTrue("每批输入不得超过单批条数上限", gateway.batchSizes.all { it <= HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS })
        assertTrue("单批漏掉 1 条时应触发针对缺失项的补发恢复", gateway.recoveryCalls >= 1)
        assertEquals("全部 40 条消息最终都应落库并补齐有效向量", 40, dao.rows.count { it.embedding != null })
        assertTrue(RollingDiagnostics.dump().contains("[recall]"))
    }

    @Test
    fun `editing or clearing a dropped message invalidates cache and replaces stale fragments`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val gateway = FakeGateway()
        val service = HistoryFragmentService(HistoryFragmentRepository(dao), gateway)
        val settings = settingsWithEmbedding()

        val firstBlock = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("密室暗号是玄铁旧锁", Message.USER, id = MESSAGE_ID)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "密室 暗号",
        )
        assertNotNull(firstBlock)
        assertTrue(firstBlock!!.contains("玄铁旧锁"))

        // 用户原地修改同一条历史消息后，缓存应失效且旧切片被替换成新正文
        val updatedBlock = service.recallBlockForGeneration(
            settings = settings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("密室暗号是赤玉新印", Message.USER, id = MESSAGE_ID)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "密室 暗号",
        )
        assertNotNull(updatedBlock)
        assertTrue(updatedBlock!!.contains("赤玉新印"))
        assertTrue("旧正文不应残留在召回结果或数据库中", !updatedBlock.contains("玄铁旧锁"))
        assertEquals(1, dao.rows.size)
        assertTrue(dao.rows.single().content.contains("赤玉新印"))

        // 清空该消息后，索引预刷新应移除旧碎片
        service.indexMessages(
            settings = settings,
            conversationId = CONVERSATION,
            messages = listOf(message("   ", Message.USER, id = MESSAGE_ID)),
        )
        assertTrue(dao.rows.isEmpty())
    }

    @Test
    fun `missing or model-switched vectors re-embed when ready without wiping intact rows on outage`() = runBlocking {
        val dao = FakeHistoryFragmentDao()
        val outageGateway = object : HistoryRecallGateway {
            override suspend fun embed(providerSetting: ProviderSetting, model: Model, inputs: List<String>) = null
            override suspend fun rerank(
                providerSetting: ProviderSetting,
                model: Model,
                query: String,
                documents: List<String>,
                instruction: String?,
            ): List<RerankGenerationResult.RerankItem>? = null
        }
        val healthyGateway = FakeGateway()
        val oldModel = Model(modelId = "old-emb", displayName = "old", id = Uuid.random(), type = ModelType.EMBEDDING)
        val newSettings = settingsWithEmbedding()

        // 预先存在旧模型嵌入的行
        dao.insertAll(
            listOf(
                HistoryFragmentEntity(
                    conversationId = CONVERSATION.toString(),
                    messageId = MESSAGE_ID.toString(),
                    seq = 0,
                    content = "[user] 密室 旧塔 机关",
                    embedding = floatArrayOf(1f, 0f).toEmbeddingBlob(),
                    embeddingModelId = oldModel.id.toString(),
                    embeddingDimension = 2,
                )
            )
        )

        // 断网时尝试召回：不得抹掉旧行的文本，仍能靠词法召回出来
        val offlineService = HistoryFragmentService(HistoryFragmentRepository(dao), outageGateway)
        val offlineBlock = offlineService.recallBlockForGeneration(
            settings = newSettings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("密室 旧塔 机关", Message.USER, id = MESSAGE_ID)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "密室 旧塔 机关",
        )
        assertNotNull(offlineBlock)
        assertEquals(oldModel.id.toString(), dao.rows.single().embeddingModelId)

        // 恢复在线后自动按新模型重算向量替换
        val onlineService = HistoryFragmentService(HistoryFragmentRepository(dao), healthyGateway)
        val onlineBlock = onlineService.recallBlockForGeneration(
            settings = newSettings,
            conversationId = CONVERSATION,
            droppedMessages = listOf(message("密室 旧塔 机关", Message.USER, id = MESSAGE_ID)),
            activeMessageIds = setOf(MESSAGE_ID),
            query = "密室 旧塔 机关",
        )
        assertNotNull(onlineBlock)
        assertEquals(EMBEDDING_MODEL_ID.toString(), dao.rows.single().embeddingModelId)
    }

    // ---- 造数据 ----

    private fun settingsWithEmbedding(rerankModel: Model? = null): Settings {
        val embedding = Model(
            modelId = "text-embedding-3-small",
            displayName = "embedding",
            id = EMBEDDING_MODEL_ID,
            type = ModelType.EMBEDDING,
        )
        val models = listOfNotNull(embedding, rerankModel)
        return Settings(
            providers = listOf(
                ProviderSetting.OpenAI(
                    name = "Provider",
                    apiKey = "key",
                    baseUrl = "https://example.com/v1",
                    models = models,
                )
            ),
            vectorStorageModelId = EMBEDDING_MODEL_ID,
            vectorStorageEnabled = true,
            vectorStorageThreshold = 0.25f,
            rerankModelId = rerankModel?.id,
        )
    }

    private fun settingsWithoutEmbedding(): Settings = Settings(
        providers = listOf(
            ProviderSetting.OpenAI(
                name = "Provider",
                apiKey = "key",
                baseUrl = "https://example.com/v1",
                models = listOf(Model(modelId = "gpt", displayName = "gpt", type = ModelType.CHAT)),
            )
        ),
        vectorStorageEnabled = true,
    )

    private fun message(text: String, role: Message, id: Uuid = MESSAGE_ID): UIMessage =
        when (role) {
            Message.USER -> UIMessage.user(text).copy(id = id)
            Message.ASSISTANT -> UIMessage.assistant(text).copy(id = id)
        }

    private enum class Message { USER, ASSISTANT }

    private class FakeHistoryFragmentDao : HistoryFragmentDAO {
        val rows = mutableListOf<HistoryFragmentEntity>()

        override suspend fun indexedMessageIds(conversationId: String): List<String> =
            rows.filter { it.conversationId == conversationId }.map { it.messageId }.distinct()

        override suspend fun getFragments(conversationId: String): List<HistoryFragmentEntity> =
            rows.filter { it.conversationId == conversationId }

        override suspend fun insertAll(fragments: List<HistoryFragmentEntity>) {
            var nextId = (rows.maxOfOrNull { it.id } ?: 0L) + 1
            fragments.forEach { fragment ->
                rows += fragment.copy(id = nextId++)
            }
        }

        override suspend fun deleteByMessageIds(conversationId: String, messageIds: List<String>) {
            val targets = messageIds.toSet()
            rows.removeAll { it.conversationId == conversationId && it.messageId in targets }
        }

        override suspend fun deleteByConversation(conversationId: String) {
            rows.removeAll { it.conversationId == conversationId }
        }
    }

    private class FakeGateway(
        private val rerankFails: Boolean = true,
    ) : HistoryRecallGateway {
        var embedCalls = 0
        var rerankCalls = 0
        val embedInputs = mutableListOf<List<String>>()
        var lastRerankDocuments: List<String> = emptyList()
        var lastRerankInstruction: String? = null

        override suspend fun embed(
            providerSetting: ProviderSetting,
            model: Model,
            inputs: List<String>,
        ): List<List<Float>> {
            embedCalls += 1
            embedInputs += inputs
            // 与查询向量同向：余弦 1，稳过 0.25 底线
            return inputs.map { floatArrayOf(1f, 0f).toList() }
        }

        override suspend fun rerank(
            providerSetting: ProviderSetting,
            model: Model,
            query: String,
            documents: List<String>,
            instruction: String?,
        ): List<RerankGenerationResult.RerankItem>? {
            rerankCalls += 1
            lastRerankDocuments = documents
            lastRerankInstruction = instruction
            if (rerankFails) return null
            // 反序：精排生效时最终注入顺序会被预算重排（但时间序还原仍按消息顺序）
            return documents.indices.reversed().map { index ->
                RerankGenerationResult.RerankItem(index = index, relevanceScore = index.toFloat())
            }
        }
    }

    private class BatchTrackingGateway : HistoryRecallGateway {
        val batchSizes = mutableListOf<Int>()
        var recoveryCalls = 0
        private var simulatedPartialDrop = true

        override suspend fun embed(
            providerSetting: ProviderSetting,
            model: Model,
            inputs: List<String>,
        ): List<List<Float>> {
            synchronized(this) {
                batchSizes += inputs.size
                if (inputs.size == 1 && !inputs.first().startsWith(HISTORY_RECALL_QUERY_INSTRUCT)) {
                    recoveryCalls += 1
                }
                // 首个较大 chunk 批次故意少返回 1 条向量，触发针对缺失下标的恢复请求
                if (simulatedPartialDrop && inputs.size == HISTORY_RECALL_EMBED_BATCH_MAX_ITEMS) {
                    simulatedPartialDrop = false
                    return inputs.dropLast(1).map { listOf(1f, 0f) }
                }
            }
            return inputs.map { listOf(1f, 0f) }
        }

        override suspend fun rerank(
            providerSetting: ProviderSetting,
            model: Model,
            query: String,
            documents: List<String>,
            instruction: String?,
        ): List<RerankGenerationResult.RerankItem>? = null
    }

    /** 按文本内容分配正交方向向量，验证 beatQuery 单独向量能捞出场景/意图未命中的对应碎片。 */
    private class BeatDirectionalGateway : HistoryRecallGateway {
        var embedCalls = 0
        val embedInputs = mutableListOf<List<String>>()

        override suspend fun embed(
            providerSetting: ProviderSetting,
            model: Model,
            inputs: List<String>,
        ): List<List<Float>> {
            embedCalls += 1
            embedInputs += inputs
            return inputs.map { text ->
                when {
                    text.startsWith(HISTORY_RECALL_QUERY_INSTRUCT + "旧塔") -> listOf(0f, 1f)
                    text.startsWith(HISTORY_RECALL_QUERY_INSTRUCT + "拍卖会") -> listOf(1f, 0f)
                    text.startsWith(HISTORY_RECALL_QUERY_INSTRUCT) -> listOf(0.5f, 0.5f).let {
                        // 让全查询/意图都正交于目标轴，仅靠 beat 向量命中
                        listOf(0f, 0f)
                    }
                    text.contains("青铜怀表") -> listOf(1f, 0f)
                    text.contains("机关密码") -> listOf(0f, 1f)
                    else -> listOf(0f, 0f)
                }
            }
        }

        override suspend fun rerank(
            providerSetting: ProviderSetting,
            model: Model,
            query: String,
            documents: List<String>,
            instruction: String?,
        ): List<RerankGenerationResult.RerankItem>? = null
    }

    private companion object {
        val CONVERSATION: Uuid = Uuid.parse("00000000-0000-0000-0000-0000000000c1")
        val MESSAGE_ID: Uuid = Uuid.parse("00000000-0000-0000-0000-0000000000a1")
        val OTHER_MESSAGE_ID: Uuid = Uuid.parse("00000000-0000-0000-0000-0000000000a2")
        val EMBEDDING_MODEL_ID: Uuid = Uuid.parse("00000000-0000-0000-0000-0000000000e1")
    }
}
