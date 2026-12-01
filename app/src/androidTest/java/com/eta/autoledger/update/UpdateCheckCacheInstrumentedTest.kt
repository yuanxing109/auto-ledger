package com.eta.autoledger.update

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateCheckCacheInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("update_check_cache", Context.MODE_PRIVATE)

    @Before
    fun clear() = prefs.edit { clear() }

    @After
    fun tearDown() = prefs.edit { clear() }

    @Test
    fun 成功检查结果在六小时内跨进程读取() {
        val now = 1_800_000_000_000L
        val available = UpdateChecker.Result.Available(
            UpdateInfo(
                versionName = "9.9.9",
                changelog = "更新说明",
                releaseUrl = "https://github.com/a/b/releases/tag/v9.9.9",
            ),
        )

        UpdateCheckCache.save(context, available, now, elapsedAt = 1_000L, bootId = 7)
        val loaded = UpdateCheckCache.load(
            context,
            now + 60_000L,
            elapsedNow = 61_000L,
            currentBootId = 7,
        )

        assertTrue(loaded is UpdateChecker.Result.Available)
        assertEquals("9.9.9", (loaded as UpdateChecker.Result.Available).info.versionName)
        assertNull(
            UpdateCheckCache.load(
                context,
                now + UpdateCheckCache.TTL_MS,
                elapsedNow = 1_000L + UpdateCheckCache.TTL_MS,
                currentBootId = 7,
            ),
        )
    }

    @Test
    fun 最新版本结果同样缓存() {
        val now = 1_800_000_000_000L
        UpdateCheckCache.save(
            context,
            UpdateChecker.Result.UpToDate,
            now,
            elapsedAt = 2_000L,
            bootId = 7,
        )

        assertEquals(
            UpdateChecker.Result.UpToDate,
            UpdateCheckCache.load(context, now + 1L, elapsedNow = 2_001L, currentBootId = 7),
        )
    }

    @Test
    fun 失败结果不会缓存() {
        val now = 1_800_000_000_000L
        UpdateCheckCache.save(
            context,
            UpdateChecker.Result.Failed("网络失败"),
            now,
        )

        assertNull(UpdateCheckCache.load(context, now + 1L, elapsedNow = 1_001L))
    }
}
