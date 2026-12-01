package com.eta.autoledger.settings

import androidx.compose.runtime.saveable.SaverScope
import com.eta.autoledger.data.RuleEntity
import com.eta.autoledger.data.RuleType
import com.eta.autoledger.data.RuleEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulePatternBuilderTest {

    @Test
    fun `规则实体 Saver 可完整恢复编辑上下文`() {
        val original = RuleEntity(
            id = "notice/com.tencent.mm/saved",
            app = "com.tencent.mm",
            type = RuleType.NOTICE,
            name = "保存中的规则",
            creator = RuleEntity.CREATOR_USER,
            patternJson = "{\"v\":3}",
            enabled = false,
            autoRecord = true,
            updatedAt = 123456L,
        )
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }

        val saved = with(RuleEntitySaver) { scope.save(original) }
        assertNotNull(saved)
        assertEquals(original, RuleEntitySaver.restore(saved!!))
    }

    @Test
    fun `规则实体 Saver 对缺失或损坏状态安全回退`() {
        assertNull(RuleEntitySaver.restore(emptyList<Any?>()))
        assertNull(RuleEntitySaver.restore(listOf<Any?>("broken")))
    }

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

    @Test
    fun `商户模板自动生成通知规则和隐藏高级条件`() {
        val (rule, error) = buildMerchantTemplateRule(
            merchantNames = listOf("瑞幸", "星巴克"),
            category = "餐饮",
        )

        assertNull(error)
        assertNotNull(rule)
        assertEquals(RuleType.NOTICE, rule!!.type)
        assertNull(rule.app)
        assertTrue(rule.autoRecord)
        val json = JSONObject(rule.patternJson)
        assertEquals("expense", json.getString("direction"))
        assertTrue(json.getJSONArray("amount").length() > 0)
        assertTrue(json.getJSONArray("block").length() > 0)
        assertEquals("瑞幸", json.getJSONArray("merchant").getString(0))
        assertEquals("瑞幸", json.getJSONObject("cats").getJSONArray("餐饮").getString(0))
    }

    @Test
    fun `商户模板必须填写商户和分类`() {
        assertEquals(
            "请至少填写一个商户名",
            buildMerchantTemplateRule(emptyList(), "餐饮").second,
        )
        assertEquals(
            "请选择一个分类",
            buildMerchantTemplateRule(listOf("瑞幸"), "").second,
        )
    }

    @Test
    fun `商户模板使用唯一 ID 避免同首商户覆盖`() {
        val first = buildMerchantTemplateRule(listOf("瑞幸", "星巴克"), "餐饮").first!!
        val second = buildMerchantTemplateRule(listOf("瑞幸", "库迪"), "餐饮").first!!

        assertNotEquals(first.id, second.id)
    }

    @Test
    fun `商户模板生成的条件可以真实命中示例通知`() = runBlocking {
        val rule = buildMerchantTemplateRule(listOf("瑞幸"), "餐饮").first!!

        val hit = RuleEngine.previewRule(
            patternJson = rule.patternJson,
            text = "微信支付 18.50元 瑞幸 支付成功",
            type = RuleType.NOTICE,
            app = null,
        )

        assertNotNull(hit)
        assertEquals(18.50, hit!!.amount, 0.001)
        assertEquals("expense", hit.type)
        assertEquals("餐饮", hit.category)
    }
}
