package com.eta.autoledger.update

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit

/** 最近一次成功检查更新的持久缓存。失败结果不缓存，允许用户立即重试。 */
object UpdateCheckCache {

    const val TTL_MS = 6L * 60L * 60L * 1000L

    private const val PREFS_NAME = "update_check_cache"
    private const val KEY_CHECKED_AT = "checked_at"
    private const val KEY_ELAPSED_AT = "elapsed_at"
    private const val KEY_BOOT_COUNT = "boot_count"
    private const val KEY_STATE = "state"
    private const val KEY_VERSION = "version"
    private const val KEY_CHANGELOG = "changelog"
    private const val KEY_RELEASE_URL = "release_url"

    private const val STATE_AVAILABLE = "available"
    private const val STATE_UP_TO_DATE = "up_to_date"

    fun load(
        context: Context,
        now: Long = System.currentTimeMillis(),
        elapsedNow: Long = SystemClock.elapsedRealtime(),
        currentBootId: Int = bootCount(context),
    ): UpdateChecker.Result? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val checkedAt = prefs.getLong(KEY_CHECKED_AT, 0L)
        val elapsedAt = prefs.getLong(KEY_ELAPSED_AT, 0L)
        val savedBootCount = prefs.getInt(KEY_BOOT_COUNT, -1)
        if (!isFresh(checkedAt, now, elapsedAt, elapsedNow, savedBootCount, currentBootId)) return null
        return when (prefs.getString(KEY_STATE, "")) {
            STATE_UP_TO_DATE -> UpdateChecker.Result.UpToDate
            STATE_AVAILABLE -> {
                val version = prefs.getString(KEY_VERSION, "").orEmpty()
                if (version.isBlank()) return null
                if (!UpdateChecker.isNewer(version, UpdateChecker.currentVersion())) {
                    return UpdateChecker.Result.UpToDate
                }
                UpdateChecker.Result.Available(
                    UpdateInfo(
                        versionName = version,
                        changelog = prefs.getString(KEY_CHANGELOG, "").orEmpty(),
                        releaseUrl = prefs.getString(KEY_RELEASE_URL, "").orEmpty()
                            .ifBlank { UpdateChecker.RELEASES_PAGE_URL },
                    ),
                )
            }
            else -> null
        }
    }

    fun save(
        context: Context,
        result: UpdateChecker.Result,
        now: Long = System.currentTimeMillis(),
        elapsedAt: Long = SystemClock.elapsedRealtime(),
        bootId: Int = bootCount(context),
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        when (result) {
            is UpdateChecker.Result.Available -> prefs.edit {
                putLong(KEY_CHECKED_AT, now)
                putLong(KEY_ELAPSED_AT, elapsedAt)
                putInt(KEY_BOOT_COUNT, bootId)
                putString(KEY_STATE, STATE_AVAILABLE)
                putString(KEY_VERSION, result.info.versionName)
                putString(KEY_CHANGELOG, result.info.changelog)
                putString(KEY_RELEASE_URL, result.info.releaseUrl)
            }
            UpdateChecker.Result.UpToDate -> prefs.edit {
                putLong(KEY_CHECKED_AT, now)
                putLong(KEY_ELAPSED_AT, elapsedAt)
                putInt(KEY_BOOT_COUNT, bootId)
                putString(KEY_STATE, STATE_UP_TO_DATE)
                remove(KEY_VERSION)
                remove(KEY_CHANGELOG)
                remove(KEY_RELEASE_URL)
            }
            is UpdateChecker.Result.Failed -> Unit
        }
    }

    internal fun isFresh(checkedAt: Long, now: Long): Boolean {
        val wallAge = now - checkedAt
        return checkedAt > 0L && wallAge in 0 until TTL_MS
    }

    internal fun isFresh(
        checkedAt: Long,
        now: Long,
        elapsedAt: Long,
        elapsedNow: Long,
        savedBootId: Int = -1,
        currentBootId: Int = -1,
    ): Boolean {
        if (savedBootId >= 0 && savedBootId == currentBootId && elapsedAt > 0L && elapsedNow >= elapsedAt) {
            val monotonicAge = elapsedNow - elapsedAt
            return monotonicAge in 0 until TTL_MS
        }
        return isFresh(checkedAt, now)
    }

    private fun bootCount(context: Context): Int = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)
}
