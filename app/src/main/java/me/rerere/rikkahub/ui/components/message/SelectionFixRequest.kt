package me.rerere.rikkahub.ui.components.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.ui.components.richtext.SelectedBubbleText
import me.rerere.rikkahub.ui.components.richtext.SelectionFixMode
import kotlin.uuid.Uuid

/**
 * 「这一次 AI校正 / 手动校正，改哪条消息？」
 *
 * 为什么要一个跨组件的请求器：校正弹层是页面内蒙版 [SheetOverlay]，
 * 蒙版得盖住整页，所以只能由聊天页根部那个 Box 画出来，**没法从某条消息自己弹**。
 * 而消息操作行在 ChatList → ChatMessage → ChatMessageActionButtons 三层之下，
 * 一层层把回调透传下去要动上游好几个签名；这里改成「消息行放一个请求、聊天页读请求」：
 *
 * - 聊天页组合时 [rememberSelectionFixBinding] 一下自己的开关
 *   （顺手证明"这里是聊天页，消息级入口可以显示"，离开页面自动撤掉）；
 * - 消息操作行上的入口调 [open]（带上那条消息的 id）；
 * - 聊天页渲染弹层前用 [resolve] 取目标消息；
 * - 弹层关掉时（随便哪种关法）由 [SelectionFixSheet] 调 [close] 把目标清掉，
 *   于是底部那个总入口下次还是回到「最后一条助手回复」。
 *
 * 请求器只存 id 不存整条消息：消息可能被编辑、被切分支，id 是唯一对得上的东西。
 */
object SelectionFixRequest {
    /** 聊天页挂上了开关没有。false 时消息行不显示选段校正入口。 */
    var attached by mutableStateOf(false)
        private set

    /** 目标消息 id；null = 没人指定，按老规矩取最后一条助手回复。 */
    var targetId by mutableStateOf<Uuid?>(null)
        private set

    /** 本项目：每次主动打开弹层递增的会话序号，避免采纳写回新版后因 messageId 变更而误重置弹层状态。 */
    var sessionId by mutableStateOf(0L)
        private set

    /** 本项目：从气泡长按选字菜单进入时带入的选区快照；null = 无预设选区，需在弹层内手动划选。 */
    var initialSelection by mutableStateOf<SelectedBubbleText?>(null)
        private set

    /** 本项目：当前打开的是「AI校正」还是「手动校正」。 */
    var mode by mutableStateOf(SelectionFixMode.AI)
        private set

    private var showSetter: ((Boolean) -> Unit)? = null

    /** 当前接管的是哪一次绑定。后绑定的页面接管，先走的页面 detach 不会拆掉它。 */
    private var token: Any? = null

    /**
     * 聊天页把自己的开关接过来。
     *
     * @return 绑定凭据，离开页面时交给 [detach]。
     */
    fun attach(setShow: (Boolean) -> Unit): Any {
        val mine = Any()
        token = mine
        showSetter = setShow
        attached = true
        return mine
    }

    /** 撤掉绑定；已经被别的页面接管时什么都不做（返回栈里前后两个聊天页会短暂共存）。 */
    fun detach(binding: Any) {
        if (binding !== token) return
        token = null
        showSetter = null
        attached = false
        targetId = null
        initialSelection = null
        mode = SelectionFixMode.AI
    }

    /** 对指定消息打开校正弹层。 */
    fun open(messageId: Uuid, mode: SelectionFixMode = SelectionFixMode.AI) {
        sessionId++
        targetId = messageId
        initialSelection = null
        this.mode = mode
        showSetter?.invoke(true)
    }

    /** 气泡长按选字菜单入口：带着已选片段与校正模式（AI校正 / 手动校正）直接开弹层。 */
    fun openWithSelection(
        messageId: Uuid,
        selection: SelectedBubbleText,
        mode: SelectionFixMode = SelectionFixMode.AI,
    ) {
        sessionId++
        targetId = messageId
        initialSelection = selection
        this.mode = mode
        showSetter?.invoke(true)
    }

    /**
     * 采纳写回新版后把当前弹层的目标消息 id 无缝切到新版本上，
     * 保持同一次 [sessionId]，防止切回默认最后一条或重新触发初始选区定位。
     */
    fun onTargetReplaced(oldId: Uuid, newId: Uuid) {
        if (targetId == oldId) {
            targetId = newId
        }
    }

    /** 弹层消失：清掉目标，下次打开回到默认目标。 */
    fun close() {
        targetId = null
        initialSelection = null
        mode = SelectionFixMode.AI
        showSetter?.invoke(false)
    }

    /** 这一帧要校正的消息。 */
    fun resolve(messages: List<UIMessage>): UIMessage? =
        resolveSelectionFixTarget(messages, targetId)
}

/**
 * 聊天页把自己的「选段校正开/关」接到 [SelectionFixRequest] 上，离开页面自动撤掉。
 *
 * 在组合期就接上（而不是放进 SideEffect），这样同一帧里组合出来的消息行立刻就能读到
 * `attached = true`；撤绑定带凭据，前后两个聊天页交替时不会被先走的那页拆掉。
 */
@Composable
fun rememberSelectionFixBinding(setShow: (Boolean) -> Unit) {
    val currentSetShow by rememberUpdatedState(setShow)
    val binding = remember { SelectionFixRequest.attach { visible -> currentSetShow(visible) } }
    DisposableEffect(binding) {
        onDispose { SelectionFixRequest.detach(binding) }
    }
}

/**
 * 取选段校正的目标消息。
 *
 * 指定了 id 就用指定的那条（用户消息也行）；没指定、或者那条已经不在了
 * （被删、切到了别的分支），退回最后一条助手回复——这就是底部总入口的老行为。
 */
internal fun resolveSelectionFixTarget(
    messages: List<UIMessage>,
    targetId: Uuid?,
): UIMessage? = targetId
    ?.let { id -> messages.firstOrNull { it.id == id } }
    ?: messages.lastOrNull { it.role == MessageRole.ASSISTANT }
