package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportFormatDetectorTest {

    @Test
    fun `无扩展名 XLSX 通过魔数识别并显示 INFO 提示`() {
        val detection = ImportFormatDetector.detect(buildZip(includeWorkbook = true), "账单")

        assertEquals(ImportFileFormat.XLSX, detection.format)
        assertEquals("实际格式为 XLSX，按 XLSX 解析", detection.notice)
        assertEquals(RowIssueSeverity.INFO, detection.issue?.severity)
    }

    @Test
    fun `扩展名为 csv 的真实 XLSX 按魔数识别`() {
        val detection = ImportFormatDetector.detect(buildZip(includeWorkbook = true), "账单.csv")

        assertEquals(ImportFileFormat.XLSX, detection.format)
        assertEquals(RowIssueCode.FORMAT_MISMATCH, detection.issue?.code)
    }

    @Test
    fun `PDF 和图片伪装文件明确拒绝`() {
        val pdf = expectRejected("%PDF-1.7".toByteArray(Charsets.US_ASCII), "账单.csv")
        val png = expectRejected(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            "账单.xlsx",
        )

        assertEquals(ImportFormatRejectionKind.PDF, pdf.kind)
        assertEquals(ImportFormatRejectionKind.IMAGE, png.kind)
    }

    @Test
    fun `空文件明确拒绝`() {
        val error = expectRejected(ByteArray(0), "账单.csv")

        assertEquals(ImportFormatRejectionKind.EMPTY_FILE, error.kind)
    }

    @Test
    fun `老 xls 明确提示不支持`() {
        val oleHeader = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
        )
        val error = expectRejected(oleHeader, "账单.xls")

        assertEquals(ImportFormatRejectionKind.LEGACY_XLS, error.kind)
        assertTrue(error.message!!.contains("不支持"))
    }

    @Test
    fun `ZIP 缺少 workbook 不按 CSV 解析`() {
        val error = try {
            ImportFormatDetector.detect(buildZip(includeWorkbook = false), "账单.csv")
            throw AssertionError("预期拒绝缺少 workbook 的 ZIP")
        } catch (caught: XlsxImportCorruptException) {
            caught
        }

        assertEquals("文件损坏或不是有效的 Excel 文件", error.message)
    }

    @Test
    fun `UTF16 BOM 单独识别并按 CSV 解码`() {
        val text = "时间,金额,类型\n2026-11-28,32.00,支出"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            text.toByteArray(Charsets.UTF_16LE)

        val detection = ImportFormatDetector.detect(bytes, "账单.csv")

        assertEquals(ImportFileFormat.CSV_UTF16_LE, detection.format)
        assertEquals(text, CsvImporter.decode(bytes))
    }

    @Test
    fun `UTF16BE BOM 单独识别并按 CSV 解码`() {
        val text = "时间,金额,类型\n2026-11-28,32.00,支出"
        val bytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            text.toByteArray(Charsets.UTF_16BE)

        val detection = ImportFormatDetector.detect(bytes, "账单.csv")

        assertEquals(ImportFileFormat.CSV_UTF16_BE, detection.format)
        assertEquals(text, CsvImporter.decode(bytes))
    }

    private fun expectRejected(bytes: ByteArray, name: String): ImportFormatRejected {
        return try {
            ImportFormatDetector.detect(bytes, name)
            throw AssertionError("预期拒绝该文件格式")
        } catch (error: ImportFormatRejected) {
            error
        }
    }

    private fun buildZip(includeWorkbook: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            if (includeWorkbook) {
                zip.putNextEntry(ZipEntry("xl/workbook.xml"))
                zip.write("<workbook/>".toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("payload.txt"))
            zip.write("payload".toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
