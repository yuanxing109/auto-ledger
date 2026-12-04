package com.eta.autoledger.settings

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eta.autoledger.data.CsvImporter
import com.eta.autoledger.data.ExportArtifact
import com.eta.autoledger.data.ExportFileStore
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.XlsxExporter
import com.eta.autoledger.util.AppDateFormats
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ExportFormat(
    val label: String,
    val hint: String,
    val extension: String,
    val mime: String,
) {
    Csv("CSV", "体积小，表格软件直接打开", "csv", "text/csv"),
    Xlsx("XLSX", "带列宽，Excel / WPS 原生格式", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
}

internal enum class ExportRange(val label: String) {
    ALL("全部"),
    THIS_MONTH("本月"),
    THIS_YEAR("本年"),
    CUSTOM("自定义"),
    ;

    fun bounds(now: Calendar = Calendar.getInstance()): Pair<String, String> = when (this) {
        ALL -> "1970-01-01" to AppDateFormats.format(now, AppDateFormats.date)
        THIS_MONTH -> {
            val start = (now.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
            AppDateFormats.format(start, AppDateFormats.date) to AppDateFormats.format(now, AppDateFormats.date)
        }
        THIS_YEAR -> {
            val start = (now.clone() as Calendar).apply {
                set(Calendar.MONTH, Calendar.JANUARY)
                set(Calendar.DAY_OF_MONTH, 1)
            }
            AppDateFormats.format(start, AppDateFormats.date) to AppDateFormats.format(now, AppDateFormats.date)
        }
        CUSTOM -> "" to ""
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

enum class ExportStage {
    LOADING,
    BUILDING,
    WRITING,
}

data class ExportUiState(
    val running: Boolean = false,
    val stage: ExportStage? = null,
    val current: Int = 0,
    val total: Int = 0,
    val progress: Float = 0f,
    val indeterminate: Boolean = false,
    val artifact: ExportArtifact? = null,
)

internal class ExportStartGate {
    private val active = AtomicBoolean(false)

    fun tryStart(): Boolean = active.compareAndSet(false, true)

    fun finish() {
        active.set(false)
    }
}

class ExportViewModel(application: Application) : AndroidViewModel(application) {
    private val gate = ExportStartGate()
    private val _state = MutableStateFlow(ExportUiState())
    val state = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private var exportJob: Job? = null
    private var lastPublishedPercent = -1

    fun startExport(startDate: String, endDate: String, format: ExportFormat): Boolean {
        val window = exportWindow(startDate, endDate)
        if (window == null) {
            _messages.tryEmit("开始日期必须早于结束日期")
            return false
        }
        if (!gate.tryStart()) return false
        ExportFileStore.delete(_state.value.artifact)
        lastPublishedPercent = -1
        _state.value = ExportUiState(
            running = true,
            stage = ExportStage.LOADING,
            indeterminate = true,
            progress = 0.08f,
        )
        exportJob = viewModelScope.launch {
            try {
                val artifact = withContext(Dispatchers.IO) {
                    exportToCache(window, format)
                }
                if (artifact == null) {
                    _messages.emit("该时间段没有账单")
                } else {
                    _state.update { it.copy(artifact = artifact, progress = 1f, indeterminate = false) }
                    _messages.emit("导出完成，可另存或分享")
                }
            } catch (error: CancellationException) {
                _messages.tryEmit("已取消导出")
            } catch (error: Exception) {
                _messages.emit("导出失败：${error.message ?: error.javaClass.simpleName}")
            } finally {
                gate.finish()
                exportJob = null
                _state.update {
                    it.copy(
                        running = false,
                        stage = null,
                        current = 0,
                        total = 0,
                        progress = 0f,
                        indeterminate = false,
                    )
                }
            }
        }
        return true
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    fun saveAs(target: Uri) {
        val artifact = _state.value.artifact ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ExportFileStore.copyTo(getApplication(), artifact, target)
                }
                _messages.emit("文件已另存")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _messages.emit("另存失败：${error.message ?: error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun exportToCache(window: ExportWindow, format: ExportFormat): ExportArtifact? {
        val context = getApplication<Application>()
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
        if (entries.isEmpty()) return null
        _state.value = ExportUiState(running = true, stage = ExportStage.BUILDING, total = entries.size, progress = 0.18f)
        val coroutineContext = currentCoroutineContext()
        fun checkCancellation(processed: Int) {
            if (processed % EXPORT_CANCEL_CHECK_ROWS == 0 || processed == entries.size) {
                coroutineContext.ensureActive()
            }
        }
        val payload = if (format == ExportFormat.Csv) {
            val csv = CsvImporter.export(entries) { processed, total ->
                checkCancellation(processed)
                publishBuildProgress(processed, total)
            }
            byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
                csv.toByteArray(Charsets.UTF_8)
        } else {
            XlsxExporter.build(entries) { processed, total ->
                checkCancellation(processed)
                publishBuildProgress(processed, total)
            }
        }
        coroutineContext.ensureActive()
        _state.update { it.copy(stage = ExportStage.WRITING, progress = 0.94f, indeterminate = true) }
        val fileStamp = AppDateFormats.format(System.currentTimeMillis(), AppDateFormats.fileStamp)
        return ExportFileStore.create(
            context = context,
            baseName = "账单_$fileStamp",
            extension = format.extension,
            mimeType = format.mime,
        ) { output ->
            var offset = 0
            while (offset < payload.size) {
                coroutineContext.ensureActive()
                val count = minOf(EXPORT_WRITE_BUFFER_BYTES, payload.size - offset)
                output.write(payload, offset, count)
                offset += count
            }
        }
    }

    private fun publishBuildProgress(processed: Int, total: Int) {
        val overall = 0.18f + 0.68f * (processed.toFloat() / total.coerceAtLeast(1))
        val percent = (overall * 100).toInt()
        if (percent == lastPublishedPercent) return
        lastPublishedPercent = percent
        _state.update {
            it.copy(
                stage = ExportStage.BUILDING,
                current = processed,
                total = total,
                progress = overall,
                indeterminate = false,
            )
        }
    }

    override fun onCleared() {
        exportJob?.cancel()
        super.onCleared()
    }

    private companion object {
        const val EXPORT_CANCEL_CHECK_ROWS = 256
        const val EXPORT_WRITE_BUFFER_BYTES = 64 * 1024
    }
}
