package com.eta.autoledger.screenshot

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ConfirmEntryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val notifyId = intent.getIntExtra(
            EXTRA_NOTIFY_ID,
            ScreenshotCaptureService.RESULT_ID,
        )
        if (intent.action == ACTION_CANCEL) {
            manager.cancel(notifyId)
            return
        }
        if (intent.action != ACTION_CONFIRM) return

        val parsed = intent.getStringExtra(EXTRA_ENTRIES_JSON)
            ?.let(VisionHelper::decodeEntries)
            ?.takeIf { it.isNotEmpty() }
            ?: legacyEntry(intent)
                ?.let(::listOf)
                .orEmpty()
        if (parsed.isEmpty()) {
            manager.cancel(notifyId)
            return
        }
        val token = intent.getStringExtra(EXTRA_CONFIRM_TOKEN).orEmpty().ifBlank {
            "legacy:" + UUID.randomUUID().toString()
        }
        val pending = goAsync()
        scope.launch {
            try {
                ScreenshotEntryCommitter.commitAndNotify(
                    context = context,
                    parsed = parsed,
                    token = token,
                    resultNotificationId = notifyId,
                )
            } finally {
                pending.finish()
            }
        }
    }

    private fun legacyEntry(intent: Intent): ParsedEntry? {
        val amount = intent.getDoubleExtra("amount", 0.0)
        if (!amount.isFinite() || amount <= 0.0) return null
        return ParsedEntry(
            amount = amount,
            type = intent.getStringExtra("type") ?: "expense",
            category = intent.getStringExtra("category") ?: "其他",
            subCategory = intent.getStringExtra("subCategory"),
            time = intent.getStringExtra("time").orEmpty(),
            note = intent.getStringExtra("note").orEmpty(),
        )
    }

    companion object {
        const val ACTION_CONFIRM = "com.eta.autoledger.CONFIRM_ENTRY"
        const val ACTION_CANCEL = "com.eta.autoledger.CANCEL_ENTRY"
        const val EXTRA_ENTRIES_JSON = "entries_json"
        const val EXTRA_CONFIRM_TOKEN = "confirm_token"
        const val EXTRA_NOTIFY_ID = "notify_id"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
