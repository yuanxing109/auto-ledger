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
import com.eta.autoledger.data.ImportFileFormat
import com.eta.autoledger.data.ImportFormatDetector
import com.eta.autoledger.data.ImportFormatRejectionKind
import com.eta.autoledger.data.ImportFormatRejected
import com.eta.autoledger.data.ImportLimitChecks
import com.eta.autoledger.data.ImportLimitExceeded
import com.eta.autoledger.data.ImportLimits
import com.eta.autoledger.data.ImportProgress
import com.eta.autoledger.data.ImportStage
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.XlsxImporter
import com.eta.autoledger.data.XlsxImportCorruptException
import com.eta.autoledger.data.XlsxImportResult
import java.io.ByteArrayOutputStream
import java.io.IOException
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

enum class ImportRunStage {
    READING,
    PARSING,
    DEDUP,
    AI_REVIEW,
    WRITING,
    COMMITTED,
    FAILED,
}

internal data class ImportTerminalNotice(
    val stage: ImportRunStage,
    val message: String,
)

internal class ImportCommitStateMachine {
    @Volatile
    var stage: ImportRunStage = ImportRunStage.WRITING
        private set

    @Volatile
    var cancelRequested: Boolean = false
        private set

    val isCommitted: Boolean
        get() = stage == ImportRunStage.COMMITTED

    fun requestCancel(): Boolean {
        if (isCommitted) return false
        cancelRequested = true
        return true
    }

    fun markCommitted(
        added: Int,
        merged: Int,
        skipped: Int,
        duplicateSkipped: Int = 0,
    ): ImportTerminalNotice {
        stage = ImportRunStage.COMMITTED
        cancelRequested = false
        val message = buildString {
            append("导入完成，已提交：新增 ").append(added).append(" 笔")
            if (merged > 0) append("，合并 ").append(merged).append(" 笔")
            if (skipped > 0) append("，部分跳过 ").append(skipped).append(" 笔（重复或冲突）")
            if (duplicateSkipped > 0) append("，").append(duplicateSkipped).append(" 条因重复单号跳过")
        }
        return ImportTerminalNotice(stage, message)
    }

    fun markCancelledBeforeCommit(): ImportTerminalNotice {
        check(!isCommitted) { "COMMITTED 是终态，不能改成取消" }
        stage = ImportRunStage.FAILED
        return ImportTerminalNotice(stage, "已取消导入，未提交，数据已回滚")
    }

    fun markFailed(reason: String?): ImportTerminalNotice {
        if (isCommitted) {
            return ImportTerminalNotice(stage, "导入完成，已提交")
        }
        stage = ImportRunStage.FAILED
        return ImportTerminalNotice(stage, "导入失败，未提交：${reason ?: "未知错误"}")
    }
}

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
    val runStage: ImportRunStage? = null,
    val formatNotice: String? = null,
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
    private var commitStateMachine: ImportCommitStateMachine? = null

    fun startImport(uri: Uri) {
        if (_state.value.isRunning) return
        userCancelled = false
        lastPublishedPercent = -1
        _state.value = ImportUiState(
            stage = ImportStage.READING,
            runStage = ImportRunStage.READING,
            indeterminate = true,
            isRunning = true,
        )
        importJob = viewModelScope.launch {
            try {
                importFile(uri)
            } catch (error: ImportLimitExceeded) {
                _state.update { it.copy(runStage = ImportRunStage.FAILED) }
                _messages.emit(error.message ?: "导入被拒绝：资源超出安全上限")
            } catch (error: ImportFormatRejected) {
                _state.update { it.copy(runStage = ImportRunStage.FAILED) }
                _messages.emit(error.message ?: "无法识别所选文件格式")
            } catch (error: XlsxImportCorruptException) {
                _state.update { it.copy(runStage = ImportRunStage.FAILED) }
                _messages.emit(error.message ?: "文件损坏或不是有效的 Excel 文件")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(runStage = ImportRunStage.FAILED) }
                _messages.emit("导入失败：${error.message ?: error.javaClass.simpleName}")
            } finally {
                if (userCancelled) {
                    _state.update { it.copy(runStage = ImportRunStage.FAILED) }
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
        if (commitStateMachine?.requestCancel() == false) return
        userCancelled = true
        importJob?.cancel()
    }

    fun commit() {
        val snapshot = _state.value
        val plan = snapshot.plan ?: return
        if (snapshot.isRunning) return
        val decisions = ImportDedup.decisions(plan, snapshot.globalAction, snapshot.actionOverrides)
        val summary = ImportDedup.summarize(plan, decisions)
        val stateMachine = ImportCommitStateMachine()
        commitStateMachine = stateMachine
        userCancelled = false
        lastPublishedPercent = -1
        publishProgress(ImportProgress(ImportStage.WRITING, current = 0L, total = plan.total.toLong()))
        _state.update {
            it.copy(
                isRunning = true,
                runStage = ImportRunStage.WRITING,
                writeAdded = summary.added,
                writeMerged = summary.merged,
                writeSkipped = summary.skipped,
            )
        }
        importJob = viewModelScope.launch {
            try {
                val batch = ImportDedup.prepareCommit(plan, decisions)
                val added = LedgerRepository.commitImportBatch(
                    context = getApplication(),
                    updates = batch.updates,
                    inserts = batch.inserts,
                    onCommitted = { committedAdded ->
                        val skipped = plan.skipped + summary.skipped
                        val duplicateSkipped = (summary.added - committedAdded).coerceAtLeast(0)
                        val notice = stateMachine.markCommitted(
                            added = committedAdded,
                            merged = summary.merged,
                            skipped = skipped,
                            duplicateSkipped = duplicateSkipped,
                        )
                        userCancelled = false
                        _state.update {
                            it.copy(
                                plan = null,
                                reviewOpen = false,
                                formatNotice = null,
                                runStage = notice.stage,
                                stage = null,
                                progress = 1f,
                                indeterminate = false,
                                current = committedAdded.toLong(),
                                total = committedAdded.toLong(),
                                isRunning = false,
                                writeAdded = committedAdded,
                                writeMerged = summary.merged,
                                writeSkipped = skipped + duplicateSkipped,
                            )
                        }
                        _messages.tryEmit(notice.message)
                    },
                    onProgress = { processed, total ->
                        publishProgress(
                            ImportProgress(
                                stage = ImportStage.WRITING,
                                current = processed.toLong(),
                                total = total.toLong(),
                            ),
                            cancellable = !stateMachine.isCommitted,
                        )
                    },
                )
                if (!stateMachine.isCommitted) {
                    val skipped = plan.skipped + summary.skipped
                    val duplicateSkipped = (summary.added - added).coerceAtLeast(0)
                    val notice = stateMachine.markCommitted(
                        added = added,
                        merged = summary.merged,
                        skipped = skipped,
                        duplicateSkipped = duplicateSkipped,
                    )
                    _state.update { it.copy(plan = null, reviewOpen = false, runStage = notice.stage) }
                    _messages.tryEmit(notice.message)
                }
            } catch (error: CancellationException) {
                if (!stateMachine.isCommitted) {
                    val notice = stateMachine.markCancelledBeforeCommit()
                    _state.update { it.copy(runStage = notice.stage) }
                    _messages.tryEmit(notice.message)
                    throw error
                }
            } catch (error: Exception) {
                if (!stateMachine.isCommitted) {
                    val notice = stateMachine.markFailed(error.message ?: error.javaClass.simpleName)
                    _state.update { it.copy(runStage = notice.stage) }
                    _messages.tryEmit(notice.message)
                }
            } finally {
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
                commitStateMachine = null
            }
        }
    }

    fun dismissPreview() {
        if (_state.value.isRunning) return
        _state.update { it.copy(plan = null, reviewOpen = false, formatNotice = null) }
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
        ImportLimitChecks.requireSourceFileSize(metadata.size)
        _state.update { it.copy(fileName = metadata.name) }
        val bytes = readBytes(uri, metadata.size)
        val detection = ImportFormatDetector.detect(bytes, metadata.name)
        _state.update { it.copy(formatNotice = detection.notice) }
        publishProgress(
            ImportProgress(
                stage = ImportStage.PARSING,
                current = 0L,
                total = null,
                indeterminate = true,
            ),
        )
        val entries = when (detection.format) {
            ImportFileFormat.XLSX -> when (
                val result = XlsxImporter.parseBytes(bytes) { processed, total ->
                    publishProgress(ImportProgress(ImportStage.PARSING, processed.toLong(), total.toLong()))
                }
            ) {
                XlsxImportResult.EmptyFile -> throw ImportFormatRejected(
                    ImportFormatRejectionKind.EMPTY_FILE,
                    "无法导入：文件为空",
                )
                is XlsxImportResult.Corrupt -> throw XlsxImportCorruptException(result.cause)
                is XlsxImportResult.Success -> result.result.entries
            }
            ImportFileFormat.CSV,
            ImportFileFormat.CSV_UTF16_LE,
            ImportFileFormat.CSV_UTF16_BE,
            -> CsvImporter.parse(CsvImporter.decode(bytes)) { processed, total ->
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
                ?.coerceAtMost(ImportLimits.MAX_INITIAL_READ_CAPACITY_BYTES)
                ?.toInt()
                ?: ImportLimits.FILE_READ_BUFFER_BYTES
            val output = ByteArrayOutputStream(initialCapacity)
            val buffer = ByteArray(ImportLimits.FILE_READ_BUFFER_BYTES)
            var read = 0L
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                read = ImportLimitChecks.saturatedAdd(read, count.toLong())
                ImportLimitChecks.requireReadBytes(read)
                output.write(buffer, 0, count)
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

    private fun publishProgress(progress: ImportProgress, cancellable: Boolean = true) {
        // 解析器是同步 CPU 循环，通过每次进度回调顺带检查 Job，用户取消后能尽快退出。
        if (cancellable) importJob?.ensureActive()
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
            val committed = it.runStage == ImportRunStage.COMMITTED
            it.copy(
                stage = if (committed) it.stage else progress.stage,
                runStage = if (committed) ImportRunStage.COMMITTED else progress.stage.toRunStage(),
                progress = overall,
                indeterminate = progress.indeterminate,
                current = progress.current,
                total = progress.total,
            )
        }
    }

    private fun ImportStage.toRunStage(): ImportRunStage = when (this) {
        ImportStage.READING -> ImportRunStage.READING
        ImportStage.PARSING -> ImportRunStage.PARSING
        ImportStage.CHECKING_DUPLICATES -> ImportRunStage.DEDUP
        ImportStage.AI_REVIEW -> ImportRunStage.AI_REVIEW
        ImportStage.WRITING -> ImportRunStage.WRITING
    }

    private data class ImportFileMetadata(
        val name: String,
        val size: Long?,
        val mime: String,
    )
}
