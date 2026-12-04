package com.eta.autoledger.data

import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipInputStream

enum class ImportFileFormat(
    val actualLabel: String,
    val parserLabel: String,
) {
    XLSX("XLSX", "XLSX"),
    CSV("CSV", "CSV"),
    CSV_UTF16_LE("CSV（UTF-16LE）", "CSV"),
    CSV_UTF16_BE("CSV（UTF-16BE）", "CSV"),
}

enum class ImportFormatRejectionKind {
    EMPTY_FILE,
    LEGACY_XLS,
    PDF,
    IMAGE,
}

class ImportFormatRejected(
    val kind: ImportFormatRejectionKind,
    detail: String,
) : IOException(detail)

data class ImportFormatDetection(
    val format: ImportFileFormat,
    val notice: String?,
    val issue: RowIssue?,
)

object ImportFormatDetector {
    private val zipMagic = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val legacyXlsMagic = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
    )
    private val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
    private val pdfMagic = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val pngMagic = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
    private val jpegMagic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val gif87Magic = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val gif89Magic = "GIF89a".toByteArray(Charsets.US_ASCII)

    fun detect(bytes: ByteArray, displayName: String): ImportFormatDetection {
        if (bytes.isEmpty()) {
            throw ImportFormatRejected(ImportFormatRejectionKind.EMPTY_FILE, "无法导入：文件为空")
        }
        val format = when {
            bytes.startsWith(legacyXlsMagic) -> throw ImportFormatRejected(
                ImportFormatRejectionKind.LEGACY_XLS,
                "不支持老式 Excel .xls 文件，请另存为 .xlsx 或 CSV",
            )
            bytes.startsWith(zipMagic) -> {
                if (!containsWorkbookEntry(bytes)) {
                    throw XlsxImportCorruptException(IOException("ZIP 容器缺少 xl/workbook.xml"))
                }
                ImportFileFormat.XLSX
            }
            bytes.startsWith(utf16LeBom) -> ImportFileFormat.CSV_UTF16_LE
            bytes.startsWith(utf16BeBom) -> ImportFileFormat.CSV_UTF16_BE
            bytes.startsWith(pdfMagic) -> throw ImportFormatRejected(
                ImportFormatRejectionKind.PDF,
                "检测到 PDF 文件，请选择 CSV 或 XLSX 账单",
            )
            bytes.startsWith(pngMagic) || bytes.startsWith(jpegMagic) ||
                bytes.startsWith(gif87Magic) || bytes.startsWith(gif89Magic) -> throw ImportFormatRejected(
                ImportFormatRejectionKind.IMAGE,
                "检测到图片文件，请选择 CSV 或 XLSX 账单",
            )
            else -> ImportFileFormat.CSV
        }

        val extension = declaredExtension(displayName)
        val expected = when (format) {
            ImportFileFormat.XLSX -> setOf("xlsx")
            ImportFileFormat.CSV,
            ImportFileFormat.CSV_UTF16_LE,
            ImportFileFormat.CSV_UTF16_BE,
            -> setOf("csv", "tsv", "txt")
        }
        val mismatch = extension == null || extension !in expected
        val notice = if (mismatch) {
            "实际格式为 ${format.actualLabel}，按 ${format.parserLabel} 解析"
        } else {
            null
        }
        val issue = notice?.let {
            RowIssue(
                physicalRow = 0,
                column = "扩展名",
                rawValue = extension ?: "未提供",
                code = RowIssueCode.FORMAT_MISMATCH,
                severity = RowIssueSeverity.INFO,
            )
        }
        return ImportFormatDetection(format, notice, issue)
    }

    private fun containsWorkbookEntry(bytes: ByteArray): Boolean {
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var found = false
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == "xl/workbook.xml") {
                        found = true
                        break
                    }
                }
                found
            }
        } catch (error: IOException) {
            throw XlsxImportCorruptException(error)
        }
    }

    private fun declaredExtension(displayName: String): String? {
        val dot = displayName.lastIndexOf('.')
        if (dot < 0 || dot == displayName.lastIndex) return null
        return displayName.substring(dot + 1).lowercase(Locale.ROOT)
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        return prefix.indices.all { index -> this[index] == prefix[index] }
    }
}
