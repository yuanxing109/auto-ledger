package com.eta.autoledger.settings

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eta.autoledger.data.CsvImporter
import com.eta.autoledger.data.ImportDedup
import com.eta.autoledger.data.ImportProgress
import com.eta.autoledger.data.ImportStage
import com.eta.autoledger.data.XlsxImporter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImportUiState(
    val fileName: String = "",
    val plan: ImportDedup.Plan? = null,
    val stage: ImportStage? = null,
    val progress: Float = 0f,
    val indeterminate: Boolean = false,
    val current: Long = 0L,
    val total: Long? = null,
    val isRunning: Boolean = false,
    val globalAction: ImportDedup.Action = ImportDedup.Action.SKIP,
    val actionOverrides: Map<Int, ImportDedup.Action> = emptyMap(),
    val reviewOpen: Boolean = false,
    val writeAdded: Int = 0,
    val writeMerged: Int = 0,
    val writeSkipped: Int = 0,
)

/**
 * 导入流程的唯一状态所有者。
 *
 * 解析、预览选择、审核列表滚动位置和写库进度都放在 ViewModel 中，配置变化不会取消正在执行的协程，
 * 也不会让用户刚刚整理的 1970 条审核结果消失。
 */
class ImportViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(ImportUiState())
    val state = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    var suspectListState by mutableStateOf(LazyListState())
        private set

    private var importJob: Job? = null
    private var lastPublishedPercent = -1
    private var userCancelled = false

    fun startImport(uri: Uri) {
        if (_state.value.isRunning) return
        userCancelled = false
        lastPublishedPercent = -1
        _state.value = ImportUiState(
            stage = ImportStage.READING,
            indeterminate = true,
            isRunning = true,
        )
        importJob = viewModelScope.launch {
            try {
                importFile(uri)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _messages.emit("导入失败：${error.message ?: error.javaClass.simpleName}")
            } finally {
                if (userCancelled) {
                    _messages.tryEmit("已取消导入")
                    userCancelled = false
                }
                _state.update {
                    it.copy(
                        stage = null,
                        progress = 0f,
                        indeterminate = false,
                        current = 0L,
                        total = null,
                        isRunning = false,
                    )
                }
                importJob = null
            }
        }
    }

    fun cancelImport() {
        if (!_state.value.isRunning) return
        userCancelled = true
        importJob?.cancel()
    }

    fun commit() {
        val snapshot = _state.value
        val plan = snapshot.plan ?: return
        if (snapshot.isRunning) return
        val decisions = ImportDedup.decisions(plan, snapshot.globalAction, snapshot.actionOverrides)
        val summary = ImportDedup.summarize(plan, decisions)
        userCancelled = false
        lastPublishedPercent = -1
        publishProgress(ImportProgress(ImportStage.WRITING, current = 0L, total = plan.total.toLong()))
        _state.update {
            it.copy(
                isRunning = true,
                writeAdded = summary.added,
                writeMerged = summary.merged,
                writeSkipped = summary.skipped,
            )
        }
        importJob = viewModelScope.launch {
            try {
                val result = ImportDedup.commit(
                    context = getApplication(),
                    plan = plan,
                    decisions = decisions,
                    onWriteProgress = { processed, total ->
                        publishProgress(
                            ImportProgress(
                                stage = ImportStage.WRITING,
                                current = processed.toLong(),
                                total = total.toLong(),
                            ),
                        )
                    },
                )
                _state.update { it.copy(plan = null, reviewOpen = false) }
                val extra = buildString {
                    if (result.merged > 0) append("，合并 ").append(result.merged).append(" 笔")
                    if (result.skipped > 0) append("，跳过 ").append(result.skipped).append(" 笔")
                }
                _messages.emit("导入完成：新增 ${result.added} 笔$extra")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 写入使用单一 Room 事务，失败时数据库自动回滚；保留当前 plan 供用户重试。
                _messages.emit("写入失败，预览已保留：${error.message ?: error.javaClass.simpleName}")
            } finally {
                if (userCancelled) {
                    _messages.tryEmit("已取消写入，数据已回滚")
                    userCancelled = false
                }
                _state.update {
                    it.copy(
                        stage = null,
                        progress = 0f,
                        indeterminate = false,
                        current = 0L,
                        total = null,
                        isRunning = false,
                    )
                }
                importJob = null
            }
        }
    }

    fun dismissPreview() {
        if (_state.value.isRunning) return
        _state.update { it.copy(plan = null, reviewOpen = false) }
    }

    fun openReview() {
        if (_state.value.isRunning) return
        _state.update { it.copy(reviewOpen = true) }
    }

    fun closeReview() {
        if (_state.value.isRunning) return
        _state.update { it.copy(reviewOpen = false) }
    }

    fun setGlobalAction(action: ImportDedup.Action) {
        if (_state.value.isRunning) return
        // 更换全局策略时清空单项覆盖，避免旧的手工修改继续影响新策略。
        _state.update { it.copy(globalAction = action, actionOverrides = emptyMap()) }
    }

    fun overrideAction(index: Int, action: ImportDedup.Action) {
        if (_state.value.isRunning) return
        _state.update { it.copy(actionOverrides = it.actionOverrides + (index to action)) }
    }

    private suspend fun importFile(uri: Uri) = withContext(Dispatchers.IO) {
        val metadata = readMetadata(uri)
        _state.update { it.copy(fileName = metadata.name) }
        val bytes = readBytes(uri, metadata.size)
        publishProgress(
            ImportProgress(
                stage = ImportStage.PARSING,
                current = 0L,
                total = null,
                indeterminate = true,
            ),
        )
        val entries = if (
            metadata.name.lowercase(Locale.ROOT).endsWith(".xlsx") ||
            metadata.mime.contains("spreadsheetml")
        ) {
            XlsxImporter.parseBytes(bytes) { processed, total ->
                publishProgress(ImportProgress(ImportStage.PARSING, processed.toLong(), total.toLong()))
            }
        } else {
            CsvImporter.parse(CsvImporter.decode(bytes)) { processed, total ->
                publishProgress(ImportProgress(ImportStage.PARSING, processed.toLong(), total.toLong()))
            }
        }
        val plan = ImportDedup.plan(
            context = getApplication(),
            incoming = entries,
            aiCheck = true,
            onCheckProgress = { processed, total ->
                publishProgress(ImportProgress(ImportStage.CHECKING_DUPLICATES, processed.toLong(), total.toLong()))
            },
            onAiProgress = { processed, total ->
                publishProgress(ImportProgress(ImportStage.AI_REVIEW, processed.toLong(), total.toLong()))
            },
        )
        if (plan.isEmpty) {
            _messages.emit("这个文件里没有解析到账目，确认导出的是账单明细吗？")
            return@withContext
        }
        withContext(Dispatchers.Main.immediate) {
            suspectListState = LazyListState()
        }
        _state.update {
            it.copy(
                plan = plan,
                globalAction = ImportDedup.Action.SKIP,
                actionOverrides = emptyMap(),
                reviewOpen = false,
                progress = 1f,
                indeterminate = false,
            )
        }
    }

    private fun readMetadata(uri: Uri): ImportFileMetadata {
        val resolver = getApplication<Application>().contentResolver
        var displayName = uri.lastPathSegment.orEmpty().substringAfterLast('/')
        var size: Long? = null
        resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) displayName = cursor.getString(nameIndex).orEmpty()
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        if (displayName.isBlank()) throw IOException("无法读取所选文件名")
        return ImportFileMetadata(
            name = displayName,
            size = size?.takeIf { it > 0L },
            mime = resolver.getType(uri).orEmpty(),
        )
    }

    private suspend fun readBytes(uri: Uri, expectedSize: Long?): ByteArray = withContext(Dispatchers.IO) {
        val input = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取所选文件")
        input.use { stream ->
            val initialCapacity = expectedSize
                ?.coerceAtMost(1024L * 1024L)
                ?.toInt()
                ?: 64 * 1024
            val output = ByteArrayOutputStream(initialCapacity)
            val buffer = ByteArray(64 * 1024)
            var read = 0L
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                output.write(buffer, 0, count)
                read += count
                publishProgress(
                    ImportProgress(
                        stage = ImportStage.READING,
                        current = read,
                        total = expectedSize,
                        indeterminate = expectedSize == null,
                    ),
                )
            }
            output.toByteArray()
        }
    }

    private fun publishProgress(progress: ImportProgress) {
        // 解析器是同步 CPU 循环，通过每次进度回调顺带检查 Job，用户取消后能尽快退出。
        importJob?.ensureActive()
        val range = when (progress.stage) {
            ImportStage.READING -> 0f to 0.12f
            ImportStage.PARSING -> 0.12f to 0.52f
            ImportStage.CHECKING_DUPLICATES -> 0.52f to 0.84f
            ImportStage.AI_REVIEW -> 0.84f to 0.94f
            ImportStage.WRITING -> 0.94f to 1f
        }
        val relative = progress.total
            ?.takeIf { it > 0L }
            ?.let { progress.current.toFloat() / it.toFloat() }
            ?.coerceIn(0f, 1f)
            ?: 0f
        val overall = (range.first + (range.second - range.first) * relative).coerceIn(0f, 1f)
        val percent = (overall * 100).toInt()
        val current = _state.value
        if (
            current.stage == progress.stage &&
            current.indeterminate == progress.indeterminate &&
            percent == lastPublishedPercent
        ) return
        if (current.stage != progress.stage || current.indeterminate != progress.indeterminate) {
            lastPublishedPercent = -1
        }
        if (percent == lastPublishedPercent && current.stage == progress.stage) return
        lastPublishedPercent = percent
        _state.update {
            it.copy(
                stage = progress.stage,
                progress = overall,
                indeterminate = progress.indeterminate,
                current = progress.current,
                total = progress.total,
            )
        }
    }

    private data class ImportFileMetadata(
        val name: String,
        val size: Long?,
        val mime: String,
    )
}
