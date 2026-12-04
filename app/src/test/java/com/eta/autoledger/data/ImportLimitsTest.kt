package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportLimitsTest {

    @Test
    fun `原始文件大小超限包含类型与上下限`() {
        val error = expectLimit {
            ImportLimitChecks.requireSourceFileSize(ImportLimits.MAX_SOURCE_FILE_BYTES + 1)
        }

        assertEquals(ImportLimitKind.SOURCE_FILE_BYTES, error.kind)
        assertEquals(ImportLimits.MAX_SOURCE_FILE_BYTES + 1, error.actual)
        assertEquals(ImportLimits.MAX_SOURCE_FILE_BYTES, error.limit)
        assertTrue(error.message!!.contains("原始文件大小"))
    }

    @Test
    fun `累计读取大小超限包含类型与上下限`() {
        val error = expectLimit {
            ImportLimitChecks.requireReadBytes(ImportLimits.MAX_READ_BYTES + 1)
        }

        assertEquals(ImportLimitKind.READ_BYTES, error.kind)
        assertEquals(ImportLimits.MAX_READ_BYTES + 1, error.actual)
        assertEquals(ImportLimits.MAX_READ_BYTES, error.limit)
        assertTrue(error.message!!.contains("读取累计大小"))
    }

    @Test
    fun `ZIP 条目数量超限包含类型与上下限`() {
        val error = expectLimit {
            ImportLimitChecks.requireZipEntryCount(ImportLimits.MAX_ZIP_ENTRY_COUNT + 1)
        }

        assertEquals(ImportLimitKind.ZIP_ENTRY_COUNT, error.kind)
        assertEquals(ImportLimits.MAX_ZIP_ENTRY_COUNT + 1L, error.actual)
        assertEquals(ImportLimits.MAX_ZIP_ENTRY_COUNT.toLong(), error.limit)
        assertTrue(error.message!!.contains("ZIP 条目数量"))
    }

    @Test
    fun `单个 ZIP 条目解压大小超限包含条目名`() {
        val error = expectLimit {
            ImportLimitChecks.requireZipEntryBytes(
                "xl/worksheets/sheet1.xml",
                ImportLimits.MAX_ZIP_ENTRY_UNCOMPRESSED_BYTES + 1,
            )
        }

        assertEquals(ImportLimitKind.ZIP_ENTRY_BYTES, error.kind)
        assertTrue(error.message!!.contains("xl/worksheets/sheet1.xml"))
    }

    @Test
    fun `ZIP 总解压大小超限包含类型与上下限`() {
        val error = expectLimit {
            ImportLimitChecks.requireZipTotalBytes(ImportLimits.MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES + 1)
        }

        assertEquals(ImportLimitKind.ZIP_TOTAL_BYTES, error.kind)
        assertEquals(ImportLimits.MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES + 1, error.actual)
        assertEquals(ImportLimits.MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES, error.limit)
    }

    @Test
    fun `ZIP 解压放大比超限包含类型与上下限`() {
        val error = expectLimit {
            ImportLimitChecks.requireZipCompressionRatio(
                "xl/sharedStrings.xml",
                uncompressed = ImportLimits.MAX_ZIP_COMPRESSION_RATIO + 1,
                compressed = 1,
            )
        }

        assertEquals(ImportLimitKind.ZIP_COMPRESSION_RATIO, error.kind)
        assertEquals(ImportLimits.MAX_ZIP_COMPRESSION_RATIO + 1, error.actual)
        assertEquals(ImportLimits.MAX_ZIP_COMPRESSION_RATIO, error.limit)
    }

    @Test
    fun `行数单元格数和 sharedStrings 超限包含类型`() {
        val rowError = expectLimit {
            ImportLimitChecks.requireRows(ImportLimits.MAX_ROWS + 1)
        }
        val cellError = expectLimit {
            ImportLimitChecks.requireCells(ImportLimits.MAX_CELLS + 1L)
        }
        val sharedError = expectLimit {
            ImportLimitChecks.requireSharedStrings(ImportLimits.MAX_SHARED_STRINGS + 1)
        }

        assertEquals(ImportLimitKind.ROW_COUNT, rowError.kind)
        assertEquals(ImportLimitKind.CELL_COUNT, cellError.kind)
        assertEquals(ImportLimitKind.SHARED_STRINGS_COUNT, sharedError.kind)
    }

    private fun expectLimit(block: () -> Unit): ImportLimitExceeded {
        try {
            block()
        } catch (error: ImportLimitExceeded) {
            return error
        }
        throw AssertionError("预期抛出 ImportLimitExceeded")
    }
}
