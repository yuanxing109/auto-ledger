package com.eta.autoledger

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPrefsLiveAlertsMigrationTest {

    @Test
    fun `旧版三个开关都开启时迁移为开启`() {
        assertTrue(migrateLiveAlertsEnabled(true, true, true))
    }

    @Test
    fun `旧版任一开关关闭时迁移为关闭`() {
        assertFalse(migrateLiveAlertsEnabled(false, true, true))
        assertFalse(migrateLiveAlertsEnabled(true, false, true))
        assertFalse(migrateLiveAlertsEnabled(true, true, false))
    }
}
