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
    fun `Android 36_0 走旧提升模型`() {
        assertFalse(
            "36.0 没有 setRequestPromotedOngoing，必须走 colorized=true 旧模型",
            IslandNotifier.isPromotedOngoingSupported(sdkFull = 360000),
        )
    }

    @Test
    fun `Android 36_1 走新提升模型`() {
        assertTrue(
            "36.1 起应走 setRequestPromotedOngoing + colorized=false",
            IslandNotifier.isPromotedOngoingSupported(sdkFull = 360001),
        )
    }

    @Test
    fun `更高版本继续走新提升模型`() {
        assertTrue(IslandNotifier.isPromotedOngoingSupported(sdkFull = 370000))
        assertTrue(IslandNotifier.isPromotedOngoingSupported(sdkFull = 370001))
    }

    @Test
    fun `低于 Android 16 不支持实况`() {
        assertFalse(IslandNotifier.isPromotedOngoingSupported(sdkFull = 350000))
        assertFalse(IslandNotifier.isPromotedOngoingSupported(sdkFull = 300000))
    }
}
