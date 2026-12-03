package com.eta.autoledger.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 账本写入与 WebDAV 双向同步共用的互斥门。
 *
 * 同步在读取全量、合并和上传期间持有该锁，用户手动记账、编辑、删除也必须走同一个门，
 * 避免同步快照与用户写入交错造成丢行或错误覆盖。
 */
object LedgerSyncGate {
    private val mutex = Mutex()

    suspend fun <T> withWriteLock(block: suspend () -> T): T = mutex.withLock { block() }
}
