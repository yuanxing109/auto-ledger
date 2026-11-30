package com.eta.autoledger.update

import android.util.Log
import com.eta.autoledger.BuildConfig
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** GitHub 上检测到的新版本信息。 */
data class UpdateInfo(
    val versionName: String,
    val changelog: String,
    val apkUrl: String,
    val releaseUrl: String,
)

/**
 * 应用内更新检测：读取 GitHub Releases 最新版并与本地版本比较。
 *
 * 只在「关于」页由用户手动触发，不做启动静默检查，避免无谓网络请求，
 * 也保持「不设服务器、不上传统计」的隐私承诺。任何异常都返回失败结果，不抛出。
 */
object UpdateChecker {

    private const val TAG = "AutoLedger"
    private const val API_URL =
        "https://api.github.com/repos/yuanxing109/auto-ledger/releases/latest"
    private const val TIMEOUT_MS = 12_000

    /** Releases 网页地址，供限流或下载失败时用浏览器兜底。 */
    const val RELEASES_PAGE_URL =
        "https://github.com/yuanxing109/auto-ledger/releases/latest"

    sealed interface Result {
        data class Available(val info: UpdateInfo) : Result
        data object UpToDate : Result
        data class Failed(
            val message: String,
            /** GitHub 未认证 API 限流（60 次/小时/IP），需要给用户浏览器兜底。 */
            val rateLimited: Boolean = false,
        ) : Result
    }

    /** 当前安装的版本名，例如 1.2.2。 */
    fun currentVersion(): String = BuildConfig.VERSION_NAME

    suspend fun check(): Result = runCatching {
        // 网络与解析都必须离开主线程；调用方多为 Compose 的 rememberCoroutineScope
        val json = withContext(Dispatchers.IO) { fetchReleaseJson() }
        parseRelease(json)
    }.getOrElse { error ->
        Log.w(TAG, "检查更新失败", error)
        failureFor((error as? HttpStatusException)?.code)
    }

    /** 纯函数：把 HTTP 状态码映射成面向用户的失败结果，便于单测。 */
    internal fun failureFor(code: Int?): Result.Failed = when {
        code == 403 || code == 429 -> Result.Failed(
            message = "GitHub 请求过于频繁，请稍后再试",
            rateLimited = true,
        )
        code != null -> Result.Failed("GitHub 返回异常（HTTP " + code + "），请稍后重试")
        else -> Result.Failed("检查更新失败，请检查网络后重试")
    }

    private fun fetchReleaseJson(): String {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "AutoLedger-Android")
        }
        return try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw HttpStatusException(code)
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** 携带 HTTP 状态码的异常，便于上层区分限流与一般故障。 */
    private class HttpStatusException(val code: Int) : IllegalStateException("HTTP " + code)

    /** 解析 GitHub Release JSON；只有远端版本严格更高时才返回可更新。 */
    internal fun parseRelease(rawJson: String): Result {
        val json = JSONObject(rawJson)
        val tag = json.optString("tag_name").trim()
        if (tag.isEmpty()) return Result.Failed("发布信息缺少版本号")
        val remoteVersion = tag.removePrefix("v").removePrefix("V").trim()

        val releaseUrl = json.optString("html_url").trim()
        val changelog = json.optString("body").trim()
        val apkUrl = findApkUrl(json)

        if (!isNewer(remoteVersion, currentVersion())) return Result.UpToDate
        if (apkUrl.isBlank()) return Result.Failed("该版本未提供 APK 安装包")

        return Result.Available(
            UpdateInfo(
                versionName = remoteVersion,
                changelog = changelog,
                apkUrl = apkUrl,
                releaseUrl = releaseUrl,
            ),
        )
    }

    /** 从 assets 里挑第一个 .apk 的浏览器下载地址。 */
    private fun findApkUrl(json: JSONObject): String {
        val assets = json.optJSONArray("assets") ?: return ""
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val download = asset.optString("browser_download_url").trim()
            if (download.isNotBlank()) return download
        }
        return ""
    }

    /**
     * 语义化版本比较：按点分段逐段比数值。
     * 1.10.0 必须大于 1.9.0，所以不能直接比字符串。
     */
    internal fun isNewer(remote: String, local: String): Boolean {
        val a = remote.split(".", "-", "+").filter { it.isNotEmpty() }
        val b = local.split(".", "-", "+").filter { it.isNotEmpty() }
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrNull(i)
            val y = b.getOrNull(i)
            val xn = x?.toIntOrNull()
            val yn = y?.toIntOrNull()
            when {
                xn != null && yn != null -> if (xn != yn) return xn > yn
                x != null && y == null -> return true
                x == null && y != null -> return false
                else -> {
                    val cmp = (x ?: "").compareTo(y ?: "")
                    if (cmp != 0) return cmp > 0
                }
            }
        }
        return false
    }
}
