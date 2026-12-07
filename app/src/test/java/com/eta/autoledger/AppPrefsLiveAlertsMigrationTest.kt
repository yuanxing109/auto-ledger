package com.eta.autoledger

import org.junit.Assert.assertEquals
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

    @Test
    fun `存量自定义词保留且安全词全部补齐`() {
        val migrated = mergeRequiredIgnoreKeywords(setOf("我的自定义词"))

        assertTrue("自定义词", migrated.contains("我的自定义词"))
        assertTrue(migrated.containsAll(MANDATORY_IGNORE_KEYWORDS))
    }

    @Test
    fun `新安装无存量记录时获得完整默认词库`() {
        assertEquals(AppPrefs.DEFAULT_IGNORE_KEYWORDS, mergeRequiredIgnoreKeywords(null))
    }

    @Test
    fun `默认拦截词包含全部强制安全词`() {
        assertTrue(AppPrefs.DEFAULT_IGNORE_KEYWORDS.containsAll(MANDATORY_IGNORE_KEYWORDS))
        assertEquals(8, MANDATORY_IGNORE_KEYWORDS.size)
    }
}
