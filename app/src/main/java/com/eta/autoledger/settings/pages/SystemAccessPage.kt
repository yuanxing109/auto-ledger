package com.eta.autoledger.settings

import com.eta.autoledger.ui.components.OilText
import android.Manifest
import android.os.Build
import com.eta.autoledger.ui.window.LocalSnackbar
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.eta.autoledger.util.SystemAccess
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.notification.IslandNotifier
import com.eta.autoledger.notification.XiaomiHyperIslandNotifier
import com.eta.autoledger.ui.components.OilStatusTone

@Composable
internal fun SystemAccessPage(prefs: AppPrefs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var beat by remember { mutableIntStateOf(0) }

    // 首次进入立即读取一次，从系统设置返回时由 ON_RESUME 再刷新。
    LaunchedEffect(Unit) {
        beat++
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        beat++
    }

    val listenerOk = remember(beat) { SystemAccess.notificationListenerGranted(context) }
    val accessOk = remember(beat) { SystemAccess.accessibilityGranted(context) }
    val smsOk = remember(beat) { SystemAccess.smsGranted(context) }
    val notifOk = remember(beat) { SystemAccess.notificationGranted(context) }
    val batteryOk = remember(beat) { SystemAccess.batteryUnrestricted(context) }
    val exactOk = remember(beat) { SystemAccess.exactAlarmAllowed(context) }
    val promotedOk = remember(beat) { SystemAccess.promotedNotificationsGranted(context) }
    val needsPromotion = remember(beat) { IslandNotifier.requiresPromotedPermission() }
    val autoChannelOk = remember(beat) { SystemAccess.channelEnabled(context, SystemAccess.CHANNEL_AUTO) }
    val shotChannelOk = remember(beat) { SystemAccess.channelEnabled(context, SystemAccess.CHANNEL_SHOT_RESULT) }
    // 渠道是否存在：不存在时点进去会崩（系统渠道页拿不到 id），必须先建再跳
    val autoChannelExists = remember(beat) { SystemAccess.channelExists(context, SystemAccess.CHANNEL_AUTO) }
    val shotChannelExists = remember(beat) { SystemAccess.channelExists(context, SystemAccess.CHANNEL_SHOT_RESULT) }
    // 是否拿到 adb 授予的 WRITE_SECURE_SETTINGS —— 决定「一键修复」能否真写回
    val secureOk = remember(beat) { SystemAccess.canWriteSecureSettings(context) }
    val issueCount = listOf(
        !listenerOk,
        prefs.smsEnabled && !smsOk,
        prefs.screenshotEnabled && !accessOk,
        !notifOk,
        !batteryOk,
        !exactOk,
        needsPromotion && !promotedOk,
    ).count { it }

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            prefs.smsEnabled = true
        } else {
            scope.launch { snackbar.show("未授予短信权限，短信记账不会生效") }
            prefs.smsEnabled = false
        }
        beat++
    }

    OilSettingsPageColumn {
        OilSettingsGroup {
            OilStatusSettingsRow(
                title = "自动记账健康状态",
                status = if (issueCount == 0) "运行正常" else "$issueCount 项需处理",
                tone = if (issueCount == 0) OilStatusTone.Positive else OilStatusTone.Warning,
                summary = if (issueCount == 0) {
                    "通知与短信通道已授权，后台限制正常"
                } else {
                    "优先处理下方标为“需开启”的项目"
                },
            )
        }

        OilHintText("状态会在从系统设置返回本页时自动刷新。")

        OilSettingsGroup {
            OilSettingsRow(
                title = "一键修复",
                summary = when {
                    !secureOk -> "未授权自愈（先执行下方 adb 命令，再回来点这里）"
                    listenerOk && accessOk -> "通知使用权与无障碍两条通道正常"
                    else -> "点一下，把被系统关掉的通道写回去"
                },
                onClick = {
                    if (!secureOk) {
                        scope.launch { snackbar.showLong("需要先用 adb 授予 WRITE_SECURE_SETTINGS") }
                    } else {
                        val (notifyFixed, accessFixed) = SystemAccess.ensureGrants(context)
                        val fixed = if (notifyFixed) "已开启" else "仍失败"
                        val accessText = if (accessFixed) "已开启" else "仍失败"
                        scope.launch { snackbar.showLong("修复结果：通知使用权=$fixed，无障碍=$accessText") }
                        beat++
                    }
                },
            )
            OilSettingsDivider()
            OilSettingsRow(
                title = "adb 授权自愈",
                summary = if (secureOk) {
                    "已授权，通道被系统关掉后会自动写回"
                } else {
                    "${SystemAccess.adbGrantCommand(context)}\n（点一下复制命令，在电脑终端执行一次）"
                },
                onClick = {
                    val command = SystemAccess.adbGrantCommand(context)
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    runCatching {
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("adb", command))
                    }
                    scope.launch { snackbar.show("已复制 adb 命令") }
                },
            )
        }

        OilSettingsGroup {
            OilStatusSettingsRow(
                title = "通知使用权",
                status = if (listenerOk) "已开启" else "未开启",
                tone = if (listenerOk) OilStatusTone.Positive else OilStatusTone.Warning,
                summary = if (listenerOk) "通知通道正在工作" else "通知通道完全不可用",
                onClick = { SystemAccess.openNotificationListener(context) },
            )
            OilSettingsDivider()
            OilStatusSettingsRow(
                title = "短信权限",
                status = when {
                    !prefs.smsEnabled -> "未启用"
                    smsOk -> "已授权"
                    else -> "未授权"
                },
                tone = when {
                    !prefs.smsEnabled -> OilStatusTone.Neutral
                    smsOk -> OilStatusTone.Positive
                    else -> OilStatusTone.Warning
                },
                summary = when {
                    !prefs.smsEnabled -> "短信记账已在自动记账页关闭"
                    smsOk -> "短信通道正在工作"
                    else -> "短信账单不会自动读取"
                },
                onClick = {
                    if (smsOk) SystemAccess.openAppDetails(context)
                    else smsLauncher.launch(Manifest.permission.RECEIVE_SMS)
                },
            )
            OilSettingsDivider()
            OilStatusSettingsRow(
                title = "无障碍截图服务",
                status = when {
                    !prefs.screenshotEnabled -> "未启用"
                    accessOk -> "已开启"
                    else -> "未开启"
                },
                tone = when {
                    !prefs.screenshotEnabled -> OilStatusTone.Neutral
                    accessOk -> OilStatusTone.Positive
                    else -> OilStatusTone.Warning
                },
                summary = when {
                    !prefs.screenshotEnabled -> "截屏记账已在自动记账页关闭"
                    accessOk -> "截屏记账可直接运行"
                    else -> "目前由 MediaProjection 兜底"
                },
                onClick = { SystemAccess.openAccessibility(context) },
            )
        }

        OilSettingsGroup {
            OilStatusSettingsRow(
                title = "电池优化白名单",
                status = if (batteryOk) "无限制" else "受限",
                tone = if (batteryOk) OilStatusTone.Positive else OilStatusTone.Warning,
                summary = if (batteryOk) "不会被省电策略限制" else "后台服务可能被系统解绑",
                onClick = { SystemAccess.openBattery(context) },
            )
            OilSettingsDivider()
            OilSettingsRow(
                title = "自启动 / 后台运行",
                summary = "部分系统需要手动允许自启动与后台弹出界面",
                onClick = {
                    if (!SystemAccess.openAutoStart(context)) {
                        scope.launch { snackbar.showLong("当前系统没有可直达的自启动页，请在应用详情里手动允许") }
                        SystemAccess.openAppDetails(context)
                    }
                },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                OilSettingsDivider()
                OilStatusSettingsRow(
                    title = "精确闹钟",
                    status = if (exactOk) "已允许" else "未允许",
                    tone = if (exactOk) OilStatusTone.Positive else OilStatusTone.Warning,
                    summary = if (exactOk) "日报和提醒可准时触发" else "提醒会推迟到系统空闲",
                    onClick = { SystemAccess.openExactAlarm(context) },
                )
            }
        }

        OilSettingsGroup {
            OilStatusSettingsRow(
                title = "通知总开关",
                status = if (notifOk) "已开启" else "已关闭",
                tone = if (notifOk) OilStatusTone.Positive else OilStatusTone.Warning,
                summary = if (notifOk) "入库通知与撤销按钮可用" else "入库通知与撤销按钮不可用",
                onClick = { SystemAccess.openAppNotificationSettings(context) },
            )
            if (needsPromotion) {
                OilSettingsDivider()
                OilStatusSettingsRow(
                    title = "实况提醒权限",
                    status = if (promotedOk) "已允许" else "未允许",
                    tone = if (promotedOk) OilStatusTone.Positive else OilStatusTone.Warning,
                    summary = if (promotedOk) "可显示实时活动" else "系统不允许显示实时活动",
                    onClick = {
                        if (!SystemAccess.openPromotedNotificationSettings(context)) {
                            scope.launch { snackbar.showLong("当前系统没有可直达的实况提醒设置页") }
                        }
                    },
                )
            }
            if (IslandNotifier.vendor() == IslandNotifier.Vendor.XIAOMI) {
                OilSettingsDivider()
                val focusReady = remember(beat) { XiaomiHyperIslandNotifier.hasFocusPermission(context) }
                OilStatusSettingsRow(
                    title = "小米超级岛原生模板",
                    status = if (focusReady) "可用" else "未授权",
                    tone = if (focusReady) OilStatusTone.Positive else OilStatusTone.Warning,
                    summary = if (focusReady) {
                        "账单会使用原生支付卡模板"
                    } else {
                        "暂时使用标准实况通知"
                    },
                    onClick = {
                        if (!SystemAccess.openPromotedNotificationSettings(context)) {
                            scope.launch { snackbar.showLong("当前系统没有可直达的超级岛设置页") }
                        }
                    },
                )
            }
            OilSettingsDivider()
            OilStatusSettingsRow(
                title = "「自动记账」通知渠道",
                status = when {
                    !autoChannelExists -> "未创建"
                    autoChannelOk -> "已开启"
                    else -> "已关闭"
                },
                tone = when {
                    !autoChannelExists -> OilStatusTone.Info
                    autoChannelOk -> OilStatusTone.Positive
                    else -> OilStatusTone.Warning
                },
                summary = when {
                    !autoChannelExists -> "点开后先创建渠道"
                    autoChannelOk -> "新账单通知正常显示"
                    else -> "账单仍会入库，但不会显示通知"
                },
                onClick = { SystemAccess.openChannel(context, SystemAccess.CHANNEL_AUTO) },
            )
            OilSettingsDivider()
            OilStatusSettingsRow(
                title = "「识图记账」通知渠道",
                status = when {
                    !shotChannelExists -> "未创建"
                    shotChannelOk -> "已开启"
                    else -> "已关闭"
                },
                tone = when {
                    !shotChannelExists -> OilStatusTone.Info
                    shotChannelOk -> OilStatusTone.Positive
                    else -> OilStatusTone.Warning
                },
                summary = when {
                    !shotChannelExists -> "点开后先创建渠道"
                    shotChannelOk -> "AI 识别结果可正常确认"
                    else -> "AI 识别结果无法确认入账"
                },
                onClick = { SystemAccess.openChannel(context, SystemAccess.CHANNEL_SHOT_RESULT) },
            )
        }

        OilSettingsGroup {
            OilInfoRow(
                "运行模式",
                if (secureOk) "标准 + 自愈（adb 已授权）" else "标准（通知 + 短信）",
            )
            OilSettingsDivider()
            OilInfoRow("通知通道最近入账", formatStamp(prefs.lastNotifyAt))
            OilSettingsDivider()
            OilInfoRow("短信通道最近入账", formatStamp(prefs.lastSmsAt))
        }

        OilHintText("若「最近入账」长期显示「从未」，先查看上方状态为“未开启”或“未授权”的项目。")

    }
}

/** 短信记账要的是危险权限 RECEIVE_SMS，没授予时开关不该显示为已开启。 */
