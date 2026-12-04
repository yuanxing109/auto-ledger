package com.eta.autoledger.data

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException

sealed interface XlsxImportResult {
    data class Success(val result: ParseResult) : XlsxImportResult
    data object EmptyFile : XlsxImportResult
    data class Corrupt(val cause: Throwable? = null) : XlsxImportResult
}

class XlsxImportCorruptException(cause: Throwable? = null) : IOException(
    "文件损坏或不是有效的 Excel 文件",
    cause,
)

/** 轻量 XLSX 读取：解析 sharedStrings 与第一个 worksheet，再交给 CsvImporter。 */
object XlsxImporter {

    /** 纯字节入口：供 JVM 测试和预览层复用，不依赖 ContentResolver。 */
    fun parseBytes(
        bytes: ByteArray,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): XlsxImportResult = parseBytesInternal(bytes, onRowProgress, tempDirectory = null)

    internal fun parseBytesForTest(
        bytes: ByteArray,
        tempDirectory: File,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): XlsxImportResult = parseBytesInternal(bytes, onRowProgress, tempDirectory)

    private fun parseBytesInternal(
        bytes: ByteArray,
        onRowProgress: (processed: Int, total: Int) -> Unit,
        tempDirectory: File?,
    ): XlsxImportResult {
        if (bytes.isEmpty()) return XlsxImportResult.EmptyFile
        ImportLimitChecks.requireSourceFileSize(bytes.size.toLong())
        val temp = try {
            bytesToTempFile(bytes, tempDirectory)
        } catch (error: Throwable) {
            return XlsxImportResult.Corrupt(error)
        }
        return try {
            parseTempFile(temp, onRowProgress)
        } finally {
            temp.delete()
        }
    }

    /** 只解析不入库，供导入预览使用。 */
    fun parse(context: Context, uri: Uri): XlsxImportResult {
        val temp = try {
            File.createTempFile("ledger_import", ".xlsx", context.cacheDir)
        } catch (error: Throwable) {
            return XlsxImportResult.Corrupt(error)
        }
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return XlsxImportResult.Corrupt(IOException("无法读取所选文件"))
            input.use { ins ->
                temp.outputStream().use { outs ->
                    val buffer = ByteArray(ImportLimits.FILE_READ_BUFFER_BYTES)
                    var read = 0L
                    while (true) {
                        val count = ins.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        read = ImportLimitChecks.saturatedAdd(read, count.toLong())
                        ImportLimitChecks.requireReadBytes(read)
                        outs.write(buffer, 0, count)
                    }
                }
            }
            if (temp.length() == 0L) return XlsxImportResult.EmptyFile
            parseTempFile(temp) { _, _ -> }
        } catch (error: ImportLimitExceeded) {
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            XlsxImportResult.Corrupt(error)
        } finally {
            temp.delete()
        }
    }

    suspend fun import(context: Context, uri: Uri): Int = when (val result = parse(context, uri)) {
        XlsxImportResult.EmptyFile -> 0
        is XlsxImportResult.Corrupt -> throw XlsxImportCorruptException(result.cause)
        is XlsxImportResult.Success -> LedgerRepository.addImported(context, result.result.entries)
    }

    private fun parseTempFile(
        temp: File,
        onRowProgress: (processed: Int, total: Int) -> Unit,
    ): XlsxImportResult {
        return try {
            val rows = ZipFile(temp).use { zip ->
                val guard = ZipResourceGuard(zip)
                zip.getEntry("xl/workbook.xml")
                    ?: return XlsxImportResult.Corrupt(IOException("缺少 xl/workbook.xml"))
                val shared = readSharedStrings(zip, guard)
                val dateSystem = readDateSystem(zip, guard)
                val sheet = zip.getEntry("xl/worksheets/sheet1.xml")
                    ?: zip.entries().asSequence().firstOrNull {
                        it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml")
                    }
                    ?: return XlsxImportResult.Corrupt(IOException("缺少 worksheet"))
                parseRows(guard.readText(zip, sheet), shared) to dateSystem
            }
            onRowProgress(0, rows.first.size)
            XlsxImportResult.Success(parseRowsAsTableDetailed(rows.first, onRowProgress, rows.second))
        } catch (error: ImportLimitExceeded) {
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            XlsxImportResult.Corrupt(error)
        }
    }

    internal fun parseRowsAsTable(
        rows: List<List<String>>,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
        dateSystem: ExcelDateSystem = ExcelDateSystem.D1900,
    ): List<LedgerEntry> = parseRowsAsTableDetailed(rows, onRowProgress, dateSystem).entries

    internal fun parseRowsAsTableDetailed(
        rows: List<List<String>>,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
        dateSystem: ExcelDateSystem = ExcelDateSystem.D1900,
    ): ParseResult {
        if (rows.isEmpty()) return ParseResult(emptyList(), emptyList())
        ImportLimitChecks.requireRows(rows.size)
        var cellCount = 0L
        rows.forEach { row ->
            cellCount = ImportLimitChecks.saturatedAdd(cellCount, row.size.toLong())
            ImportLimitChecks.requireCells(cellCount)
        }
        val csv = rows.joinToString("\n") { row ->
            row.joinToString("\t") { escape(it) }
        }
        return CsvImporter.parseDetailed(csv, onRowProgress, dateSystem)
    }

    internal fun parseRowsForTest(xml: String, shared: List<String>): List<List<String>> =
        parseRows(xml, shared)

    private fun bytesToTempFile(bytes: ByteArray, tempDirectory: File?): File {
        val temp = File.createTempFile("ledger_import", ".xlsx", tempDirectory)
        return try {
            temp.writeBytes(bytes)
            temp.deleteOnExit()
            temp
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }

    private fun readSharedStrings(zip: ZipFile, guard: ZipResourceGuard): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val xml = guard.readText(zip, entry)
        val strings = mutableListOf<String>()
        Regex("<si[^>]*>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { si ->
            val text = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                .findAll(si.groupValues[1])
                .joinToString("") { unescape(stripTags(it.groupValues[1])) }
            strings.add(text)
            ImportLimitChecks.requireSharedStrings(strings.size)
        }
        return strings
    }

    private fun readDateSystem(zip: ZipFile, guard: ZipResourceGuard): ExcelDateSystem {
        val entry = zip.getEntry("xl/workbook.xml") ?: return ExcelDateSystem.D1900
        val xml = guard.readText(zip, entry)
        val value = Regex("""<workbookPr\b[^>]*\bdate1904\s*=\s*"([^"]+)""", RegexOption.IGNORE_CASE)
            .find(xml)
            ?.groupValues
            ?.getOrNull(1)
            ?.lowercase()
        return if (value == "1" || value == "true") ExcelDateSystem.D1904 else ExcelDateSystem.D1900
    }

    private fun parseRows(xml: String, shared: List<String>): List<List<String>> {
        val result = mutableListOf<List<String>>()
        var cellCount = 0L
        Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { rowMatch ->
            ImportLimitChecks.requireRows(result.size + 1)
            val cells = sortedMapOf<Int, String>()
            Regex("<c\\s+([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(rowMatch.groupValues[1]).forEach { cell ->
                val attrs = cell.groupValues[1]
                val ref = Regex("r=\"([A-Z]+)\\d+\"").find(attrs)?.groupValues?.get(1) ?: return@forEach
                val type = Regex("t=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
                val inner = cell.groupValues[2]
                val raw = Regex("<v[^>]*>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
                    .find(inner)?.groupValues?.get(1)
                    ?: Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                        .find(inner)?.groupValues?.get(1)
                    ?: ""
                val inline = Regex("<is[^>]*>(.*?)</is>", RegexOption.DOT_MATCHES_ALL)
                    .find(inner)?.groupValues?.get(1)
                    ?: ""
                val value = when (type) {
                    "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(inline.ifBlank { inner })
                        .joinToString("") { unescape(stripTags(it.groupValues[1])) }
                    else -> unescape(stripTags(raw))
                }
                cells[columnIndex(ref)] = value
            }
            val max = cells.keys.maxOrNull() ?: -1
            val materializedCells = max + 1
            cellCount = ImportLimitChecks.saturatedAdd(cellCount, materializedCells.toLong())
            ImportLimitChecks.requireCells(cellCount)
            result.add(List(materializedCells) { cells[it] ?: "" })
        }
        return result
    }

    private class ZipResourceGuard(zip: ZipFile) {
        private var totalReadBytes = 0L

        init {
            var entryCount = 0
            var totalDeclaredBytes = 0L
            zip.entries().asSequence().forEach { entry ->
                entryCount++
                ImportLimitChecks.requireZipEntryCount(entryCount)
                if (entry.size >= 0L) {
                    ImportLimitChecks.requireZipEntryBytes(entry.name, entry.size)
                    totalDeclaredBytes = ImportLimitChecks.saturatedAdd(totalDeclaredBytes, entry.size)
                    ImportLimitChecks.requireZipTotalBytes(totalDeclaredBytes)
                    ImportLimitChecks.requireZipCompressionRatio(
                        entry.name,
                        entry.size,
                        entry.compressedSize,
                    )
                }
            }
        }

        fun readText(zip: ZipFile, entry: ZipEntry): String {
            val initialCapacity = when {
                entry.size > 0L -> minOf(entry.size, ImportLimits.MAX_INITIAL_READ_CAPACITY_BYTES).toInt()
                else -> ImportLimits.ZIP_READ_BUFFER_BYTES
            }
            val output = ByteArrayOutputStream(initialCapacity)
            val buffer = ByteArray(ImportLimits.ZIP_READ_BUFFER_BYTES)
            var entryBytes = 0L
            zip.getInputStream(entry).use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    entryBytes = ImportLimitChecks.saturatedAdd(entryBytes, count.toLong())
                    ImportLimitChecks.requireZipEntryBytes(entry.name, entryBytes)
                    totalReadBytes = ImportLimitChecks.saturatedAdd(totalReadBytes, count.toLong())
                    ImportLimitChecks.requireZipTotalBytes(totalReadBytes)
                    output.write(buffer, 0, count)
                }
            }
            ImportLimitChecks.requireZipCompressionRatio(entry.name, entryBytes, entry.compressedSize)
            return output.toByteArray().toString(Charsets.UTF_8)
        }
    }

    private fun columnIndex(ref: String): Int {
        var n = 0
        ref.forEach { ch -> n = n * 26 + (ch - 'A' + 1) }
        return (n - 1).coerceAtLeast(0)
    }

    private fun stripTags(value: String): String = value.replace(Regex("<[^>]+>"), "")

    private fun unescape(value: String): String = value
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")

    private fun escape(value: String): String = "\"${value.replace("\"", "\"\"")}\""
}
