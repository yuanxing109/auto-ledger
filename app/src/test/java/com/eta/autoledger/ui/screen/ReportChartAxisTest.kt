package com.eta.autoledger.ui.screen

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportChartAxisTest {
    @Test
    fun largeAxisUsesRoundThousandsWithoutCompactUnits() {
        val scale = niceChartAxisScale(3_125.0)

        assertEquals(1_000.0, scale.step, 0.0001)
        assertEquals(4_000.0, scale.maximum, 0.0001)
        assertEquals("2,300", formatAxisValue(2_300.0))
    }

    @Test
    fun smallAxisKeepsOneDecimalTick() {
        val scale = niceChartAxisScale(0.82)

        assertEquals(0.25, scale.step, 0.0001)
        assertEquals(1.0, scale.maximum, 0.0001)
        assertEquals("0.50", formatAxisValue(0.5, scale.step))
    }
}
