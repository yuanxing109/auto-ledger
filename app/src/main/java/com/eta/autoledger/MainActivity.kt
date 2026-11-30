package com.eta.autoledger

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.service.HealthJobService
import com.eta.autoledger.ui.LedgerApp
import com.eta.autoledger.ui.share.ReportShareExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var openAddRequest by mutableIntStateOf(0)
    private var openEditEntryId by mutableStateOf(0L)
    private var pendingEditEntry by mutableStateOf<LedgerEntry?>(null)
    private var editEntryError by mutableStateOf<String?>(null)

    companion object {
        const val EXTRA_OPEN_AI_SETTINGS = "open_ai_settings"
        const val EXTRA_OPEN_ADD = "open_add"
        /** 通知「编辑」动作携带的账目主键；0 表示无编辑请求。 */
        const val EXTRA_EDIT_ENTRY_ID = "edit_entry_id"
        private const val REQ_POST_NOTIFICATIONS = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 清理上次进程异常结束时遗留的过期分享图片。
        ReportShareExporter.cleanup(this)
        // 加密存储（AI Key / WebDAV 密码）首次初始化要走 Android Keystore，
        // 提前在后台线程预热，避免用户点进设置页时才在主线程付这笔开销。
        SecurePrefs.warmUp(this)
        // 幂等：每次冷启动确认自愈心跳还在（系统清理后台任务后会把它丢掉）
        HealthJobService.schedule(this)
        // 定时云备份（未配置 WebDAV 时任务空转，代价可忽略）
        com.eta.autoledger.service.BackupJobService.schedule(this)
        // 幂等重排提醒：开机接收器之外再兜一层，避免闹钟被系统静默清空后长期失效
        com.eta.autoledger.reminder.ReminderScheduler.rescheduleAll(this)
        // 周期记账：先排每日任务，再立刻补跑一次（用户可能几天没开 App）
        com.eta.autoledger.service.RecurringWorker.schedule(this)
        com.eta.autoledger.service.RecurringWorker.runNow(this)
        // Android 13+ 通知权限：不在这里申请的话，自动记账/提醒通知会被静默丢弃
        ensureNotificationPermission()
        consumeOpenAdd(intent)
        consumeOpenEdit(intent)
        loadPendingEditEntry()
        setContent {
            LedgerApp(
                openAiSettings = intent.getBooleanExtra(EXTRA_OPEN_AI_SETTINGS, false),
                openAddRequest = openAddRequest,
                openEditEntry = pendingEditEntry,
                onEditEntryConsumed = ::consumePendingEditEntry,
                editEntryError = editEntryError,
                onEditEntryErrorConsumed = { editEntryError = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenAdd(intent)
        consumeOpenEdit(intent)
        loadPendingEditEntry()
    }

    override fun onDestroy() {
        ReportShareExporter.cleanup(this)
        super.onDestroy()
    }

    private fun consumeOpenAdd(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_ADD, false) == true) {
            openAddRequest++
            // 这是一次性导航事件；清理后 Activity 重建不会再次把用户切到「记一笔」。
            intent.removeExtra(EXTRA_OPEN_ADD)
        }
    }

    private fun consumeOpenEdit(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_EDIT_ENTRY_ID, 0L) ?: 0L
        if (id > 0L) {
            openEditEntryId = id
            intent?.removeExtra(EXTRA_EDIT_ENTRY_ID)
        }
    }

    /** 编辑页需要完整账目对象；后台读库后交给 [LedgerApp] 打开编辑层。 */
    private fun loadPendingEditEntry() {
        val id = openEditEntryId
        if (id <= 0L) return
        pendingEditEntry = null
        lifecycleScope.launch(Dispatchers.IO) {
            val entry = runCatching { LedgerRepository.dao(applicationContext).getById(id) }
                .getOrNull()
            withContext(Dispatchers.Main) {
                if (entry == null) {
                    // 通知「编辑」对应的账单可能已被撤销或删除，交给统一 Snackbar 提示
                    editEntryError = "账单已不存在"
                    openEditEntryId = 0L
                } else {
                    pendingEditEntry = entry
                }
            }
        }
    }

    /** 编辑页已打开，清掉一次性导航状态，避免 Activity 重建时重复打开。 */
    private fun consumePendingEditEntry() {
        openEditEntryId = 0L
        pendingEditEntry = null
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
        }
    }
}
