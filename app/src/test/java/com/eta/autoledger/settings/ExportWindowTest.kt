package com.eta.autoledger.settings

import com.eta.autoledger.data.LedgerRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportWindowTest {

    @Test
    fun `结束日使用次日零点左闭右开并包含当天最后一秒`() {
        val window = requireNotNull(exportWindow("2026-12-01", "2026-12-03"))
        val lastSecond = millis("2026-12-03 23:59:59")
        val nextDay = millis("2026-12-04 00:00")

        assertTrue(lastSecond >= window.startInclusive)
        assertTrue(lastSecond < window.endExclusive)
        assertFalse(nextDay < window.endExclusive)
    }

    @Test
    fun `无效日期范围返回空`() {
        assertNull(exportWindow("2026-12-04", "2026-12-03"))
        assertNull(exportWindow("", "2026-12-03"))
    }

    @Test
    fun `开始日期零点是包含边界`() {
        val window = requireNotNull(exportWindow("2026-12-01", "2026-12-03"))
        val start = millis("2026-12-01 00:00")

        assertNotNull(window)
        assertTrue(start >= window.startInclusive)
        assertTrue(start < window.endExclusive)
    }

    private fun millis(value: String): Long =
        requireNotNull(LedgerRepository.parseTime(value)).timeInMillis
}
