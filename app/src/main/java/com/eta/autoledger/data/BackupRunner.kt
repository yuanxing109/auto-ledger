package com.eta.autoledger.data

import android.content.Context
import com.eta.autoledger.AppPrefs

/** 兼容旧调用方的 WebDAV 入口；新 UI 直接调用 [WebDavSyncManager] 以展示分阶段进度。 */
object BackupRunner {

    const val FILE_LATEST = WebDavSyncManager.FILE_DATA
    private const val AUTO_INTERVAL_MS = 20L * 60 * 60 * 1000

    data class Result(val ok: Boolean, val message: String)

    /** 兼容旧“立即备份”名称：只上传，不合并云端。 */
    suspend fun backup(context: Context, prefs: AppPrefs): Result =
        WebDavSyncManager.uploadOnly(context, prefs).toLegacyResult()

    /** 兼容旧恢复入口：现在恢复即双向同步。 */
    suspend fun restore(context: Context, prefs: AppPrefs): Result =
        WebDavSyncManager.sync(context, prefs).toLegacyResult()

    /** 后台自动任务同样执行双向同步，避免单向覆盖云端较新的数据。 */
    suspend fun autoBackupIfDue(context: Context, prefs: AppPrefs): Result? {
        if (!prefs.davAuto || !prefs.davConfigured()) return null
        val now = System.currentTimeMillis()
        if (now - prefs.davLastAt < AUTO_INTERVAL_MS) return null
        return restore(context, prefs)
    }

    private fun WebDavSyncManager.Result.toLegacyResult(): Result =
        Result(ok = ok, message = message)
}
