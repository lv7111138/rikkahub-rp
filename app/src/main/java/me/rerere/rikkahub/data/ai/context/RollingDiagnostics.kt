package me.rerere.rikkahub.data.ai.context

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 压缩诊断环形缓冲：判定日志同时进 logcat 和这里，应用内一键复制
 * （用户不碰 adb；沿用「全选复制贴出去排查」的先例）。
 *
 * 只留最近 [MAX_LINES] 行，内存态（重启清空——复现后立刻复制即可）。
 * 与源仓库同名同义，移植自本地 fork 的 `data/ai/context/RollingDiagnostics.kt`。
 */
object RollingDiagnostics {
    private const val MAX_LINES = 80
    private const val TAG = "RollingDiag"
    private val lines = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun record(source: String, message: String) {
        val line = "${timeFormat.format(Date())} [$source] $message"
        Log.i(TAG, line)
        synchronized(lines) {
            if (lines.size >= MAX_LINES) lines.removeFirst()
            lines.addLast(line)
        }
    }

    fun dump(): String = synchronized(lines) { lines.joinToString("\n") }

    fun isEmpty(): Boolean = synchronized(lines) { lines.isEmpty() }
}
