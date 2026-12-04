package com.eta.autoledger.screenshot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotSessionRegistryTest {
    @Test
    fun completedResultIsDeliveredOnce() {
        val session = ScreenshotSessionRegistry.begin()
        val outcome = ScreenshotOutcome(emptyList(), "test")

        assertTrue(ScreenshotSessionRegistry.complete(session.token, outcome))
        assertFalse(ScreenshotSessionRegistry.complete(session.token, outcome))
    }

    @Test
    fun cancelledSessionFallsBackToNotification() {
        val session = ScreenshotSessionRegistry.begin()
        ScreenshotSessionRegistry.cancel(session.token)

        assertFalse(
            ScreenshotSessionRegistry.complete(
                session.token,
                ScreenshotOutcome(emptyList(), "late result"),
            ),
        )
    }
}
