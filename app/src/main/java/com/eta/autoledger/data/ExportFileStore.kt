package com.eta.autoledger.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream

data class ExportArtifact(
    val file: File,
    val displayName: String,
    val mimeType: String,
)

internal object ExportFileStore {
    const val DIRECTORY_NAME = "exports"
    private const val MAX_COLLISION_ATTEMPTS = 100

    fun create(
        context: Context,
        baseName: String,
        extension: String,
        mimeType: String,
        writeBody: (OutputStream) -> Unit,
    ): ExportArtifact {
        val directory = File(context.cacheDir, DIRECTORY_NAME).apply { mkdirs() }
        if (!directory.isDirectory) throw IOException("无法创建导出缓存目录")
        cleanup(directory)
        val safeExtension = extension.trim().trimStart('.').lowercase()
        val file = (0 until MAX_COLLISION_ATTEMPTS)
            .asSequence()
            .map { attempt ->
                File(directory, if (attempt == 0) "$baseName.$safeExtension" else "${baseName}_$attempt.$safeExtension")
            }
            .firstOrNull { !it.exists() }
            ?: throw IOException("导出文件重名过多")
        try {
            file.outputStream().use(writeBody)
            if (file.length() == 0L) throw IOException("导出文件为空")
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
        return ExportArtifact(file, file.name, mimeType)
    }

    fun copyTo(context: Context, artifact: ExportArtifact, target: Uri) {
        val output = context.contentResolver.openOutputStream(target, "wt")
            ?: throw IOException("无法打开另存目标")
        try {
            artifact.file.inputStream().use { input ->
                output.use { sink -> input.copyTo(sink) }
            }
        } catch (error: Throwable) {
            runCatching { context.contentResolver.delete(target, null, null) }
            throw error
        }
    }

    fun shareIntent(context: Context, artifact: ExportArtifact): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            artifact.file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = artifact.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(artifact.displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun delete(artifact: ExportArtifact?) {
        artifact?.file?.delete()
    }

    fun deleteAll(context: Context) {
        val directory = File(context.cacheDir, DIRECTORY_NAME)
        directory.listFiles().orEmpty().forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun cleanup(directory: File) {
        val now = System.currentTimeMillis()
        directory.listFiles().orEmpty()
            .filter { file -> now - file.lastModified() >= CACHE_RETENTION_MS }
            .forEach { file -> runCatching { file.delete() } }
    }

    private const val CACHE_RETENTION_MS = 24L * 60L * 60L * 1000L
}
