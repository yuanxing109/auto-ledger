package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RuleNoteTemplateTest {

    @Test
    fun 固定文本无需商户变量即可渲染() {
        assertEquals(
            "午餐",
            RuleNoteTemplate.render("午餐", null, 25.0, "expense", "餐饮"),
        )
    }

    @Test
    fun 固定文本中的花括号保持原文() {
        assertEquals(
            "餐费{2026}",
            RuleNoteTemplate.render(
                "餐费{2026}",
                null,
                25.0,
                "expense",
                "餐饮",
                RuleNoteTemplate.MODE_FIXED,
            ),
        )
    }

    @Test
    fun 模板变量使用最终账单上下文渲染() {
        assertEquals(
            "老王面馆 · 25.00 · 支出 · 餐饮",
            RuleNoteTemplate.render(
                "{merchant} · {amount} · {direction} · {category}",
                "老王面馆",
                25.0,
                "expense",
                "餐饮",
            ),
        )
    }

    @Test
    fun 未知变量与未闭合花括号被拒绝() {
        assertNotNull(RuleNoteTemplate.validationError("{merchant} {unknown}", true))
        assertNotNull(RuleNoteTemplate.validationError("{merchant", true))
    }

    @Test
    fun 使用商户变量时必须配置商户关键词() {
        assertEquals(
            "使用 {merchant} 时至少要填写一个商户关键词",
            RuleNoteTemplate.validationError("{merchant} · 午餐", false),
        )
        assertNull(RuleNoteTemplate.validationError("午餐", false))
    }

    @Test
    fun 渲染结果沿用六十字上限() {
        val rendered = RuleNoteTemplate.render(
            "一".repeat(70),
            "商户",
            1.0,
            "expense",
            "其他",
        )
        assertNull("超长模板改在保存前拒绝", rendered)
        assertEquals(60, RuleNoteTemplate.cap("一".repeat(70)).length)
    }
}
