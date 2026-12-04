package com.eta.autoledger.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.MainActivity
import com.eta.autoledger.R
import androidx.core.content.ContextCompat

/**
 * 系统实况提醒通知出口。
 *
 * Android 16 QPR1 及以上统一使用标准 Live Updates 提升通知。系统不支持、用户未授权
 * 或提升设置失败时继续显示普通通知，不依赖任何厂商私有 extras。
 */
object IslandNotifier {

    private const val TAG = "AutoLedger"

    /** Android 16 QPR1（API 36.1）起完整支持 Live Updates 提升。 */
    private const val SDK_FULL_36_1 = 360001

    /**
     * SDK_INT 在 36.0 / 36.1 上都是 36，只有 SDK_INT_FULL 才区分小版本，
     * 所以不能用 SDK_INT >= 37 判断。
     */
    fun supportsLiveUpdates(sdkFull: Int = currentSdkFull()): Boolean = sdkFull >= SDK_FULL_36_1

    /** 读取完整版本号；旧系统没有该字段时用主版本号折算。 */
    private fun currentSdkFull(): Int = runCatching {
        Build.VERSION::class.java.getField("SDK_INT_FULL").getInt(null)
    }.getOrElse { Build.VERSION.SDK_INT * 100000 }

    /** 系统是否允许本 App 发布「推广常驻通知（实况上岛）」。false 时系统只会显示普通通知。 */
    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        if (!supportsLiveUpdates()) return false
        val permissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_PROMOTED_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!permissionGranted) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
    }

    data class Spec(
        /** 通知 id；同一 id 会覆盖更新同一条岛通知。 */
        val id: Int,
        val title: String,
        val text: String,
        /** 岛/锁屏上的一句话关键文本，留空则用 title。 */
        val critical: String = "",
        val channelId: String,
        val channelName: String,
        /** 常驻不可滑掉（实况窗/进行中类）。 */
        val ongoing: Boolean = false,
        /** 是否尝试标准 Live Updates；false 时只显示普通通知。 */
        val enableLiveUpdates: Boolean = true,
        val category: String = Notification.CATEGORY_REMINDER,
    )

    /** 发一条尽量上岛的通知；不支持时等价于普通高优通知。 */
    fun deliver(context: Context, spec: Spec) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager, spec)

        val prefs = AppPrefs.get(context)
        val content = PendingIntent.getActivity(
            context,
            spec.id,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismiss = if (spec.ongoing) {
            PendingIntent.getBroadcast(
                context,
                spec.id + 100_000,
                Intent(context, IslandDismissReceiver::class.java).apply {
                    action = IslandDismissReceiver.ACTION_DISMISS
                    putExtra(IslandDismissReceiver.EXTRA_ID, spec.id)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            null
        }
        val builder = Notification.Builder(context, spec.channelId)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setStyle(Notification.BigTextStyle().bigText(spec.text))
            .setContentIntent(content)
            .setAutoCancel(!spec.ongoing)
            .setOngoing(spec.ongoing)
            .setCategory(spec.category)
            .setShowWhen(true)
        if (spec.enableLiveUpdates && prefs.liveAlertsEnabled && supportsLiveUpdates()) {
            applyLiveUpdate(builder, spec.title, spec.critical)
        }

        // 常驻实况通知必须 ongoing；给一个「知道了」用于手动清除
        if (dismiss != null) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_ledger),
                    "知道了",
                    dismiss,
                ).build(),
            )
        }
        val notification = builder.build()

        runCatching { manager.notify(spec.id, notification) }
            .onFailure {
                Log.w(TAG, "岛通知发送失败，降级普通通知", it)
                runCatching { manager.notify(spec.id, plain(context, spec, content)) }
            }
    }

    private fun ensureChannel(manager: NotificationManager, spec: Spec) {
        if (manager.getNotificationChannel(spec.channelId) == null) {
            manager.createNotificationChannel(
                NotificationChannel(spec.channelId, spec.channelName, NotificationManager.IMPORTANCE_HIGH),
            )
        }
    }

    // ---------------- Android 16 Live Updates ----------------

    /** Live Updates 装饰入口；任何异常都会保留普通通知。 */
    fun applyLiveUpdateCompat(context: Context, builder: Notification.Builder, title: String, critical: String) {
        val prefs = AppPrefs.get(context)
        if (!prefs.liveAlertsEnabled || !supportsLiveUpdates()) return
        applyLiveUpdate(builder, title, critical)
    }

    @SuppressLint("NewApi")
    private fun applyLiveUpdate(
        builder: Notification.Builder,
        title: String,
        critical: String,
    ) {
        val short = critical.ifBlank { title }.take(16)
        try {
            // 保留已设置的 BigTextStyle（属于"可提升"样式之一），不强行套进度条
            builder.setShortCriticalText(short)
            builder.setRequestPromotedOngoing(true)
            builder.setColorized(false)
            builder.setOnlyAlertOnce(true)
        } catch (t: Throwable) {
            Log.w(TAG, "Live Updates 设置失败，忽略", t)
        }
    }

    /** 给外部（如单笔自动记账）自带的通知添加标准 Live Updates 参数。 */
    fun decorate(
        context: Context,
        builder: Notification.Builder,
        title: String,
        critical: String,
        enableLiveUpdates: Boolean,
    ) {
        if (enableLiveUpdates) applyLiveUpdateCompat(context, builder, title, critical)
    }

    private fun plain(context: Context, spec: Spec, content: PendingIntent): Notification =
        Notification.Builder(context, spec.channelId)
            .setSmallIcon(R.drawable.ic_stat_ledger)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setStyle(Notification.BigTextStyle().bigText(spec.text))
            .setContentIntent(content)
            .setAutoCancel(!spec.ongoing)
            .setOngoing(spec.ongoing)
            .build()

}
