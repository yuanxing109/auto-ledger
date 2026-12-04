package com.eta.autoledger.screenshot

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.eta.autoledger.data.CategoryInference
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.MatchSource
import com.eta.autoledger.service.BillNotifier
import com.eta.autoledger.service.UndoBillReceiver

internal object ScreenshotEntryCommitter {
    private const val TAG = "AutoLedger"
    private const val CONFIRMED_ID = ScreenshotCaptureService.RESULT_ID + 1
    private const val REQ_UNDO = 9101

    suspend fun commitAndNotify(
        context: Context,
        parsed: List<ParsedEntry>,
        token: String,
        preserveProvidedCategory: Boolean = false,
        resultNotificationId: Int? = null,
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val normalized = parsed.map { normalizeEntry(context, it, preserveProvidedCategory) }
        val entries = VisionHelper.buildLedgerEntries(
            entries = normalized,
            externalIdPrefix = "screenshot:$token",
        )
        val ids = runCatching { LedgerRepository.addAll(context, entries) }
            .onFailure { Log.w(TAG, "截屏记账入库失败", it) }
            .getOrDefault(emptyList())
        val inserted = entries.zip(ids).filter { (_, id) -> id > 0L }
        if (inserted.isEmpty()) return false
        if (resultNotificationId != null) manager.cancel(resultNotificationId)
        showConfirmed(
            context = context,
            manager = manager,
            entries = inserted.map { it.first },
            entryIds = inserted.map { it.second },
        )
        return true
    }

    private fun showConfirmed(
        context: Context,
        manager: NotificationManager,
        entries: List<LedgerEntry>,
        entryIds: List<Long>,
    ) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            Toast.makeText(context, "已入账", Toast.LENGTH_SHORT).show()
            return
        }
        BillNotifier.ensureChannel(context)
        val undoIntent = Intent(context, UndoBillReceiver::class.java).apply {
            action = UndoBillReceiver.ACTION_UNDO
            putExtra(UndoBillReceiver.EXTRA_ENTRY_IDS, entryIds.toLongArray())
            putExtra(UndoBillReceiver.EXTRA_NOTIFY_ID, CONFIRMED_ID)
        }
        val undoPending = PendingIntent.getBroadcast(
            context,
            REQ_UNDO,
            undoIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val summary = if (entries.size == 1) {
            val entry = entries.single()
            val categoryLabel = entry.subCategory?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { "${entry.category} · $it" }
                ?: entry.category
            "$categoryLabel ¥ %,.2f".format(entry.amount)
        } else {
            "${entries.size} 笔账单，共 ¥ %,.2f".format(entries.sumOf { it.amount })
        }
        val notification = NotificationCompat.Builder(context, BillNotifier.CHANNEL_AUTO)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("已入账")
            .setContentText(summary)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .addAction(0, "撤销", undoPending)
            .build()
        runCatching { manager.notify(CONFIRMED_ID, notification) }
            .onFailure { Log.w(TAG, "已入账通知发送失败", it) }
    }

    private fun normalizeEntry(
        context: Context,
        parsed: ParsedEntry,
        preserveProvidedCategory: Boolean,
    ): ParsedEntry {
        val type = if (parsed.type == "income") "income" else "expense"
        val available = if (preserveProvidedCategory) {
            CategoryStore.manualNames(context, typeIndex(type))
        } else {
            CategoryStore.names(context, typeIndex(type))
        }
        val inferred = if (preserveProvidedCategory) null else CategoryInference.infer(parsed.note, available)
        val category = if (inferred != null && inferred.source != MatchSource.FALLBACK) {
            inferred.category
        } else {
            parsed.category.takeIf { it in available }
                ?: available.firstOrNull { it == "其他" }
                ?: available.firstOrNull()
                ?: "其他"
        }
        val subCategory = when {
            inferred != null && inferred.source != MatchSource.FALLBACK ->
                CategoryStore.validSubCategory(category, inferred.subCategory)
            preserveProvidedCategory -> CategoryStore.normalizeSubCategoryName(parsed.subCategory.orEmpty())
            else -> CategoryStore.validSubCategory(category, parsed.subCategory)
        }
        return parsed.copy(
            amount = parsed.amount,
            type = type,
            category = category,
            subCategory = subCategory,
            time = parsed.time.ifBlank { LedgerRepository.formatTime() },
            note = parsed.note,
        )
    }

    private fun typeIndex(type: String): Int = when (type) {
        "income" -> 1
        "other" -> 2
        else -> 0
    }
}
