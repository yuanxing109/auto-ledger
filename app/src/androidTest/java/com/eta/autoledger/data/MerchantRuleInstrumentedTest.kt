package com.eta.autoledger.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MerchantRuleInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dao = LedgerDatabase.get(context).ruleDao()
    private val ruleId = RuleEntity.makeId(RuleType.NOTICE, "com.tencent.mm", "issue3_instrumented")

    @Before
    fun resetEngine() {
        RuleEngine.resetForTest()
    }

    @After
    fun cleanUp() = runBlocking {
        dao.deleteUserRule(ruleId)
        RuleEngine.resetForTest()
    }

    @Test
    fun room规则命中商户后写出模板备注() = runBlocking {
        val patternJson = """
            {"v":3,"type":"notice","app":"com.tencent.mm",
             "necessaryFields":["amount","direction","merchant","note"],
             "merchant":["老王面馆"],"note":"{merchant} · 午餐","noteMode":"template",
             "amount":["微信支付\\s*(\\d+(?:\\.\\d{1,2})?)"],
             "expense":["支付成功"],"income":[],"block":[],
             "cats":{"餐饮":["老王面馆"]}}
        """.trimIndent()
        dao.upsert(
            RuleEntity(
                id = ruleId,
                app = "com.tencent.mm",
                type = RuleType.NOTICE,
                name = "issue3_instrumented",
                creator = RuleEntity.CREATOR_USER,
                patternJson = patternJson,
                enabled = true,
                autoRecord = true,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        assertTrue(
            "inserted rule should be readable from Room: " + dao.getAll().map { it.id },
            dao.getAll().any { it.id == ruleId },
        )
        val enabledUsers = dao.getEnabledByCreator(RuleEntity.CREATOR_USER)
        assertTrue(
            "enabled user rule query should include the test rule: " + enabledUsers.map { it.id },
            enabledUsers.any { it.id == ruleId },
        )
        val enabledSystems = dao.getEnabledByCreator(RuleEntity.CREATOR_SYSTEM)
        assertTrue("system rules should also be readable: ${enabledSystems.size}", enabledSystems.isNotEmpty())
        val amountRegex = JSONObject(patternJson).getJSONArray("amount").getString(0)
        val compiledAmount = RuleSafety.compile(amountRegex)
        assertNotNull("amount regex should compile: $amountRegex", compiledAmount)
        assertNotNull(
            "amount regex should find test amount",
            compiledAmount!!.find("微信支付 25.00 老王面馆 支付成功"),
        )
        assertNotNull(
            "standalone preview should compile the same pattern",
            RuleEngine.previewRule(patternJson, "微信支付 25.00 老王面馆 支付成功", RuleType.NOTICE, "com.tencent.mm"),
        )
        RuleEngine.invalidate()
        RuleEngine.ensureLoaded(dao)
        assertTrue("compiled rule count should include test rule", RuleEngine.cachedCount >= 1)
        val directHit = RuleEngine.match(
            RuleType.NOTICE,
            "com.tencent.mm",
            "微信支付 25.00 老王面馆 支付成功",
            RuleEntity.CREATOR_USER,
        )
        assertNotNull("ROOM user rule should match before ParsePipeline", directHit)

        val hit = ParsePipeline.parse(
            raw = raw("25.00 老王面馆 支付成功"),
            expenseCats = listOf("餐饮", "其他"),
            incomeCats = listOf("退款", "其他"),
            otherCats = listOf("转账", "其他"),
            dao = dao,
        )

        assertNotNull(hit)
        assertEquals("老王面馆 · 午餐", hit!!.note)
        assertEquals(NoteOrigin.RULE, hit.noteOrigin)
        assertEquals("老王面馆", hit.dedupeSubject)

        val wrongMerchant = ParsePipeline.parse(
            raw = raw("25.00 瑞幸咖啡 支付成功"),
            expenseCats = listOf("餐饮", "其他"),
            incomeCats = listOf("退款", "其他"),
            otherCats = listOf("转账", "其他"),
            dao = dao,
        )
        assertEquals("商户不匹配时不能走模板规则", NoteOrigin.AUTO, wrongMerchant?.noteOrigin)
        assertFalse("商户不匹配时不能生成模板备注", wrongMerchant?.note == "老王面馆 · 午餐")
    }

    private fun raw(body: String) = NotifyRaw(
        pkg = "com.tencent.mm",
        title = "微信支付",
        text = body,
        bigText = "",
        postTime = System.currentTimeMillis(),
    )
}
