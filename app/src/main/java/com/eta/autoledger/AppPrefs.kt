package com.eta.autoledger

import androidx.core.content.edit
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.eta.autoledger.screenshot.ScreenshotResultMode

/** 旧版三个实况开关只要有一个关闭，升级后都保持关闭。 */
internal fun migrateLiveAlertsEnabled(
    legacyLiveUpdates: Boolean,
    legacyDaily: Boolean,
    legacySingle: Boolean,
): Boolean = legacyLiveUpdates && legacyDaily && legacySingle

/**
 * 安全拦截词会随版本发布补进已有词库；用户可以继续添加自定义词，但不能删掉这些硬约束。
 */
internal val MANDATORY_IGNORE_KEYWORDS: Set<String> = linkedSetOf(
    "核销",
    "订单已消费",
    "已成功消费",
    "已使用",
    "券码已使用",
    "到店消费",
    "待使用",
    "团购购买成功",
)

internal fun mergeRequiredIgnoreKeywords(stored: Set<String>?): Set<String> = linkedSetOf<String>().apply {
    addAll((stored ?: AppPrefs.DEFAULT_IGNORE_KEYWORDS).filter(String::isNotBlank))
    addAll(MANDATORY_IGNORE_KEYWORDS)
}

class AppPrefs private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("auto_ledger", Context.MODE_PRIVATE)

    /** 加密存储；Keystore 不可用时为 null，敏感字段退回 [prefs]（保证 App 仍能启动）。 */
    private val securePrefs = SecurePrefs.get(context.applicationContext)

    /**
     * 读敏感字段，并完成一次性明文→密文迁移。
     *
     * 迁移条件：加密存储可用、密文里没有该键、明文里**有**该键。三条同时成立才搬，
     * 搬完立刻删明文键。这样：
     * - 老用户升级：第一次读就把旧值接管过来，不需要用户重填；
     * - 新用户：明文里没有键，什么都不做；
     * - 用户主动清空过（写成空串）：密文里键已存在，不会拿明文旧值覆盖回去。
     */
    private fun readSecret(key: String): String {
        val secure = securePrefs
        if (secure == null) return prefs.getString(key, "") ?: ""
        if (!secure.contains(key) && prefs.contains(key)) {
            val legacy = prefs.getString(key, "") ?: ""
            secure.edit { putString(key, legacy) }
            prefs.edit { remove(key) }
            return legacy
        }
        // 迁移中途被杀（密文已写、明文没删）时，这里补一刀，别让明文长期残留
        if (secure.contains(key) && prefs.contains(key)) prefs.edit { remove(key) }
        return secure.getString(key, "") ?: ""
    }

    /** 写敏感字段：加密存储可用时只写密文（并清掉可能残留的明文键），否则退回明文。 */
    private fun writeSecret(key: String, value: String) {
        val secure = securePrefs
        if (secure == null) {
            prefs.edit { putString(key, value) }
            return
        }
        secure.edit { putString(key, value) }
        // 明文键若还留着（迁移中断、降级期间写入过），这里顺手清掉
        if (prefs.contains(key)) prefs.edit { remove(key) }
    }

    private var smsState by mutableStateOf(prefs.getBoolean("sms_enabled", true))
    var smsEnabled: Boolean
        get() = smsState
        set(value) { smsState = value; prefs.edit { putBoolean("sms_enabled", value) } }

    private var alipayState by mutableStateOf(prefs.getBoolean("alipay_enabled", true))
    var alipayEnabled: Boolean
        get() = alipayState
        set(value) { alipayState = value; prefs.edit { putBoolean("alipay_enabled", value) } }

    private var wechatState by mutableStateOf(prefs.getBoolean("wechat_enabled", true))
    var wechatEnabled: Boolean
        get() = wechatState
        set(value) { wechatState = value; prefs.edit { putBoolean("wechat_enabled", value) } }

    private var otherState by mutableStateOf(prefs.getBoolean("other_enabled", true))
    var otherEnabled: Boolean
        get() = otherState
        set(value) { otherState = value; prefs.edit { putBoolean("other_enabled", value) } }

    private var screenshotState by mutableStateOf(prefs.getBoolean("screenshot_enabled", false))
    var screenshotEnabled: Boolean
        get() = screenshotState
        set(value) { screenshotState = value; prefs.edit { putBoolean("screenshot_enabled", value) } }

    private var screenshotResultModeState by mutableStateOf(
        ScreenshotResultMode.fromStorage(prefs.getString("screenshot_result_mode", null)),
    )
    var screenshotResultMode: ScreenshotResultMode
        get() = screenshotResultModeState
        set(value) {
            screenshotResultModeState = value
            prefs.edit { putString("screenshot_result_mode", value.storageValue) }
        }

    private var notifyAtState by mutableLongStateOf(prefs.getLong("last_notify_at", 0L))
    /** 通知通道最近一次成功入库的时间，0 表示从未采集到。 */
    var lastNotifyAt: Long
        get() = notifyAtState
        set(value) { notifyAtState = value; prefs.edit { putLong("last_notify_at", value) } }

    private var smsAtState by mutableLongStateOf(prefs.getLong("last_sms_at", 0L))
    /** 短信通道最近一次成功入库的时间，0 表示从未采集到。 */
    var lastSmsAt: Long
        get() = smsAtState
        set(value) { smsAtState = value; prefs.edit { putLong("last_sms_at", value) } }

    private var dailyReminderState by mutableStateOf(prefs.getBoolean("daily_reminder", false))
    var dailyReminder: Boolean
        get() = dailyReminderState
        set(value) { dailyReminderState = value; prefs.edit { putBoolean("daily_reminder", value) } }

    private var weeklyState by mutableStateOf(prefs.getBoolean("weekly_report", false))
    var weeklyReport: Boolean
        get() = weeklyState
        set(value) { weeklyState = value; prefs.edit { putBoolean("weekly_report", value) } }

    private var monthlyState by mutableStateOf(prefs.getBoolean("monthly_report", false))
    var monthlyReport: Boolean
        get() = monthlyState
        set(value) { monthlyState = value; prefs.edit { putBoolean("monthly_report", value) } }

    private var reminderTimeState by mutableStateOf(prefs.getString("reminder_time", "20:00") ?: "20:00")
    var reminderTime: String
        get() = reminderTimeState
        set(value) { reminderTimeState = value; prefs.edit { putString("reminder_time", value) } }

    private var persistentSingleState by mutableStateOf(prefs.getBoolean("persistent_single", false))
    var persistentSingle: Boolean
        get() = persistentSingleState
        set(value) { persistentSingleState = value; prefs.edit { putBoolean("persistent_single", value) } }

    private var singleMutedState by mutableStateOf(prefs.getBoolean("single_muted", false))
    var singleMuted: Boolean
        get() = singleMutedState
        set(value) { singleMutedState = value; prefs.edit { putBoolean("single_muted", value) } }

    /**
     * Android 16 Live Updates 系统实况提醒的唯一总开关。
     *
     * 旧版本把日报、单笔通知和 Android Live Updates 拆成了三个开关。首次升级时
     * 只要其中任意一个被关闭，就视为用户曾关闭实况提醒；之后统一写回旧键，
     * 保证降级到旧版本时也不会突然重新打开。
     */
    private var liveAlertsEnabledState by mutableStateOf(
        prefs.getBoolean(
            "live_alerts_enabled",
            migrateLiveAlertsEnabled(
                legacyLiveUpdates = prefs.getBoolean("island_live_updates", true),
                legacyDaily = prefs.getBoolean("island_daily", true),
                legacySingle = prefs.getBoolean("island_single", true),
            ),
        ),
    )
    var liveAlertsEnabled: Boolean
        get() = liveAlertsEnabledState
        set(value) {
            liveAlertsEnabledState = value
            prefs.edit {
                putBoolean("live_alerts_enabled", value)
                putBoolean("island_live_updates", value)
                putBoolean("island_daily", value)
                putBoolean("island_single", value)
            }
        }

    private var budgetAmountState by mutableStateOf(prefs.getString("budget_amount", "0.00") ?: "0.00")
    var budgetAmount: String
        get() = budgetAmountState
        set(value) { budgetAmountState = value; prefs.edit { putString("budget_amount", value) } }

    /**
     * 预算周期的起始日（1..28）。
     *
     * 发薪日往往不是 1 号：设成 25 表示「本月预算周期 = 25 号 ~ 次月 24 号」。
     * 上限 28 是刻意的——29/30/31 在 2 月不存在，会让周期边界漂移甚至跳过整月。
     */
    private var budgetStartDayState by mutableIntStateOf(prefs.getInt("budget_start_day", 1))
    var budgetStartDay: Int
        get() = budgetStartDayState
        set(value) {
            val clamped = value.coerceIn(1, 28)
            budgetStartDayState = clamped
            prefs.edit { putInt("budget_start_day", clamped) }
        }

    private var homeBudgetState by mutableStateOf(prefs.getBoolean("home_budget_card", false))
    var homeBudgetCard: Boolean
        get() = homeBudgetState
        set(value) { homeBudgetState = value; prefs.edit { putBoolean("home_budget_card", value) } }

    /** App 私有目录中的自定义全局背景图路径，空串表示使用主题渐变背景。 */
    private var customBackgroundPathState by mutableStateOf(prefs.getString("custom_background_path", "") ?: "")
    var customBackgroundPath: String
        get() = customBackgroundPathState
        set(value) {
            customBackgroundPathState = value
            prefs.edit { putString("custom_background_path", value) }
        }

    private var aiBaseUrlState by mutableStateOf(prefs.getString("ai_base_url", "") ?: "")
    var aiBaseUrl: String
        get() = aiBaseUrlState
        set(value) { aiBaseUrlState = value; prefs.edit { putString("ai_base_url", value) } }

    private var aiKeyState by mutableStateOf(readSecret("ai_key"))
    /** AI 服务商的 API Key。存加密存储（见 [SecurePrefs]），不再明文落盘。 */
    var aiKey: String
        get() = aiKeyState
        set(value) { aiKeyState = value; writeSecret("ai_key", value) }

    private var aiModelState by mutableStateOf(prefs.getString("ai_model", "") ?: "")
    var aiModel: String
        get() = aiModelState
        set(value) { aiModelState = value; prefs.edit { putString("ai_model", value) } }

    private var aiPromptState by mutableStateOf(normalizeAiPrompt(prefs.getString("ai_prompt", DEFAULT_PROMPT)))
    var aiPrompt: String
        get() = aiPromptState
        set(value) { aiPromptState = value; prefs.edit { putString("ai_prompt", value) } }

    private fun normalizeAiPrompt(value: String?): String =
        if (value.isNullOrBlank() || "\"confidence\"" in value || value == LEGACY_DEFAULT_PROMPT) {
            DEFAULT_PROMPT
        } else {
            value
        }

    /** 主题：system / light / dark。默认跟随系统。 */
    private var themeState by mutableStateOf(prefs.getString("theme_mode", "system") ?: "system")
    var themeMode: String
        get() = themeState
        set(value) { themeState = value; prefs.edit { putString("theme_mode", value) } }

    // ---- WebDAV 备份（坚果云 / 群晖 / Nextcloud 通用） ----

    private var davUrlState by mutableStateOf(prefs.getString("dav_url", "") ?: "")
    /** 目录地址，例如 https://dav.jianguoyun.com/dav/auto-ledger。 */
    var davUrl: String
        get() = davUrlState
        set(value) { davUrlState = value; prefs.edit { putString("dav_url", value) } }

    private var davUserState by mutableStateOf(readSecret("dav_user"))
    var davUser: String
        get() = davUserState
        set(value) { davUserState = value; writeSecret("dav_user", value) }

    private var davPassState by mutableStateOf(readSecret("dav_pass"))
    /** 坚果云要填**应用密码**，不是登录密码。存加密存储（见 [SecurePrefs]）。 */
    var davPass: String
        get() = davPassState
        set(value) { davPassState = value; writeSecret("dav_pass", value) }

    private var davAutoState by mutableStateOf(prefs.getBoolean("dav_auto", false))
    /** 是否每天定时创建历史备份快照。 */
    var davAuto: Boolean
        get() = davAutoState
        set(value) { davAutoState = value; prefs.edit { putBoolean("dav_auto", value) } }

    private val legacyDavLastAt = prefs.getLong("dav_last_at", 0L)
    private var davLastSyncAtState by mutableLongStateOf(
        prefs.getLong("dav_last_sync_at", legacyDavLastAt),
    )
    private var davLastBackupAtState by mutableLongStateOf(
        prefs.getLong("dav_last_backup_at", 0L),
    )
    private var davLastResultState by mutableStateOf(prefs.getString("dav_last_result", "") ?: "")
    var davLastSyncAt: Long
        get() = davLastSyncAtState
        set(value) { davLastSyncAtState = value; prefs.edit { putLong("dav_last_sync_at", value) } }

    var davLastBackupAt: Long
        get() = davLastBackupAtState
        set(value) { davLastBackupAtState = value; prefs.edit { putLong("dav_last_backup_at", value) } }

    var davLastResult: String
        get() = davLastResultState
        set(value) { davLastResultState = value; prefs.edit { putString("dav_last_result", value) } }

    fun davConfigured(): Boolean = davUrl.isNotBlank() && davUser.isNotBlank() && davPass.isNotBlank()

    // ── 解析拦截词库 ────────────────────────────────────────────
    // 用户自定义 + 默认预设合并后使用；存 SharedPreferences 的 StringSet。
    // MANDATORY_IGNORE_KEYWORDS 每次启动都会补齐，确保旧安装升级后立即获得安全词。

    private fun loadIgnoreKeywords(): Set<String> {
        val stored = prefs.getStringSet(KEY_IGNORE_KEYWORDS, null)?.toSet()
        val merged = mergeRequiredIgnoreKeywords(stored)
        if (stored != merged) prefs.edit { putStringSet(KEY_IGNORE_KEYWORDS, merged) }
        return merged
    }

    private var ignoreKeywordsState by mutableStateOf(
        loadIgnoreKeywords(),
    )

    /** 命中即丢弃，不生成账单。 */
    var ignoreKeywords: Set<String>
        get() = ignoreKeywordsState
        set(value) {
            val merged = mergeRequiredIgnoreKeywords(value)
            ignoreKeywordsState = merged
            prefs.edit { putStringSet(KEY_IGNORE_KEYWORDS, merged) }
        }

    private var forceKeywordsState by mutableStateOf(
        prefs.getStringSet(KEY_FORCE_KEYWORDS, null)?.toSet() ?: DEFAULT_FORCE_KEYWORDS,
    )

    /** 命中则无视 [ignoreKeywords]，强制入账。 */
    var forceKeywords: Set<String>
        get() = forceKeywordsState
        set(value) {
            forceKeywordsState = value
            prefs.edit { putStringSet(KEY_FORCE_KEYWORDS, value) }
        }

    companion object {
        @Volatile
        private var instance: AppPrefs? = null

        /**
         * 全局单例。所有页面 / 服务必须共用同一份 [mutableStateOf] 快照，
         * 否则「外观」等设置写的是另一个实例，主题要等重启才生效。
         */
        fun get(context: Context): AppPrefs =
            instance ?: synchronized(this) {
                instance ?: AppPrefs(context.applicationContext).also { instance = it }
            }

        private const val KEY_IGNORE_KEYWORDS = "parse_ignore_keywords"
        private const val KEY_FORCE_KEYWORDS = "parse_force_keywords"

        /**
         * 默认拦截词。
         *
         * 「下单 / 待付款 / 先用后付 / 确认收货后 / 下月」来自抖音月付、京东白条这类
         * 信用支付的下单短信——钱还没真扣，只是占用了额度，记成支出会让当月支出虚高。
         * 「白条 / 花呗」是渠道名：单独一条「花呗」通知多半是账单提醒而非扣款。
         */
        val DEFAULT_IGNORE_KEYWORDS: Set<String> = linkedSetOf(
            "下单", "待付款", "先用后付", "确认收货后", "下月",
            "白条", "花呗", "未支付", "订单未消费",
            "核销", "订单已消费", "已成功消费", "已使用", "券码已使用",
            "到店消费", "待使用", "团购购买成功",
        )

        /** 默认强制认账词：出现即说明钱已经动了。 */
        val DEFAULT_FORCE_KEYWORDS: Set<String> = linkedSetOf(
            "已支付", "支付成功", "已扣款", "退款",
        )

        private const val LEGACY_DEFAULT_PROMPT =
            "从账单截图中提取实际发生的一笔交易。优先使用清晰可见的商户、金额、时间和交易方向。"

        const val DEFAULT_PROMPT =
            "从账单截图中提取所有明确发生的交易。逐笔返回，不要合并或遗漏；优先使用清晰可见的商户、金额、时间和交易方向。"
    }
}
