package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.eta.autoledger.util.AppDateFormats
import java.util.Calendar

class WebDavSyncManagerMergeTest {

    @Test
    fun mergeKeepsBothDevicesAndNewestTimestampWins() {
        val local = listOf(
            entry("local-only", updatedAt = 200L, amount = 20.0),
            entry("shared", updatedAt = 100L, amount = 10.0),
        )
        val remote = listOf(
            entry("remote-only", updatedAt = 300L, amount = 30.0),
            entry("shared", updatedAt = 250L, amount = 99.0),
        )

        val merged = WebDavSyncManager.mergeSnapshots(local, remote)

        assertEquals(3, merged.entries.size)
        assertEquals(99.0, merged.entries.first { it.externalId == "shared" }.amount, 0.0)
        assertEquals(1, merged.stats.uploadedChanges)
        assertEquals(2, merged.stats.downloadedChanges)
        assertEquals(1, merged.stats.localOverwritten)
    }

    @Test
    fun deletionWinsWhenTimestampsMatch() {
        val local = entry("deleted-conflict", updatedAt = 500L, amount = 12.0)
        val remote = entry(
            externalId = "deleted-conflict",
            updatedAt = 500L,
            amount = 12.0,
            isDeleted = true,
        )

        val merged = WebDavSyncManager.mergeSnapshots(listOf(local), listOf(remote))

        assertTrue(merged.entries.single().isDeleted)
        assertEquals(1, merged.stats.downloadedChanges)
        assertEquals(1, merged.stats.localOverwritten)
    }

    @Test
    fun localDeletionAlsoWinsWhenTimestampsMatch() {
        val local = entry(
            externalId = "locally-deleted",
            updatedAt = 600L,
            amount = 18.0,
            isDeleted = true,
        )
        val remote = entry("locally-deleted", updatedAt = 600L, amount = 18.0)

        val merged = WebDavSyncManager.mergeSnapshots(listOf(local), listOf(remote))

        assertTrue(merged.entries.single().isDeleted)
        assertEquals(1, merged.stats.uploadedChanges)
        assertEquals(0, merged.stats.downloadedChanges)
    }

    @Test
    fun newerLocalEditIsKeptForUpload() {
        val local = entry("local-newer", updatedAt = 900L, amount = 88.0)
        val remote = entry("local-newer", updatedAt = 700L, amount = 11.0)

        val merged = WebDavSyncManager.mergeSnapshots(listOf(local), listOf(remote))

        assertEquals(88.0, merged.entries.single().amount, 0.0)
        assertEquals(1, merged.stats.uploadedChanges)
        assertEquals(0, merged.stats.downloadedChanges)
        assertEquals(0, merged.stats.localOverwritten)
    }

    @Test
    fun `云端一百条而本地十条时触发同步熔断`() {
        val remote = List(100) { index ->
            entry("remote-$index", updatedAt = 1_000L + index, amount = index + 1.0)
        }
        val local = List(10) { index ->
            entry("local-$index", updatedAt = 2_000L + index, amount = index + 1.0)
        }

        val trip = WebDavSyncManager.evaluateSafety(local, remote, remoteExists = true)

        assertNotNull(trip)
        assertEquals(100, trip?.remoteCount)
        assertEquals(10, trip?.localCount)
        assertTrue(trip?.reasons.orEmpty().any { it.contains("数量差异过大") })
    }

    @Test
    fun `同一秒创建多个快照文件名递增且不覆盖`() {
        val timestamp = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 3, 9, 8, 7)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val expectedToken = AppDateFormats.format(timestamp, AppDateFormats.backupStamp)

        val first = WebDavSyncManager.backupFileName(timestamp, sequence = 1)
        val second = WebDavSyncManager.backupFileName(timestamp, sequence = 2)

        assertEquals("autoledger-backup-$expectedToken.json", first)
        assertEquals("autoledger-backup-$expectedToken-2.json", second)
        assertNotEquals(first, second)
        assertNotNull(WebDavSyncManager.parseBackupFile(first))
        assertNotNull(WebDavSyncManager.parseBackupFile(second))
    }

    private fun entry(
        externalId: String,
        updatedAt: Long,
        amount: Double,
        isDeleted: Boolean = false,
    ) = LedgerEntry(
        id = 0L,
        amount = amount,
        type = "expense",
        category = "餐饮",
        subCategory = "午餐",
        time = "2026-12-03 12:00",
        timeMillis = 1_800_000_000_000L,
        note = externalId,
        source = "test",
        externalId = externalId,
        updatedAt = updatedAt,
        isDeleted = isDeleted,
    )
}
