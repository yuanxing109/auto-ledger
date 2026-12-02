package com.eta.autoledger.notification

import com.eta.autoledger.data.NotifyBill
import com.eta.autoledger.data.NotifyChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class XiaomiHyperIslandNotifierTest {
    @Test
    fun bankMessageBecomesCompactPaymentSummary() {
        val bill = NotifyBill(
            amount = 9.0,
            type = "expense",
            category = "餐饮",
            subCategory = "午餐",
            note = "招商银行 您账户0306于12月02日17:05快捷支付9.00元",
            time = "2026-12-02 17:05",
            timeMillis = 1_764_675_900_000L,
            source = "银行通知",
            externalId = "xiaomi-focus-summary",
            channel = NotifyChannel.BANK,
            confidence = 1f,
        )

        val summary = XiaomiHyperIslandNotifier.summarizeBill(bill)

        assertEquals("待确认 ¥9.00", summary.title)
        assertEquals("支出", summary.direction)
        assertEquals("餐饮-午餐", summary.category)
        assertEquals("招商银行 · 快捷支付", summary.merchant)
        assertEquals("尾号 0306", summary.account)
        assertEquals("17:05", summary.time)
        assertEquals("支出9.00", summary.compact)
    }
}
