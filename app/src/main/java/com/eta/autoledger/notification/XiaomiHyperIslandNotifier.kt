package com.eta.autoledger.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.R
import com.eta.autoledger.data.NotifyBill
import io.github.d4viddf.hyperisland_kit.HyperAction
import io.github.d4viddf.hyperisland_kit.HyperIslandNotification
import io.github.d4viddf.hyperisland_kit.HyperPicture
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoLeft
import io.github.d4viddf.hyperisland_kit.models.ImageTextInfoRight
import io.github.d4viddf.hyperisland_kit.models.PicInfo
import io.github.d4viddf.hyperisland_kit.models.TextInfo
import java.util.Locale

/**
 * 小米 HyperOS 原生超级岛模板出口。
 *
 * 标准 Android Live Update 只能填充标题、正文和动作，具体卡片布局由小米决定。
 * 这里通过 HyperIsland ToolKit 的 BaseInfo Banner 模板提供结构化账单信息，
 * 让小米设备使用原生支付/状态卡。能力不满足时完全回退到标准通知。
 */
object XiaomiHyperIslandNotifier {

    private const val TAG = "AutoLedger"
    private const val BUSINESS_PENDING = "auto_ledger_pending"
    private const val PIC_APP = "auto_ledger_icon"
    private const val ACTION_CONFIRM = "confirm"
    private const val ACTION_PRIMARY = "primary"

    data class Payload(
        val resources: Bundle,
        val jsonParam: String,
    )

    internal data class BillSummary(
        val title: String,
        val direction: String,
        val category: String,
        val merchant: String,
        val account: String?,
        val time: String?,
        val compact: String,
    )

    fun hasFocusPermission(context: Context): Boolean =
        IslandNotifier.vendor() == IslandNotifier.Vendor.XIAOMI &&
            runCatching { HyperIslandNotification.isSupported(context) }.getOrDefault(false)

    fun isAvailable(context: Context): Boolean =
        hasFocusPermission(context) && AppPrefs.get(context).liveAlertsEnabled

    fun pendingPayload(
        context: Context,
        bill: NotifyBill,
        confirmIntent: PendingIntent,
    ): Payload? {
        if (!isAvailable(context)) return null
        return runCatching {
            val summary = summarizeBill(bill)
            val amountText = "¥" + String.format(Locale.CHINA, "%,.2f", bill.amount)
            val island = HyperIslandNotification.Builder(context, BUSINESS_PENDING, summary.title)
                .setLogEnabled(false)
                .setBaseInfo(
                    type = 2,
                    title = summary.title,
                    content = "${summary.direction} · ${summary.category}",
                    subTitle = summary.merchant,
                    subContent = summary.account,
                    extraTitle = summary.time,
                    pictureKey = PIC_APP,
                    actionKeys = listOf(ACTION_CONFIRM),
                )
                .addPicture(HyperPicture(PIC_APP, context, R.drawable.ic_stat_ledger))
                .addAction(
                    HyperAction(
                        key = ACTION_CONFIRM,
                        title = "确认入账",
                        pendingIntent = confirmIntent,
                        actionIntentType = 2,
                    ),
                )
                .setSmallIsland(PIC_APP)
                .setBigIslandInfo(
                    left = ImageTextInfoLeft(
                        type = 1,
                        picInfo = PicInfo(type = 1, pic = PIC_APP),
                        textInfo = TextInfo(title = amountText, content = summary.direction),
                    ),
                    right = ImageTextInfoRight(
                        type = 2,
                        textInfo = TextInfo(
                            title = summary.category,
                            content = summary.time ?: "自动记账",
                        ),
                    ),
                )
                .setIslandConfig(
                    priority = 2,
                    timeout = 60_000,
                    dismissible = true,
                    expandedTimeMs = 5_000,
                    needCloseAnimation = true,
                )
                .setEnableFloat(false)
                .setIslandFirstFloat(false)
                .setShowNotification(true)

            Payload(
                resources = island.buildResourceBundle(),
                jsonParam = island.buildJsonParam(),
            )
        }.onFailure {
            Log.w(TAG, "小米超级岛模板构建失败，回退标准通知", it)
        }.getOrNull()
    }

    fun summaryPayload(
        context: Context,
        title: String,
        text: String,
        critical: String,
        actionTitle: String,
        actionIntent: PendingIntent,
        actionIntentType: Int,
    ): Payload? {
        if (!isAvailable(context)) return null
        return runCatching {
            val parts = text.split('：', limit = 2)
            val headline = parts.first().trim()
            val detail = parts.getOrNull(1)?.trim()
            val island = HyperIslandNotification.Builder(
                context,
                "auto_ledger_summary",
                critical.ifBlank { title },
            )
                .setLogEnabled(false)
                .setBaseInfo(
                    type = 1,
                    title = title,
                    content = headline,
                    subContent = detail,
                    specialTitle = critical.takeIf { it.isNotBlank() },
                    pictureKey = PIC_APP,
                    actionKeys = listOf(ACTION_PRIMARY),
                )
                .addPicture(HyperPicture(PIC_APP, context, R.drawable.ic_stat_ledger))
                .addAction(
                    HyperAction(
                        key = ACTION_PRIMARY,
                        title = actionTitle,
                        pendingIntent = actionIntent,
                        actionIntentType = actionIntentType,
                    ),
                )
                .setSmallIsland(PIC_APP)
                .setBigIslandInfo(
                    left = ImageTextInfoLeft(
                        type = 1,
                        picInfo = PicInfo(type = 1, pic = PIC_APP),
                        textInfo = TextInfo(title = headline, content = critical),
                    ),
                    right = ImageTextInfoRight(
                        type = 2,
                        textInfo = TextInfo(title = detail ?: title, content = null),
                    ),
                )
                .setIslandConfig(
                    priority = 1,
                    timeout = 600_000,
                    dismissible = true,
                    expandedTimeMs = 5_000,
                    needCloseAnimation = true,
                )
                .setEnableFloat(false)
                .setIslandFirstFloat(false)
                .setShowNotification(true)

            Payload(
                resources = island.buildResourceBundle(),
                jsonParam = island.buildJsonParam(),
            )
        }.onFailure {
            Log.w(TAG, "小米超级岛汇总模板构建失败，回退标准通知", it)
        }.getOrNull()
    }

    internal fun summarizeBill(bill: NotifyBill): BillSummary {
        val amountText = "¥" + String.format(Locale.CHINA, "%,.2f", bill.amount)
        val bank = bankName(bill.note) ?: bill.source.takeIf { it.isNotBlank() }
        val action = paymentAction(bill.note, bill.type)
        val direction = when (bill.type) {
            "income" -> "收入"
            "expense" -> "支出"
            else -> "其他"
        }
        val category = bill.subCategory
            ?.takeIf { it.isNotBlank() }
            ?.let { "${bill.category}-$it" }
            ?: bill.category
        val time = Regex("(?:^|\\s)(\\d{1,2}:\\d{2})(?:$|\\s)")
            .find(bill.time)
            ?.groupValues
            ?.get(1)
        val tail = bill.accountTail ?: Regex("(?:尾号|账户|卡号)[^0-9]{0,4}(\\d{4})")
            .find(bill.note)
            ?.groupValues
            ?.get(1)
        val merchant = listOfNotNull(bank, action).joinToString(" · ").ifBlank { bill.source }
        val account = tail?.let { "尾号 $it" }
        return BillSummary(
            title = "待确认 $amountText",
            direction = direction,
            category = category,
            merchant = merchant,
            account = account,
            time = time,
            compact = "$direction${String.format(Locale.CHINA, "%,.2f", bill.amount)}",
        )
    }

    private fun bankName(note: String): String? =
        Regex("([\\u4e00-\\u9fa5]{2,12}银行)").find(note)?.groupValues?.get(1)

    private fun paymentAction(note: String, type: String): String = when {
        note.contains("快捷支付") -> "快捷支付"
        note.contains("扫码") -> "扫码支付"
        note.contains("转账") -> "转账"
        note.contains("消费") -> "消费"
        type == "income" -> "收入"
        else -> "支出"
    }
}
