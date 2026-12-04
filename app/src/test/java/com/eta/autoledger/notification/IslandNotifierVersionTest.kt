package com.eta.autoledger.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 实况提升模型的版本判定测试。
 *
 * SDK_INT 在 36.0 / 36.1 上都是 36，只有 SDK_INT_FULL 才区分小版本，
 * 因此判定必须走 FULL 版本号（360001 = Android 36.1）。
 * 这里直接喂版本号给纯函数，不依赖真机 Android 运行时。
 */
class IslandNotifierVersionTest {

    @Test
    fun `Android 16 QPR1 起支持 Live Updates`() {
        assertFalse(IslandNotifier.supportsLiveUpdates(sdkFull = 350000))
        assertFalse(IslandNotifier.supportsLiveUpdates(sdkFull = 360000))
        assertTrue(IslandNotifier.supportsLiveUpdates(sdkFull = 360001))
        assertTrue(IslandNotifier.supportsLiveUpdates(sdkFull = 370000))
    }
}
