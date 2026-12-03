package com.eta.autoledger.data

import android.content.Context
import androidx.room.withTransaction
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.util.AppDateFormats
import com.eta.autoledger.widget.LedgerWidgetProvider
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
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

    const val FILE_SYNC = "autoledger-sync.json"
    const val FILE_LEGACY_DATA = "autoledger-data.json"
    const val FILE_LEGACY_BACKUP = "autoledger-backup.json"
    const val BACKUP_DIRECTORY = "backups"
    const val MAX_BACKUP_COUNT = 30
    const val TOMBSTONE_RETENTION_MS = 30L * 24 * 60 * 60 * 1000
    const val MAX_CLOUD_DELETED_RATIO = 0.20
    const val MIN_SIZE_RATIO = 0.50
    private const val MAX_SYNC_ATTEMPTS = 3
    private const val MAX_BACKUP_NAME_ATTEMPTS = 100
    private const val SAFETY_WARNING =
        "云端数据存在大量删除或缺失，可能为误操作，已阻止覆盖。请前往备份页面手动恢复或手动确认强制覆盖。"
    private val backupNamePattern = Regex("^autoledger-backup-(\\d{8}-\\d{6})(?:-(\\d+))?\\.json$")
    private val backupTokenFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

    enum class Stage(val label: String, val progress: Float) {
        CHECK_DIRECTORY("正在检查云目录…", 0.10f),
        DOWNLOAD("正在下载同步数据…", 0.25f),
        SAFETY_CHECK("正在检查云端数据安全…", 0.40f),
        MERGE("正在合并本地与云端变化…", 0.55f),
        UPLOAD("正在上传同步结果…", 0.78f),
        PURGE("正在清理过期删除记录…", 0.92f),
        BACKUP_UPLOAD("正在创建历史备份快照…", 0.65f),
        BACKUP_CLEANUP("正在清理旧备份…", 0.92f),
        BACKUP_LIST("正在读取历史备份列表…", 0.40f),
        RESTORE_DOWNLOAD("正在下载历史备份…", 0.35f),
        RESTORE_APPLY("正在恢复本地数据…", 0.78f),
        DONE("操作完成", 1f),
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
        val safetyTrip: SafetyTrip? = null,
    )

    data class SafetyTrip(
        val remoteCount: Int,
        val localCount: Int,
        val deletedCount: Int,
        val reasons: List<String>,
    ) {
        val message: String get() = SAFETY_WARNING + "\n" + reasons.joinToString("；")
    }

    class SafetyTripException(val safetyTrip: SafetyTrip) : IOException(safetyTrip.message)

    data class BackupFile(
        val name: String,
        val createdAt: Long,
        val sequence: Int,
    )

    internal data class SnapshotMerge(
        val entries: List<LedgerEntry>,
        val stats: SyncStats,
    )

    private data class RemoteSnapshot(
        val bytes: ByteArray?,
        val etag: String?,
        val createOnly: Boolean,
        val fileExists: Boolean,
    )

    suspend fun sync(
        context: Context,
        prefs: AppPrefs,
        forceOverride: Boolean = false,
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

                onStage(Stage.SAFETY_CHECK)
                val stats = LedgerSyncGate.withWriteLock {
                    val appDb = LedgerDatabase.get(context)
                    val dao = appDb.ledgerDao()
                    val now = System.currentTimeMillis()
                    val cutoff = now - TOMBSTONE_RETENTION_MS
                    val merge = appDb.withTransaction {
                        val localRaw = dao.getAllIncludingDeleted()
                        if (!forceOverride) {
                            evaluateSafety(local = localRaw, remote = remoteEntries, remoteExists = remote.fileExists)
                                ?.let { throw SafetyTripException(it) }
                        }
                        onStage(Stage.MERGE)
                        val localBefore = ensureStableIdentity(dao, localRaw, now)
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
                        name = FILE_SYNC,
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

                prefs.davLastSyncAt = System.currentTimeMillis()
                val message = successMessage(stats)
                prefs.davLastResult = "成功 · $message"
                onStage(Stage.DONE)
                return@withContext Result(true, message, stats)
            } catch (error: CancellationException) {
                throw error
            } catch (error: SafetyTripException) {
                val detail = "已阻止 · ${error.safetyTrip.message}"
                prefs.davLastResult = detail
                return@withContext Result(false, error.safetyTrip.message, safetyTrip = error.safetyTrip)
            } catch (error: WebDavClient.PreconditionFailedException) {
                lastError = error
            } catch (error: Exception) {
                lastError = error
                break
            }
        }
        fail(prefs, lastError?.message ?: "同步失败", onStage, lastError?.javaClass?.simpleName)
    }

    /** 创建只增不覆盖的历史快照，不触碰多端同步文件。 */
    suspend fun createSnapshot(
        context: Context,
        prefs: AppPrefs,
        onStage: (Stage) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val target = WebDavClient.target(prefs)
            ?: return@withContext fail(prefs, "请先填写 WebDAV 地址、账号与应用密码", onStage)
        try {
            onStage(Stage.CHECK_DIRECTORY)
            WebDavClient.ensureDir(target)
            val backups = target.child(BACKUP_DIRECTORY)
            WebDavClient.ensureDir(backups)

            val entries = LedgerSyncGate.withWriteLock {
                LedgerDatabase.get(context).ledgerDao()
                    .getAllIncludingDeleted()
                    .filterNot { it.isDeleted }
            }
            if (entries.isEmpty()) {
                throw IOException("本机没有可备份的账目")
            }

            onStage(Stage.BACKUP_UPLOAD)
            val now = System.currentTimeMillis()
            val uploadedName = uploadNewSnapshot(
                target = backups,
                bytes = BackupCodec.encode(entries, exportedAt = now),
                now = now,
            )

            onStage(Stage.BACKUP_CLEANUP)
            val cleanupMessage = try {
                val deleted = pruneOldBackups(backups)
                if (deleted > 0) "，已清理 $deleted 个旧备份" else ""
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                "，旧备份清理失败：${error.message ?: error.javaClass.simpleName}"
            }

            prefs.davLastBackupAt = now
            val message = "已创建历史备份 $uploadedName，包含 ${entries.size} 条有效数据$cleanupMessage"
            prefs.davLastResult = "成功 · $message"
            onStage(Stage.DONE)
            Result(true, message, SyncStats(uploadedChanges = entries.size))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(prefs, error.message ?: error.javaClass.simpleName, onStage, error.javaClass.simpleName)
        }
    }

    suspend fun listBackups(prefs: AppPrefs): List<BackupFile> = withContext(Dispatchers.IO) {
        val target = WebDavClient.target(prefs)
            ?: throw IOException("请先填写 WebDAV 地址、账号与应用密码")
        WebDavClient.ensureDir(target)
        val backups = target.child(BACKUP_DIRECTORY)
        WebDavClient.ensureDir(backups)
        WebDavClient.list(backups)
            .mapNotNull(::parseBackupFile)
            .sortedWith(compareByDescending<BackupFile> { it.createdAt }.thenByDescending { it.sequence })
    }

    /** 恢复历史快照会覆盖本机全部账目，但不会修改 autoledger-sync.json。 */
    suspend fun restoreBackup(
        context: Context,
        prefs: AppPrefs,
        name: String,
        onStage: (Stage) -> Unit = {},
    ): Result = withContext(Dispatchers.IO) {
        val target = WebDavClient.target(prefs)
            ?: return@withContext fail(prefs, "请先填写 WebDAV 地址、账号与应用密码", onStage)
        if (parseBackupFile(name) == null) {
            return@withContext fail(prefs, "备份文件名无效", onStage)
        }
        try {
            onStage(Stage.CHECK_DIRECTORY)
            WebDavClient.ensureDir(target)
            val backups = target.child(BACKUP_DIRECTORY)
            WebDavClient.ensureDir(backups)

            onStage(Stage.RESTORE_DOWNLOAD)
            val bytes = WebDavClient.download(backups, name)
                ?: throw IOException("云端备份不存在：$name")
            val entries = BackupCodec.decode(bytes)
            if (entries.isEmpty()) throw IOException("备份中没有可恢复的账目，已拒绝覆盖本地")

            onStage(Stage.RESTORE_APPLY)
            val restored = LedgerRepository.replaceAllFromBackup(context, entries)
            val message = "已从 $name 恢复 $restored 条账目"
            prefs.davLastResult = "成功 · $message"
            onStage(Stage.DONE)
            Result(true, message, SyncStats(downloadedChanges = restored))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(prefs, error.message ?: error.javaClass.simpleName, onStage, error.javaClass.simpleName)
        }
    }

    private fun downloadRemoteSnapshot(target: WebDavClient.Target): RemoteSnapshot {
        val current = WebDavClient.downloadWithMetadata(target, FILE_SYNC)
        if (current != null) {
            return RemoteSnapshot(current.bytes, current.etag, createOnly = false, fileExists = true)
        }
        val legacyData = WebDavClient.downloadWithMetadata(target, FILE_LEGACY_DATA)
        if (legacyData != null) {
            return RemoteSnapshot(legacyData.bytes, legacyData.etag, createOnly = true, fileExists = true)
        }
        val legacyBackup = WebDavClient.downloadWithMetadata(target, FILE_LEGACY_BACKUP)
        if (legacyBackup != null) {
            return RemoteSnapshot(legacyBackup.bytes, legacyBackup.etag, createOnly = true, fileExists = true)
        }
        return RemoteSnapshot(bytes = null, etag = null, createOnly = true, fileExists = false)
    }

    /** 在合并写入前阻止云端大量删除或两端记录数量严重失衡。 */
    internal fun evaluateSafety(
        local: List<LedgerEntry>,
        remote: List<LedgerEntry>,
        remoteExists: Boolean,
    ): SafetyTrip? {
        if (!remoteExists || (local.isEmpty() && remote.isEmpty())) return null
        val deleted = remote.count { it.isDeleted }
        val reasons = mutableListOf<String>()
        if (remote.isNotEmpty()) {
            val deletedRatio = deleted.toDouble() / remote.size
            if (deletedRatio > MAX_CLOUD_DELETED_RATIO) {
                reasons += "云端 ${remote.size} 条数据中有 $deleted 条删除记录，占 ${(deletedRatio * 100).toInt()}%"
            }
        }
        if (local.isNotEmpty()) {
            val larger = maxOf(local.size, remote.size).coerceAtLeast(1)
            val smaller = minOf(local.size, remote.size)
            val ratio = smaller.toDouble() / larger
            if (ratio < MIN_SIZE_RATIO) {
                reasons += "云端与本地记录数量差异过大：云端 ${remote.size} 条，本地 ${local.size} 条"
            }
        }
        if (reasons.isEmpty()) return null
        return SafetyTrip(
            remoteCount = remote.size,
            localCount = local.size,
            deletedCount = deleted,
            reasons = reasons,
        )
    }

    internal fun backupFileName(timestamp: Long, sequence: Int = 1): String {
        val token = AppDateFormats.format(timestamp, AppDateFormats.backupStamp)
        val suffix = if (sequence <= 1) "" else "-$sequence"
        return "autoledger-backup-$token$suffix.json"
    }

    internal fun parseBackupFile(name: String): BackupFile? {
        val match = backupNamePattern.matchEntire(name) ?: return null
        val createdAt = try {
            LocalDateTime.parse(match.groupValues[1], backupTokenFormatter)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        } catch (_: Exception) {
            return null
        }
        val sequence = match.groupValues[2].takeIf(String::isNotBlank)?.toIntOrNull() ?: 1
        return BackupFile(name = name, createdAt = createdAt, sequence = sequence)
    }

    private fun uploadNewSnapshot(
        target: WebDavClient.Target,
        bytes: ByteArray,
        now: Long,
    ): String {
        for (sequence in 1..MAX_BACKUP_NAME_ATTEMPTS) {
            val name = backupFileName(now, sequence)
            try {
                WebDavClient.uploadConditional(
                    target = target,
                    name = name,
                    bytes = bytes,
                    etag = null,
                    createOnly = true,
                )
                return name
            } catch (_: WebDavClient.PreconditionFailedException) {
                // 同一秒已有快照时改用递增后缀，If-None-Match 保证绝不覆盖旧文件。
            }
        }
        throw IOException("同一时间点备份文件过多，无法创建唯一历史快照")
    }

    private fun pruneOldBackups(target: WebDavClient.Target): Int {
        val all = WebDavClient.list(target).mapNotNull(::parseBackupFile)
            .sortedWith(compareByDescending<BackupFile> { it.createdAt }.thenByDescending { it.sequence })
        var deleted = 0
        all.drop(MAX_BACKUP_COUNT).forEach { file ->
            WebDavClient.delete(target, file.name)
            deleted++
        }
        return deleted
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
