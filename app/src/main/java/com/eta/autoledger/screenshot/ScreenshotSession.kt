package com.eta.autoledger.screenshot

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

internal data class ScreenshotOutcome(
    val entries: List<ParsedEntry>,
    val error: String?,
)

/** 截图 Activity 与前台服务之间的进程内结果通道，避免从后台服务直接拉起弹窗。 */
internal class ScreenshotSession internal constructor(val token: String) {
    internal val result = CompletableDeferred<ScreenshotOutcome>()
}

internal object ScreenshotSessionRegistry {
    private val sessions = ConcurrentHashMap<String, ScreenshotSession>()

    fun begin(): ScreenshotSession {
        val session = ScreenshotSession(UUID.randomUUID().toString())
        sessions[session.token] = session
        return session
    }

    fun complete(token: String, outcome: ScreenshotOutcome): Boolean {
        val session = sessions.remove(token) ?: return false
        return session.result.complete(outcome)
    }

    fun cancel(token: String) {
        sessions.remove(token)
    }
}
