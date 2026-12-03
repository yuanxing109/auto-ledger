package com.eta.autoledger.data

import android.content.Context
import androidx.room.withTransaction
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.widget.LedgerWidgetProvider
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WebDAV 多设备双向同步。
 *
 * 同步以 Cloud 为共享快照，本地和远端先下载、再做逐行 last-write-wins 合并，
 * 最后用 ETag 条件上传。ETag 冲突表示其他设备在我们合并期间写入，必须重新下载重试，
 * 不能直接覆盖。所有本地写入与同步合并共用 [LedgerSyncGate]。
 */
object WebDavSyncManager {

    const val FILE_DATA = "autoledger-data.json"
    const val FILE_LEGACY = "autoledger-backup.json"
    const val TOMBSTONE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
    private const val MAX_SYNC_ATTEMPTS = 3

    enum class Stage(val label: String, val progress: Float) {
        CHECK_DIRECTORY("正在检查云目录…", 0.15f),
        DOWNLOAD("正在下载云端数据…", 0.35f),
        MERGE("正在合并本地与云端变化…", 0.62f),
        UPLOAD("正在上传合并结果…", 0.84f),
        PURGE("正在清理过期删除记录…", 0.95f),
        DONE("同步完成", 1f),
    }

    data class SyncStats(
        val uploadedChanges: Int = 0,
        val downloadedChanges: Int = 0,
        val localOverwritten: Int = 0,
        val purgedTombstones: Int = 0,
    )

    data class Result(
        val ok: Boolean,
        val message: String,
        val stats: SyncStats? = null,
    )

    internal data class SnapshotMerge(
        val entries: List<LedgerEntry>,
        val stats: SyncStats,
    )

    private data class RemoteSnapshot(
        val bytes: ByteArray?,
        val etag: String?,
        val createOnly: Boolean,
    )

    suspend fun sync(
        context: Context,
        prefs: AppPrefs,
        onStage: (Stage) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val target = WebDavClient.target(prefs)
            ?: return@withContext fail(prefs, "请先填写 WebDAV 地址、账号与应用密码", onStage)
        var lastError: Throwable? = null
        for (attempt in 0 until MAX_SYNC_ATTEMPTS) {
            try {
                onStage(Stage.CHECK_DIRECTORY)
                WebDavClient.ensureDir(target)

                onStage(Stage.DOWNLOAD)
                val remote = downloadRemoteSnapshot(target)
                val remoteEntries = remote.bytes?.let(BackupCodec::decode).orEmpty()

                onStage(Stage.MERGE)
                val stats = LedgerSyncGate.withWriteLock {
                    val appDb = LedgerDatabase.get(context)
                    val dao = appDb.ledgerDao()
                    val now = System.currentTimeMillis()
                    val cutoff = now - TOMBSTONE_RETENTION_MS
                    val merge = appDb.withTransaction {
                        val localBefore = ensureStableIdentity(dao, dao.getAllIncludingDeleted(), now)
                        val result = mergeSnapshots(local = localBefore, remote = remoteEntries)
                        applyMergedSnapshot(dao, localBefore, result.entries)
                        // 合并后重新校验转账对，并从数据库取最终快照；否则云端半对转账会长期隐藏统计。
                        val releasedPairs = dao.releaseInvalidTransferPairs()
                        val finalEntries = dao.getAllIncludingDeleted()
                        result.copy(
                            entries = finalEntries,
                            stats = result.stats.copy(
                                uploadedChanges = result.stats.uploadedChanges + releasedPairs,
                            ),
                        )
                    }

                    onStage(Stage.UPLOAD)
                    if (!remote.createOnly && remote.etag.isNullOrBlank()) {
                        throw IOException("WebDAV 服务器未返回 ETag，无法安全进行多设备合并写入")
                    }
                    val snapshot = merge.entries.filterNot { it.isDeleted && it.updatedAt < cutoff }
                    WebDavClient.uploadConditional(
                        target = target,
                        name = FILE_DATA,
                        bytes = BackupCodec.encode(snapshot, exportedAt = now),
                        etag = remote.etag,
                        createOnly = remote.createOnly,
                    )

                    onStage(Stage.PURGE)
                    val purged = dao.purgeDeletedBefore(cutoff)
                    if (merge.stats.downloadedChanges > 0 || purged > 0) {
                        LedgerWidgetProvider.requestUpdate(context)
                    }
                    merge.stats.copy(purgedTombstones = purged)
                }

                prefs.davLastAt = System.currentTimeMillis()
                val message = successMessage(stats)
                prefs.davLastResult = "成功 · $message"
                onStage(Stage.DONE)
                return@withContext Result(true, message, stats)
            } catch (error: CancellationException) {
                throw error
            } catch (error: WebDavClient.PreconditionFailedException) {
                lastError = error
            } catch (error: Exception) {
                lastError = error
                break
            }
        }
        fail(prefs, lastError?.message ?: "同步失败", onStage, lastError?.javaClass?.simpleName)
    }

    /** 旧功能：以本地快照覆盖云端，不下载也不合并。 */
    suspend fun uploadOnly(
        context: Context,
        prefs: AppPrefs,
        onStage: (Stage) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val target = WebDavClient.target(prefs)
            ?: return@withContext fail(prefs, "请先填写 WebDAV 地址、账号与应用密码", onStage)
        try {
            onStage(Stage.CHECK_DIRECTORY)
            WebDavClient.ensureDir(target)
            val stats = LedgerSyncGate.withWriteLock {
                val dao = LedgerDatabase.get(context).ledgerDao()
                val now = System.currentTimeMillis()
                val cutoff = now - TOMBSTONE_RETENTION_MS
                val snapshot = dao.getAllIncludingDeleted()
                    .filterNot { it.isDeleted && it.updatedAt < cutoff }
                onStage(Stage.UPLOAD)
                WebDavClient.upload(
                    target,
                    FILE_DATA,
                    BackupCodec.encode(snapshot, exportedAt = now),
                )
                SyncStats(uploadedChanges = snapshot.size)
            }
            prefs.davLastAt = System.currentTimeMillis()
            val message = "已上传 ${stats.uploadedChanges} 条本地数据"
            prefs.davLastResult = "成功 · $message"
            onStage(Stage.DONE)
            Result(true, message, stats)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(prefs, error.message ?: error.javaClass.simpleName, onStage, error.javaClass.simpleName)
        }
    }

    private fun downloadRemoteSnapshot(target: WebDavClient.Target): RemoteSnapshot {
        val current = WebDavClient.downloadWithMetadata(target, FILE_DATA)
        if (current != null) {
            return RemoteSnapshot(current.bytes, current.etag, createOnly = false)
        }
        val legacy = WebDavClient.downloadWithMetadata(target, FILE_LEGACY)
        return RemoteSnapshot(legacy?.bytes, legacy?.etag, createOnly = true)
    }

    private suspend fun ensureStableIdentity(
        dao: LedgerDao,
        rows: List<LedgerEntry>,
        now: Long,
    ): List<LedgerEntry> = rows.map { row ->
        if (!row.externalId.isNullOrBlank()) {
            row
        } else {
            row.copy(
                externalId = "local-${UUID.randomUUID()}",
                updatedAt = row.updatedAt.takeIf { it > 0L } ?: now,
            ).also { dao.update(it) }
        }
    }

    private suspend fun applyMergedSnapshot(
        dao: LedgerDao,
        local: List<LedgerEntry>,
        merged: List<LedgerEntry>,
    ) {
        val localByKey = local.associateBy(::syncKey)
        val missing = mutableListOf<LedgerEntry>()
        merged.forEach { row ->
            val key = syncKey(row)
            val existing = localByKey[key]
            if (existing == null) {
                missing += row.copy(
                    id = 0L,
                    externalId = row.externalId?.takeIf(String::isNotBlank) ?: key,
                    updatedAt = row.updatedAt.coerceAtLeast(0L),
                )
            } else if (!sameRecord(existing, row)) {
                dao.update(
                    row.copy(
                        id = existing.id,
                        externalId = existing.externalId?.takeIf(String::isNotBlank) ?: key,
                    ),
                )
            }
        }
        if (missing.isNotEmpty()) dao.insertAll(missing)
    }

    /** 纯函数合并核心，单测可以直接验证并集、时间和删除墓碑优先级。 */
    internal fun mergeSnapshots(
        local: List<LedgerEntry>,
        remote: List<LedgerEntry>,
    ): SnapshotMerge {
        val merged = LinkedHashMap<String, LedgerEntry>()
        var uploaded = 0
        var downloaded = 0
        var overwritten = 0

        local.forEach { row ->
            val key = syncKey(row)
            merged[key] = row.withSyncKey(key)
        }
        val remoteKeys = HashSet<String>()

        remote.forEach { incoming ->
            val key = syncKey(incoming)
            remoteKeys += key
            val normalizedRemote = incoming.withSyncKey(key)
            val localRow = merged[key]
            if (localRow == null) {
                merged[key] = normalizedRemote
                downloaded++
                return@forEach
            }
            if (sameRecord(localRow, normalizedRemote)) return@forEach
            if (remoteWins(localRow, normalizedRemote)) {
                merged[key] = normalizedRemote.copy(id = localRow.id)
                downloaded++
                overwritten++
            } else {
                uploaded++
            }
        }
        uploaded += merged.keys.count { it !in remoteKeys }

        return SnapshotMerge(
            entries = merged.values.toList(),
            stats = SyncStats(
                uploadedChanges = uploaded,
                downloadedChanges = downloaded,
                localOverwritten = overwritten,
            ),
        )
    }

    private fun remoteWins(local: LedgerEntry, remote: LedgerEntry): Boolean {
        if (remote.updatedAt != local.updatedAt) return remote.updatedAt > local.updatedAt
        if (remote.isDeleted != local.isDeleted) return remote.isDeleted
        return contentFingerprint(remote) > contentFingerprint(local)
    }

    private fun sameRecord(first: LedgerEntry, second: LedgerEntry): Boolean =
        first.updatedAt == second.updatedAt && contentFingerprint(first) == contentFingerprint(second)

    private fun LedgerEntry.withSyncKey(key: String): LedgerEntry =
        if (externalId.isNullOrBlank()) copy(externalId = key) else this

    internal fun syncKey(entry: LedgerEntry): String =
        entry.externalId?.trim()?.takeIf(String::isNotBlank)
            ?: if (entry.id > 0L) "id:${entry.id}" else "content:${contentFingerprint(entry)}"

    private fun contentFingerprint(entry: LedgerEntry): String = listOf(
        entry.amount.toString(),
        entry.type,
        entry.category,
        entry.subCategory.orEmpty(),
        entry.time,
        entry.timeMillis.toString(),
        entry.note,
        entry.source,
        NoteOrigin.normalize(entry.noteOrigin),
        entry.isRecurring.toString(),
        entry.recurringRule.orEmpty(),
        entry.isTransfer.toString(),
        entry.transferPairId.orEmpty(),
        entry.isDeleted.toString(),
    ).joinToString("\u001f")

    private fun successMessage(stats: SyncStats): String = buildString {
        append("同步完成：上传 ")
        append(stats.uploadedChanges)
        append(" 条，下载 ")
        append(stats.downloadedChanges)
        append(" 条，本地覆盖 ")
        append(stats.localOverwritten)
        append(" 条")
        if (stats.purgedTombstones > 0) {
            append("，清理 ")
            append(stats.purgedTombstones)
            append(" 条过期删除记录")
        }
    }

    private fun fail(
        prefs: AppPrefs,
        message: String,
        onStage: (Stage) -> Unit,
        cause: String? = null,
    ): Result {
        val detail = if (cause.isNullOrBlank()) message else "$message（$cause）"
        prefs.davLastResult = "失败 · $detail"
        return Result(false, detail)
    }
}
