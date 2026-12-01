package com.eta.autoledger.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 更新检测的纯逻辑测试：版本比较与 Release 解析。 */
class UpdateCheckerTest {

    @Test
    fun `版本号按数值逐段比较`() {
        assertTrue(UpdateChecker.isNewer("1.10.0", "1.9.0"))
        assertTrue(UpdateChecker.isNewer("2.0.0", "1.99.99"))
        assertTrue(UpdateChecker.isNewer("1.2.3", "1.2"))
        assertFalse(UpdateChecker.isNewer("1.2.2", "1.2.2"))
        assertFalse(UpdateChecker.isNewer("1.2.1", "1.2.2"))
    }

    @Test
    fun `解析 release 时取版本更新日志与网页地址`() {
        val json = """
        {
          "tag_name": "v9.9.9",
          "html_url": "https://github.com/a/b/releases/tag/v9.9.9",
          "body": "修复若干问题",
          "assets": []
        }
        """.trimIndent()

        val result = UpdateChecker.parseRelease(json)
        assertTrue("远端版本更高时应返回可更新", result is UpdateChecker.Result.Available)
        val info = (result as UpdateChecker.Result.Available).info
        assertEquals("9.9.9", info.versionName)
        assertEquals("修复若干问题", info.changelog)
        assertEquals("https://github.com/a/b/releases/tag/v9.9.9", info.releaseUrl)
    }

    @Test
    fun `没有 APK 资源时仍可按版本提示并用浏览器打开 Release`() {
        val json = """
        {
          "tag_name": "v9.9.9",
          "html_url": "https://github.com/a/b/releases/tag/v9.9.9",
          "body": "更新说明",
          "assets": []
        }
        """.trimIndent()

        val result = UpdateChecker.parseRelease(json)
        assertTrue(result is UpdateChecker.Result.Available)
        val info = (result as UpdateChecker.Result.Available).info
        assertEquals("https://github.com/a/b/releases/tag/v9.9.9", info.releaseUrl)
    }

    @Test
    fun `更新检查缓存只在六小时内有效`() {
        val now = 1_800_000_000_000L
        assertTrue(UpdateCheckCache.isFresh(now - 1L, now))
        assertTrue(UpdateCheckCache.isFresh(now - UpdateCheckCache.TTL_MS + 1L, now))
        assertFalse(UpdateCheckCache.isFresh(now - UpdateCheckCache.TTL_MS, now))
        assertFalse(UpdateCheckCache.isFresh(0L, now))
        assertFalse("系统时间回拨时不能无限复用缓存", UpdateCheckCache.isFresh(now + 1L, now))
        assertFalse(
            "同一开机周期内以单调时钟判断真实过期",
            UpdateCheckCache.isFresh(
                checkedAt = now,
                now = now + 60_000L,
                elapsedAt = 1_000L,
                elapsedNow = 1_000L + UpdateCheckCache.TTL_MS,
                savedBootId = 7,
                currentBootId = 7,
            ),
        )
        assertFalse(
            "重启后不能使用清零的 elapsedRealtime",
            UpdateCheckCache.isFresh(
                checkedAt = now,
                now = now + UpdateCheckCache.TTL_MS,
                elapsedAt = 60_000L,
                elapsedNow = 70_000L,
                savedBootId = 7,
                currentBootId = 8,
            ),
        )
    }

    @Test
    fun `低于本地版本时判定为最新`() {
        val json = """
        {
          "tag_name": "v0.0.1",
          "html_url": "https://x",
          "body": "",
          "assets": []
        }
        """.trimIndent()

        assertEquals(UpdateChecker.Result.UpToDate, UpdateChecker.parseRelease(json))
    }

    @Test
    fun `非法或预发布 tag 不产生更新结果`() {
        val prerelease = """
        {"tag_name":"v9.9.9-beta","html_url":"https://x","body":"","assets":[]}
        """.trimIndent()
        val invalid = """
        {"tag_name":"latest","html_url":"https://x","body":"","assets":[]}
        """.trimIndent()

        assertTrue(UpdateChecker.parseRelease(prerelease) is UpdateChecker.Result.Failed)
        assertTrue(UpdateChecker.parseRelease(invalid) is UpdateChecker.Result.Failed)
    }

    @Test
    fun `403 与 429 标记为限流`() {
        val forbidden = UpdateChecker.failureFor(403)
        assertTrue("403 应判定为限流", forbidden.rateLimited)
        assertTrue(forbidden.message.contains("过于频繁"))

        val throttled = UpdateChecker.failureFor(429)
        assertTrue("429 应判定为限流", throttled.rateLimited)

        val serverError = UpdateChecker.failureFor(500)
        assertFalse("500 不是限流", serverError.rateLimited)
        assertTrue(serverError.message.contains("500"))

        val network = UpdateChecker.failureFor(null)
        assertFalse("网络异常不是限流", network.rateLimited)
    }
}
