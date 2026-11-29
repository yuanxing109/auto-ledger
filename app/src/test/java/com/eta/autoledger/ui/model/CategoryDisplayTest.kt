package com.eta.autoledger.ui.model

import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.LedgerEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryDisplayTest {

    @Test
    fun `空子分类只显示主分类`() {
        assertEquals("餐饮", formatCategoryLabel("餐饮", null))
        assertEquals("餐饮", formatCategoryLabel("餐饮", ""))
        assertEquals("餐饮", formatCategoryLabel("餐饮", "   "))
    }

    @Test
    fun `非空子分类使用中点连接并去除首尾空白`() {
        assertEquals("餐饮 · 外卖", formatCategoryLabel("餐饮", "外卖"))
        assertEquals("餐饮 · 堂食", formatCategoryLabel("餐饮", " 堂食 "))
    }

    @Test
    fun `主分类内容保持不变`() {
        assertEquals("其他", formatCategoryLabel("其他", null))
        assertEquals("自定义分类 · 子项", formatCategoryLabel("自定义分类", "子项"))
    }

    @Test
    fun `首页账目优先使用子分类独立图标`() {
        val entry = LedgerEntry(
            amount = 12.0,
            type = "expense",
            category = "餐饮",
            subCategory = "外卖",
            time = "2026-11-29 12:00:00",
            timeMillis = 1_700_000_000_000L,
            note = "午餐",
            source = "测试",
        )

        assertEquals(CategoryStore.subCategoryEmoji("外卖"), entry.toEntryUi().emoji)
    }
}
