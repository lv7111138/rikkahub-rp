package me.rerere.rikkahub.ui.components.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlin.uuid.Uuid

/**
 * 气泡下方「手动二次生成」按钮的跨组件触发器（本项目新增）。
 *
 * 与 [SelectionFixRequest] 同构：避免为了把回调一层层穿过上游的
 * `ChatList → ChatMessage → ChatMessageActionButtons` 而改动多处上游签名；
 * 仅在聊天页组合期间 [rememberManualAutoRewriteBinding] 挂接，离开页面自动解绑，
 * 预览页与弹层内的 `ChatMessage` 不会露出该按钮。
 */
object ManualAutoRewriteRequest {
    /** 聊天页是否已挂接回调；false 时消息操作行不显示手动二次生成按钮。 */
    var attached by mutableStateOf(false)
        private set

    private var triggerHandler: ((Uuid) -> Unit)? = null
    private var token: Any? = null

    fun attach(onTrigger: (Uuid) -> Unit): Any {
        val mine = Any()
        token = mine
        triggerHandler = onTrigger
        attached = true
        return mine
    }

    fun detach(binding: Any) {
        if (binding !== token) return
        token = null
        triggerHandler = null
        attached = false
    }

    fun trigger(messageId: Uuid) {
        triggerHandler?.invoke(messageId)
    }
}

@Composable
fun rememberManualAutoRewriteBinding(onTrigger: (Uuid) -> Unit) {
    val currentOnTrigger by rememberUpdatedState(onTrigger)
    val binding = remember { ManualAutoRewriteRequest.attach { id -> currentOnTrigger(id) } }
    DisposableEffect(binding) {
        onDispose { ManualAutoRewriteRequest.detach(binding) }
    }
}
