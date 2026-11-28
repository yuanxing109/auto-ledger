package com.eta.autoledger.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.io.OutputStream

data class ExportedDocument(
    val uri: Uri,
    val displayName: String,
)

/** 把用户主动导出的账单写入所有文件管理器都能访问的公共下载目录。 */
object PublicExportStore {

    const val DIRECTORY_DISPLAY_PATH = "系统下载/AutoLedger"
    private const val DIRECTORY_NAME = "AutoLedger"
    private const val MAX_COLLISION_ATTEMPTS = 100

    /**
     * Android 10 及以上通过 MediaStore.Downloads 直接贡献公共文件，无需存储权限。
     * Android 9 及以下回退到公共 Downloads 目录，运行时权限由页面申请。
     */
    fun save(
        context: Context,
        baseName: String,
        extension: String,
        mimeType: String,
        writeBody: (OutputStream) -> Unit,
    ): ExportedDocument {
        val safeBaseName = sanitizeBaseName(baseName)
        val safeExtension = extension.trim().trimStart('.').lowercase()
        require(safeBaseName.isNotBlank()) { "导出文件名不能为空" }
        require(safeExtension.isNotBlank()) { "导出文件扩展名不能为空" }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, safeBaseName, safeExtension, mimeType, writeBody)
        } else {
            saveToLegacyPublicDownloads(context, safeBaseName, safeExtension, mimeType, writeBody)
        }
    }

    internal fun candidateName(baseName: String, extension: String, attempt: Int): String =
        if (attempt <= 0) {
            "$baseName.$extension"
        } else {
            "${baseName}_$attempt.$extension"
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveWithMediaStore(
        context: Context,
        baseName: String,
        extension: String,
        mimeType: String,
        writeBody: (OutputStream) -> Unit,
    ): ExportedDocument {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$DIRECTORY_NAME/"
        var displayName = candidateName(baseName, extension, 0)
        var uri: Uri? = null

        for (attempt in 0 until MAX_COLLISION_ATTEMPTS) {
            displayName = candidateName(baseName, extension, attempt)
            if (mediaDisplayNameExists(resolver, collection, displayName)) continue
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = resolver.insert(collection, values)
            if (uri != null) break
        }

        val target = uri ?: throw IOException("无法在系统下载目录创建文件")
        try {
            val output = resolver.openOutputStream(target, "w")
                ?: throw IOException("无法打开导出文件")
            output.use(writeBody)
            val ready = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            val updated = resolver.update(target, ready, null, null)
            if (updated != 1) throw IOException("无法发布导出文件")
        } catch (error: Throwable) {
            runCatching { resolver.delete(target, null, null) }
            throw error
        }
        return ExportedDocument(target, displayName)
    }

    private fun mediaDisplayNameExists(
        resolver: android.content.ContentResolver,
        collection: Uri,
        displayName: String,
    ): Boolean = runCatching {
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )?.use { cursor -> cursor.moveToFirst() } ?: false
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun saveToLegacyPublicDownloads(
        context: Context,
        baseName: String,
        extension: String,
        mimeType: String,
        writeBody: (OutputStream) -> Unit,
    ): ExportedDocument {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val directory = File(downloads, DIRECTORY_NAME)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("无法创建系统下载目录")
        }
        if (!directory.isDirectory) throw IOException("系统下载目录不可用")

        val file = (0 until MAX_COLLISION_ATTEMPTS)
            .asSequence()
            .map { attempt -> File(directory, candidateName(baseName, extension, attempt)) }
            .firstOrNull { !it.exists() }
            ?: throw IOException("导出文件重名过多")

        try {
            file.outputStream().use(writeBody)
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mimeType), null)
        return ExportedDocument(Uri.fromFile(file), file.name)
    }

    private fun sanitizeBaseName(raw: String): String = raw
        .trim()
        .replace(Regex("""[\\/:*?\"<>|\u0000-\u001F]+"""), "_")
        .trim('.', ' ')
        .take(96)
}
