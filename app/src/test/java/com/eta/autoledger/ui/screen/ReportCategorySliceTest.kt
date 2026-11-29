package com.eta.autoledger.ui.screen

import com.eta.autoledger.data.CategoryAgg
import com.eta.autoledger.data.CategoryBreakdown
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.ReportAggregate
import com.eta.autoledger.data.SubCategoryShare
import org.junit.Assert.assertEquals
import org.junit.Test

class ReportCategorySliceTest {
    @Test
    fun 合并到其他时保留全部真实来源分类() {
        val categories = listOf(
            "餐饮" to 90.0,
            "购物" to 80.0,
            "交通" to 70.0,
            "娱乐" to 60.0,
            "教育" to 50.0,
            "其他" to 40.0,
            "宠物" to 30.0,
        )
        val aggregate = ReportAggregate(
            categories = categories.map { (name, amount) ->
                CategoryAgg(name = name, total = amount, count = 1)
            },
            categoryBreakdowns = categories.map { (name, amount) ->
                CategoryBreakdown(
                    name = name,
                    total = amount,
                    count = 1,
                    subCategories = emptyList(),
                )
            },
        )

        val other = toMainCategorySlices(aggregate).single { it.name == "其他" }

        assertEquals(listOf("其他", "宠物"), other.sourceCategories)
        assertEquals(70.0, other.amount, 0.001)
    }

    @Test
    fun 子分类切片同时保留父分类占比() {
        val aggregate = ReportAggregate(
            categories = listOf(
                CategoryAgg("餐饮", 75.0, 2),
                CategoryAgg("购物", 25.0, 1),
            ),
            categoryBreakdowns = listOf(
                CategoryBreakdown(
                    name = "餐饮",
                    total = 75.0,
                    count = 2,
                    subCategories = listOf(
                        SubCategoryShare("午餐", 45.0, 1, 60f),
                        SubCategoryShare("晚餐", 30.0, 1, 40f),
                    ),
                ),
                CategoryBreakdown(
                    name = "购物",
                    total = 25.0,
                    count = 1,
                    subCategories = listOf(SubCategoryShare("日用品", 25.0, 1, 100f)),
                ),
            ),
        )

        val lunch = toSubCategorySlices(aggregate).single { it.subCategoryName == "午餐" }

        assertEquals(45f, lunch.percent, 0.001f)
        assertEquals(75f, lunch.mainCategoryPercent, 0.001f)
        assertEquals(CategoryStore.subCategoryEmoji("午餐"), lunch.emoji)
    }
}
