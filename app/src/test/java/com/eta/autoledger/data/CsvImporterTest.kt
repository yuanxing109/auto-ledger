package com.eta.autoledger.data

import com.eta.autoledger.util.AppDateFormats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

/**
 * 支付宝 CSV 解析回归测试。
 *
 * 背景：真实账单导出后出现过「金额显示成天文数字」「备注整片乱码」
 * 「不计收支被记成支出」。根因有三层，逐层用断言钉住：
 *
 * 1. 编码：支付宝 CSV 常为 GBK，按 UTF-8 硬读 → 中文表头全变替换字符
 *    → 表头匹配失败 → 掉进逐行正则兜底 → 订单号被当金额。
 * 2. 表头：真实文件前面有 20 多行说明，表头不在第一行。
 * 3. 金额：订单号是 20 位数字，`toDouble()` 直接得到天文数字。
 */
class CsvImporterTest {

    @After
    fun resetCategoryTree() {
        CategoryStore.resetForTest()
    }

    /** 模拟支付宝真实导出：前面 20 多行说明 + 表头 + 明细 + 尾部统计。 */
    private val alipayCsv = """
        支付宝交易明细查询
        ------------------------------------------------
        账号：138****8888
        起始时间：[2026-10-01 00:00:00]    终止时间：[2026-10-31 23:59:59]
        导出时间：[2026-11-01 10:22:33]
        ------------------------------------------------
        收入：100.00 元
        支出：60.66 元
        不计收支：3000.00 元
        ------------------------------------------------
        交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注
        2026-10-08 12:31:07,餐饮美食,老王牛肉面,wxid_abc,牛肉面,支出,55.30,余额,交易成功,2026100822001234567890123456,,
        2026-10-09 08:15:22,交通出行,滴滴出行,,快车行程,支出,0.94,花呗,交易成功,2026100922001234567890123457,,
        2026-10-10 19:44:03,日用百货,便利蜂,,矿泉水,支出,4.42,余额,交易成功,2026101022001234567890123458,,
        2026-10-11 09:00:00,信用借还,花呗,,花呗还款,不计收支,3000.00,余额,交易成功,2026101122001234567890123459,,
        2026-10-12 10:00:00,转账,张三,,转账,不计收支,500.00,余额,交易成功,2026101222001234567890123460,,
        2026-10-13 11:00:00,日用百货,某商城,,退款商品,支出,88.00,余额,还款失败,2026101322001234567890123461,,
        2026-10-14 12:00:00,日用百货,某商城,,关闭订单,支出,66.00,余额,交易关闭,2026101422001234567890123462,,
        ------------------------------------------------
        共 7 笔记录
    """.trimIndent()

    @Test
    fun `表头不在第一行也能定位`() {
        val entries = CsvImporter.parse(alipayCsv)
        // 7 行明细里剔除 2 条不计收支 + 1 条还款失败 + 1 条交易关闭 = 3 条
        assertEquals(3, entries.size)
    }

    @Test
    fun `金额取自金额列而不是订单号`() {
        val entries = CsvImporter.parse(alipayCsv)
        assertEquals(listOf(55.30, 0.94, 4.42), entries.map { it.amount })
    }

    @Test
    fun `金额不会溢出成天文数字`() {
        val entries = CsvImporter.parse(alipayCsv)
        entries.forEach { entry ->
            assertTrue("金额 ${entry.amount} 超出合理范围", entry.amount < 1_000_000.0)
            assertTrue("金额 ${entry.amount} 非正数", entry.amount > 0.0)
            assertFalse("金额 ${entry.amount} 是 NaN", entry.amount.isNaN())
        }
    }

    @Test
    fun `不计收支与失败状态被剔除`() {
        val entries = CsvImporter.parse(alipayCsv)
        val notes = entries.map { it.note }
        assertFalse("花呗还款不该入账", notes.any { it.contains("花呗还款") })
        assertFalse("转账不该入账", notes.any { it.contains("转账") })
        assertFalse("还款失败不该入账", notes.any { it.contains("退款商品") })
        assertFalse("交易关闭不该入账", notes.any { it.contains("关闭订单") })
    }

    @Test
    fun `备注是商品说明加交易对方`() {
        val entries = CsvImporter.parse(alipayCsv)
        assertEquals("牛肉面 - 老王牛肉面", entries[0].note)
        assertEquals("快车行程 - 滴滴出行", entries[1].note)
        assertEquals("矿泉水 - 便利蜂", entries[2].note)
    }

    @Test
    fun `收支方向按收或支列判定`() {
        val entries = CsvImporter.parse(alipayCsv)
        entries.forEach { assertEquals("expense", it.type) }
    }

    @Test
    fun `收入行记为正数收入`() {
        val csv = """
            支付宝交易明细查询
            交易时间,交易分类,交易对方,商品说明,收/支,金额,交易状态,交易订单号
            2026-10-15 10:00:00,转账,李四,收款,收入,120.00,交易成功,2026101522001234567890123470
        """.trimIndent()
        val entries = CsvImporter.parse(csv)
        assertEquals(1, entries.size)
        assertEquals(120.00, entries[0].amount, 0.001)
        assertEquals("income", entries[0].type)
    }

    @Test
    fun `订单号作为去重键`() {
        val entries = CsvImporter.parse(alipayCsv)
        assertEquals("ali:2026100822001234567890123456", entries[0].externalId)
        assertEquals(entries.size, entries.mapNotNull { it.externalId }.distinct().size)
    }

    @Test
    fun `分类映射到本应用分类名`() {
        val entries = CsvImporter.parse(alipayCsv)
        assertEquals("餐饮", entries[0].category)
        assertEquals("交通", entries[1].category)
        assertEquals("购物", entries[2].category)
    }

    @Test
    fun `分隔行被跳过且不产生空记录`() {
        val entries = CsvImporter.parse(alipayCsv)
        assertTrue(entries.none { it.note.contains("----") })
        assertTrue(entries.all { it.amount > 0.0 })
    }

    @Test
    fun `长串数字不会污染金额`() {
        // 金额列被错位塞入 24 位订单号：必须整行丢弃，而不是记成天文数字
        val csv = """
            交易时间,交易分类,交易对方,商品说明,收/支,金额,交易状态,交易订单号
            2026-10-16 10:00:00,餐饮,某店,午餐,支出,2026101622001234567890123456,交易成功,2026101622001234567890123456
        """.trimIndent()
        val entries = CsvImporter.parse(csv)
        assertTrue("24 位数字必须被拦掉，实际解析出 ${entries.map { it.amount }}", entries.isEmpty())
    }

    @Test
    fun `GBK 编码的账单能正确解码`() {
        val gbkBytes = alipayCsv.toByteArray(charset("GBK"))
        val decoded = CsvImporter.decode(gbkBytes)
        assertTrue("GBK 解码后应含中文表头", decoded.contains("交易时间"))
        assertTrue("GBK 解码后不应有替换字符", !decoded.contains('\uFFFD'))

        val entries = CsvImporter.parse(decoded)
        assertEquals(3, entries.size)
        assertEquals(listOf(55.30, 0.94, 4.42), entries.map { it.amount })
    }

    @Test
    fun `UTF8 BOM 的账单能正确解码`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val bytes = bom + alipayCsv.toByteArray(Charsets.UTF_8)
        val decoded = CsvImporter.decode(bytes)
        assertFalse("BOM 必须被剥掉", decoded.startsWith("\uFEFF"))
        assertEquals(3, CsvImporter.parse(decoded).size)
    }

    @Test
    fun `空输入不崩溃`() {
        assertTrue(CsvImporter.parse("").isEmpty())
        assertTrue(CsvImporter.parse("   \n\n  ").isEmpty())
        assertEquals("", CsvImporter.decode(ByteArray(0)))
    }

    @Test
    fun testDynamicParsingOfMessyTsv() {
        val tsvData = """
            时间	类型	分类	金额	备注	来源
            2026-11-28 11:53	支出	购物	11.9	"招商银行 您账户0306于11月28日11:53在【财付通-微信支付-京东商城平台商户】发生快捷支付扣款,人民币11.9…"	银行通知 + 微信通知
        """.trimIndent()

        val result = CsvImporter.parse(tsvData)
        assertEquals(1, result.size)
        val entry = result[0]

        assertEquals(11.9, entry.amount, 0.01)
        assertEquals("expense", entry.type)
        assertEquals("购物", entry.category)
        assertTrue(entry.timeMillis > 0)
        assertEquals("2026-11-28", AppDateFormats.format(entry.timeMillis, AppDateFormats.date))
        assertEquals(
            "招商银行 您账户0306于11月28日11:53在【财付通-微信支付-京东商城平台商户】发生快捷支付扣款,人民币11.9…",
            entry.note,
        )
        assertTrue(entry.note.contains("京东商城平台商户"))
        assertFalse(entry.note.contains('"'))
        assertFalse(entry.note.contains('\t'))
    }

    @Test
    fun `缺少分类列时由底层引擎推断`() {
        val tsvData = """
            时间	商户	金额	类型
            2026-11-28 11:53	星巴克	32.00	支出
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals("expense", entry.type)
        assertEquals("餐饮", entry.category)
        assertEquals("星巴克", entry.note)
    }

    @Test
    fun `引号字段中的换行和逗号保持为一条记录`() {
        val tsvData = """
            时间	金额	备注
            2026-11-28 12:10	12.30	"星巴克,
            消费"
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals(12.30, entry.amount, 0.01)
        assertEquals("餐饮", entry.category)
        assertEquals("星巴克,\n消费", entry.note)
    }

    @Test
    fun `Excel 日期序列号不会被当成金额`() {
        val tsvData = """
            时间	类型	金额	备注
            46000.5	支出	32.00	星巴克
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals(32.00, entry.amount, 0.01)
        assertTrue(entry.timeMillis > 0)
        assertEquals("餐饮", entry.category)
    }

    @Test
    fun `金额与时间序列号无法区分时跳过`() {
        val csv = """
            金额,时间,类型
            50000.00,46000.5,支出
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `多个 Excel 序列候选时跳过而不是猜测`() {
        val csv = """
            金额,时间,类型
            50000.50,46000,支出
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `整数数量不会抢占小数金额`() {
        val tsvData = """
            时间	数量	金额	类型	备注
            2026-11-28 11:53	2	32.00	支出	星巴克
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals(32.00, entry.amount, 0.01)
    }

    @Test
    fun `优惠金额不会抢占交易金额`() {
        val csv = """
            时间,金额,优惠,收/支,备注
            2026-11-28 11:53,32.00,10.00,支出,星巴克
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(32.00, entry.amount, 0.01)
    }

    @Test
    fun `优惠列排在金额前时仍选择较大交易金额`() {
        val csv = """
            时间,优惠,金额,收/支,备注
            2026-11-28 11:53,10.00,32.00,支出,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `余额大于交易金额时优先采用引擎金额`() {
        val csv = """
            时间,收/支,金额,余额,备注
            2026-11-28 11:53,支出,32.00,1000.00,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `金额位于方向列之前时余额仍不会抢占`() {
        val csv = """
            时间,金额,余额,收/支,备注
            2026-11-28 11:53,32.00,1000.00,支出,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `前置导出时间不会阻止非金额列识别`() {
        val csv = """
            导出时间：[2026-11-01 10:22:33]
            时间,金额,余额,收/支,备注
            2026-11-28 11:53,32.00,1000.00,支出,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `带金额的前置导出时间不会终止表头扫描`() {
        val csv = """
            导出时间,2026-11-01 10:22:33,88.00
            时间,金额,余额,收/支,备注
            2026-11-28 11:53,32.00,1000.00,支出,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `同宽前置日期金额不会阻止 Excel 时间列识别`() {
        val csv = """
            导出时间,2026-11-01 10:22:33,88.00
            时间,金额,类型
            46000.5,32.00,支出
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `含支出的同宽前言不会成为首笔交易`() {
        val csv = """
            导出时间,2026-11-01 10:22:33,支出,88.00
            时间,金额,类型,备注
            46000.5,32.00,支出,星巴克
        """.trimIndent()

        val entries = CsvImporter.parse(csv)

        assertEquals(1, entries.size)
        assertEquals(32.00, entries.single().amount, 0.01)
    }

    @Test
    fun `同宽标题和真实表头并存时优先真实表头`() {
        val csv = """
            报表,日期,备注
            时间,金额,类型
            46000.5,32.00,支出
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `不同宽度前言不会混合非金额列下标`() {
        val csv = """
            报表,余额
            来源,备注,优惠
            时间,余额,金额,收/支,备注
            2026-11-28 11:53,1000.00,32.00,支出,星巴克
        """.trimIndent()

        assertEquals(32.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `整数金额不会被更小的小数优惠抢占`() {
        val csv = """
            时间,优惠,金额,收/支,备注
            2026-11-28 11:53,0.50,100,支出,星巴克
        """.trimIndent()

        assertEquals(100.00, CsvImporter.parse(csv).single().amount, 0.01)
    }

    @Test
    fun `单列消息优先采用引擎识别的交易金额`() {
        val tsvData = """
            时间	备注
            2026-11-28 11:53	消费100元，优惠0.50元
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals(100.00, entry.amount, 0.01)
        assertEquals("expense", entry.type)
    }

    @Test
    fun `分类其他不会覆盖明确支出方向`() {
        val csv = """
            时间,分类,收/支,金额,备注
            2026-11-28 11:53,其他,支出,32.00,星巴克
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals("expense", entry.type)
        assertEquals("其他", entry.category)
    }

    @Test
    fun `明确金额列优先于备注中的门店编号`() {
        val tsvData = """
            账单日期	记账分类	分类子类	收支类型	备注	金额
            2026-11-10 20:25:05	餐饮	咖啡奶茶	支出	蜜雪冰城944995店	16
            2026-11-01 20:18:23	交通	火车飞机	支出	交通-铁路12306	55.5
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals(2, entries.size)
        assertEquals(listOf(16.0, 55.5), entries.map { it.amount })
        assertEquals(listOf("咖啡奶茶", "火车飞机"), entries.map { it.subCategory })
    }

    @Test
    fun `空子类不继承上一行且不自动补值`() {
        val tsvData = """
            账单日期	记账分类	分类子类	收支类型	备注	金额
            2026-11-12 17:00:47	餐饮	早中晚餐	支出	二维码收款	9
            2026-11-12 11:35:47	餐饮		支出	喷泉牛杂	9
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals("早中晚餐", entries[0].subCategory)
        assertNull(entries[1].subCategory)
    }

    @Test
    fun `明确备注列超过显示长度时数据库内容仍完整`() {
        val fullNote = "招商银行 您账户0306发生快捷支付扣款，商户为京东商城平台商户，" +
            "订单说明、活动信息与售后提示全部保留。" + "尾部内容".repeat(20)
        val tsvData = """
            时间	类型	分类	分类子类	金额	备注	来源
            2026-11-28 11:53	支出	购物	日用百货	11.90	"$fullNote"	银行通知
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertTrue(fullNote.length > 60)
        assertEquals(fullNote, entry.note)
        assertEquals("购物", entry.category)
        assertEquals("日用百货", entry.subCategory)
    }

    @Test
    fun `CSV 导出包含主分类和可空子分类并可重新导入`() {
        val fullNote = "完整备注" + "，包含逗号与后续说明".repeat(10)
        val original = LedgerEntry(
            amount = 16.0,
            type = "expense",
            category = "餐饮",
            time = "2026-11-28 11:53:00",
            timeMillis = 1_700_000_000_000L,
            note = fullNote,
            source = "CSV 导入",
            subCategory = "奶茶咖啡",
        )

        val exported = CsvImporter.export(listOf(original))
        assertTrue(exported.lineSequence().first().split(',').contains("subCategory"))

        val imported = CsvImporter.parse(exported).single()
        assertEquals("餐饮", imported.category)
        assertEquals("奶茶咖啡", imported.subCategory)
        assertEquals(fullNote, imported.note)

        val emptySubCategory = original.copy(note = "空子类", subCategory = null)
        val importedEmpty = CsvImporter.parse(CsvImporter.export(listOf(emptySubCategory))).single()
        assertNull(importedEmpty.subCategory)
    }

    @Test
    fun `CSV 导出往返保留显式收支类型`() {
        val entries = listOf(
            LedgerEntry(
                amount = 16.0,
                type = "expense",
                category = "餐饮",
                time = "2026-11-28 11:53:00",
                timeMillis = 1_700_000_000_000L,
                note = "普通消费",
                source = "手动记账",
            ),
            LedgerEntry(
                amount = 20.0,
                type = "income",
                category = "其他",
                time = "2026-11-28 12:53:00",
                timeMillis = 1_700_003_600_000L,
                note = "张三",
                source = "手动记账",
            ),
            LedgerEntry(
                amount = 5.0,
                type = "other",
                category = "代付",
                time = "2026-11-28 13:53:00",
                timeMillis = 1_700_007_200_000L,
                note = "补充记录",
                source = "手动记账",
            ),
        )

        val imported = CsvImporter.parse(CsvImporter.export(entries))

        assertEquals(listOf("expense", "income", "other"), imported.map { it.type })
    }

    @Test
    fun `显式英文 type 优先于模糊分类和中性备注`() {
        val csv = """
            type,time,amount,category,note
            income,2026-11-28 11:53,20.00,其他,张三
            other,2026-11-28 12:53,5.00,代付,补充记录
        """.trimIndent()

        val entries = CsvImporter.parse(csv)

        assertEquals(listOf("income", "other"), entries.map { it.type })
        assertEquals(listOf("其他", "代付"), entries.map { it.category })
    }

    @Test
    fun `明确时间列优先于备注中的干扰日期`() {
        val csv = """
            备注,时间,金额,类型
            "订单创建于2025-01-01，实际交易时间见右列",2026-11-28 11:53,11.90,支出
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals("2026-11-28", AppDateFormats.format(entry.timeMillis, AppDateFormats.date))
    }

    @Test
    fun `明确时间列无法解析时不回退备注日期`() {
        val csv = """
            备注,时间,金额,类型
            订单创建于2025-01-01,待补录,11.90,支出
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `无表头长备注完整入库且不按显示长度截断`() {
        val fullNote = "完整商户流水说明".repeat(30)
        val tsvData = "2026-11-28 11:53\t支出\t购物\t11.90\t$fullNote"

        val entry = CsvImporter.parse(tsvData).single()

        assertTrue(fullNote.length > 120)
        assertEquals(fullNote, entry.note)
    }

    @Test
    fun `CSV 导出金额不受系统 Locale 影响`() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val entry = LedgerEntry(
                amount = 11.9,
                type = "expense",
                category = "餐饮",
                time = "2026-11-28 11:53:00",
                timeMillis = 1_700_000_000_000L,
                note = "Locale 测试",
                source = "手动记账",
            )

            val csv = CsvImporter.export(listOf(entry))

            assertTrue(csv.contains(",11.90,"))
            assertEquals(11.9, CsvImporter.parse(csv).single().amount, 0.01)
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun `通用文件同金额记录不共享伪订单号`() {
        val tsvData = """
            时间	商户	金额	类型
            2026-11-28 11:53	京东	10000.00	支出
            2026-11-29 12:00	美团	10000.00	支出
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals(2, entries.size)
        assertTrue(entries.all { it.externalId == null })
    }

    @Test
    fun `TSV 备注固定包含多个逗号仍能识别 Tab`() {
        val tsvData = """
            时间	金额	备注
            2026-11-28 11:53	32.00	星巴克消费,咖啡,堂食
            2026-11-29 11:53	18.00	瑞幸消费,咖啡,外带
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals(2, entries.size)
        assertEquals(listOf(32.00, 18.00), entries.map { it.amount })
        assertEquals(listOf("星巴克消费,咖啡,堂食", "瑞幸消费,咖啡,外带"), entries.map { it.note })
    }

    @Test
    fun `前置逗号标题不会误导 TSV 识别`() {
        val tsvData = """
            报表,日期
            时间	金额	备注
            2026-11-28 11:53	32.00	星巴克消费,堂食
            2026-11-29 11:53	18.00	瑞幸消费,外带
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals(listOf(32.00, 18.00), entries.map { it.amount })
        assertEquals(listOf("星巴克消费,堂食", "瑞幸消费,外带"), entries.map { it.note })
    }

    @Test
    fun `常见失败状态全部跳过`() {
        val csv = """
            时间,金额,状态
            2026-11-28 11:53,32.00,退款失败
            2026-11-28 12:53,18.00,消费失败
            2026-11-28 13:53,10.00,扣款失败
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `带括号后缀的失败状态仍会跳过`() {
        val csv = """
            时间,金额,状态
            2026-11-28 11:53,32.00,退款失败（原路退回）
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `备注提到未支付不会误删成功交易`() {
        val csv = """
            时间,收/支,金额,状态,备注
            2026-11-28 11:53,支出,32.00,交易成功,原订单未支付后重新支付
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(32.00, entry.amount, 0.01)
        assertEquals("expense", entry.type)
    }

    @Test
    fun `缺少时间时跳过且不回退当前时间`() {
        val tsvData = """
            商户	金额	类型
            星巴克	32.00	支出
        """.trimIndent()

        assertTrue(CsvImporter.parse(tsvData).isEmpty())
    }

    @Test
    fun `未闭合引号不会吞并并提交后续数据`() {
        val tsvData = """
            时间	金额	类型	备注
            2026-11-28 11:53	32.00	支出	"星巴克
            2026-11-29 12:00	10.00	支出	正常交易
        """.trimIndent()

        val result = CsvImporter.parseDetailed(tsvData)

        assertEquals(1, result.entries.size)
        assertEquals(10.00, result.entries.single().amount, 0.01)
        assertEquals("正常交易", result.entries.single().note)
        assertEquals(RowIssueCode.UNCLOSED_QUOTE, result.issues.single().code)
        assertEquals(2, result.issues.single().physicalRow)
    }

    @Test
    fun `可用额度不会阻止底层引擎推断分类`() {
        val tsvData = """
            时间	金额	备注
            2026-11-28 11:53	32.00	星巴克 消费 可用额度 5000.00
        """.trimIndent()

        val entry = CsvImporter.parse(tsvData).single()

        assertEquals("餐饮", entry.category)
        assertEquals("星巴克 消费 可用额度 5000.00", entry.note)
    }

    @Test
    fun `支付宝存在多个长数字时不自造订单号`() {
        val csv = """
            交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,交易订单号
            2026-11-28 11:53,餐饮美食,老王牛肉面,20251234567890123456,牛肉面,支出,32.00,2026112822001234567890123456
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(null, entry.externalId)
    }

    @Test
    fun `支付宝唯一普通长账号不会变成订单号`() {
        val csv = """
            交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,交易订单号
            2026-11-28 11:53,餐饮美食,老王牛肉面,12345678901234567890,牛肉面,支出,32.00,
        """.trimIndent()

        assertEquals(null, CsvImporter.parse(csv).single().externalId)
    }

    @Test
    fun `带引号换行与内部逗号的 CSV`() {
        val csv = """
            时间,金额,备注,类型
            "2026-11-28 11:53","11.9","京东支付,
            第二行换行文本, 包含逗号","支出"
        """.trimIndent()

        val entries = CsvImporter.parse(csv)

        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals(11.9, entry.amount, 0.01)
        assertTrue(entry.note.contains("第二行换行文本, 包含逗号"))
        assertEquals("expense", entry.type)
    }

    @Test
    fun `无表头空格与制表符混用的 TSV`() {
        val tsvData = """
            2026-11-28 11:53	购物	11.9	京东商城
            2026-11-27 10:00	餐饮	20.5	肯德基
        """.trimIndent()

        val entries = CsvImporter.parse(tsvData)

        assertEquals(2, entries.size)
        assertEquals(listOf(11.9, 20.5), entries.map { it.amount })
        assertEquals(listOf("购物", "餐饮"), entries.map { it.category })
        assertTrue(entries.all { it.type == "expense" })
    }

    @Test
    fun `分类方向提示不会覆盖返现收入语义`() {
        val bill = NotificationRules.parseImportedRow(
            text = "餐饮消费返现20元",
            postTime = 1_700_000_000_000L,
            categoryHints = listOf("餐饮"),
        ) ?: error("返现收入应被底层引擎解析")

        assertEquals(20.00, bill.amount, 0.01)
        assertEquals("income", bill.type)
    }

    @Test
    fun `CSV 行内返现不会被消费词覆盖为支出`() {
        val csv = """
            时间,分类,金额,备注
            2026-11-28 11:53,餐饮,20.00,餐饮消费返现
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(20.00, entry.amount, 0.01)
        assertEquals("income", entry.type)
    }

    @Test
    fun `利息扣款不会被普通利息词判成收入`() {
        val bill = NotificationRules.parseImportedRow(
            text = "信用卡利息扣款20元",
            postTime = 1_700_000_000_000L,
        ) ?: error("利息扣款应被底层引擎解析")

        assertEquals("expense", bill.type)
    }

    @Test
    fun `收款手续费扣款不会被强收入词覆盖`() {
        val bill = NotificationRules.parseImportedRow(
            text = "收款手续费扣款20元",
            postTime = 1_700_000_000_000L,
        ) ?: error("手续费扣款应被底层引擎解析")

        assertEquals("expense", bill.type)
    }

    @Test
    fun `支付宝原生导出带前缀废话与尾部空行`() {
        val csv = """
            ------------------------支付宝支付科技有限公司  电子客户回单------------------------
            交易时间,交易分类,交易对方,商品说明,收/支,金额
            2026-11-28 11:53:00,餐饮美食,星巴克,拿铁,支出,30.00
            2026-11-27 10:00:00,信用借还,花呗,还款,不计收支,100.00



        """.trimIndent()

        val entries = CsvImporter.parse(csv)

        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals(30.00, entry.amount, 0.01)
        assertEquals("餐饮", entry.category)
        assertEquals("支付宝导入", entry.source)
    }

    @Test
    fun `Excel 序列号日期能转换并入库`() {
        val csv = """
            时间,金额,类型
            45678.5,88.8,支出
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(88.8, entry.amount, 0.01)
        assertEquals(
            "2025-01-21 12:00:00",
            AppDateFormats.format(entry.timeMillis, AppDateFormats.dateTimeSeconds),
        )
        assertEquals("expense", entry.type)
    }

    @Test
    fun `无时间列时大额金额不会伪装成 Excel 日期`() {
        val csv = """
            类型,金额
            支出,50000.50
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `无时间列时金额和数量并存仍不会伪装成 Excel 日期`() {
        val csv = """
            类型,金额,数量
            支出,50000.50,2
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `无时间列时金额和余额并存仍不会伪装成 Excel 日期`() {
        val csv = """
            类型,金额,余额
            支出,50000.50,100000.00
        """.trimIndent()

        assertTrue(CsvImporter.parse(csv).isEmpty())
    }

    @Test
    fun `混乱银行流水的日期金额与分类`() {
        val csv = """
            日期,分类,金额,摘要
            2026/11/28,未知, -¥55.00 ,招商银行 快捷支付
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals("2026-11-28", AppDateFormats.format(entry.timeMillis, AppDateFormats.date))
        assertEquals(55.00, entry.amount, 0.01)
        assertEquals("expense", entry.type)
        assertTrue(entry.category == "其他" || entry.category == "消费")
    }

    @Test
    fun `微信账单仍走原分支`() {
        // 约束：不得影响微信解析。微信表头含「交易单号」「交易类型」，无「交易分类」。
        val wechat = """
            微信支付账单明细
            ------------------------
            交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注
            2026-10-01 09:12:00,商户消费,美团,外卖,支出,¥28.50,零钱,支付成功,wx001,m001,
            2026-10-02 10:00:00,转账,张三,转账,收入,¥100.00,零钱,已存入零钱,wx002,m002,
        """.trimIndent()
        val entries = CsvImporter.parse(wechat)
        assertEquals(2, entries.size)
        assertEquals(28.50, entries[0].amount, 0.001)
        assertEquals("expense", entries[0].type)
        assertEquals(100.00, entries[1].amount, 0.001)
        assertEquals("income", entries[1].type)
        assertEquals("消费", entries[0].category)
        assertEquals("美团 · 外卖", entries[0].note)
        assertEquals("wx:wx001", entries[0].externalId)
        assertTrue("微信来源不应被改成支付宝", entries[0].source.contains("微信"))
    }

    @Test
    fun `日期时间分列合并并优先使用显式时区偏移`() {
        val csv = """
            交易日期,交易时间,金额,类型
            2026-11-28,11:53:00+08:00,32.00,支出
            2026-11-29,12:00:00,10.00,支出
        """.trimIndent()

        val result = CsvImporter.parseDetailed(csv)

        assertEquals(2, result.entries.size)
        assertEquals(
            OffsetDateTime.parse("2026-11-28T11:53:00+08:00").toInstant().toEpochMilli(),
            result.entries[0].timeMillis,
        )
        assertEquals("+08:00", result.usedTimezones[2])
        assertEquals(ZoneId.systemDefault().id, result.usedTimezones[3])
        assertEquals(
            LocalDateTime.of(2026, 11, 29, 12, 0, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli(),
            result.entries[1].timeMillis,
        )
    }

    @Test
    fun `金额列打分优先精确金额并排除优惠金额`() {
        val csv = """
            时间,优惠金额,金额,类型
            2026-11-28 11:53,10.00,32.00,支出
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(32.00, entry.amount, 0.01)
    }

    @Test
    fun `解析跳过行会携带行级诊断`() {
        val csv = """
            时间,金额,类型,备注
            2026-11-28 11:53,32.00,支出,正常
            2026-11-28 12:00,,支出,缺金额
            ,10.00,支出,缺时间
        """.trimIndent()

        val result = CsvImporter.parseDetailed(csv)

        assertEquals(1, result.entries.size)
        assertEquals(listOf(RowIssueCode.INVALID_AMOUNT, RowIssueCode.MISSING_TIME), result.issues.map { it.code })
        assertEquals(listOf(3, 4), result.issues.map { it.physicalRow })
    }

    @Test
    fun `金额符号与类型冲突产生诊断并保留有符号金额`() {
        val csv = """
            时间,金额,类型
            2026-11-28 11:53,-32.00,收入
            2026-11-29 12:00,-10.00,
        """.trimIndent()

        val result = CsvImporter.parseDetailed(csv)

        assertEquals(1, result.entries.size)
        assertEquals(-10.00, result.signedAmounts.getValue(3), 0.001)
        assertEquals("expense", result.entries.single().type)
        assertEquals(10.00, result.entries.single().amount, 0.01)
        assertEquals(RowIssueCode.DIRECTION_CONFLICT, result.issues.single().code)
        assertEquals(2, result.issues.single().physicalRow)
        assertEquals(-32.00, result.signedAmounts.getValue(2), 0.001)
    }

    @Test
    fun `CSV 导出公式前缀在加引号前转义`() {
        val entry = LedgerEntry(
            amount = 32.0,
            type = "expense",
            category = "@cmd",
            time = "2026-11-28 11:53:00",
            timeMillis = 1_700_000_000_000L,
            note = " =SUM(1,1)",
            source = "\tcmd",
        )

        val lines = CsvImporter.export(listOf(entry)).lineSequence().toList()

        assertTrue(lines[1].startsWith("\"0\",\"expense\""))
        assertTrue(lines[1].contains("\"' =SUM(1,1)\""))
        assertTrue(lines[1].contains("\"'@cmd\""))
        assertTrue(lines[1].contains("\"'\tcmd\""))
    }

    @Test
    fun `CSV 行数超限抛出 ImportLimitExceeded`() {
        val text = buildString {
            repeat(ImportLimits.MAX_ROWS + 1) {
                append("非交易说明行\n")
            }
        }

        val error = try {
            CsvImporter.parseDetailed(text)
            null
        } catch (caught: ImportLimitExceeded) {
            caught
        }

        assertTrue(error != null)
        assertEquals(ImportLimitKind.ROW_COUNT, error!!.kind)
        assertEquals((ImportLimits.MAX_ROWS + 1).toLong(), error.actual)
        assertEquals(ImportLimits.MAX_ROWS.toLong(), error.limit)
    }

    @Test
    fun `分号分隔的 CSV 可以被嗅探`() {
        val csv = """
            时间;金额;类型;备注
            2026-11-28 11:53;32.00;支出;星巴克
        """.trimIndent()

        val entry = CsvImporter.parse(csv).single()

        assertEquals(32.00, entry.amount, 0.01)
        assertEquals("expense", entry.type)
        assertEquals("星巴克", entry.note)
    }
}
