package com.eta.autoledger.data

import java.util.Locale

/**
 * 商户规则的备注模板。
 *
 * 页面保存校验、规则预览和真实入账必须共用这一份实现，避免预览结果与最终账单不一致。
 * 模板只接受受控变量，不执行用户脚本或任意表达式。
 */
object RuleNoteTemplate {

    const val MAX_LENGTH = 60
    const val MODE_FIXED = "fixed"
    const val MODE_TEMPLATE = "template"

    private const val MERCHANT = "merchant"
    private const val AMOUNT = "amount"
    private const val DIRECTION = "direction"
    private const val CATEGORY = "category"

    private val SUPPORTED = setOf(MERCHANT, AMOUNT, DIRECTION, CATEGORY)
    private val PLACEHOLDER = Regex("\\{([^{}]*)\\}")
    private val WHITESPACE = Regex("\\s+")

    /** 返回面向用户的校验错误，null 表示模板可用。 */
    fun validationError(
        template: String,
        hasMerchant: Boolean,
        mode: String = MODE_TEMPLATE,
    ): String? {
        val value = compact(template)
        if (value.isEmpty()) return "自动备注不能为空"
        if (value.length > MAX_LENGTH) return "自动备注不能超过 ${MAX_LENGTH} 个字符"
        if (mode == MODE_FIXED) return null

        val placeholders = PLACEHOLDER.findAll(value).map { it.groupValues[1] }.toList()
        val unknown = placeholders.filterNot(SUPPORTED::contains).distinct()
        if (unknown.isNotEmpty()) {
            return "不支持的模板变量：${unknown.joinToString { "{$it}" }}"
        }
        val withoutPlaceholders = PLACEHOLDER.replace(value, "")
        if ('{' in withoutPlaceholders || '}' in withoutPlaceholders) {
            return "模板变量必须完整写成 {merchant} 这种格式"
        }
        if (MERCHANT in placeholders && !hasMerchant) {
            return "使用 {merchant} 时至少要填写一个商户关键词"
        }
        return null
    }

    /**
     * 用规则命中的上下文渲染备注。模板无效或缺少商户变量时返回 null，由调用方回退原文。
     */
    fun render(
        template: String,
        merchant: String?,
        amount: Double,
        direction: String,
        category: String,
        mode: String = MODE_TEMPLATE,
    ): String? {
        if (validationError(template, merchant != null, mode) != null) return null
        if (mode == MODE_FIXED) return cap(compact(template))
        val directionLabel = when (direction) {
            "income" -> "收入"
            "other" -> "其他"
            else -> "支出"
        }
        val rendered = PLACEHOLDER.replace(compact(template)) { match ->
            when (match.groupValues[1]) {
                MERCHANT -> merchant.orEmpty()
                AMOUNT -> String.format(Locale.ROOT, "%.2f", amount)
                DIRECTION -> directionLabel
                CATEGORY -> category
                else -> match.value
            }
        }.trim()
        if (rendered.isEmpty()) return null
        return cap(rendered)
    }

    /** 规则备注的最终展示长度不超过 60 字，超出时保留 59 字加省略号。 */
    fun cap(value: String): String =
        if (value.length <= MAX_LENGTH) value else value.take(MAX_LENGTH - 1) + "…"

    fun normalizeMode(value: String?, template: String?): String = when (value) {
        MODE_FIXED -> MODE_FIXED
        MODE_TEMPLATE -> MODE_TEMPLATE
        else -> if (template?.contains('{') == true) MODE_TEMPLATE else MODE_FIXED
    }

    private fun compact(value: String): String =
        WHITESPACE.replace(value, " ").trim()
}
