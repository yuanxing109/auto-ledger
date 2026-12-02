package com.eta.autoledger.notification

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.eta.autoledger.MainActivity
import com.eta.autoledger.R
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.NotifyBill
import com.eta.autoledger.service.BillNotifier
import com.eta.autoledger.service.UndoBillReceiver
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 自动记账 Live Updates 状态机（issue 6）：每笔账单使用独立的通知 id，
 * 待确认（展示分类/子类，带「确认」「编辑」动作）-> 已记账 -> 主动撤下。
 *
 * 账单本体在入库链路里已经落库（零数据丢失），这里只负责通知状态：
 * 「确认」= 认可当前分类，推进到结果卡；「编辑」= 跳编辑页改分类；
 * 60 秒无操作按确认处理；用户左滑清除只撤销提醒，绝不推进状态。
 * 所有可变状态都按 notifyId 隔离，多笔账单并发时互不覆盖、互不取消。
 */
object BillFlowCoordinator {

    private const val TAG = "AutoLedger"

    /** 待确认停留窗口；到期视为用户认可当前分类与子类。 */
    private const val CONFIRM_WINDOW_MS = 60_000L

    /** 已记账结果的展示时长，结束后主动撤下。 */
    private const val RESULT_AUTO_CANCEL_MS = 6_000L

    /** 通知 id 基址；实际 id 由 [flowNotifyId] 按 entryId 派生。 */
    private const val NOTIFY_ID_BASE = 9501

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 每笔账单各自的超时回执，按通知 id 隔离。 */
    private val timeoutRunnables = ConcurrentHashMap<Int, Runnable>()

    /**
     * 单笔账单的通知 id：同一 entryId 在待确认与已记账阶段保持同 id，
     * 不同 entryId 得到不同 id，避免多笔账单互相覆盖。
     */
    internal fun flowNotifyId(entryId: Long): Int =
        (NOTIFY_ID_BASE + (entryId % 1000).toInt()).coerceAtLeast(NOTIFY_ID_BASE)

    /**
     * 流程入口：账单已入库（含默认子类），发待确认卡并安排超时自动确认。
     * @return 是否成功接管了提醒；false 时调用方回退普通单笔通知。
     */
    fun postPending(context: Context, bill: NotifyBill, entryId: Long): Boolean {
        if (entryId <= 0L) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return postPendingCore(
            entryId = entryId,
            send = { notifyId ->
                BillNotifier.ensureChannel(context)
                manager.notify(notifyId, pendingNotification(context, notifyId, bill, entryId))
            },
            onTimeout = { notifyId, id ->
                scope.launch { timeout(context, notifyId, id) }
            },
        )
    }

    /**
     * 通知状态的核心编排，与 Android 通知构造解耦，便于并发行为测试。
     *
     * 先发送、成功后才登记定时器；发送抛异常时清掉本次可能登记的定时器，
     * 保证不会出现「通知没显示、60 秒后却凭空弹出结果卡」。
     */
    internal fun postPendingCore(
        entryId: Long,
        send: (notifyId: Int) -> Unit,
        onTimeout: (notifyId: Int, entryId: Long) -> Unit = { _, _ -> },
    ): Boolean {
        if (entryId <= 0L) return false
        val notifyId = flowNotifyId(entryId)
        return runCatching {
            send(notifyId)
            scheduleAutoConfirm(notifyId, entryId, onTimeout)
            true
        }.getOrElse {
            cancelAutoConfirm(notifyId)
            Log.w(TAG, "待确认通知发送失败，账单保持静默入库 entryId=$entryId", it)
            false
        }
    }

    /** 「确认」动作：认可当前分类，推进到已记账结果卡。 */
    suspend fun confirm(context: Context, notifyId: Int, entryId: Long) {
        cancelAutoConfirm(notifyId)
        notifyResult(context, notifyId, entryId)
    }

    /** 超时自动确认：与用户点「确认」等价。 */
    suspend fun timeout(context: Context, notifyId: Int, entryId: Long) {
        notifyResult(context, notifyId, entryId)
    }

    /**
     * 用户左滑清除待确认卡：只撤掉这一笔的定时器与通知，
     * 不推进状态、不弹结果卡。
     */
    fun dismiss(context: Context, notifyId: Int, entryId: Long) {
        dismissCore(notifyId) { id ->
            context.getSystemService(NotificationManager::class.java)?.cancel(id)
        }
        Log.d(TAG, "待确认卡被清除，不自动确认 entryId=$entryId")
    }

    /** 清除流程卡的核心逻辑，与 Android 通知管理器解耦，便于测试。 */
    internal fun dismissCore(notifyId: Int, cancel: (notifyId: Int) -> Unit) {
        cancelAutoConfirm(notifyId)
        cancel(notifyId)
    }

    /** 「编辑」动作：清掉这一笔的流程卡，跳编辑页。 */
    fun edit(context: Context, notifyId: Int) {
        cancelAutoConfirm(notifyId)
        context.getSystemService(NotificationManager::class.java)?.cancel(notifyId)
    }

    private fun scheduleAutoConfirm(
        notifyId: Int,
        entryId: Long,
        onTimeout: (notifyId: Int, entryId: Long) -> Unit,
    ) {
        cancelAutoConfirm(notifyId)
        val runnable = Runnable {
            timeoutRunnables.remove(notifyId)
            runCatching { onTimeout(notifyId, entryId) }
                .onFailure { Log.w(TAG, "待确认自动确认失败 entryId=$entryId", it) }
        }
        timeoutRunnables[notifyId] = runnable
        mainHandler.postDelayed(runnable, CONFIRM_WINDOW_MS)
    }

    private fun cancelAutoConfirm(notifyId: Int) {
        timeoutRunnables.remove(notifyId)?.let(mainHandler::removeCallbacks)
    }

    /** 仅供测试断言定时器状态。 */
    internal fun pendingTimeoutCount(): Int = timeoutRunnables.size

    /** 仅供测试断言指定账单是否仍有定时器。 */
    internal fun hasPendingTimeout(notifyId: Int): Boolean = timeoutRunnables.containsKey(notifyId)

    /** 仅供测试清理状态。 */
    internal fun clearTimeoutsForTest() {
        timeoutRunnables.keys.toList().forEach { cancelAutoConfirm(it) }
    }

    private suspend fun notifyResult(context: Context, notifyId: Int, entryId: Long) {
        if (entryId <= 0L) return
        val entry = runCatching { LedgerRepository.dao(context).getById(entryId) }
            .getOrNull()
        val manager = context.getSystemService(NotificationManager::class.java)
        if (entry == null) {
            manager?.cancel(notifyId)
            return
        }
        runCatching {
            manager?.notify(notifyId, resultNotification(context, notifyId, entry))
            mainHandler.postDelayed({
                runCatching { manager?.cancel(notifyId) }
            }, RESULT_AUTO_CANCEL_MS)
        }.onFailure { Log.w(TAG, "已记账通知发送失败 entryId=$entryId", it) }
    }

    private fun pendingNotification(
        context: Context,
        notifyId: Int,
        bill: NotifyBill,
        entryId: Long,
    ): Notification {
        val summary = XiaomiHyperIslandNotifier.summarizeBill(bill)
        val title = summary.title
        val text = listOfNotNull(
            summary.direction,
            summary.category,
            summary.merchant,
            summary.account,
            summary.time,
        ).joinToString(" · ")
        val confirm = billFlowPending(context, notifyId, BillFlowReceiver.ACTION_CONFIRM, entryId)
        val nativeIsland = XiaomiHyperIslandNotifier.pendingPayload(context, bill, confirm)
        val builder = Notification.Builder(context, BillNotifier.CHANNEL_AUTO)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            // 点击正文进入编辑页，因此超级岛和普通通知都可以只保留一个确认动作。
            .setContentIntent(editPending(context, notifyId, entryId))
            // Live Update 硬性条件：必须 ongoing（FLAG_ONGOING_EVENT），
            // 否则系统会直接剥夺实况提升资格。待确认阶段由用户或超时结束。
            .setOngoing(true)
            .setDeleteIntent(
                billFlowPending(context, notifyId, BillFlowReceiver.ACTION_DISMISS, entryId),
            )
        nativeIsland?.let { builder.addExtras(it.resources) }
        builder.addAction(
            Notification.Action.Builder(
                null,
                "确认入账",
                confirm,
            ).build(),
        )
        IslandNotifier.applyLiveUpdateCompat(context, builder, title, summary.compact)
        val notification = builder.build()
        nativeIsland?.let { notification.extras.putString("miui.focus.param", it.jsonParam) }
        return notification
    }

    private fun resultNotification(context: Context, notifyId: Int, entry: LedgerEntry): Notification {
        val amountText = "¥" + String.format(Locale.CHINA, "%,.2f", entry.amount)
        val direction = when (entry.type) {
            "income" -> "收入"
            "expense" -> "支出"
            else -> "其他"
        }
        val label = entry.subCategory?.takeIf { it.isNotBlank() }
            ?.let { entry.category + "-" + it }
            ?: entry.category
        val title = "已记账 $amountText"
        val text = "$direction · $label · ${entry.note}"
        val undo = PendingIntent.getBroadcast(
            context,
            notifyId,
            Intent(context, UndoBillReceiver::class.java).apply {
                action = UndoBillReceiver.ACTION_UNDO
                putExtra(UndoBillReceiver.EXTRA_ENTRY_ID, entry.id)
                putExtra(UndoBillReceiver.EXTRA_NOTIFY_ID, notifyId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(context, BillNotifier.CHANNEL_AUTO)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent(context, notifyId))
            .setAutoCancel(true)
        builder.addAction(Notification.Action.Builder(null, "撤销", undo).build())
        IslandNotifier.applyLiveUpdateCompat(context, builder, title, "已记账")
        return builder.build()
    }

    private fun editPending(context: Context, notifyId: Int, entryId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            putExtra(MainActivity.EXTRA_EDIT_ENTRY_ID, entryId)
        }
        return PendingIntent.getActivity(
            context,
            notifyId + 100_000,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun billFlowPending(
        context: Context,
        notifyId: Int,
        action: String,
        entryId: Long,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            notifyId * 10 + actionCode(action),
            Intent(context, BillFlowReceiver::class.java).apply {
                this.action = action
                putExtra(BillFlowReceiver.EXTRA_NOTIFY_ID, notifyId)
                putExtra(BillFlowReceiver.EXTRA_ENTRY_ID, entryId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** 稳定的小整数，避免 hashCode 在不同进程间不保证一致导致 PendingIntent 不匹配。 */
    private fun actionCode(action: String): Int = when (action) {
        BillFlowReceiver.ACTION_CONFIRM -> 1
        BillFlowReceiver.ACTION_DISMISS -> 2
        BillFlowReceiver.ACTION_TIMEOUT -> 3
        else -> 9
    }

    private fun openAppIntent(context: Context, notifyId: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            notifyId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
