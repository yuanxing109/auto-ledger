package com.eta.autoledger.settings

import com.eta.autoledger.data.RuleType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulePatternBuilderTest {

    @Test
    fun `商户与备注写入v3规则契约和必填能力`() {
        val json = JSONObject(
            buildRulePatternJson(
                type = RuleType.NOTICE,
                app = "com.tencent.mm",
                amount = listOf("微信支付\\s*(\\d+\\.\\d{2})"),
                expense = listOf("支付成功"),
                income = emptyList(),
                block = emptyList(),
                merchant = listOf("老王面馆"),
                note = "{merchant} · 午餐",
                noteMode = "template",
                categories = mapOf("餐饮" to listOf("老王面馆")),
                direction = "expense",
            ),
        )

        assertEquals(3, json.getInt("v"))
        assertEquals("老王面馆", json.getJSONArray("merchant").getString(0))
        assertEquals("{merchant} · 午餐", json.getString("note"))
        assertEquals("template", json.getString("noteMode"))
        val necessary = json.getJSONArray("necessaryFields")
        val values = List(necessary.length()) { necessary.getString(it) }
        assertTrue(values.contains("merchant"))
        assertTrue(values.contains("note"))
    }

    @Test
    fun `旧式规则不写可选的商户和备注字段`() {
        val json = JSONObject(
            buildRulePatternJson(
                type = RuleType.NOTICE,
                app = "com.tencent.mm",
                amount = listOf("微信支付\\s*(\\d+\\.\\d{2})"),
                expense = listOf("支付成功"),
                income = emptyList(),
                block = emptyList(),
                merchant = emptyList(),
                note = null,
                noteMode = null,
                categories = emptyMap(),
                direction = "expense",
            ),
        )

        assertEquals(0, json.getJSONArray("merchant").length())
        assertTrue(!json.has("note"))
        val necessary = json.getJSONArray("necessaryFields")
        val values = List(necessary.length()) { necessary.getString(it) }
        assertTrue(!values.contains("merchant"))
        assertTrue(!values.contains("note"))
    }

    @Test
    fun `选择固定备注后空文本被拒绝`() {
        val (rule, error) = buildUserRule(
            seed = null,
            name = "老王面馆",
            type = RuleType.NOTICE,
            app = "com.tencent.mm",
            autoRecord = true,
            amount = listOf("微信支付\\s*(\\d+\\.\\d{2})"),
            expense = listOf("支付成功"),
            income = emptyList(),
            block = emptyList(),
            merchant = listOf("老王面馆"),
            note = "",
            noteMode = "fixed",
            categories = mapOf("餐饮" to listOf("老王面馆")),
            direction = "expense",
        )

        assertNull(rule)
        assertEquals("自动备注不能为空", error)
    }

    @Test
    fun `商户模板规则保存后可读取完整字段`() {
        val (rule, error) = buildUserRule(
            seed = null,
            name = "老王面馆",
            type = RuleType.NOTICE,
            app = "com.tencent.mm",
            autoRecord = true,
            amount = listOf("微信支付\\s*(\\d+\\.\\d{2})"),
            expense = listOf("支付成功"),
            income = emptyList(),
            block = emptyList(),
            merchant = listOf("老王面馆"),
            note = "{merchant} · 午餐",
            noteMode = "template",
            categories = mapOf("餐饮" to listOf("老王面馆")),
            direction = "expense",
        )

        assertNull(error)
        assertNotNull(rule)
        val json = JSONObject(rule!!.patternJson)
        assertEquals("老王面馆", json.getJSONArray("merchant").getString(0))
        assertEquals("template", json.getString("noteMode"))
    }
}
