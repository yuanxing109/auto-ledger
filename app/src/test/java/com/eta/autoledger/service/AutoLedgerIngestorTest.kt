package com.eta.autoledger.service

import com.eta.autoledger.data.NotifyChannel
import com.eta.autoledger.data.NotifyBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AutoLedgerIngestorTest {

    @Test
    fun `固定备注相同但商户不同不能被短时合并键误判为同一笔`() {
        val first = bill(subject = "老王面馆", note = "午餐")
        val second = bill(subject = "瑞幸咖啡", note = "午餐")

        assertNotEquals(
            notificationMergeKeyOf(first),
            notificationMergeKeyOf(second),
        )
    }

    @Test
    fun `同一去重主体的重复投递保持相同短时合并键`() {
        val first = bill(subject = "老王面馆", note = "午餐")
        val second = bill(subject = "老王面馆", note = "重复通知原文")

        assertEquals(
            notificationMergeKeyOf(first),
            notificationMergeKeyOf(second),
        )
    }

    private fun bill(subject: String, note: String): NotifyBill = NotifyBill(
        amount = 25.0,
        type = "expense",
        category = "餐饮",
        note = note,
        time = "2026-12-01 12:00",
        timeMillis = 1_764_561_600_000L,
        source = "微信通知",
        externalId = "rul-test",
        channel = NotifyChannel.WECHAT,
        confidence = 0.9f,
        dedupeSubject = subject,
    )
}
