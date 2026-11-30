package com.eta.autoledger.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 自动记账 Live Updates 流程卡的动作接收器：确认、清除、超时三个入口。
 * 动作本身无副作用写入，状态推进都收口到 [BillFlowCoordinator]。
 *
 * 用 `goAsync()` 延长广播生命周期：确认后会异步读库再更新通知，
 * 直接返回会让系统在读取完成前回收进程，结果卡就永远不出现。
 */
class BillFlowReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val entryId = intent.getLongExtra(EXTRA_ENTRY_ID, -1L)
        if (entryId <= 0L) return
        val appContext = context.applicationContext
        val notifyId = intent.getIntExtra(EXTRA_NOTIFY_ID, BillFlowCoordinator.flowNotifyId(entryId))
        val action = intent.action
        val pending = goAsync()
        scope.launch {
            try {
                when (action) {
                    ACTION_CONFIRM -> BillFlowCoordinator.confirm(appContext, notifyId, entryId)
                    ACTION_DISMISS -> BillFlowCoordinator.dismiss(appContext, notifyId, entryId)
                    ACTION_TIMEOUT -> BillFlowCoordinator.timeout(appContext, notifyId, entryId)
                    else -> Log.w(TAG, "未知流程动作，忽略")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "流程动作处理失败 entryId=$entryId", t)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "AutoLedger"
        const val ACTION_CONFIRM = "com.eta.autoledger.action.BILL_FLOW_CONFIRM"
        /** 用户左滑清除待确认卡：只撤销提醒，不自动确认。 */
        const val ACTION_DISMISS = "com.eta.autoledger.action.BILL_FLOW_DISMISS"
        const val ACTION_TIMEOUT = "com.eta.autoledger.action.BILL_FLOW_TIMEOUT"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_NOTIFY_ID = "notify_id"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
