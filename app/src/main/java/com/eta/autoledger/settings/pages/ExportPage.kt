package com.eta.autoledger.settings

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Intent
import com.eta.autoledger.util.AppDateFormats
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eta.autoledger.data.ExportFileStore
import com.eta.autoledger.settings.ExportFormat
import com.eta.autoledger.settings.ExportRange
import com.eta.autoledger.settings.ExportStage
import com.eta.autoledger.settings.ExportViewModel
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilProgressBar
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.window.LocalSnackbar
import kotlinx.coroutines.launch
import java.util.Calendar

@Composable
internal fun ExportPage(viewModel: ExportViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val exportState by viewModel.state.collectAsStateWithLifecycle()
    val working = exportState.running
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showLong(it) }
    }
    val monthStart = remember {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        AppDateFormats.format(cal, AppDateFormats.date)
    }
    val today = remember { AppDateFormats.format(System.currentTimeMillis(), AppDateFormats.date) }
    var start by rememberSaveable { mutableStateOf(monthStart) }
    var end by rememberSaveable { mutableStateOf(today) }
    // 导出范围：先选范围自动填日期，用户仍可再手动微调
    var range by rememberSaveable { mutableStateOf(ExportRange.THIS_MONTH) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Csv) }
    val artifact = exportState.artifact
    val createDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(artifact?.mimeType ?: format.mime),
    ) { uri ->
        if (uri != null) viewModel.saveAs(uri)
    }

    fun performExport() {
        if (start.isEmpty() || end.isEmpty()) {
            scope.launch { snackbar.show("请先选择开始时间和结束时间") }
            return
        }
        viewModel.startExport(start, end, format)
    }

    fun shareArtifact() {
        val current = exportState.artifact ?: return
        val send = ExportFileStore.shareIntent(context, current)
        val chooser = Intent.createChooser(send, "分享账单").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun pickDate(onSet: (String) -> Unit) {
        val c = Calendar.getInstance()
        DatePickerDialog(context, { _, y, m, d ->
            onSet("%04d-%02d-%02d".format(y, m + 1, d))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    OilSettingsPageColumn {
        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                OilText(
                    "导出范围",
                    style = OilTheme.typography.label.copy(color = OilTheme.colors.inkMuted),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ExportRange.entries.forEach { item ->
                        val selected = range == item
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) OilTheme.colors.accent else OilTheme.colors.surfaceMuted)
                                .clickable {
                                    range = item
                                    // 选范围即回填日期，避免用户还要自己算月初月末
                                    val (s0, e0) = item.bounds()
                                    start = s0
                                    end = e0
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            OilText(
                                text = item.label,
                                style = if (selected) {
                                    OilTheme.typography.bodyStrong.copy(color = OilTheme.colors.onAccent)
                                } else {
                                    OilTheme.typography.caption.copy(color = OilTheme.colors.ink)
                                },
                            )
                        }
                    }
                }
                if (range != ExportRange.CUSTOM) {
                    Spacer(Modifier.height(8.dp))
                    OilText(
                        text = "已按所选范围自动填好起止日期，仍可手动微调。",
                        style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkMuted),
                    )
                }
            }
        }

        OilSettingsGroup {
            OilSettingsRow(
                title = "开始时间",
                summary = start.ifEmpty { "请选择" },
                onClick = { pickDate { start = it; range = ExportRange.CUSTOM } },
            )
            OilSettingsDivider()
            OilSettingsRow(
                title = "结束时间",
                summary = end.ifEmpty { "请选择" },
                onClick = { pickDate { end = it; range = ExportRange.CUSTOM } },
            )
        }
        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                OilText(
                    "导出格式",
                    style = OilTheme.typography.label.copy(color = OilTheme.colors.inkMuted),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExportFormat.entries.forEach { item ->
                        val selected = format == item
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (selected) OilTheme.colors.surfacePressed else OilTheme.colors.surfaceMuted)
                                .border(
                                    1.dp,
                                    if (selected) OilTheme.colors.accent else OilTheme.colors.line,
                                    RoundedCornerShape(16.dp),
                                )
                                .clickable { format = item }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            OilText(
                                item.label,
                                style = OilTheme.typography.bodyStrong.copy(
                                    color = if (selected) OilTheme.colors.accent else OilTheme.colors.ink,
                                ),
                            )
                            Spacer(Modifier.height(2.dp))
                            OilText(
                                item.hint,
                                style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkMuted),
                            )
                        }
                    }
                }
            }
        }
        if (exportState.running) {
            OilSettingsGroup {
                Column(modifier = Modifier.padding(16.dp)) {
                    OilText(
                        text = when (exportState.stage) {
                            ExportStage.LOADING -> "正在读取账目"
                            ExportStage.BUILDING -> "正在生成账单文件 ${exportState.current} / ${exportState.total}"
                            ExportStage.WRITING -> "正在准备导出文件"
                            null -> "正在导出"
                        },
                        style = OilTheme.typography.bodyStrong,
                        color = OilTheme.colors.ink,
                    )
                    Spacer(Modifier.height(9.dp))
                    OilProgressBar(
                        progress = exportState.progress,
                        indeterminate = exportState.indeterminate,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OilButton(
                        text = "取消导出",
                        onClick = viewModel::cancelExport,
                        modifier = Modifier.fillMaxWidth(),
                        variant = OilButtonVariant.Secondary,
                    )
                }
            }
        }
        if (!exportState.running && artifact != null) {
            OilSettingsGroup {
                Column(modifier = Modifier.padding(16.dp)) {
                    OilText(
                        text = "导出文件已生成",
                        style = OilTheme.typography.bodyStrong,
                        color = OilTheme.colors.ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    OilText(
                        text = artifact.displayName,
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkMuted,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OilButton(
                            text = "系统另存",
                            onClick = { createDocumentLauncher.launch(artifact.displayName) },
                            modifier = Modifier.weight(1f),
                        )
                        OilButton(
                            text = "分享",
                            onClick = ::shareArtifact,
                            modifier = Modifier.weight(1f),
                            variant = OilButtonVariant.Secondary,
                        )
                    }
                }
            }
        }
        OilButton(
            text = if (working) "正在导出…" else "导出并生成文件",
            onClick = ::performExport,
            modifier = Modifier.fillMaxWidth(),
            enabled = !working,
            loading = working,
        )
    }
}
