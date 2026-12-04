package com.eta.autoledger.data

import java.io.IOException
import kotlin.math.ceil

enum class ImportLimitKind(
    val label: String,
    val unit: String,
) {
    SOURCE_FILE_BYTES("原始文件大小", "字节"),
    READ_BYTES("读取累计大小", "字节"),
    ZIP_ENTRY_COUNT("ZIP 条目数量", "个"),
    ZIP_ENTRY_BYTES("单个 ZIP 条目解压大小", "字节"),
    ZIP_TOTAL_BYTES("ZIP 总解压大小", "字节"),
    ZIP_COMPRESSION_RATIO("ZIP 解压放大比", "倍"),
    ROW_COUNT("最大行数", "行"),
    CELL_COUNT("最大单元格数", "个"),
    SHARED_STRINGS_COUNT("sharedStrings 条目数", "条"),
}

class ImportLimitExceeded(
    val kind: ImportLimitKind,
    val actual: Long,
    val limit: Long,
    val detail: String? = null,
) : IOException(buildMessage(kind, actual, limit, detail)) {
    companion object {
        private fun buildMessage(
            kind: ImportLimitKind,
            actual: Long,
            limit: Long,
            detail: String?,
        ): String = buildString {
            append("导入被拒绝：").append(kind.label).append("超限，实际 ")
            append(actual).append(kind.unit).append("，上限 ").append(limit).append(kind.unit)
            if (!detail.isNullOrBlank()) append("，").append(detail)
        }
    }
}

object ImportLimits {
    // 依据：设计目标支持 10 万行账单并留约 2 倍余量。真实导出文件分布未采样，需实测校准。
    const val MAX_SOURCE_FILE_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_READ_BYTES: Long = MAX_SOURCE_FILE_BYTES

    // 依据：正常 XLSX 通常只有几十个条目，4096 为媒体和兼容条目保留余量。需实测校准。
    const val MAX_ZIP_ENTRY_COUNT: Int = 4_096

    // 依据：覆盖 10 万行工作表 XML 的常见体积并限制单个部件峰值。需实测校准。
    const val MAX_ZIP_ENTRY_UNCOMPRESSED_BYTES: Long = 64L * 1024L * 1024L
    const val MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES: Long = 128L * 1024L * 1024L

    // 依据：XLSX XML 可高倍压缩，200 倍以上视为异常放大。需以真实 Excel/WPS 文件实测校准。
    const val MAX_ZIP_COMPRESSION_RATIO: Long = 200L

    // 依据：回归目标为 10 万行，200000 行提供 2 倍余量。需实测校准。
    const val MAX_ROWS: Int = 200_000

    // 依据：按 200000 行、平均 10 个字段估算，并作为全局内存保护线。需实测校准。
    const val MAX_CELLS: Int = 2_000_000

    // 依据：按 200000 行、平均 2.5 个共享字符串估算，并预留格式文本余量。需实测校准。
    const val MAX_SHARED_STRINGS: Int = 500_000

    const val FILE_READ_BUFFER_BYTES: Int = 64 * 1024
    const val ZIP_READ_BUFFER_BYTES: Int = 32 * 1024
    const val MAX_INITIAL_READ_CAPACITY_BYTES: Long = 1024L * 1024L
}

object ImportLimitChecks {
    fun requireSourceFileSize(actual: Long?) {
        if (actual != null && actual > ImportLimits.MAX_SOURCE_FILE_BYTES) {
            throw ImportLimitExceeded(
                ImportLimitKind.SOURCE_FILE_BYTES,
                actual,
                ImportLimits.MAX_SOURCE_FILE_BYTES,
            )
        }
    }

    fun requireReadBytes(actual: Long) {
        if (actual > ImportLimits.MAX_READ_BYTES) {
            throw ImportLimitExceeded(ImportLimitKind.READ_BYTES, actual, ImportLimits.MAX_READ_BYTES)
        }
    }

    fun requireZipEntryCount(actual: Int) {
        if (actual > ImportLimits.MAX_ZIP_ENTRY_COUNT) {
            throw ImportLimitExceeded(
                ImportLimitKind.ZIP_ENTRY_COUNT,
                actual.toLong(),
                ImportLimits.MAX_ZIP_ENTRY_COUNT.toLong(),
            )
        }
    }

    fun requireZipEntryBytes(name: String, actual: Long) {
        if (actual > ImportLimits.MAX_ZIP_ENTRY_UNCOMPRESSED_BYTES) {
            throw ImportLimitExceeded(
                ImportLimitKind.ZIP_ENTRY_BYTES,
                actual,
                ImportLimits.MAX_ZIP_ENTRY_UNCOMPRESSED_BYTES,
                "条目=$name",
            )
        }
    }

    fun requireZipTotalBytes(actual: Long) {
        if (actual > ImportLimits.MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES) {
            throw ImportLimitExceeded(
                ImportLimitKind.ZIP_TOTAL_BYTES,
                actual,
                ImportLimits.MAX_ZIP_TOTAL_UNCOMPRESSED_BYTES,
            )
        }
    }

    fun requireZipCompressionRatio(name: String, uncompressed: Long, compressed: Long) {
        if (uncompressed <= 0L) return
        val ratio = if (compressed <= 0L) {
            ImportLimits.MAX_ZIP_COMPRESSION_RATIO + 1L
        } else {
            ceil(uncompressed.toDouble() / compressed.toDouble()).toLong()
        }
        if (ratio > ImportLimits.MAX_ZIP_COMPRESSION_RATIO) {
            throw ImportLimitExceeded(
                ImportLimitKind.ZIP_COMPRESSION_RATIO,
                ratio,
                ImportLimits.MAX_ZIP_COMPRESSION_RATIO,
                "条目=$name",
            )
        }
    }

    fun requireRows(actual: Int) {
        if (actual > ImportLimits.MAX_ROWS) {
            throw ImportLimitExceeded(
                ImportLimitKind.ROW_COUNT,
                actual.toLong(),
                ImportLimits.MAX_ROWS.toLong(),
            )
        }
    }

    fun requireCells(actual: Long) {
        if (actual > ImportLimits.MAX_CELLS) {
            throw ImportLimitExceeded(
                ImportLimitKind.CELL_COUNT,
                actual,
                ImportLimits.MAX_CELLS.toLong(),
            )
        }
    }

    fun requireSharedStrings(actual: Int) {
        if (actual > ImportLimits.MAX_SHARED_STRINGS) {
            throw ImportLimitExceeded(
                ImportLimitKind.SHARED_STRINGS_COUNT,
                actual.toLong(),
                ImportLimits.MAX_SHARED_STRINGS.toLong(),
            )
        }
    }

    fun saturatedAdd(current: Long, addition: Long): Long =
        if (addition > Long.MAX_VALUE - current) Long.MAX_VALUE else current + addition
}
