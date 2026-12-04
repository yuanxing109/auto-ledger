package com.eta.autoledger.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.notification.IslandNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

class ReminderReceiver : BroadcastReceiver() {
    private data class Summary(
        val text: String,
        val critical: String,
    )

    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra(EXTRA_KIND) ?: EXTRA_KIND_DAILY
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "记账提醒"
        // 汇总要走 SQL 聚合，放到 IO 协程里；goAsync() 让系统等这一小段异步工作。
        val pending = goAsync()
        scope.launch {
            try {
                val summary = buildSummary(context, kind)
                post(context, title, summary)
                // 一次性精确闹钟不会自行重复：触发后立刻重排下一次，否则只响这一次
                ReminderScheduler.rescheduleForKind(context, kind)
            } finally {
                pending.finish()
            }
        }
    }

    private fun post(context: Context, title: String, summary: Summary) {
        val prefs = AppPrefs.get(context)
        // 走统一出口：Android 16+ 尝试标准 Live Updates，否则显示普通高优通知
        IslandNotifier.deliver(
            context,
            IslandNotifier.Spec(
                id = 2000,
                title = title,
                text = summary.text,
                critical = summary.critical,
                channelId = CHANNEL,
                channelName = "记账提醒",
                // 参与 Live Updates 时必须常驻；其他版本保持一次性通知。
                ongoing = prefs.liveAlertsEnabled && IslandNotifier.supportsLiveUpdates(),
                enableLiveUpdates = prefs.liveAlertsEnabled,
            ),
        )
    }

    private suspend fun buildSummary(context: Context, kind: String): Summary {
        val now = Calendar.getInstance()
        val start = when (kind) {
            EXTRA_KIND_WEEKLY -> (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                val dow = get(Calendar.DAY_OF_WEEK)
                add(Calendar.DAY_OF_YEAR, if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow)
            }
            EXTRA_KIND_MONTHLY -> (now.clone() as Calendar).apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            else -> (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
        }
        val end = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }

        val totals = LedgerRepository.rangeTotals(context, start.timeInMillis, end.timeInMillis)
        if (totals.expense == 0.0 && totals.income == 0.0) {
            val text = "还没有账目，打开记一笔记录今天的收支吧。"
            return Summary(text = text, critical = "无账目")
        }
        val prefix = when (kind) {
            EXTRA_KIND_WEEKLY -> "本周"
            EXTRA_KIND_MONTHLY -> "本月"
            else -> "今天"
        }
        val headline = "${prefix}共 ${totals.count} 笔"
        val detail = "支出 ¥ %,.2f · 收入 ¥ %,.2f".format(totals.expense, totals.income)
        return Summary(
            text = "$headline：$detail",
            critical = "$prefix${totals.count}笔",
        )
    }

    companion object {
        const val EXTRA_KIND = "kind"
        const val EXTRA_TITLE = "title"
        const val EXTRA_KIND_DAILY = "daily"
        const val EXTRA_KIND_WEEKLY = "weekly"
        const val EXTRA_KIND_MONTHLY = "monthly"
        private const val CHANNEL = "ledger_reminder"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
