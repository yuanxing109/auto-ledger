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
            category = "消费",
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
        assertEquals("招商银行 · 快捷支付", summary.primary)
        assertEquals("尾号 0306", summary.secondary)
        assertEquals("17:05", summary.time)
    }
}
