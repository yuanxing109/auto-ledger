package com.eta.autoledger.settings

import android.Manifest
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilProgressBar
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

internal data class ExportWindow(
    val startInclusive: Long,
    val endExclusive: Long,
)

internal fun exportWindow(startDate: String, endDate: String): ExportWindow? {
    val start = LedgerRepository.parseTime("$startDate 00:00")?.timeInMillis ?: return null
    val endStart = LedgerRepository.parseTime("$endDate 00:00")?.timeInMillis ?: return null
    val endExclusive = Calendar.getInstance().apply {
        timeInMillis = endStart
        add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis
    if (endExclusive <= start) return null
    return ExportWindow(start, endExclusive)
}

private enum class ExportStage(val label: String) {
    LOADING("正在读取账目"),
    BUILDING("正在生成账单文件"),
    WRITING("正在写入系统下载目录"),
}

private data class ExportUiProgress(
    val running: Boolean = false,
    val stage: ExportStage? = null,
    val current: Int = 0,
    val total: Int = 0,
    val progress: Float = 0f,
    val indeterminate: Boolean = false,
)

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
    var start by rememberSaveable { mutableStateOf(monthStart) }
    var end by rememberSaveable { mutableStateOf(today) }
    // 导出范围：先选范围自动填日期，用户仍可再手动微调
    var range by rememberSaveable { mutableStateOf(ExportRange.THIS_MONTH) }
    var format by rememberSaveable { mutableStateOf(ExportFormat.Csv) }
    val progressState = remember { MutableStateFlow(ExportUiProgress()) }
    val exportProgress by progressState.collectAsStateWithLifecycle()
    val working = exportProgress.running
    val lastBuildPercent = remember { intArrayOf(-1) }

    fun performExport() {
        if (working) return
        val targetFormat = format
        val exportStart = start
        val exportEnd = end
        val window = exportWindow(exportStart, exportEnd)
        if (window == null) {
            scope.launch { snackbar.show("开始日期必须早于结束日期") }
            return
        }
        progressState.value = ExportUiProgress(
            running = true,
            stage = ExportStage.LOADING,
            progress = 0.08f,
            indeterminate = true,
        )
        lastBuildPercent[0] = -1
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    val entries = LedgerRepository.load(context)
                        .filter { entry ->
                            val stamp = if (entry.timeMillis > 0) {
                                entry.timeMillis
                            } else {
                                LedgerRepository.parseTime(entry.time)?.timeInMillis ?: 0L
                            }
                            stamp >= window.startInclusive && stamp < window.endExclusive
                        }
                        .sortedByDescending { it.timeMillis }
                    if (entries.isEmpty()) {
                        null
                    } else {
                        progressState.value = ExportUiProgress(
                            running = true,
                            stage = ExportStage.BUILDING,
                            current = 0,
                            total = entries.size,
                            progress = 0.18f,
                        )
                        val payload = if (targetFormat == ExportFormat.Csv) {
                            val csv = CsvImporter.export(entries) { processed, total ->
                                val overall = 0.18f + 0.68f * (processed.toFloat() / total.coerceAtLeast(1))
                                val percent = (overall * 100).toInt()
                                if (percent != lastBuildPercent[0]) {
                                    lastBuildPercent[0] = percent
                                    progressState.update {
                                        it.copy(
                                            current = processed,
                                            total = total,
                                            progress = overall,
                                        )
                                    }
                                }
                            }
                            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                                csv.toByteArray(Charsets.UTF_8)
                        } else {
                            XlsxExporter.build(entries) { processed, total ->
                                val overall = 0.18f + 0.68f * (processed.toFloat() / total.coerceAtLeast(1))
                                val percent = (overall * 100).toInt()
                                if (percent != lastBuildPercent[0]) {
                                    lastBuildPercent[0] = percent
                                    progressState.update {
                                        it.copy(
                                            current = processed,
                                            total = total,
                                            progress = overall,
                                        )
                                    }
                                }
                            }
                        }
                        progressState.value = ExportUiProgress(
                            running = true,
                            stage = ExportStage.WRITING,
                            progress = 0.94f,
                            indeterminate = true,
                        )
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
                            output.write(payload)
                        }
                        entries.size
                    }
                }
                if (outcome == null) {
                    snackbar.show("该时间段没有账单")
                } else {
                    snackbar.show("文件已导出至 ${PublicExportStore.DIRECTORY_DISPLAY_PATH} 目录")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                snackbar.showLong("导出失败：${error.message ?: error.javaClass.simpleName}")
            } finally {
                progressState.value = ExportUiProgress()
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
        if (exportProgress.running) {
            OilSettingsGroup {
                Column(modifier = Modifier.padding(16.dp)) {
                    OilText(
                        text = when (exportProgress.stage) {
                            ExportStage.LOADING -> "正在读取账目"
                            ExportStage.BUILDING -> "正在生成账单文件 ${exportProgress.current} / ${exportProgress.total}"
                            ExportStage.WRITING -> "正在写入系统下载目录"
                            null -> "正在导出"
                        },
                        style = OilTheme.typography.bodyStrong,
                        color = OilTheme.colors.ink,
                    )
                    Spacer(Modifier.height(9.dp))
                    OilProgressBar(
                        progress = exportProgress.progress,
                        indeterminate = exportProgress.indeterminate,
                        modifier = Modifier.fillMaxWidth(),
                    )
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
