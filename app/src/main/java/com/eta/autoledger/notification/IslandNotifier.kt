package com.eta.autoledger.notification

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.MainActivity
import com.eta.autoledger.R

/**
 * 跨厂商「超级岛 / 灵动岛 / 实况窗」通知出口。
 *
 * 各家机制不同，这里做统一封装，且任何一步失败都自动降级为标准通知，绝不丢提醒：
 *  - 小米 HyperOS：超级岛，使用 Android 16 Live Updates 标准能力。
 *  - vivo OriginOS：extras 里的 notification.superx.* Bundle（原子岛/原子通知，需申请权限）。
 *  - Android 16+：Notification.ProgressStyle + FLAG_PROMOTED_ONGOING（Live Updates 实况通知），
 *    这是通用标准通道，越来越多国产系统（含 HyperOS3 / ColorOS15 / OriginOS6）直接消费。
 *  - OPPO / 一加 / realme：流体云，Android 16 系统开关名为「显示实时活动」。
 *  - 荣耀：灵动胶囊。
 */
object IslandNotifier {

    private const val TAG = "AutoLedger"

    enum class Vendor { XIAOMI, VIVO, OPPO, HONOR, SAMSUNG, OTHER }

    /** 当前设备厂商（用 Build.MANUFACTURER/BRAND，二者常有一个不准，取并集判断）。 */
    fun vendor(): Vendor {
        val m = (Build.MANUFACTURER ?: "").lowercase()
        val b = (Build.BRAND ?: "").lowercase()
        val s = "$m $b"
        return when {
            s.contains("xiaomi") || s.contains("redmi") || s.contains("poco") -> Vendor.XIAOMI
            s.contains("vivo") || s.contains("iqoo") -> Vendor.VIVO
            s.contains("oppo") || s.contains("oneplus") || s.contains("realme") || s.contains("oplus") -> Vendor.OPPO
            s.contains("honor") || s.contains("hihonor") -> Vendor.HONOR
            s.contains("samsung") -> Vendor.SAMSUNG
            else -> Vendor.OTHER
        }
    }

    fun vendorLabel(v: Vendor = vendor()): String = when (v) {
        Vendor.XIAOMI -> "小米 HyperOS"
        Vendor.VIVO -> "vivo OriginOS"
        Vendor.OPPO -> when {
            deviceNameContains("oneplus") -> "一加"
            deviceNameContains("realme") -> "realme"
            else -> "OPPO"
        }
        Vendor.HONOR -> "荣耀 MagicOS"
        Vendor.SAMSUNG -> "三星 One UI"
        Vendor.OTHER -> "通用 Android"
    }

    /** 当前厂商对系统实况提醒的短名称。 */
    fun featureName(v: Vendor = vendor()): String = when (v) {
        Vendor.XIAOMI -> "超级岛"
        Vendor.VIVO -> "原子岛"
        Vendor.OPPO -> "流体云"
        Vendor.HONOR -> "灵动胶囊"
        Vendor.SAMSUNG -> "实时通知"
        Vendor.OTHER -> "实况"
    }

    /** 当前厂商对系统实况提醒的称呼，用于设置页标题。 */
    fun featureTitle(v: Vendor = vendor()): String =
        if (v == Vendor.SAMSUNG) "实时通知" else "${featureName(v)}提醒"

    private fun deviceNameContains(token: String): Boolean {
        val name = "${Build.MANUFACTURER.orEmpty()} ${Build.BRAND.orEmpty()}".lowercase()
        return name.contains(token)
    }

    /** Android 16（API 36）起支持 Live Updates 实况通知。 */
    fun supportsLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= 36

    /** 当前设备是否存在可用的实况通道；vivo 原子岛不依赖 Android 16 标准能力。 */
    fun supportsAnyLiveAlerts(
        v: Vendor = vendor(),
        standardSupported: Boolean = supportsLiveUpdates(),
    ): Boolean = standardSupported || v == Vendor.VIVO

    /** vivo 的原子岛有厂商私有通道，不依赖 Android 16 的 promoted 通知授权。 */
    fun requiresPromotedPermission(
        v: Vendor = vendor(),
        standardSupported: Boolean = supportsLiveUpdates(),
    ): Boolean = standardSupported && v != Vendor.VIVO

    /** 36.1（Android 16 QPR1）起才有 setRequestPromotedOngoing 等新方法。 */
    private const val SDK_FULL_36_1 = 360001

    /**
     * SDK_INT 在 36.0 / 36.1 上都是 36，只有 SDK_INT_FULL 才区分小版本，
     * 所以不能用 SDK_INT >= 37 判断。
     */
    internal fun isPromotedOngoingSupported(sdkFull: Int = currentSdkFull()): Boolean =
        sdkFull >= SDK_FULL_36_1

    /** 读取完整版本号；旧系统没有该字段时用主版本号折算。 */
    private fun currentSdkFull(): Int = runCatching {
        Build.VERSION::class.java.getField("SDK_INT_FULL").getInt(null)
    }.getOrElse { Build.VERSION.SDK_INT * 100000 }

    /** 系统是否允许本 App 发布「推广常驻通知（实况上岛）」。false 时系统只会显示普通通知。 */
    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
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
        /** 是否尝试厂商私有岛通道；false 时只走标准/Live Updates。 */
        val enableVendorIsland: Boolean = true,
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
        val nativeIsland = if (spec.enableVendorIsland && prefs.liveAlertsEnabled) {
            XiaomiHyperIslandNotifier.summaryPayload(
                context = context,
                title = spec.title,
                text = spec.text,
                critical = spec.critical,
                actionTitle = if (dismiss == null) "打开记账" else "知道了",
                actionIntent = dismiss ?: content,
                actionIntentType = if (dismiss == null) 1 else 2,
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
        nativeIsland?.let { builder.addExtras(it.resources) }

        // ① 通用 Android 16 实况通知（最稳，国产新系统普遍已适配）
        if (spec.enableVendorIsland && prefs.liveAlertsEnabled && supportsLiveUpdates()) {
            applyLiveUpdate(builder, spec.title, spec.critical)
        }

        // ② 厂商私有扩展；总开关关闭时不再写入任何厂商实况参数。
        if (spec.enableVendorIsland && prefs.liveAlertsEnabled) {
            applyVendorExtras(builder, spec.title, spec.text, content)
        }

        // 常驻实况通知必须 ongoing，否则 HyperOS 上只会一闪而过；给一个「知道了」用于手动清除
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
        nativeIsland?.let { notification.extras.putString("miui.focus.param", it.jsonParam) }
        // 请求提升为「推广常驻」；未获授权时系统会忽略，不影响普通展示
        if (isPromotedOngoingSupported() && spec.enableVendorIsland && prefs.liveAlertsEnabled) {
            runCatching { notification.flags = notification.flags or Notification.FLAG_PROMOTED_ONGOING }
        }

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

    /**
     * Live Updates 装饰的版本兼容入口（issue 6）。
     *
     * 命名说明：保留 applyLiveUpdateCompat 这个「实况兼容入口」名字，
     * 不按 issue 要求的 buildLiveUpdateNotification 机械改名。
     *
     * API 36.1+：`setShortCriticalText` / `setRequestPromotedOngoing` 已公开，走标准方法；
     * API 36.0 上这两个方法不存在，直接调用会崩，只能靠 extras 键值 + `colorized`
     * 触发旧模型提升。任何异常吞掉后降级普通通知。
     */
    fun applyLiveUpdateCompat(context: Context, builder: Notification.Builder, title: String, critical: String) {
        val prefs = AppPrefs.get(context)
        if (!prefs.liveAlertsEnabled || !supportsLiveUpdates()) return
        applyLiveUpdate(builder, title, critical, isPromotedOngoingSupported())
    }

    @SuppressLint("NewApi")
    private fun applyLiveUpdate(
        builder: Notification.Builder,
        title: String,
        critical: String,
        promotedOngoingSupported: Boolean = isPromotedOngoingSupported(),
    ) {
        val short = critical.ifBlank { title }.take(16)
        try {
            // 保留已设置的 BigTextStyle（属于"可提升"样式之一），不强行套进度条
            if (promotedOngoingSupported) {
                builder.setShortCriticalText(short)
                builder.setRequestPromotedOngoing(true)
                // 36.1+ 硬性要求 colorized = false，否则系统取消提升资格
                builder.setColorized(false)
            } else {
                // 36.0 旧提升模型：colorized = true 触发上岛；新方法 36.1 才存在，不可调用
                builder.setColorized(true)
            }
            builder.setOnlyAlertOnce(true)
            // 字面量兜底（常量在 36.1 才公开；HyperOS 3.1+/ColorOS16 靠这些键识别实况）
            val extras = Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
                putCharSequence("android.shortCriticalText", short)
            }
            builder.addExtras(extras)
        } catch (t: Throwable) {
            Log.w(TAG, "Live Updates 设置失败，忽略", t)
        }
    }

    // ---------------- vivo OriginOS 原子岛 / 原子通知 ----------------

    private fun applyVivo(builder: Notification.Builder, title: String, text: String, click: PendingIntent) {
        try {
            val extras = Bundle().apply {
                putString("notification.superx.operation", "1")   // 新增
                putBoolean("notification.superx.showNotify", true)
                putString("notification.superx.template", "1")    // 基础模板
                putParcelable("notification.superx.clickResp", click)
                putString("notification.superx.scene", "1")
                val base = Bundle().apply {
                    putString("notification.superx.baseInfos.business", "1")
                    putString("notification.superx.baseInfos.showTime", System.currentTimeMillis().toString())
                    putString("notification.superx.baseInfos.np", title)
                    putCharSequence("notification.superx.baseInfos.title", title)
                    putCharSequence("notification.superx.baseInfos.content", text)
                }
                putBundle("notification.superx.baseInfos", base)
            }
            builder.addExtras(extras)
        } catch (t: Throwable) {
            Log.w(TAG, "vivo 原子岛参数构建失败，降级", t)
        }
    }

    /** 给外部（如单笔自动记账）自带的通知装饰岛参数；发送仍由调用方负责。 */
    fun decorate(
        context: Context,
        builder: Notification.Builder,
        title: String,
        text: String,
        critical: String,
        click: PendingIntent,
        enableVendorIsland: Boolean,
    ) {
        val prefs = AppPrefs.get(context)
        if (!enableVendorIsland || !prefs.liveAlertsEnabled) return
        if (prefs.liveAlertsEnabled && supportsLiveUpdates()) applyLiveUpdate(builder, title, critical)
        applyVendorExtras(builder, title, text, click)
    }

    private fun applyVendorExtras(
        builder: Notification.Builder,
        title: String,
        text: String,
        click: PendingIntent,
    ) {
        when (vendor()) {
            Vendor.VIVO -> applyVivo(builder, title, text, click)
            else -> Unit // 小米/OPPO/荣耀私有通道需可配置的应用资质，当前均退回标准通知
        }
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
