package com.eta.autoledger.data

import com.eta.autoledger.util.AppDateFormats
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class XlsxImporterTest {
    @After
    fun cleanUp() {
        CategoryStore.resetForTest()
    }

    @Test
    fun `inlineStr 单元格保留文本并区分空子类与有子类`() {
        CategoryStore.rememberForTest(0, "餐饮", listOf("早中晚餐", "零食水果"))
        val rows = listOf(
            listOf("账单日期", "记账分类", "分类子类", "收支类型", "备注", "金额"),
            listOf("2026-11-12 17:00:47", "餐饮", "早中晚餐", "支出", "二维码收款", "9"),
            listOf("2026-11-12 11:35:47", "餐饮", "", "支出", "喷泉牛杂", "9"),
        )

        val entries = XlsxImporter.parseRowsAsTable(rows)

        assertEquals(2, entries.size)
        assertEquals("餐饮", entries[0].category)
        assertEquals("早中晚餐", entries[0].subCategory)
        assertEquals("餐饮", entries[1].category)
        assertNull("空子类必须保持为空，不能继承上一行", entries[1].subCategory)
        assertEquals("2026-11-12", AppDateFormats.format(entries[0].timeMillis, AppDateFormats.date))
    }

    @Test
    fun `inlineStr XML 文本不会被读成空单元格`() {
        val xml = """
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
            <row r="1"><c r="A1" t="inlineStr"><is><t>账单日期</t></is></c><c r="B1" t="inlineStr"><is><t>金额</t></is></c></row>
            </sheetData></worksheet>
        """.trimIndent()
        val rows = XlsxImporter.parseRowsForTest(xml, emptyList())

        assertEquals(listOf("账单日期", "金额"), rows.single())
    }

    @Test
    fun `完整 XLSX 优先读取金额列并逐行保留子类空值`() {
        val xlsx = buildInlineStringWorkbook(
            """
            <row r="1">
              <c r="A1" t="inlineStr"><is><t>账单日期</t></is></c>
              <c r="B1" t="inlineStr"><is><t>记账分类</t></is></c>
              <c r="C1" t="inlineStr"><is><t>分类子类</t></is></c>
              <c r="D1" t="inlineStr"><is><t>收支类型</t></is></c>
              <c r="E1" t="inlineStr"><is><t>备注</t></is></c>
              <c r="F1" t="inlineStr"><is><t>金额</t></is></c>
            </row>
            <row r="2">
              <c r="A2" t="inlineStr"><is><t>2026-11-10 20:25:05</t></is></c>
              <c r="B2" t="inlineStr"><is><t>餐饮</t></is></c>
              <c r="C2" t="inlineStr"><is><t>咖啡奶茶</t></is></c>
              <c r="D2" t="inlineStr"><is><t>支出</t></is></c>
              <c r="E2" t="inlineStr"><is><t>蜜雪冰城944995店</t></is></c>
              <c r="F2" t="inlineStr"><is><t>16</t></is></c>
            </row>
            <row r="3">
              <c r="A3" t="inlineStr"><is><t>2026-11-12 11:35:47</t></is></c>
              <c r="B3" t="inlineStr"><is><t>餐饮</t></is></c>
              <c r="C3" t="inlineStr"><is><t></t></is></c>
              <c r="D3" t="inlineStr"><is><t>支出</t></is></c>
              <c r="E3" t="inlineStr"><is><t>喷泉牛杂</t></is></c>
              <c r="F3" t="inlineStr"><is><t>9</t></is></c>
            </row>
            <row r="4">
              <c r="A4" t="inlineStr"><is><t>2026-11-01 20:18:23</t></is></c>
              <c r="B4" t="inlineStr"><is><t>交通</t></is></c>
              <c r="C4" t="inlineStr"><is><t>火车飞机</t></is></c>
              <c r="D4" t="inlineStr"><is><t>支出</t></is></c>
              <c r="E4" t="inlineStr"><is><t>交通-铁路12306</t></is></c>
              <c r="F4" t="inlineStr"><is><t>55.5</t></is></c>
            </row>
            """.trimIndent(),
        )

        val entries = XlsxImporter.parseBytes(xlsx)

        assertEquals(3, entries.size)
        assertEquals(listOf(16.0, 9.0, 55.5), entries.map { it.amount })
        assertEquals(listOf("咖啡奶茶", null, "火车飞机"), entries.map { it.subCategory })
        assertEquals(listOf("餐饮", "餐饮", "交通"), entries.map { it.category })
        assertEquals(listOf("expense", "expense", "expense"), entries.map { it.type })
        assertEquals(listOf("2026-11-10", "2026-11-12", "2026-11-01"), entries.map {
            AppDateFormats.format(it.timeMillis, AppDateFormats.date)
        })
    }

    @Test
    fun `XLSX 导出包含子分类且完整备注可原样导入`() {
        val fullNote = "完整账单备注，包含商户、订单说明和后续活动信息。" + "后续内容".repeat(20)
        val entry = LedgerEntry(
            amount = 16.0,
            type = "expense",
            category = "餐饮",
            time = "2026-11-28 11:53:00",
            timeMillis = 1_700_000_000_000L,
            note = fullNote,
            source = "Excel 导入",
            subCategory = "奶茶咖啡",
        )

        val imported = XlsxImporter.parseBytes(XlsxExporter.build(listOf(entry))).single()

        assertEquals("餐饮", imported.category)
        assertEquals("奶茶咖啡", imported.subCategory)
        assertEquals(fullNote, imported.note)

        val noSubCategory = entry.copy(note = "无子分类", subCategory = null)
        assertNull(XlsxImporter.parseBytes(XlsxExporter.build(listOf(noSubCategory))).single().subCategory)
    }

    private fun buildInlineStringWorkbook(sheetRows: String): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(
                """<?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>$sheetRows</sheetData>
                </worksheet>
                """.trimIndent().toByteArray(Charsets.UTF_8),
            )
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
