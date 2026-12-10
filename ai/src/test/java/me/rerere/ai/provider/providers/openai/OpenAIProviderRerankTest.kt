package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.RerankGenerationParams
import me.rerere.ai.util.json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAIProviderRerankTest {

    private fun providerWithStub(
        handler: (Request) -> Pair<Int, String>
    ): Pair<OpenAIProvider, MutableList<Request>> {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requests += req
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return OpenAIProvider(client) to requests
    }

    @Test
    fun `rerank posts siliconflow format with instruction and parses relevance_score`() = runBlocking {
        val (provider, requests) = providerWithStub {
            200 to """{"results":[{"index":1,"relevance_score":0.92},{"index":0,"relevance_score":0.41}]}"""
        }
        val result = provider.generateRerank(
            providerSetting = ProviderSetting.OpenAI(
                baseUrl = "https://api.siliconflow.cn/v1/",
                apiKey = "sk-rerank",
            ),
            params = RerankGenerationParams(
                model = "Qwen/Qwen3-Reranker-8B",
                query = "青铜怀表在谁手中",
                documents = listOf("旧塔一层", "沈师兄口袋里的青铜怀表"),
                topN = 5,
                instruction = "优先选择直接提及人物持有物线索的片段",
                customHeaders = listOf(CustomHeader("X-Test", "rerank")),
                customBody = listOf(CustomBody("return_documents", JsonPrimitive(false))),
            ),
        )

        val req = requests.single()
        assertEquals("https://api.siliconflow.cn/v1/rerank", req.url.toString())
        assertEquals("Bearer sk-rerank", req.header("Authorization"))
        assertEquals("rerank", req.header("X-Test"))

        val body = json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).jsonObject
        assertEquals("Qwen/Qwen3-Reranker-8B", body["model"]!!.jsonPrimitive.content)
        assertEquals("青铜怀表在谁手中", body["query"]!!.jsonPrimitive.content)
        assertEquals(2, body["documents"]!!.jsonArray.size)
        assertEquals(2, body["top_n"]!!.jsonPrimitive.int)
        assertEquals("优先选择直接提及人物持有物线索的片段", body["instruction"]!!.jsonPrimitive.content)
        assertEquals("false", body["return_documents"]!!.jsonPrimitive.content)

        assertEquals(2, result.results.size)
        assertEquals(1, result.results[0].index)
        assertEquals(0.92f, result.results[0].relevanceScore, 1e-5f)
        assertEquals(0, result.results[1].index)
        assertEquals(0.41f, result.results[1].relevanceScore, 1e-5f)
    }

    @Test
    fun `rerank accepts direct rerank baseUrl and multi-provider response shapes`() = runBlocking {
        val (provider, requests) = providerWithStub {
            200 to """{"data":{"results":[{"document_index":1,"rerank_score":0.88},{"documentIndex":0,"score":0.12}]}}"""
        }
        val result = provider.generateRerank(
            providerSetting = ProviderSetting.OpenAI(
                baseUrl = "https://rerank.example.com/v1/rerank",
                apiKey = "sk-key",
            ),
            params = RerankGenerationParams(
                model = "bge-reranker-v2-m3",
                query = "火种",
                documents = listOf("doc0", "doc1"),
                instruction = "   ",
            ),
        )

        val req = requests.single()
        assertEquals("https://rerank.example.com/v1/rerank", req.url.toString())
        val body = json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).jsonObject
        assertFalse("blank instruction should be omitted", "instruction" in body)

        assertEquals(listOf(1, 0), result.results.map { it.index })
        assertEquals(0.88f, result.results[0].relevanceScore, 1e-5f)
        assertEquals(0.12f, result.results[1].relevanceScore, 1e-5f)
    }

    @Test
    fun `rerank splits large document lists into batches and preserves global indices`() = runBlocking {
        val docs = (0 until 105).map { "片段-$it" }
        val (provider, requests) = providerWithStub { req ->
            val body = json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).jsonObject
            val batchSize = body["documents"]!!.jsonArray.size
            val resultsJson = (0 until batchSize).joinToString(",") { i ->
                """{"index":$i,"score":${(i + 1) * 0.001}}"""
            }
            200 to """{"data":[$resultsJson]}"""
        }

        val result = provider.generateRerank(
            providerSetting = ProviderSetting.OpenAI(baseUrl = "https://api.example.com/v1", apiKey = "k"),
            params = RerankGenerationParams(
                model = "bge-reranker",
                query = "片段",
                documents = docs,
            ),
        )

        assertEquals(2, requests.size)
        assertEquals((0 until 105).toList(), result.results.map { it.index })
    }

    @Test
    fun `rerank throws on HTTP error so callers degrade gracefully`() {
        val (provider, _) = providerWithStub {
            502 to """{"error":"bad gateway"}"""
        }
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                provider.generateRerank(
                    providerSetting = ProviderSetting.OpenAI(baseUrl = "https://api.example.com/v1", apiKey = "k"),
                    params = RerankGenerationParams(
                        model = "bge-reranker",
                        query = "q",
                        documents = listOf("d1", "d2"),
                    ),
                )
            }
        }
        assertTrue(ex.message!!.contains("502"))
    }

    @Test
    fun `embedding sorts out-of-order responses by index`() = runBlocking {
        val (provider, _) = providerWithStub {
            200 to """{"model":"emb","data":[{"index":1,"embedding":[0.0,1.0]},{"index":0,"embedding":[1.0,0.0]}]}"""
        }
        val result = provider.generateEmbedding(
            providerSetting = ProviderSetting.OpenAI(baseUrl = "https://api.example.com/v1/", apiKey = "k"),
            params = EmbeddingGenerationParams(
                model = Model(modelId = "emb", type = ModelType.EMBEDDING),
                input = listOf("first", "second"),
            ),
        )
        assertEquals(listOf(1.0f, 0.0f), result.embeddings[0])
        assertEquals(listOf(0.0f, 1.0f), result.embeddings[1])
    }
}
