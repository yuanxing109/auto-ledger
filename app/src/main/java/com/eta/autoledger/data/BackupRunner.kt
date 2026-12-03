package com.eta.autoledger.data

import android.content.Context
import com.eta.autoledger.AppPrefs

/** 兼容旧调用方的 WebDAV 入口；新 UI 直接调用 [WebDavSyncManager] 以展示分阶段进度。 */
object BackupRunner {

    private const val AUTO_INTERVAL_MS = 20L * 60 * 60 * 1000

    data class Result(val ok: Boolean, val message: String)

    /** 兼容旧“立即备份”名称：创建只增历史快照，不修改同步文件。 */
    suspend fun backup(context: Context, prefs: AppPrefs): Result =
        WebDavSyncManager.createSnapshot(context, prefs).toLegacyResult()

    /** 兼容旧恢复入口：恢复旧入口仍表示双向同步。 */
    suspend fun restore(context: Context, prefs: AppPrefs): Result =
        WebDavSyncManager.sync(context, prefs).toLegacyResult()

    /** 后台只创建历史快照，绝不自动执行双向合并。 */
    suspend fun autoBackupIfDue(context: Context, prefs: AppPrefs): Result? {
        if (!prefs.davAuto || !prefs.davConfigured()) return null
        val now = System.currentTimeMillis()
        if (now - prefs.davLastBackupAt < AUTO_INTERVAL_MS) return null
        return backup(context, prefs)
    }

    private fun WebDavSyncManager.Result.toLegacyResult(): Result =
        Result(ok = ok, message = message)
}
