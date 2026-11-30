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
    fun `镜像候选包含直连与两个加速源`() {
        val original = "https://github.com/a/b/releases/download/v1/x.apk"
        val urls = UpdateDownloader.candidateUrls(original)

        assertEquals(3, urls.size)
        assertEquals(original, urls[0])
        assertEquals("https://ghfast.top/" + original, urls[1])
        assertEquals("https://ghproxy.net/" + original, urls[2])
    }

    @Test
    fun `解析 release 时取 apk 资源与更新日志`() {
        val json = """
        {
          "tag_name": "v9.9.9",
          "html_url": "https://github.com/a/b/releases/tag/v9.9.9",
          "body": "修复若干问题",
          "assets": [
            {"name": "notes.txt", "browser_download_url": "https://x/notes.txt"},
            {"name": "AutoLedger.apk", "browser_download_url": "https://x/app.apk"}
          ]
        }
        """.trimIndent()

        val result = UpdateChecker.parseRelease(json)
        assertTrue("远端版本更高时应返回可更新", result is UpdateChecker.Result.Available)
        val info = (result as UpdateChecker.Result.Available).info
        assertEquals("9.9.9", info.versionName)
        assertEquals("修复若干问题", info.changelog)
        assertEquals("https://x/app.apk", info.apkUrl)
    }

    @Test
    fun `低于本地版本时判定为最新`() {
        val json = """
        {
          "tag_name": "v0.0.1",
          "html_url": "https://x",
          "body": "",
          "assets": [{"name": "a.apk", "browser_download_url": "https://x/a.apk"}]
        }
        """.trimIndent()

        assertEquals(UpdateChecker.Result.UpToDate, UpdateChecker.parseRelease(json))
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
