package com.eta.autoledger.data

import android.content.Context
import com.eta.autoledger.util.AppDateFormats
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale

/**
 * CSV / TSV 导入器。
 *
 * 不依赖固定表头、列顺序或某一家账单模板。每条记录先做真正的 CSV/TSV 分词，
 * 再从整行提取时间、金额和明确方向，最后把整行交给 [NotificationRules] 的内置解析内核
 * 推断分类与收支语义。导入层只负责把结果重新组装成 [LedgerEntry]。
 */
object CsvImporter {

    private const val MAX_REASONABLE_AMOUNT = 1_000_000.0
    private const val MAX_AMOUNT_INTEGER_DIGITS = 9
    private const val MAX_SOURCE_LENGTH = 40

    private val absoluteDateTimeRegex = Regex(
        """(?<!\d)(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?:[ T]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?""",
    )
    private val compactDateTimeRegex = Regex(
        """(?<!\d)(20\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?:([01]\d|2[0-3])([0-5]\d)([0-5]\d))?""",
    )
    private val amountCellRegex = Regex(
        """^(?:人民币|CNY|RMB)?\s*[+-]?\s*[¥￥]?\s*([+-]?(?:\d{1,3}(?:,\d{3})+|\d{1,9})(?:\.\d{1,2})?)\s*(?:元)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val decimalAmountRegex = Regex(
        """(?<![\d.,])((?:\d{1,3}(?:,\d{3})+|\d{1,9})(?:\.\d{1,2}))(?![\d.])""",
    )
    private val longNumberRegex = Regex("""\d{10,}""")
    private val bracketTextRegex = Regex("""【([^】]{2,80})】""")
    private val merchantLabelRegex = Regex(
        """(?:商户(?:名称|信息)?|交易商户|收款方|对方户名)\s*[：:]\s*([^，,。；;]+)""",
    )
    private val merchantAfterFlowRegex = Regex(
        """(?:在|给|向(?!您))\s*([^，,。；;\n]{1,40}?)\s*(?:消费|扣款|转账|支付)(?=\s*[¥￥]?\s*\d)""",
    )
    private val paymentRailPrefixRegex = Regex(
        """^(?:(?:财付通|微信支付|支付宝|云闪付)[-—])+""",
    )
    private val bankEnvelopeRegex = Regex(
        """^[【\[]?[^】\]]{1,20}(?:银行|信用社)[】\]]?\s*""",
    )
    private val accountRegex = Regex("""您(?:的)?账户\s*[\d*]+\s*""")
    private val dateNoiseRegex = Regex(
        """(?:\d{4}[-/年])?\d{1,2}(?:月|[-/])\d{1,2}日?|(?:上午|下午)?\d{1,2}:\d{2}(?::\d{2})?""",
    )
    private val amountNoiseRegex = Regex(
        """(?:人民币)?\s*[¥￥]?\s*\d[\d,]*(?:\.\d{1,2})?\s*元?""",
    )
    private val transactionNoiseRegex = Regex(
        """发生快捷支付扣款|快捷支付扣款|快捷支付|交易成功|扣款成功|消费成功|消费|转账""",
    )
    private val bankBalanceNoiseRegex = Regex("""余额|可用额度|积分|优惠|客服|如有疑问|账单""")
    private val nonTransactionStatusRegex = Regex(
        """^(?:退款失败|消费失败|扣款失败|扣费失败|还款失败|转账失败|支付失败|付款失败|交易失败|""" +
            """交易关闭|已关闭|已撤销|撤销交易|未支付|待支付|待付款)(?:[（(][^）)]*[）)])?$""",
    )
    private val successfulStatusRegex = Regex(
        """支付成功|交易成功|付款成功|已支付|已付款|已存入零钱|退款成功""",
    )
    private val sourceHintRegex = Regex("""通知|短信|来源|导入|微信|支付宝|银行|Excel|CSV""", RegexOption.IGNORE_CASE)
    private val paymentMethodRegex = Regex(
        """^(?:余额|花呗|零钱|零钱通|银行卡|信用卡|借记卡|储蓄卡|云闪付|现金|其他方式)$""",
    )
    private val technicalIdentifierRegex = Regex("""[A-Za-z0-9_-]{4,}""")
    private val leadingZeroNumberRegex = Regex("""^0\d+$""")
    private val excelSerialRegex = Regex("""^\d{5}(?:\.\d+)?$""")
    private val nonNoteTokenRegex = Regex(
        """^(?:商户|商户消费|扫二维码|二维码收款|转账|群收款|红包|退款|已存入零钱|当前状态)$""",
    )
    private val wechatExternalIdRegex = Regex("""wx[A-Za-z0-9_-]{3,63}""", RegexOption.IGNORE_CASE)
    private val alipayOrderIdRegex = Regex("""20(?:2\d|30)\d{10,36}""")
    private val fieldDelimiterRegex = Regex("""[\t\r\n，,；;]+""")
    private val noteControlRegex = Regex("""[\t\r\n；;]+""")
    private val leadingPunctuationSpaceRegex = Regex("""\s+,""")
    private val commaSpacingRegex = Regex(""",\s*""")
    private val nonAmountColumnHintRegex = Regex(
        """余额|优惠|手续费|可用额度|剩余|积分|数量|尾号|卡号|账号|订单号|单号|状态|支付方式""",
    )
    private val timeColumnHintRegex = Regex("""时间|日期|date|time""", RegexOption.IGNORE_CASE)
    private val amountColumnHintRegex = Regex("""金额|发生额|收支金额|交易额|amount""", RegexOption.IGNORE_CASE)
    private val categoryColumnHintRegex = Regex("""分类|category""", RegexOption.IGNORE_CASE)
    private val subCategoryColumnHintRegex = Regex("""子类|二级分类|subcategory""", RegexOption.IGNORE_CASE)
    private val typeColumnHintRegex = Regex("""收支|类型|方向|type|direction""", RegexOption.IGNORE_CASE)
    private val noteColumnHintRegex = Regex("""备注|说明|摘要|note|remark|memo""", RegexOption.IGNORE_CASE)
    private val repeatedSpaceRegex = Regex("""\s+""")

    private enum class ImportProfile {
        ALIPAY,
        WECHAT,
        GENERIC,
    }

    private data class CsvRecord(val cells: List<String>)
    private data class TableLayout(
        val width: Int,
        val headerIndex: Int?,
        val firstDataIndex: Int,
    )
    private data class ColumnSemantics(
        val timeIndexes: Set<Int> = emptySet(),
        val amountIndex: Int? = null,
        val categoryIndex: Int? = null,
        val subCategoryIndex: Int? = null,
        val typeIndex: Int? = null,
        val noteIndex: Int? = null,
    )
    private data class TimeEvidence(val millis: Long, val cellIndex: Int?)
    private data class AmountEvidence(
        val amount: Double,
        val cellIndex: Int,
        val hasCurrencyMarker: Boolean,
    )

    /**
     * 把账单文件字节解码成文本。
     *
     * 判定顺序：UTF-8 BOM -> 严格 UTF-8 -> GB18030（兼容 GBK / GB2312）。
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        strictDecode(bytes, Charsets.UTF_8)?.let { return it }
        strictDecode(bytes, Charset.forName("GB18030"))?.let { return it }
        return String(bytes, Charsets.UTF_8)
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** 只解析不入库：导入预览要先看清单，再由用户决定写哪些。 */
    fun parse(
        raw: String,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<LedgerEntry> {
        val text = raw.trim('\uFEFF')
        if (text.isBlank()) return emptyList()

        val delimiter = detectDelimiter(text)
        val profile = detectProfile(text)
        val result = mutableListOf<LedgerEntry>()
        val records = parseRecords(text, delimiter)
        val layout = inferTableLayout(records)
        val columns = inferColumnSemantics(records, layout)
        val timeColumnIndexes = columns.timeIndexes
        val nonAmountColumnIndexes = inferNonAmountColumnIndexes(records, layout)
        val dataRecords = records.drop(layout.firstDataIndex)
        dataRecords.forEachIndexed { index, record ->
            onRowProgress(index, dataRecords.size)
            val cells = record.cells
            val populatedCells = cells.filter { it.isNotBlank() }
            if (populatedCells.isEmpty()) return@forEachIndexed
            val line = populatedCells.joinToString(" ")
            if (line.contains("--------") || cells.any { it.contains("不计收支") || it.contains("中性") }) {
                return@forEachIndexed
            }
            if (cells.any(::isRejectedStatus)) return@forEachIndexed

            // 时间必须来自这一条记录本身。缺少时间时宁可跳过，也不使用导入时的当前时间。
            val time = parseRowTime(cells, line, timeColumnIndexes) ?: return@forEachIndexed
            val amountSearchLine = time.cellIndex
                ?.takeIf { populatedCells.size > 1 }
                ?.let { index -> line.replace(cells[index], " ") }
                ?: line
            val explicitDirection = columns.typeIndex
                ?.let { cells.getOrNull(it) }
                ?.let(::parseTypeColumnValue)
                ?: parseExplicitDirection(cells)
            val heuristicDirection = explicitDirection ?: inferDirectionFromLine(line)
            val categoryHints = if (columns.categoryIndex != null) {
                columns.categoryIndex
                    .let { cells.getOrNull(it) }
                    ?.let(::categoryFromCell)
                    ?.let(::listOf)
                    .orEmpty()
            } else {
                cells.mapNotNull(::categoryFromCell).distinct()
            }
            val naturalEngineBill = NotificationRules.parseImportedRow(line, time.millis, categoryHints)
            // 表格里的明确金额列是权威来源。备注中的门店编号、订单号、余额不能覆盖它。
            val amount = if (columns.amountIndex != null) {
                cells.getOrNull(columns.amountIndex)
                    ?.let(::parseStrictAmountCell)
                    ?: return@forEachIndexed
            } else {
                naturalEngineBill?.amount
                    ?: parseAmountFromCells(cells, time.cellIndex, nonAmountColumnIndexes)
                    ?: parseAmountFromLine(amountSearchLine)
                    ?: return@forEachIndexed
            }
            val engineBill = naturalEngineBill ?: NotificationRules.parseImportedRow(
                buildEngineText(line, amount, heuristicDirection),
                time.millis,
                categoryHints,
            )
            val type = explicitDirection
                ?: engineBill?.type
                ?: heuristicDirection
                ?: return@forEachIndexed
            val category = parseCategory(profile, cells, columns, engineBill, line, type)
            val subCategory = columns.subCategoryIndex
                ?.let { cells.getOrNull(it) }
                ?.let(CategoryStore::normalizeSubCategoryName)
            // 明确备注列是数据库权威内容，只去掉首尾空白并统一换行，不截断、不提取商户名。
            val explicitNote = columns.noteIndex
                ?.let { cells.getOrNull(it) }
                ?.let(::normalizeStoredNote)
            val note = explicitNote
                ?: cleanImportNote(profile, cells, line, category, subCategory, type)
            val source = parseSource(profile, cells)
            val externalId = parseExternalId(profile, cells)

            result += LedgerEntry(
                id = 0L,
                amount = amount,
                type = type,
                category = category,
                time = AppDateFormats.format(time.millis, AppDateFormats.dateTimeSeconds),
                timeMillis = time.millis,
                note = note,
                source = source,
                externalId = externalId,
                subCategory = subCategory,
                noteOrigin = NoteOrigin.MANUAL,
            )
        }
        onRowProgress(dataRecords.size, dataRecords.size)
        return result
    }

    /** 无预览的直连导入，保留给备份恢复等不需要交互的路径。 */
    suspend fun import(context: Context, raw: String): Int =
        LedgerRepository.addImported(context, parse(raw))

    fun export(
        entries: List<LedgerEntry>,
        onRowProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): String = buildString {
        appendLine("id,type,category,subCategory,amount,time,note,source")
        entries.forEachIndexed { index, entry ->
            appendLine(
                listOf(
                    entry.id,
                    entry.type,
                    escapeCsv(entry.category),
                    escapeCsv(entry.subCategory.orEmpty()),
                    String.format(Locale.ROOT, "%.2f", entry.amount),
                    escapeCsv(entry.time),
                    escapeCsv(entry.note),
                    escapeCsv(entry.source),
                ).joinToString(","),
            )
            onRowProgress(index + 1, entries.size)
        }
    }

    /** 分别用两种分隔符解析，选择字段结构更稳定的一种。 */
    private fun detectDelimiter(raw: String): Char {
        val tabScore = delimiterScore(parseRecords(raw, '\t'))
        val commaScore = delimiterScore(parseRecords(raw, ','))
        return if (tabScore > 0 && tabScore >= commaScore) '\t' else ','
    }

    private fun delimiterScore(records: List<CsvRecord>): Int {
        val widths = records.map { it.cells.size }
        if (widths.isEmpty() || widths.all { it <= 1 }) return 0
        val frequency = widths.groupingBy { it }.eachCount()
        val modeWidth = frequency.maxWithOrNull(
            compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key },
        )?.key ?: 1
        val modeRows = widths.count { it == modeWidth }
        val multiColumnRows = widths.count { it > 1 }
        val inconsistentRows = widths.size - modeRows
        return modeRows * 10 + multiColumnRows * 2 - inconsistentRows * 3
    }

    private fun inferTimeColumnIndexes(records: List<CsvRecord>, layout: TableLayout): Set<Int> {
        if (records.isEmpty()) return emptySet()
        return records
            .subList(0, layout.firstDataIndex)
            .filter { it.cells.size == layout.width }
            .flatMap { record ->
                record.cells.mapIndexedNotNull { index, cell ->
                    index.takeIf { timeColumnHintRegex.containsMatchIn(cell) }
                }
            }
            .toSet()
    }

    private fun inferColumnSemantics(records: List<CsvRecord>, layout: TableLayout): ColumnSemantics {
        val header = layout.headerIndex
            ?.let(records::getOrNull)
            ?.cells
            ?: return ColumnSemantics()
        val time = header.indices.filter { timeColumnHintRegex.containsMatchIn(header[it]) }.toSet()
        val amount = header.indexOfFirst { amountColumnHintRegex.containsMatchIn(it) }.takeIf { it >= 0 }
        val subCategory = header.indexOfFirst { subCategoryColumnHintRegex.containsMatchIn(it) }.takeIf { it >= 0 }
        val category = header.indices.firstOrNull { index ->
            index != subCategory && categoryColumnHintRegex.containsMatchIn(header[index])
        }
        val type = header.indexOfFirst { typeColumnHintRegex.containsMatchIn(it) }.takeIf { it >= 0 }
        val note = inferNoteColumnIndex(header)
        return ColumnSemantics(time, amount, category, subCategory, type, note)
    }

    private fun inferNoteColumnIndex(header: List<String>): Int? {
        header.indexOfFirst { it.contains("备注") }.takeIf { it >= 0 }?.let { return it }
        header.indexOfFirst { noteColumnHintRegex.containsMatchIn(it) }.takeIf { it >= 0 }?.let { return it }
        return null
    }

    private fun inferNonAmountColumnIndexes(records: List<CsvRecord>, layout: TableLayout): Set<Int> {
        val header = layout.headerIndex
            ?.let(records::getOrNull)
            ?.takeIf { it.cells.size == layout.width }
            ?: return emptySet()
        return header.cells.mapIndexedNotNull { index, cell ->
            index.takeIf { nonAmountColumnHintRegex.containsMatchIn(cell) }
        }.toSet()
    }

    private fun inferTableLayout(records: List<CsvRecord>): TableLayout {
        val dataCandidates = records.mapIndexedNotNull { index, record ->
            if (looksLikeTransactionRecord(record)) index to record.cells.size else null
        }
        val widths = if (dataCandidates.isNotEmpty()) {
            dataCandidates.map { it.second }
        } else {
            records.map { it.cells.size }.filter { it > 1 }
        }
        val width = widths.groupingBy { it }.eachCount()
            .maxWithOrNull(compareBy<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            ?.key ?: 1
        val headerIndex = records.indices.lastOrNull { index ->
            val record = records[index]
            val isHeaderLike = record.cells.size == width &&
                record.cells.any { timeColumnHintRegex.containsMatchIn(it) } &&
                record.cells.any { amountColumnHintRegex.containsMatchIn(it) } &&
                record.cells.none { cell ->
                    absoluteDateTimeRegex.containsMatchIn(cell) ||
                        compactDateTimeRegex.containsMatchIn(cell) ||
                        parseStrictAmountCell(cell) != null
                }
            isHeaderLike && records.drop(index + 1).take(3).any(::looksLikeTransactionRecord)
        } ?: -1
        val firstDataIndex = when {
            headerIndex >= 0 -> headerIndex + 1
            else -> dataCandidates.firstOrNull { it.second == width }?.first ?: records.size
        }
        return TableLayout(
            width = width,
            headerIndex = headerIndex.takeIf { it >= 0 },
            firstDataIndex = firstDataIndex,
        )
    }

    private fun looksLikeTransactionRecord(record: CsvRecord): Boolean {
        val cells = record.cells
        val line = cells.filter(String::isNotBlank).joinToString(" ")
        val hasAmount = cells.any { parseStrictAmountCell(it) != null } ||
            parseAmountFromLine(line) != null
        if (!hasAmount) return false
        return parseExplicitDirection(cells) != null ||
            inferDirectionFromLine(line) != null ||
            cells.any { categoryFromCell(it) != null }
    }

    /** RFC 4180 风格的记录级解析：支持引号内换行、逗号、Tab 和双引号转义。 */
    private fun parseRecords(raw: String, delimiter: Char): List<CsvRecord> {
        val records = mutableListOf<CsvRecord>()
        val cells = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var atFieldStart = true
        var afterClosingQuote = false
        var malformed = false
        var i = 0

        fun finishCell() {
            cells += cleanCell(current.toString())
            current.clear()
            atFieldStart = true
            afterClosingQuote = false
        }

        fun finishRecord() {
            if (malformed) {
                cells.clear()
                current.clear()
                inQuotes = false
                atFieldStart = true
                afterClosingQuote = false
                malformed = false
                return
            }
            finishCell()
            if (cells.any { it.isNotBlank() }) records += CsvRecord(cells.toList())
            cells.clear()
        }

        while (i < raw.length) {
            val ch = raw[i]
            when {
                ch == '"' && inQuotes && i + 1 < raw.length && raw[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                ch == '"' && inQuotes -> {
                    inQuotes = false
                    afterClosingQuote = true
                }
                ch == '"' && atFieldStart -> {
                    inQuotes = true
                    atFieldStart = false
                }
                ch == '"' -> malformed = true
                ch == delimiter && !inQuotes -> finishCell()
                (ch == '\r' || ch == '\n') && !inQuotes -> {
                    finishRecord()
                    if (ch == '\r' && i + 1 < raw.length && raw[i + 1] == '\n') i++
                }
                afterClosingQuote && ch.isWhitespace() -> Unit
                afterClosingQuote -> {
                    malformed = true
                }
                else -> {
                    current.append(ch)
                    if (atFieldStart && !ch.isWhitespace()) atFieldStart = false
                }
            }
            i++
        }
        if (inQuotes) malformed = true
        if (current.isNotEmpty() || cells.isNotEmpty()) finishRecord()
        return records
    }

    private fun cleanCell(raw: String): String = raw
        .trim()
        .trim('\uFEFF')
        .trim()

    private fun isRejectedStatus(value: String): Boolean {
        val status = NotificationRules.normalize(value).trim()
        return status.length <= 24 && nonTransactionStatusRegex.matches(status)
    }

    private fun parseRowTime(
        cells: List<String>,
        line: String,
        timeColumnIndexes: Set<Int>,
    ): TimeEvidence? {
        // 表头明确指定时间列时，该列是权威来源。备注或摘要中更早出现的日期
        // 不能因为排在前面就覆盖真实交易时间。
        timeColumnIndexes.sorted().forEach { index ->
            cells.getOrNull(index)?.let { value ->
                absoluteTimeEvidence(value, index)?.let { return it }
                compactTimeEvidence(value, index)?.let { return it }
            }
        }

        // Excel 日期序列号必须同样遵守明确时间列优先，不能让备注里的文本日期抢跑。
        val serialCandidates = cells.mapIndexedNotNull { index, cell ->
            val value = cell.trim()
            if (!excelSerialRegex.matches(value)) return@mapIndexedNotNull null
            val serial = value.toDoubleOrNull() ?: return@mapIndexedNotNull null
            if (serial !in 20_000.0..80_000.0) return@mapIndexedNotNull null
            index to serial
        }
        if (serialCandidates.size == 1) {
            val (index, serial) = serialCandidates.single()
            if (index in timeColumnIndexes) {
                val strictAmountIndexes = cells.indices.filter { parseStrictAmountCell(cells[it]) != null }
                if (strictAmountIndexes == listOf(index)) return null
                val wholeDays = kotlin.math.floor(serial).toInt()
                val fraction = serial - wholeDays
                val base = Calendar.getInstance().apply {
                    clear()
                    set(1899, Calendar.DECEMBER, 30, 0, 0, 0)
                }
                val millis = base.timeInMillis +
                    wholeDays * 86_400_000L +
                    Math.round(fraction * 86_400_000.0)
                return TimeEvidence(millis, index)
            }
        }

        // 表头声明了时间列但该列无法解析时，不得从备注里的日期兜底，
        // 否则会把订单创建时间等无关日期当成交易时间。
        if (timeColumnIndexes.isNotEmpty()) return null

        absoluteDateTimeRegex.find(line)?.let { match ->
            val groups = match.groupValues
            val millis = epochMillis(
                year = groups[1].toInt(),
                month = groups[2].toInt(),
                day = groups[3].toInt(),
                hour = groups[4].toIntOrNull() ?: 0,
                minute = groups[5].toIntOrNull() ?: 0,
                second = groups[6].toIntOrNull() ?: 0,
            ) ?: return null
            val cellIndex = cells.indexOfFirst { absoluteDateTimeRegex.containsMatchIn(it) }
                .takeIf { it >= 0 }
            return TimeEvidence(millis, cellIndex)
        }

        // 一些订单号前 14 位就是 yyyyMMddHHmmss；这里只作为明确日期缺失后的次级来源。
        compactDateTimeRegex.find(line)?.let { match ->
            val groups = match.groupValues
            val millis = epochMillis(
                year = groups[1].toInt(),
                month = groups[2].toInt(),
                day = groups[3].toInt(),
                hour = groups[4].toIntOrNull() ?: 0,
                minute = groups[5].toIntOrNull() ?: 0,
                second = groups[6].toIntOrNull() ?: 0,
                validCompactYear = true,
            ) ?: return null
            val cellIndex = cells.indexOfFirst { compactDateTimeRegex.containsMatchIn(it) }
                .takeIf { it >= 0 }
            return TimeEvidence(millis, cellIndex)
        }
        return null
    }

    private fun absoluteTimeEvidence(value: String, cellIndex: Int): TimeEvidence? {
        val match = absoluteDateTimeRegex.find(value) ?: return null
        val groups = match.groupValues
        val millis = epochMillis(
            year = groups[1].toInt(),
            month = groups[2].toInt(),
            day = groups[3].toInt(),
            hour = groups[4].toIntOrNull() ?: 0,
            minute = groups[5].toIntOrNull() ?: 0,
            second = groups[6].toIntOrNull() ?: 0,
        ) ?: return null
        return TimeEvidence(millis, cellIndex)
    }

    private fun compactTimeEvidence(value: String, cellIndex: Int): TimeEvidence? {
        val match = compactDateTimeRegex.find(value) ?: return null
        val groups = match.groupValues
        val millis = epochMillis(
            year = groups[1].toInt(),
            month = groups[2].toInt(),
            day = groups[3].toInt(),
            hour = groups[4].toIntOrNull() ?: 0,
            minute = groups[5].toIntOrNull() ?: 0,
            second = groups[6].toIntOrNull() ?: 0,
            validCompactYear = true,
        ) ?: return null
        return TimeEvidence(millis, cellIndex)
    }

    private fun epochMillis(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        validCompactYear: Boolean = false,
    ): Long? {
        if (validCompactYear && year !in 2020..2030) return null
        return runCatching {
            LocalDateTime.of(year, month, day, hour, minute, second)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    private fun parseAmountFromCells(
        cells: List<String>,
        excludedCellIndex: Int?,
        nonAmountColumnIndexes: Set<Int>,
    ): Double? {
        val candidates = cells.mapIndexedNotNull { index, raw ->
            if (index == excludedCellIndex || index in nonAmountColumnIndexes) return@mapIndexedNotNull null
            val amount = parseStrictAmountCell(raw) ?: return@mapIndexedNotNull null
            val normalized = NotificationRules.normalize(raw)
            if (leadingZeroNumberRegex.matches(normalized)) return@mapIndexedNotNull null
            AmountEvidence(
                amount = amount,
                cellIndex = index,
                hasCurrencyMarker = normalized.contains('¥') || normalized.contains('￥') ||
                    normalized.contains('元'),
            )
        }
        return candidates
            .sortedWith(
                compareByDescending<AmountEvidence> { it.amount }
                    .thenByDescending { it.hasCurrencyMarker }
                    .thenBy { it.cellIndex },
            )
            .firstOrNull()
            ?.amount
    }

    private fun parseStrictAmountCell(raw: String): Double? {
        val match = amountCellRegex.matchEntire(NotificationRules.normalize(raw).trim()) ?: return null
        return reasonableAmount(match.groupValues[1])
    }

    private fun parseAmountFromLine(line: String): Double? {
        val masked = line
            .let { absoluteDateTimeRegex.replace(it, " ") }
            .let { longNumberRegex.replace(it, " ") }
        return decimalAmountRegex.find(masked)?.groupValues?.getOrNull(1)
            ?.let(::reasonableAmount)
    }

    private fun reasonableAmount(raw: String): Double? {
        val cleaned = NotificationRules.normalize(raw)
            .replace(",", "")
            .replace(" ", "")
            .removePrefix("+")
        if (cleaned.isBlank() || cleaned.count { it == '.' } > 1) return null
        val integerPart = cleaned.substringBefore('.').removePrefix("-")
        if (integerPart.isEmpty() || integerPart.length > MAX_AMOUNT_INTEGER_DIGITS) return null
        val value = cleaned.toDoubleOrNull() ?: return null
        if (!value.isFinite()) return null
        val abs = kotlin.math.abs(value)
        return abs.takeIf { it > 0.0 && it <= MAX_REASONABLE_AMOUNT }
    }

    private fun parseTypeColumnValue(raw: String): String? = when (
        NotificationRules.normalize(raw).trim().lowercase(Locale.ROOT)
    ) {
        "收入", "income" -> "income"
        "支出", "expense" -> "expense"
        "其他", "不计收支", "中性", "other" -> "other"
        else -> null
    }

    private fun parseExplicitDirection(cells: List<String>): String? {
        if (cells.any { it.contains("不计收支") || it.contains("中性") }) return null
        val explicitDirections = cells.mapNotNull { cell ->
            when (NotificationRules.normalize(cell).trim().lowercase(Locale.ROOT)) {
                "收入", "income" -> "income"
                "支出", "expense" -> "expense"
                else -> null
            }
        }.distinct()
        if (explicitDirections.size == 1) return explicitDirections.single()
        return null
    }

    private fun inferDirectionFromLine(line: String): String? {
        return when {
            line.contains("向您支付") || line.contains("到账") || line.contains("收入") -> "income"
            line.contains("退款") || line.contains("返现") -> "income"
            line.contains("提现") || line.contains("还款") || line.contains("充值") -> "other"
            line.contains("入账") || line.contains("收款") -> "income"
            line.contains("支出") || line.contains("消费") || line.contains("扣款") ||
                line.contains("付款") || line.contains("支付") -> "expense"
            else -> null
        }
    }

    private fun buildEngineText(line: String, amount: Double?, direction: String?): String =
        buildString {
            append(line)
            if (direction != null) {
                append(' ')
                append(
                    when (direction) {
                        "income" -> "收入"
                        "other" -> "还款"
                        else -> "支出"
                    },
                )
            }
            if (amount != null) {
                append(" 交易金额 ")
                append(String.format(Locale.ROOT, "%.2f", amount))
                append(" 元")
            }
        }

    private fun parseCategory(
        profile: ImportProfile,
        cells: List<String>,
        columns: ColumnSemantics,
        engineBill: NotifyBill?,
        line: String,
        type: String,
    ): String {
        val allowed = categoriesFor(type)
        columns.categoryIndex
            ?.let { cells.getOrNull(it) }
            ?.let(::categoryFromCell)
            ?.takeIf { candidate -> candidate in allowed || candidate in CategoryStore.primaryCategories }
            ?.let { return it }
        profileCategoryHint(profile, cells)
            ?.takeIf { it in allowed }
            ?.let { return it }
        cells.asSequence()
            .filter { it.length <= 24 }
            .mapNotNull(::categoryFromCell)
            .firstOrNull { it in allowed }
            ?.let { return it }

        engineBill?.category?.takeIf { it in allowed }?.let { return it }
        return detectCategory(line).takeIf { it in allowed }
            ?: allowed.firstOrNull { it == "其他" }
            ?: allowed.first()
    }

    private fun profileCategoryHint(profile: ImportProfile, cells: List<String>): String? {
        if (profile != ImportProfile.WECHAT) return null
        return cells.firstNotNullOfOrNull { cell ->
            when {
                cell.contains("商户消费") || cell.contains("扫二维码") || cell.contains("二维码") -> "消费"
                cell.contains("转账") || cell.contains("群收款") -> "转账"
                cell.contains("红包") -> "红包"
                cell.contains("退款") -> "退款"
                else -> null
            }
        }
    }

    private fun categoriesFor(type: String): List<String> = when (type) {
        "income" -> CategoryStore.income
        "other" -> CategoryStore.other
        else -> CategoryStore.expense
    }

    private fun categoryFromCell(raw: String): String? {
        val text = NotificationRules.normalize(raw).trim()
        if (text.isEmpty()) return null
        CategoryStore.primaryCategories.firstOrNull { it == text }?.let { return it }
        return when {
            text.contains("餐饮") || text.contains("美食") || text.contains("外卖") -> "餐饮"
            text.contains("交通") || text.contains("出行") || text.contains("打车") -> "交通"
            text.contains("购物") || text.contains("日用") || text.contains("百货") ||
                text.contains("服饰") || text.contains("数码") || text.contains("超市") -> "购物"
            text.contains("红包") -> "红包"
            text.contains("转账") -> "转账"
            text.contains("住房") || text.contains("物业") || text.contains("房租") -> "住房"
            text.contains("医疗") || text.contains("健康") || text.contains("药") -> "医疗"
            text.contains("娱乐") || text.contains("休闲") || text.contains("文化") -> "娱乐"
            text.contains("教育") || text.contains("培训") || text.contains("学习") -> "教育"
            text.contains("通讯") || text.contains("话费") || text.contains("充值") -> "通讯"
            text.contains("旅行") || text.contains("酒店") || text.contains("旅游") -> "旅行"
            text.contains("投资") || text.contains("理财") || text.contains("基金") -> "投资"
            text.contains("美容") || text.contains("美发") || text.contains("美甲") -> "美容"
            text.contains("宠物") -> "宠物"
            text.contains("亲子") || text.contains("母婴") -> "亲子"
            text.contains("还款") || text.contains("信用") -> "还债"
            text.contains("商业服务") || text.contains("服务") -> "消费"
            else -> null
        }
    }

    private fun detectCategory(line: String): String = when {
        line.contains("餐饮") || line.contains("饭") || line.contains("餐") || line.contains("外卖") -> "餐饮"
        line.contains("交通") || line.contains("地铁") || line.contains("公交") ||
            line.contains("打车") || line.contains("加油") -> "交通"
        line.contains("购物") || line.contains("超市") || line.contains("淘宝") ||
            line.contains("京东") -> "购物"
        line.contains("红包") -> "红包"
        line.contains("转账") -> "转账"
        line.contains("工资") || line.contains("薪资") -> "薪资"
        line.contains("医疗") || line.contains("药") -> "医疗"
        line.contains("娱乐") || line.contains("电影") -> "娱乐"
        line.contains("消费") -> "消费"
        else -> "其他"
    }

    private fun cleanImportNote(
        profile: ImportProfile,
        cells: List<String>,
        line: String,
        category: String,
        subCategory: String?,
        type: String,
    ): String {
        extractMerchant(line)?.let { return it }

        val narrative = cells.asSequence()
            .map(::sanitizeMerchant)
            .filterNotNull()
            .filter { candidate ->
                candidate != category &&
                    candidate != subCategory &&
                    candidate !in typeWords(type) &&
                    !paymentMethodRegex.matches(candidate) &&
                    !nonNoteTokenRegex.matches(candidate) &&
                    !successfulStatusRegex.containsMatchIn(candidate) &&
                    !isSourceLabel(candidate)
            }
            .distinct()
            .toList()
        if (narrative.isEmpty()) return category

        val joined = if (profile == ImportProfile.WECHAT) {
            narrative.take(2).joinToString(" · ")
        } else {
            narrative.takeLast(2).asReversed().joinToString(" - ")
        }
        return normalizeStoredNote(joined).orEmpty().ifBlank { category }
    }

    private fun normalizeStoredNote(raw: String): String? = raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()
        .takeIf { it.isNotBlank() }

    private fun extractMerchant(line: String): String? {
        val bracketMerchant = bracketTextRegex.findAll(line)
            .map { sanitizeMerchant(it.groupValues[1]) }
            .filterNotNull()
            .maxByOrNull { it.length }
        if (bracketMerchant != null) return bracketMerchant

        merchantLabelRegex.find(line)?.groupValues?.getOrNull(1)
            ?.let(::sanitizeMerchant)
            ?.let { return it }
        merchantAfterFlowRegex.find(line)?.groupValues?.getOrNull(1)
            ?.let(::sanitizeMerchant)
            ?.let { return it }
        return null
    }

    private fun sanitizeMerchant(raw: String): String? {
        val normalized = NotificationRules.normalize(raw)
        val looksLikeBankNarrative = bankEnvelopeRegex.containsMatchIn(normalized) ||
            accountRegex.containsMatchIn(normalized) ||
            transactionNoiseRegex.containsMatchIn(normalized)
        var value = normalized
            .replace('"', ' ')
            .replace('“', ' ')
            .replace('”', ' ')
            .replace(noteControlRegex, " ")
            .replace(repeatedSpaceRegex, " ")
            .trim()
            .replace(paymentRailPrefixRegex, "")
            .replace(bankEnvelopeRegex, "")
            .replace(accountRegex, "")
            .replace(dateNoiseRegex, " ")
            .replace(amountNoiseRegex, " ")
            .replace(transactionNoiseRegex, " ")
            .replace(bankBalanceNoiseRegex, " ")
            .replace(leadingPunctuationSpaceRegex, ",")
            .replace(commaSpacingRegex, ", ")
            .replace(repeatedSpaceRegex, " ")
            .trim(' ', '，', ',', '。', '.', '；', ';', '：', ':', '-', '—')

        if (value.length < 2) return null
        if (looksLikeBankNarrative &&
            (value.length > 24 || value.contains("银行") || value.contains("账户"))
        ) {
            return null
        }
        if (isSourceLabel(value) || paymentMethodRegex.matches(value)) return null
        if (technicalIdentifierRegex.matches(value)) return null
        if (value.all { !it.isLetter() }) return null
        return value.takeIf { it.length >= 2 }
    }

    private fun typeWords(type: String): Set<String> = when (type) {
        "income" -> setOf("收入", "入账", "收款")
        "other" -> setOf("其他", "不计收支", "中性")
        else -> setOf("支出", "消费")
    }

    private fun isSourceLabel(value: String): Boolean =
        value.length <= 24 &&
            sourceHintRegex.containsMatchIn(value) &&
            (value.contains("通知") || value.contains("短信") || value.contains("来源") ||
                value.contains("导入") || value.equals("微信", ignoreCase = true) ||
                value.equals("支付宝", ignoreCase = true) || value.equals("银行", ignoreCase = true))

    private fun parseSource(
        profile: ImportProfile,
        cells: List<String>,
    ): String {
        when (profile) {
            ImportProfile.ALIPAY -> return "支付宝导入"
            ImportProfile.WECHAT -> return "微信导入"
            ImportProfile.GENERIC -> Unit
        }
        val sourceCell = cells.firstOrNull(::isSourceLabel)
        return truncate(
            sourceCell
                ?.replace('"', ' ')
                ?.replace(fieldDelimiterRegex, " ")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "CSV 导入",
            MAX_SOURCE_LENGTH,
        )
    }

    private fun parseExternalId(profile: ImportProfile, cells: List<String>): String? {
        return when (profile) {
            ImportProfile.GENERIC -> null
            ImportProfile.WECHAT -> cells.asSequence()
                .map(String::trim)
                .firstOrNull(wechatExternalIdRegex::matches)
                ?.let { "wx:${it.take(48)}" }
            ImportProfile.ALIPAY -> cells.asSequence()
                .map(String::trim)
                .filter(alipayOrderIdRegex::matches)
                .distinct()
                .toList()
                .singleOrNull()
                ?.let { "ali:${it.take(48)}" }
        }
    }

    private fun detectProfile(raw: String): ImportProfile {
        val title = raw.lineSequence().map(String::trim).firstOrNull(String::isNotBlank).orEmpty()
        return when {
            title.contains("支付宝") -> ImportProfile.ALIPAY
            title.contains("微信支付账单") || title.contains("微信账单") -> ImportProfile.WECHAT
            else -> ImportProfile.GENERIC
        }
    }

    private fun truncate(value: String, max: Int): String =
        if (value.length <= max) value else value.take(max - 1).trimEnd() + "…"

    private fun escapeCsv(value: String): String = "\"${value.replace("\"", "\"\"")}\""
}
