package com.eta.autoledger.notification

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.eta.autoledger.data.NotifyBill
import com.eta.autoledger.data.NotifyChannel
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机断言：待确认卡必须带 FLAG_ONGOING_EVENT，否则系统会剥夺 Live Update 提升资格。
 *
 * 这是 issue 6 的 P0 验收点，纯 JVM 单测无法覆盖 Notification flag，
 * 所以放在 androidTest 里，用真实 NotificationManager 发一条再读回来检查。
 */
@RunWith(AndroidJUnit4::class)
class BillFlowNotificationInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val entryId = 900_001L
    private val notifyId = BillFlowCoordinator.flowNotifyId(entryId)

    @Before
    fun requireNotificationPermission() {
        assumeTrue("设备未授权通知权限，跳过读取 activeNotifications", manager.areNotificationsEnabled())
    }

    @After
    fun tearDown() {
        manager.cancel(notifyId)
    }

    @Test
    fun pendingNotificationMustBeOngoing() {
        val bill = NotifyBill(
            amount = 25.0,
            type = "expense",
            category = "餐饮",
            subCategory = "奶茶咖啡",
            note = "瑞幸咖啡",
            time = "2026-11-30 20:00",
            timeMillis = 1_764_504_000_000L,
            source = "微信通知",
            externalId = "instrumented-ongoing-1",
            channel = NotifyChannel.WECHAT,
            confidence = 1f,
        )

        val posted = BillFlowCoordinator.postPending(context, bill, entryId)
        assertTrue("待确认通知应成功发出", posted)

        val active = manager.activeNotifications
        val target = active.firstOrNull { it.id == notifyId }
        assertTrue("应能读到刚发出的待确认通知", target != null)
        assertTrue(
            "FLAG_ONGOING_EVENT 必须置位，否则拿不到实况提升资格",
            target!!.notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0,
        )
        assertEquals(
            "待确认文案应包含金额",
            true,
            target.notification.extras.getString(android.app.Notification.EXTRA_TITLE)?.contains("25.00"),
        )
    }
}
