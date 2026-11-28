package com.eta.autoledger.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReportBucketRangeTest {
    @Test
    fun `月度柱子联动范围是一个自然月`() {
        val range = requireNotNull(barBucketRange(1, "2026-10"))

        assertEquals(LocalDate.of(2026, 10, 1), date(range.first))
        assertEquals(LocalDate.of(2026, 11, 1), date(range.second))
    }

    @Test
    fun `年度柱子联动范围是一整年`() {
        val range = requireNotNull(barBucketRange(2, "2025"))

        assertEquals(LocalDate.of(2025, 1, 1), date(range.first))
        assertEquals(LocalDate.of(2026, 1, 1), date(range.second))
    }

    @Test
    fun `不支持或损坏的 bucket 不触发联动`() {
        assertNull(barBucketRange(1, "bad"))
        assertNull(barBucketRange(2, null))
    }

    private fun date(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
}
