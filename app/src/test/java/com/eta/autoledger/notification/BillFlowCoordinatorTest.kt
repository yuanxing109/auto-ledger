package com.eta.autoledger.notification

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Live Updates 状态机的并发安全测试。
 *
 * 这三个用例分别锁住审查报告里的 B1（多笔覆盖）、B3（划掉等于确认）、
 * B4（发送失败后定时器泄漏）三条回归线。断言只依赖不碰 Android 运行时的
 * 核心编排函数，因此可在纯 JVM 单测里稳定执行。
 */
class BillFlowCoordinatorTest {

    @Before
    fun setUp() = BillFlowCoordinator.clearTimeoutsForTest()

    @After
    fun tearDown() = BillFlowCoordinator.clearTimeoutsForTest()

    @Test
    fun `不同账目生成不同通知 id`() {
        val first = BillFlowCoordinator.flowNotifyId(1L)
        val second = BillFlowCoordinator.flowNotifyId(2L)
        val third = BillFlowCoordinator.flowNotifyId(1003L)

        assertNotEquals("相邻账目不能共用同一个通知 id", first, second)
        assertNotEquals("相差 1000 的账目也不能撞 id", first, third)
        assertEquals("同一账目必须稳定得到同一 id", first, BillFlowCoordinator.flowNotifyId(1L))
        assertTrue("id 不能低于基址", first >= 9501)
    }

    @Test
    fun `两笔账单的定时器互不取消`() {
        val entryA = 11L
        val entryB = 12L
        assertTrue(BillFlowCoordinator.postPendingCore(entryId = entryA, send = { }))
        assertTrue(BillFlowCoordinator.postPendingCore(entryId = entryB, send = { }))

        assertEquals("两笔账单应各有一个定时器", 2, BillFlowCoordinator.pendingTimeoutCount())
        assertTrue(
            "第一笔的定时器不能被第二笔清掉",
            BillFlowCoordinator.hasPendingTimeout(BillFlowCoordinator.flowNotifyId(entryA)),
        )
        assertTrue(
            "第二笔的定时器应存在",
            BillFlowCoordinator.hasPendingTimeout(BillFlowCoordinator.flowNotifyId(entryB)),
        )
    }

    @Test
    fun `划掉通知只撤销提醒不自动确认`() {
        val entryId = 21L
        val notifyId = BillFlowCoordinator.flowNotifyId(entryId)
        var timeoutFired = false
        assertTrue(
            BillFlowCoordinator.postPendingCore(
                entryId = entryId,
                send = { },
                onTimeout = { _, _ -> timeoutFired = true },
            ),
        )
        assertTrue(BillFlowCoordinator.hasPendingTimeout(notifyId))

        val cancelled = mutableListOf<Int>()
        BillFlowCoordinator.dismissCore(notifyId) { cancelled += it }

        assertFalse("划掉通知绝不能触发自动确认", timeoutFired)
        assertEquals("应取消对应的这一条通知", listOf(notifyId), cancelled)
        assertFalse("划掉后定时器必须被移除", BillFlowCoordinator.hasPendingTimeout(notifyId))
        assertEquals(0, BillFlowCoordinator.pendingTimeoutCount())
    }

    @Test
    fun `发送失败时清理已排入的定时器`() {
        val entryId = 31L
        val notifyId = BillFlowCoordinator.flowNotifyId(entryId)

        val sent = BillFlowCoordinator.postPendingCore(
            entryId = entryId,
            send = { throw IllegalStateException("模拟通知渠道不可用") },
        )

        assertFalse("发送失败应返回 false 让调用方回退普通通知", sent)
        assertFalse("失败后不能残留定时器", BillFlowCoordinator.hasPendingTimeout(notifyId))
        assertEquals(0, BillFlowCoordinator.pendingTimeoutCount())
    }
}
