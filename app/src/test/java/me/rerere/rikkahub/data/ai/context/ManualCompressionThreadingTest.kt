package me.rerere.rikkahub.data.ai.context

import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手动压缩的线程归属：组装 + 估算这两段重活不能跑在 Main 上。
 *
 * `ManualContextCompressor.compressRollingContextNow` 的入口协程跑在 `AppScope`
 * （= `Dispatchers.Main`），`compressOnce` 里 `createContext` 与 `RollingContextManager.compressNow`
 * 之间全是同步计算（全量输入变换、`limitContext`、逐消息 token 估算、摘要提示词拼接），
 * 长对话要算好几秒。这里用可挂起的假实现钉住「它们经 [onHeavyThread] 跑在 Default 上」。
 */
class ManualCompressionThreadingTest {

    @Test
    fun `重活段不跑在 Main 上`() = runTest {
        // 让 Dispatchers.Main 可用，才能断言「不在 Main 上」而不是只断言「换了线程」
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            var ranOnMain: Boolean? = null
            var ranAtAll = false

            val outcome = onHeavyThread(ManualCompressionHeavyDispatcher) {
                // 可挂起：真实的组装/估算过程同样会在里面挂起（读库、等记忆）
                delay(1)
                ranAtAll = true
                ranOnMain = currentCoroutineContext()[ContinuationInterceptor] === Dispatchers.Main
                "compressed"
            }

            assertTrue("重活必须真的执行了", ranAtAll)
            assertEquals("compressed", outcome)
            assertFalse("组装与估算不能在主线程上跑", ranOnMain == true)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `重活调度器就是 Default 而不是 Main`() {
        assertSame(Dispatchers.Default, ManualCompressionHeavyDispatcher)
        assertFalse(ManualCompressionHeavyDispatcher === Dispatchers.Main)
    }

    @Test
    fun `换调度器时按传入的那个跑`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var used: ContinuationInterceptor? = null

        onHeavyThread(dispatcher) {
            used = currentCoroutineContext()[ContinuationInterceptor]
        }

        assertSame(dispatcher, used)
    }

    @Test
    fun `重活段里抛出的异常照常上抛`() = runTest {
        val failure = runCatching {
            onHeavyThread(ManualCompressionHeavyDispatcher) {
                delay(1)
                error("组装失败")
            }
        }.exceptionOrNull()

        assertTrue("异常必须透传，才能落进 FAILED 分支", failure is IllegalStateException)
        assertEquals("组装失败", failure?.message)
    }
}
