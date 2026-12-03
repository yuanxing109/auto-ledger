package com.eta.autoledger.data

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 极简 WebDAV 客户端。
 *
 * 只做备份需要的四件事：建目录、上传、下载、列目录。
 * 坚果云、群晖、Nextcloud、TeraCloud 都支持这套最小集合。
 * 所有方法都是阻塞的，调用方负责放在 IO 线程。
 */
object WebDavClient {

    private const val CONNECT_MS = 15_000
    private const val READ_MS = 60_000
    private val propfindBody =
        "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>"
            .toRequestBody("application/xml; charset=utf-8".toMediaType())

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(READ_MS.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(READ_MS.toLong(), TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** 一次 WebDAV 操作的目标目录。 */
    data class Target(val dir: String, val user: String, val pass: String) {
        val normalized: String get() = dir.trim().trimEnd('/')
        fun file(name: String): String = "$normalized/$name"
        fun child(segment: String): Target {
            val safe = segment.trim().trim('/')
            require(safe.isNotEmpty() && safe != "." && safe != "..") { "WebDAV 子目录无效" }
            return copy(dir = "$normalized/$safe")
        }
    }

    data class RemoteFile(val bytes: ByteArray, val etag: String?)

    class PreconditionFailedException(url: String) :
        IOException("云端文件已被其他设备更新，需要重新合并：$url")

    /** 把设置项转成 Target，未配置完整返回 null。 */
    fun target(prefs: com.eta.autoledger.AppPrefs): Target? =
        if (!prefs.davConfigured()) null else Target(prefs.davUrl, prefs.davUser, prefs.davPass)

    /**
     * 连通性检查：建目录 + 写探针 + 删探针。
     * 失败抛 [IOException]，消息可直接展示给用户。
     */
    fun test(target: Target): String {
        ensureDir(target)
        val probe = ".autoledger_probe"
        put(target, target.file(probe), "ok".toByteArray())
        delete(target, probe)
        return "连接正常"
    }

    /**
     * 逐级确认目录。先 PROPFIND 判断是否存在，只有 404 才创建。
     * 坚果云等服务的账号根目录通常允许访问但不允许 MKCOL，直接创建会返回 403。
     */
    fun ensureDir(target: Target) {
        for (prefix in directoryPrefixes(target.normalized)) {
            val probe = propfindStatus(target, prefix)
            if (probe in 200..299 || probe == 301 || probe == 302) continue
            if (probe != 404) {
                throw IOException("访问目录失败：$prefix，HTTP $probe")
            }
            val code = request(target, "MKCOL", prefix, null)
            // 201 新建成功；405/301 表示并发或服务器已完成创建。
            if (code !in 200..299 && code != 405 && code != 301) {
                throw IOException("创建目录失败：$prefix，HTTP $code")
            }
        }
    }

    private fun propfindStatus(target: Target, url: String): Int {
        val request = newRequest(target, "PROPFIND", url, propfindBody)
            .header("Depth", "0")
            .build()
        return client.newCall(request).execute().use { it.code }
    }

    internal fun directoryPrefixes(dir: String): List<String> {
        val url = dir.toHttpUrlOrNull() ?: throw IOException("WebDAV 地址无效")
        var prefix = url.newBuilder()
            .encodedUsername("")
            .encodedPassword("")
            .encodedPath("/")
            .encodedQuery(null)
            .encodedFragment(null)
            .build()
        return buildList {
            for (segment in url.encodedPathSegments) {
                if (segment.isEmpty()) continue
                prefix = prefix.newBuilder().addEncodedPathSegment(segment).build()
                add(prefix.toString())
            }
        }
    }

    fun put(target: Target, url: String, bytes: ByteArray) {
        val code = request(target, "PUT", url, bytes)
        if (code !in 200..299) throw IOException("上传失败：HTTP $code")
    }

    /** 上传到目录下的固定文件名。 */
    fun upload(target: Target, name: String, bytes: ByteArray) = put(target, target.file(name), bytes)

    /** 下载同步文件并保留 ETag，供条件上传防止并发覆盖。 */
    fun downloadWithMetadata(target: Target, name: String): RemoteFile? {
        val url = target.file(name)
        return client.newCall(newRequest(target, "GET", url, null).build()).execute().use { response ->
            when {
                response.code == 404 -> null
                response.isSuccessful -> RemoteFile(
                    bytes = response.body?.bytes() ?: ByteArray(0),
                    etag = response.header("ETag")?.takeIf(String::isNotBlank),
                )
                else -> throw IOException("下载失败：HTTP ${response.code}")
            }
        }
    }

    /** 文件不存在返回 null。 */
    fun download(target: Target, name: String): ByteArray? =
        downloadWithMetadata(target, name)?.bytes

    /**
     * 带并发保护的 PUT。
     *
     * createOnly 对应 If-None-Match: *，首次创建文件时使用；已有文件必须携带 ETag，
     * 服务器返回 412 时由同步管理器重新下载并合并。
     */
    fun uploadConditional(
        target: Target,
        name: String,
        bytes: ByteArray,
        etag: String?,
        createOnly: Boolean,
    ) {
        val url = target.file(name)
        val builder = newRequest(target, "PUT", url, bytes.toRequestBody())
        if (createOnly) {
            builder.header("If-None-Match", "*")
        } else if (!etag.isNullOrBlank()) {
            builder.header("If-Match", etag)
        }
        val code = client.newCall(builder.build()).execute().use { it.code }
        if (code == 412) throw PreconditionFailedException(url)
        if (code !in 200..299) throw IOException("上传失败：HTTP $code")
    }

    /** 列目录里的文件名（不含路径）。 */
    fun list(target: Target): List<String> {
        val request = newRequest(target, "PROPFIND", target.normalized, propfindBody)
            .header("Depth", "1")
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("列目录失败：HTTP ${response.code}")
            val text = response.body?.string().orEmpty()
            Regex("<(?:d:|D:)?href>([^<]+)</(?:d:|D:)?href>")
                .findAll(text)
                .map { it.groupValues[1].trim().trimEnd('/').substringAfterLast('/') }
                .filter { it.isNotEmpty() && it != target.normalized.substringAfterLast('/') }
                .distinct()
                .toList()
        }
    }

    fun delete(target: Target, name: String) {
        val code = request(target, "DELETE", target.file(name), null)
        if (code !in 200..299 && code != 404) throw IOException("删除失败：HTTP $code")
    }

    // ---------------- 内部 ----------------

    private fun request(target: Target, method: String, url: String, body: ByteArray?): Int {
        val requestBody = body?.toRequestBody()
        val request = newRequest(target, method, url, requestBody).build()
        return client.newCall(request).execute().use { it.code }
    }

    private fun newRequest(
        target: Target,
        method: String,
        url: String,
        body: RequestBody?,
    ): Request.Builder = Request.Builder()
        .url(url)
        .method(method, body)
        .header("Authorization", Credentials.basic(target.user, target.pass, UTF_8))
}
