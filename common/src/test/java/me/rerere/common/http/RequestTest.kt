package me.rerere.common.http

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestTest {
    /** 包一层真实的 Call，只拦 enqueue/cancel；enqueue 永远不回调，模拟请求一直等响应。 */
    private class HangingCall(private val delegate: Call) : Call by delegate {
        val enqueued = CompletableDeferred<Unit>()

        @Volatile
        var canceled = false

        override fun enqueue(responseCallback: Callback) {
            enqueued.complete(Unit)
        }

        override fun cancel() {
            canceled = true
        }

        override fun isCanceled(): Boolean = canceled
    }

    @Test
    fun `cancelling await cancels the underlying call`() = runBlocking {
        val delegate = OkHttpClient()
            .newCall(Request.Builder().url("https://example.com/never-responds").build())
        val call = HangingCall(delegate)

        val job = launch(Dispatchers.Default) {
            call.await()
        }

        // 等 await 真正把 Call enqueue 出去（此时协程挂在等响应上）
        call.enqueued.await()
        job.cancelAndJoin()

        assertTrue("await 被取消后应该调用 Call.cancel()", call.canceled)
    }
}
