package com.eta.autoledger.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException

/** 轻量 XLSX 读取：解析 sharedStrings 与第一个 worksheet，再交给 CsvImporter。 */
object XlsxImporter {

    /** 纯字节入口：供 JVM 测试和预览层复用，不依赖 ContentResolver。 */
    fun parseBytes(
        bytes: ByteArray,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<LedgerEntry> {
        if (bytes.isEmpty()) return emptyList()
        val temp = bytesToTempFile(bytes)
        return try {
            val rows = ZipFile(temp).use { zip ->
                val shared = readSharedStrings(zip)
                val sheet = zip.getEntry("xl/worksheets/sheet1.xml")
                    ?: zip.entries().asSequence().firstOrNull {
                        it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml")
                    }
                    ?: return emptyList()
                zip.getInputStream(sheet).use { parseRows(it.bufferedReader().readText(), shared) }
            }
            onRowProgress(0, rows.size)
            parseRowsAsTable(rows, onRowProgress)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            emptyList()
        } finally {
            temp.delete()
        }
    }

    /** 只解析不入库，供导入预览使用。 */
    fun parse(context: Context, uri: Uri): List<LedgerEntry> {
        val temp = File.createTempFile("ledger_import", ".xlsx", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return emptyList()
            input.use { ins -> temp.outputStream().use { outs -> ins.copyTo(outs) } }

            return parseRowsAsTable(ZipFile(temp).use { zip ->
                val shared = readSharedStrings(zip)
                val sheet = zip.getEntry("xl/worksheets/sheet1.xml")
                    ?: zip.entries().asSequence().firstOrNull {
                        it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml")
                    }
                    ?: return emptyList()
                zip.getInputStream(sheet).use { parseRows(it.bufferedReader().readText(), shared) }
            })
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return emptyList()
        } finally {
            temp.delete()
        }
    }

    suspend fun import(context: Context, uri: Uri): Int =
        LedgerRepository.addImported(context, parse(context, uri))

    internal fun parseRowsAsTable(
        rows: List<List<String>>,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<LedgerEntry> {
        if (rows.isEmpty()) return emptyList()
        val csv = rows.joinToString("\n") { row ->
            row.joinToString("\t") { escape(it) }
        }
        return CsvImporter.parse(csv, onRowProgress)
    }

    internal fun parseRowsForTest(xml: String, shared: List<String>): List<List<String>> =
        parseRows(xml, shared)

    private fun bytesToTempFile(bytes: ByteArray): File = File.createTempFile("ledger_import", ".xlsx").apply {
        writeBytes(bytes)
        deleteOnExit()
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val xml = zip.getInputStream(entry).use { it.bufferedReader().readText() }
        val strings = mutableListOf<String>()
        Regex("<si[^>]*>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { si ->
            val text = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
                .findAll(si.groupValues[1])
                .joinToString("") { unescape(stripTags(it.groupValues[1])) }
            strings.add(text)
        }
        return strings
    }

    private fun parseRows(xml: String, shared: List<String>): List<List<String>> {
        val result = mutableListOf<List<String>>()
        Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { rowMatch ->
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
            result.add(List(max + 1) { cells[it] ?: "" })
        }
        return result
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
