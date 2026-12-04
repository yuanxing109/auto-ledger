package com.eta.autoledger.notification

import com.eta.autoledger.data.NotifyBill
import java.util.Locale

internal data class BillSummary(
    val title: String,
    val direction: String,
    val category: String,
    val merchant: String,
    val account: String?,
    val time: String?,
    val compact: String,
)

internal object BillFlowSummary {
    fun summarizeBill(bill: NotifyBill): BillSummary {
        val amountText = "¥" + String.format(Locale.CHINA, "%,.2f", bill.amount)
        val bank = bankName(bill.note) ?: bill.source.takeIf { it.isNotBlank() }
        val action = paymentAction(bill.note, bill.type)
        val direction = when (bill.type) {
            "income" -> "收入"
            "expense" -> "支出"
            else -> "其他"
        }
        val category = bill.subCategory
            ?.takeIf { it.isNotBlank() }
            ?.let { "${bill.category}-$it" }
            ?: bill.category
        val time = Regex("(?:^|\\s)(\\d{1,2}:\\d{2})(?:$|\\s)")
            .find(bill.time)
            ?.groupValues
            ?.get(1)
        val tail = bill.accountTail ?: Regex("(?:尾号|账户|卡号)[^0-9]{0,4}(\\d{4})")
            .find(bill.note)
            ?.groupValues
            ?.get(1)
        val merchant = listOfNotNull(bank, action).joinToString(" · ").ifBlank { bill.source }
        val account = tail?.let { "尾号 $it" }
        return BillSummary(
            title = "待确认 $amountText",
            direction = direction,
            category = category,
            merchant = merchant,
            account = account,
            time = time,
            compact = "$direction${String.format(Locale.CHINA, "%,.2f", bill.amount)}",
        )
    }

    private fun bankName(note: String): String? =
        Regex("([\\u4e00-\\u9fa5]{2,12}银行)").find(note)?.groupValues?.get(1)

    private fun paymentAction(note: String, type: String): String = when {
        note.contains("快捷支付") -> "快捷支付"
        note.contains("扫码") -> "扫码支付"
        note.contains("转账") -> "转账"
        note.contains("消费") -> "消费"
        type == "income" -> "收入"
        else -> "支出"
    }
}
