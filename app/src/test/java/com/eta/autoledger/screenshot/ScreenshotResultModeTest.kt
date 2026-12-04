package com.eta.autoledger.screenshot

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenshotResultModeTest {
    @Test
    fun missingOrUnknownValueDefaultsToNotification() {
        assertEquals(ScreenshotResultMode.NOTIFICATION, ScreenshotResultMode.fromStorage(null))
        assertEquals(ScreenshotResultMode.NOTIFICATION, ScreenshotResultMode.fromStorage("unknown"))
    }

    @Test
    fun persistedValuesRoundTrip() {
        for (mode in ScreenshotResultMode.entries) {
            assertEquals(mode, ScreenshotResultMode.fromStorage(mode.storageValue))
        }
    }
}
