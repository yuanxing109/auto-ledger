package com.eta.autoledger.settings

import android.Manifest
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.window.LocalSnackbar
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import com.eta.autoledger.data.CsvImporter
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.PublicExportStore
import com.eta.autoledger.data.XlsxExporter

internal enum class ExportFormat(
    val label: String,
    val hint: String,
    val extension: String,
    val mime: String,
) {
    Csv("CSV", "体积小，表格软件直接打开", "csv", "text/csv"),
    Xlsx("XLSX", "带列宽，Excel / WPS 原生格式", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
}

/**
 * 导出范围预设。
 *
 * 「本月 / 本年」按自然月/自然年算，不跟随预算起始日——
 * 导出是为了拿到原始数据去别处分析，用通用口径比用个人预算周期更好理解。
 */
internal enum class ExportRange(val label: String) {
    ALL("全部"),
    THIS_MONTH("本月"),
    THIS_YEAR("本年"),
    CUSTOM("自定义"),
    ;

    /** 返回该范围的 [开始日期, 结束日期]，格式 yyyy-MM-dd。CUSTOM 保留调用方当前值。 */
    fun bounds(now: Calendar = Calendar.getInstance()): Pair<String, String> {
        return when (this) {
            ALL -> "1970-01-01" to AppDateFormats.format(now, AppDateFormats.date)
            THIS_MONTH -> {
                val s = (now.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
                AppDateFormats.format(s, AppDateFormats.date) to AppDateFormats.format(now, AppDateFormats.date)
            }
            THIS_YEAR -> {
                val s = (now.clone() as Calendar).apply {
                    set(Calendar.MONTH, Calendar.JANUARY); set(Calendar.DAY_OF_MONTH, 1)
                }
                AppDateFormats.format(s, AppDateFormats.date) to AppDateFormats.format(now, AppDateFormats.date)
            }
            CUSTOM -> "" to ""
        }
    }
}

@Composable
internal fun ExportPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val monthStart = remember {
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        AppDateFormats.format(cal, AppDateFormats.date)
    }
    val today = remember { AppDateFormats.format(System.currentTimeMillis(), AppDateFormats.date) }
    var start by remember { mutableStateOf(monthStart) }
    var end by remember { mutableStateOf(today) }
    // 导出范围：先选范围自动填日期，用户仍可再手动微调
    var range by remember { mutableStateOf(ExportRange.THIS_MONTH) }
    var format by remember { mutableStateOf(ExportFormat.Csv) }
    var working by remember { mutableStateOf(false) }

    fun performExport() {
        if (working) return
        val targetFormat = format
        val exportStart = start
        val exportEnd = end
        working = true
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching<Int?> {
                    val from = LedgerRepository.parseTime("$exportStart 00:00")?.timeInMillis ?: 0L
                    val to = LedgerRepository.parseTime("$exportEnd 23:59")?.timeInMillis ?: Long.MAX_VALUE
                    val entries = LedgerRepository.load(context)
                        .filter { entry ->
                            val stamp = if (entry.timeMillis > 0) {
                                entry.timeMillis
                            } else {
                                LedgerRepository.parseTime(entry.time)?.timeInMillis ?: 0L
                            }
                            stamp in from..to
                        }
                        .sortedByDescending { it.timeMillis }
                    if (entries.isEmpty()) {
                        null
                    } else {
                        val fileStamp = AppDateFormats.format(
                            System.currentTimeMillis(),
                            AppDateFormats.fileStamp,
                        )
                        PublicExportStore.save(
                            context = context,
                            baseName = "账单_$fileStamp",
                            extension = targetFormat.extension,
                            mimeType = targetFormat.mime,
                        ) { output ->
                            if (targetFormat == ExportFormat.Csv) {
                                output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                                output.write(CsvImporter.export(entries).toByteArray(Charsets.UTF_8))
                            } else {
                                output.write(XlsxExporter.build(entries))
                            }
                        }
                        entries.size
                    }
                }
            }
            working = false
            outcome.onSuccess { count ->
                if (count == null) {
                    snackbar.show("该时间段没有账单")
                } else {
                    snackbar.show("文件已导出至 ${PublicExportStore.DIRECTORY_DISPLAY_PATH} 目录")
                }
            }.onFailure { error ->
                snackbar.showLong("导出失败：${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            performExport()
        } else {
            scope.launch { snackbar.show("未授予存储权限，无法写入系统下载目录") }
        }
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
            OilSettingsRow(title = "开始时间", summary = start.ifEmpty { "请选择" }, onClick = { pickDate { start = it } })
            OilSettingsDivider()
            OilSettingsRow(title = "结束时间", summary = end.ifEmpty { "请选择" }, onClick = { pickDate { end = it } })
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
        OilButton(
            text = if (working) "正在导出…" else "导出",
            onClick = {
                if (start.isEmpty() || end.isEmpty()) {
                    scope.launch { snackbar.show("请先选择开始时间和结束时间") }
                    return@OilButton
                }
                val needsLegacyPermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                if (needsLegacyPermission) {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    performExport()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !working,
            loading = working,
        )
    }
}
