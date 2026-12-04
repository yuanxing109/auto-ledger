package com.eta.autoledger.screenshot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.theme.AppTheme
import com.eta.autoledger.ui.theme.OilTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * 控制中心截图的可见会话宿主。通知模式只负责收起控制中心，弹窗模式等待识别结果并展示可编辑确认框。
 */
class ScreenshotRequestActivity : ComponentActivity() {
    private val prefs by lazy { AppPrefs.get(this) }
    private var dialogMode = false
    private var session: ScreenshotSession? = null
    private var showProgress by mutableStateOf(false)
    private var dialogState by mutableStateOf<ScreenshotDialogState?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            enableDialogMode()
        }
        startRootCapture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!prefs.screenshotEnabled) {
            finish()
            return
        }

        dialogMode = prefs.screenshotResultMode == ScreenshotResultMode.DIALOG
        if (dialogMode) enableDialogMode()

        setContent {
            AppTheme(mode = prefs.themeMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (showProgress) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(OilTheme.colors.scrim.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(OilTheme.colors.surfaceRaised)
                                    .padding(horizontal = 22.dp, vertical = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                OilText(
                                    text = "正在识别账单…",
                                    style = OilTheme.typography.bodyStrong,
                                    color = OilTheme.colors.ink,
                                )
                            }
                        }
                    }
                    ScreenshotConfirmationDialog(
                        show = dialogState != null,
                        entries = dialogState?.entries.orEmpty(),
                        error = dialogState?.error,
                        saving = dialogState?.saving == true,
                        saveError = dialogState?.saveError,
                        onDismiss = { if (dialogState?.saving != true) finish() },
                        onConfirm = ::confirmEntries,
                    )
                }
            }
        }

        if (!dialogMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startRootCapture()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun startRootCapture() {
        val intent = Intent(this, ScreenshotCaptureService::class.java).apply {
            action = ScreenshotCaptureService.ACTION_CAPTURE_ROOT
            session?.let { putExtra(ScreenshotCaptureService.EXTRA_SESSION_TOKEN, it.token) }
        }
        runCatching { ContextCompat.startForegroundService(this, intent) }
            .onFailure { failure ->
                val message = "启动截屏失败：${failure.message ?: failure.javaClass.simpleName}"
                if (dialogMode) {
                    val active = session
                    if (active != null) {
                        ScreenshotSessionRegistry.complete(
                            active.token,
                            ScreenshotOutcome(entries = emptyList(), error = message),
                        )
                    } else {
                        dialogState = ScreenshotDialogState(entries = emptyList(), error = message)
                    }
                } else {
                    dialogMode = true
                    dialogState = ScreenshotDialogState(entries = emptyList(), error = message)
                }
            }
        if (!dialogMode) finish()
    }

    private fun enableDialogMode() {
        if (dialogMode && session != null) return
        dialogMode = true
        val active = ScreenshotSessionRegistry.begin()
        session = active
        lifecycleScope.launch {
            val outcome = withTimeoutOrNull(120_000L) { active.result.await() }
            showProgress = false
            if (outcome == null) {
                ScreenshotSessionRegistry.cancel(active.token)
                dialogState = ScreenshotDialogState(emptyList(), "识图超时，请重试")
                stopService(Intent(this@ScreenshotRequestActivity, ScreenshotCaptureService::class.java))
            } else {
                dialogState = ScreenshotDialogState(outcome.entries, outcome.error)
            }
        }
        lifecycleScope.launch {
            delay(1_300)
            if (dialogState == null) showProgress = true
        }
    }

    private fun confirmEntries(entries: List<ParsedEntry>) {
        val current = dialogState ?: return
        if (current.saving || entries.isEmpty()) return
        dialogState = current.copy(saving = true, saveError = null)
        val token = session?.token ?: UUID.randomUUID().toString()
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    ScreenshotEntryCommitter.commitAndNotify(
                        this@ScreenshotRequestActivity,
                        entries,
                        token,
                        preserveProvidedCategory = true,
                    )
                }
            }
            result.onSuccess { committed ->
                if (committed) {
                    finish()
                } else {
                    dialogState = dialogState?.copy(saving = false, saveError = "入账失败，请稍后重试")
                }
            }.onFailure { failure ->
                dialogState = dialogState?.copy(
                    saving = false,
                    saveError = failure.message ?: failure.javaClass.simpleName,
                )
            }
        }
    }

    override fun onDestroy() {
        session?.let {
            ScreenshotSessionRegistry.cancel(it.token)
            if (dialogState == null) {
                stopService(Intent(this, ScreenshotCaptureService::class.java))
            }
        }
        super.onDestroy()
    }
}
