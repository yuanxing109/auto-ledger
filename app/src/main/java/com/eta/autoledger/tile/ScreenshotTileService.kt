package com.eta.autoledger.tile

import android.app.PendingIntent
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.MainActivity
import com.eta.autoledger.R
import com.eta.autoledger.screenshot.ScreenshotRequestActivity

/**
 * 控制中心「截屏记账」磁贴。未配置 AI 时把用户带到设置页；已配置时先收起控制中心并启动
 * 透明截图会话 Activity，由 Activity 启动前台服务并承接通知或弹窗结果。
 */
class ScreenshotTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "截屏记账"
            icon = Icon.createWithResource(this@ScreenshotTileService, R.drawable.ic_tile_screenshot)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "点一下截当前屏幕"
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val prefs = AppPrefs.get(this)
        val needsSetup = !prefs.screenshotEnabled || prefs.aiBaseUrl.isBlank() || prefs.aiModel.isBlank()
        if (!needsSetup) {
            Toast.makeText(this, "稍后截屏，请停在要识别的页面", Toast.LENGTH_SHORT).show()
            if (isLocked) unlockAndRun(::launchCaptureHost) else launchCaptureHost()
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MainActivity.EXTRA_OPEN_AI_SETTINGS, true)
        }
        Toast.makeText(this, "请先开启截屏记账并配置 AI", Toast.LENGTH_SHORT).show()
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    /** 收起控制中心并启动可见会话 Activity；截图服务由 Activity 接着启动。 */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchCaptureHost() {
        val intent = Intent(this, ScreenshotRequestActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
