package com.eta.autoledger.update

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 下载结果：成功时给出本地 APK 文件，失败时给出兜底提示。 */
sealed interface DownloadResult {
    data class Success(val file: File, val source: String) : DownloadResult
    data class Failed(val message: String, val releaseUrl: String) : DownloadResult
}

/**
 * 多源 APK 下载。
 *
 * GitHub Release 资源在国内直连经常超时，这里按「直连 -> 加速前缀 1 -> 加速前缀 2」
 * 依次尝试，任意一个成功即停止。全部失败时返回 releaseUrl，由 UI 引导用户用浏览器打开。
 * 下载过程可上报进度，供 UI 显示百分比。
 */
object UpdateDownloader {

    private const val TAG = "AutoLedger"
    private const val TIMEOUT_MS = 20_000
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    /** 公共加速前缀；前缀为空表示直连 GitHub。 */
    private val MIRROR_PREFIXES = listOf("", "https://ghfast.top/", "https://ghproxy.net/")

    /** 生成候选地址：直连 + 两个公共加速前缀。 */
    internal fun candidateUrls(originalUrl: String): List<String> =
        MIRROR_PREFIXES.map { prefix -> if (prefix.isEmpty()) originalUrl else prefix + originalUrl }

    /**
     * 依次尝试各镜像源，返回第一个成功的 APK 文件。
     * [onProgress] 接收 0..1 的进度，拿不到总长度时传 null。
     */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (Float?) -> Unit = {},
    ): DownloadResult {
        val target = File(context.cacheDir, "update/AutoLedger-${info.versionName}.apk")
        target.parentFile?.mkdirs()

        val urls = candidateUrls(info.apkUrl)
        val errors = mutableListOf<String>()

        for (url in urls) {
            val label = sourceLabel(url)
            val result = runCatching {
                withContext(Dispatchers.IO) { fetchTo(url, target, onProgress) }
            }
            if (result.isSuccess) {
                Log.i(TAG, "更新包下载成功：来源=" + label)
                return DownloadResult.Success(target, label)
            }
            val error = result.exceptionOrNull()
            Log.w(TAG, "下载失败：来源=" + label, error)
            errors += label + "：" + (error?.message ?: "未知错误")
            runCatching { if (target.exists()) target.delete() }
        }

        return DownloadResult.Failed(
            message = "下载失败，已尝试直连与 2 个加速源",
            releaseUrl = info.releaseUrl.ifBlank { info.apkUrl },
        )
    }

    private fun fetchTo(url: String, target: File, onProgress: (Float?) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "AutoLedger-Android")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP " + code)
            val total = connection.contentLengthLong.takeIf { it > 0L }
            if (total != null && total > MAX_APK_BYTES) error("安装包体积异常")

            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written > MAX_APK_BYTES) error("安装包体积异常")
                        onProgress(total?.let { (written.toFloat() / it).coerceIn(0f, 1f) })
                    }
                }
            }
            if (target.length() <= 0L) error("下载内容为空")
        } finally {
            connection.disconnect()
        }
    }

    /** 给用户看的来源名称。 */
    private fun sourceLabel(url: String): String = when {
        url.contains("ghfast.top") -> "加速源 1"
        url.contains("ghproxy.net") -> "加速源 2"
        else -> "GitHub 直连"
    }
}
