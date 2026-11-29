package com.eta.autoledger.ui.screen

import androidx.compose.runtime.Immutable

/** 报表分类明细页的路由快照。由报表页生成，详情页只读消费。 */
@Immutable
data class ReportDetailTarget(
    val primaryCategories: List<String>,
    val title: String,
    val initialSubCategory: String?,
    val subCategoryOnly: Boolean,
    val type: String,
    val startMillis: Long,
    val endMillis: Long,
    val periodLabel: String,
    val initialAmount: Double,
    val initialCount: Int,
    val initialPercent: Float,
    val mainCategoryPercent: Float,
)

