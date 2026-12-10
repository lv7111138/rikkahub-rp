package me.rerere.rikkahub.data.ai

import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.AccountCredentialProvider
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.RerankGenerationResult
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.context.ROLLING_CONTEXT_TAG
import me.rerere.rikkahub.data.ai.context.RollingContextManager
import me.rerere.rikkahub.data.ai.context.RollingContextSummary
import me.rerere.rikkahub.data.ai.context.appendRollingContextSummary
import me.rerere.rikkahub.data.ai.context.insertHistoryRecallAtDepth
import me.rerere.rikkahub.data.ai.transformers.BeatGuideTransformer
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.db.dao.HistoryFragmentDAO
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.entity.HistoryFragmentEntity
import me.rerere.rikkahub.data.memory.HISTORY_RECALL_QUERY_INSTRUCT
import me.rerere.rikkahub.data.memory.HISTORY_RECALL_TAG
import me.rerere.rikkahub.data.memory.HistoryFragmentService
import me.rerere.rikkahub.data.memory.HistoryRecallGateway
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Beat
import me.rerere.rikkahub.data.model.BeatPlan
import me.rerere.rikkahub.data.repository.HistoryFragmentRepository
import me.rerere.rikkahub.data.repository.RollingContextRepository
import me.rerere.rikkahub.data.repository.toEmbeddingBlob
import me.rerere.rikkahub.utils.JsonInstant
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import kotlin.uuid.Uuid

class RollingContextKunlunTest {

    @Test
    fun `rolling summary and vector recall stay active and drop compressed prefix under kunlun bypass`() = runBlocking {
        val convId = Uuid.random()
        val embModel = Model(modelId = "text-embedding-3-small", type = ModelType.EMBEDDING)
        val chatModel = Model(modelId = "gemini-test", type = ModelType.CHAT)
        val provider = ProviderSetting.OpenAI(
            name = "test",
            apiKey = "sk-test",
            models = listOf(chatModel, embModel),
        )

        val m1 = UIMessage.user("第一轮：旧塔里的秘钥是青铜怀表")
        val m2 = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("第一轮回复：她收起了青铜怀表")))
        val m3 = UIMessage.user("第二轮：先去街角问路")
        val m4 = UIMessage.assistant("第二轮回复：老人指了北门方向")
        val m5 = UIMessage.user("第三轮：走近图书馆大门")
        val m6 = UIMessage.assistant("第三轮回复：门锁生了锈")
        val m7 = UIMessage.user("第四轮：推开侧门")
        val m8 = UIMessage.user("第五轮：我们现在去图书馆查资料吧")
        val allMessages = listOf(m1, m2, m3, m4, m5, m6, m7, m8)

        val summaryJson = JsonInstant.encodeToString(
            RollingContextSummary(
                content = "摘要：两人已在旧塔拿到青铜怀表。",
                sourceMessageIds = listOf(m1.id.toString(), m2.id.toString()),
            )
        )
        val fragmentRow = HistoryFragmentEntity(
            id = 1L,
            conversationId = convId.toString(),
            messageId = m1.id.toString(),
            seq = 0,
            content = "[user] 旧塔里的秘钥是青铜怀表，表盖内侧刻着北门。",
            embedding = floatArrayOf(1.0f, 0.0f).toEmbeddingBlob(),
            embeddingModelId = embModel.id.toString(),
            embeddingDimension = 2,
            createdAt = 1L,
        )
        val recallGateway = object : HistoryRecallGateway {
            override suspend fun embed(
                providerSetting: ProviderSetting,
                model: Model,
                inputs: List<String>,
            ): List<List<Float>> = inputs.map { listOf(1.0f, 0.0f) }

            override suspend fun rerank(
                providerSetting: ProviderSetting,
                model: Model,
                query: String,
                documents: List<String>,
                instruction: String?,
            ): List<RerankGenerationResult.RerankItem>? = null
        }

        val assistant = Assistant(
            name = "测试角色",
            systemPrompt = "你是测试角色设定。",
            kunlunBypass = true,
            suggestionsEnabled = true,
        )
        val harness = buildRollingHarness(
            convId = convId,
            assistant = assistant,
            chatModel = chatModel,
            embModel = embModel,
            provider = provider,
            summaryJson = summaryJson,
            indexedIds = listOf(m1.id.toString(), m2.id.toString()),
            fragmentRow = fragmentRow,
            recallGateway = recallGateway,
            threshold = 0.05f,
        )

        val rolling = harness.rollingManager.prepare(harness.turn, allMessages)
        assertNotNull(rolling)
        assertEquals(2, rolling!!.dropCount)
        assertTrue(rolling.injectionBlock.contains("摘要：两人已在旧塔拿到青铜怀表。"))
        assertTrue(rolling.recalledBlock.contains("旧塔里的秘钥是青铜怀表"))

        val effectiveMessages = allMessages.drop(rolling.dropCount)
        val requestMessages = (listOf(UIMessage.system(assistant.systemPrompt)) + effectiveMessages)
            .transforms(
                transformers = listOf(BeatGuideTransformer),
                context = harness.context,
                model = chatModel,
                assistant = assistant,
                settings = harness.settings,
                conversationId = convId.toString(),
                kunlunCarrierApplied = true,
            )
            .appendRollingContextSummary(rolling.injectionBlock)
            .insertHistoryRecallAtDepth(rolling.recalledBlock)

        val sealed = StepRequest(
            messages = requestMessages,
            params = TextGenerationParams(model = chatModel),
        ).withCustomGenerationHooks(
            turn = harness.turn,
            context = harness.context,
            applyToolCarrier = true,
        )

        // 1. 外层 SYSTEM 仅保留角色设定（摘要与原文召回均不外泄），外层 USER 为「继续。」+ <options>
        assertEquals(2, sealed.messages.size)
        assertEquals(MessageRole.SYSTEM, sealed.messages[0].role)
        assertEquals("你是测试角色设定。", sealed.messages[0].toText())
        assertFalse(sealed.messages[0].toText().contains("<$ROLLING_CONTEXT_TAG>"))
        assertFalse(sealed.messages[0].toText().contains("<$HISTORY_RECALL_TAG>"))
        assertEquals(MessageRole.USER, sealed.messages[1].role)
        assertTrue(sealed.messages[1].toText().startsWith(KunlunBypass.CONTINUE_HINT))
        assertTrue(sealed.messages[1].toText().contains("<options>"))

        // 2. 载体工具按「滚动摘要 → 近期对话（含 @D=4 召回碎片）」顺序打包，绝不重发已被压掉的原文
        val carrierTool = sealed.params.tools.single { it.name == KunlunBypass.TOOL_NAME }
        val desc = carrierTool.description
        assertTrue(desc.contains("<$ROLLING_CONTEXT_TAG>"))
        assertTrue(desc.contains("摘要：两人已在旧塔拿到青铜怀表。"))
        assertTrue(desc.contains("第五轮：我们现在去图书馆查资料吧"))
        assertTrue(desc.contains("表盖内侧刻着北门"))
        assertFalse("已被摘要覆盖的原文回复不应出现在载体中", desc.contains("第一轮回复：她收起了青铜怀表"))
        val summaryIdx = desc.indexOf("<$ROLLING_CONTEXT_TAG>")
        val m3Idx = desc.indexOf("第二轮：先去街角问路")
        val m4Idx = desc.indexOf("第二轮回复：老人指了北门方向")
        val recallIdx = desc.indexOf("<$HISTORY_RECALL_TAG>")
        val m5Idx = desc.indexOf("第三轮：走近图书馆大门")
        val m8Idx = desc.indexOf("第五轮：我们现在去图书馆查资料吧")
        assertTrue(summaryIdx in 0 until m3Idx)
        assertTrue(m4Idx in 0 until recallIdx)
        assertTrue(recallIdx in 0 until m5Idx)
        assertTrue(m5Idx < m8Idx)
    }

    @Test
    fun `rolling recall forwards active current beat from BeatPlanRegistry into query batch`() = runBlocking {
        val convId = Uuid.random()
        val embModel = Model(modelId = "text-embedding-3-small", type = ModelType.EMBEDDING)
        val chatModel = Model(modelId = "gemini-test", type = ModelType.CHAT)
        val provider = ProviderSetting.OpenAI(
            name = "test",
            apiKey = "sk-test",
            models = listOf(chatModel, embModel),
        )

        val m1 = UIMessage.user("旧档：沈师兄与半块青铜怀表的约定")
        val m2 = UIMessage.assistant("旧档回复：他将怀表藏进抽屉")
        val m3 = UIMessage.user("近景：两人推门进入茶馆")
        val m4 = UIMessage.assistant("茶馆里茶香袅袅，众人落座寒暄。")
        val m5 = UIMessage.user("继续")
        val allMessages = listOf(m1, m2, m3, m4, m5)

        val summaryJson = JsonInstant.encodeToString(
            RollingContextSummary(
                content = "摘要：主角与同伴前往茶馆会面。",
                sourceMessageIds = listOf(m1.id.toString(), m2.id.toString()),
            )
        )
        val fragmentRow = HistoryFragmentEntity(
            id = 1L,
            conversationId = convId.toString(),
            messageId = m1.id.toString(),
            seq = 0,
            content = "[user] 沈师兄与半块青铜怀表的约定",
            embedding = floatArrayOf(0f, 1f).toEmbeddingBlob(),
            embeddingModelId = embModel.id.toString(),
            embeddingDimension = 2,
            createdAt = 1L,
        )
        val capturedInputs = mutableListOf<List<String>>()
        val recallGateway = object : HistoryRecallGateway {
            override suspend fun embed(
                providerSetting: ProviderSetting,
                model: Model,
                inputs: List<String>,
            ): List<List<Float>> {
                capturedInputs += inputs
                return inputs.map { text ->
                    if (text.contains("青铜怀表")) listOf(0f, 1f) else listOf(1f, 0f)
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

        val harness = buildRollingHarness(
            convId = convId,
            assistant = Assistant(name = "测试角色"),
            chatModel = chatModel,
            embModel = embModel,
            provider = provider,
            summaryJson = summaryJson,
            indexedIds = listOf(m1.id.toString(), m2.id.toString()),
            fragmentRow = fragmentRow,
            recallGateway = recallGateway,
            threshold = 0.25f,
        )

        BeatPlanRegistry.put(
            convId.toString(),
            BeatPlan(
                beats = listOf(
                    Beat(title = "前情旧事", goal = "已结束"),
                    Beat(title = "茶馆试探", goal = "主角借青铜怀表试探沈师兄来历"),
                    Beat(title = "后续伏笔", goal = "待写后续"),
                ),
                currentIndex = 1,
            ),
        )
        try {
            val rolling = harness.rollingManager.prepare(harness.turn, allMessages)
            assertNotNull(rolling)
            assertTrue(rolling!!.recalledBlock.contains("半块青铜怀表"))
            val inputs = capturedInputs.single()
            assertTrue(inputs.any { it.contains("茶馆试探：主角借青铜怀表试探沈师兄来历") })
            assertTrue(inputs.contains("${HISTORY_RECALL_QUERY_INSTRUCT}茶馆试探：主角借青铜怀表试探沈师兄来历"))
            assertTrue(inputs.none { it.contains("已结束") || it.contains("待写后续") })
        } finally {
            BeatPlanRegistry.clear(convId.toString())
        }
    }

    private data class RollingTestHarness(
        val context: ContextWrapper,
        val settings: Settings,
        val turn: ChatTurnContext,
        val rollingManager: RollingContextManager,
    )

    private fun buildRollingHarness(
        convId: Uuid,
        assistant: Assistant,
        chatModel: Model,
        embModel: Model,
        provider: ProviderSetting,
        summaryJson: String,
        indexedIds: List<String>,
        fragmentRow: HistoryFragmentEntity,
        recallGateway: HistoryRecallGateway,
        threshold: Float,
    ): RollingTestHarness {
        val convDao = Proxy.newProxyInstance(
            ConversationDAO::class.java.classLoader,
            arrayOf(ConversationDAO::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getRollingSummary" -> summaryJson
                else -> null
            }
        } as ConversationDAO
        val fragDao = Proxy.newProxyInstance(
            HistoryFragmentDAO::class.java.classLoader,
            arrayOf(HistoryFragmentDAO::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getFragments" -> listOf(fragmentRow)
                "indexedMessageIds" -> indexedIds
                else -> emptyList<Any>()
            }
        } as HistoryFragmentDAO
        val usageDao = Proxy.newProxyInstance(
            UsageRecordDAO::class.java.classLoader,
            arrayOf(UsageRecordDAO::class.java),
        ) { _, _, _ -> Unit } as UsageRecordDAO
        val dummyContext = object : ContextWrapper(null) {
            override fun getCacheDir(): File = File(System.getProperty("java.io.tmpdir") ?: ".")
        }
        val providerManager = ProviderManager(
            client = OkHttpClient(),
            context = dummyContext,
            accountCredentials = AccountCredentialProvider { _, _ -> error("unused") },
        )
        val usageRecorder = UsageRecorder(dao = usageDao, scope = CoroutineScope(SupervisorJob()))
        val rollingManager = RollingContextManager(
            context = dummyContext,
            repository = RollingContextRepository(convDao),
            providerManager = providerManager,
            usageRecorder = usageRecorder,
            historyRecall = HistoryFragmentService(HistoryFragmentRepository(fragDao), recallGateway),
        )
        val settings = Settings(
            providers = listOf(provider),
            vectorStorageEnabled = true,
            vectorStorageThreshold = threshold,
            vectorStorageScanDepth = 4,
            vectorStorageModelId = embModel.id,
            displaySetting = DisplaySetting(
                enableRollingContextSummary = true,
                rollingContextThresholdTokens = 150_000,
            ),
        )
        val turn = ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = chatModel,
            providerSetting = provider,
            conversationId = convId,
            conversationSystemPrompt = null,
            workspaceCwd = null,
            memories = emptyList(),
            tools = emptyList(),
        )
        return RollingTestHarness(
            context = dummyContext,
            settings = settings,
            turn = turn,
            rollingManager = rollingManager,
        )
    }
}
