package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportBatchTest {

    @Test
    fun `全局跳过配合少量单项覆盖生成正确的原子批量计划`() {
        val plan = ImportDedup.Plan(
            fresh = listOf(entry(0L, "新账单 A"), entry(0L, "新账单 B")),
            suspects = listOf(
                suspect(existingId = 11L, incomingNote = "保留项"),
                suspect(existingId = 12L, incomingNote = "合并项"),
                suspect(existingId = 13L, incomingNote = "跳过项"),
            ),
        )
        val overrides = mapOf(
            0 to ImportDedup.Action.KEEP,
            1 to ImportDedup.Action.MERGE,
        )

        val decisions = ImportDedup.decisions(plan, ImportDedup.Action.SKIP, overrides)
        val summary = ImportDedup.summarize(plan, decisions)
        val batch = ImportDedup.prepareCommit(plan, decisions)

        assertEquals(3, summary.added)
        assertEquals(1, summary.merged)
        assertEquals(1, summary.skipped)
        assertEquals("导入 3 条，合并 1 条，跳过 1 条", summary.actionText)
        assertEquals(3, batch.inserts.size)
        assertEquals(1, batch.updates.size)
        assertEquals(1, batch.skipped)
        assertEquals(12L, batch.updates.single().id)
    }

    @Test
    fun `默认全局跳过不会修改任何疑似重复账单`() {
        val plan = ImportDedup.Plan(
            fresh = listOf(entry(0L, "新账单")),
            suspects = List(5) { index -> suspect(existingId = 100L + index, incomingNote = "疑似 $index") },
        )

        val decisions = ImportDedup.decisions(plan, ImportDedup.Action.SKIP)
        val batch = ImportDedup.prepareCommit(plan, decisions)

        assertEquals(1, batch.inserts.size)
        assertEquals(0, batch.updates.size)
        assertEquals(5, batch.skipped)
    }

    private fun suspect(existingId: Long, incomingNote: String): ImportDedup.Suspect = ImportDedup.Suspect(
        incoming = entry(0L, incomingNote),
        existing = entry(existingId, "原有账单"),
        minutesApart = 2,
        nameScore = 0.8,
    )

    private fun entry(id: Long, note: String): LedgerEntry = LedgerEntry(
        id = id,
        amount = 18.0,
        type = "expense",
        category = "餐饮",
        time = "2026-12-03 12:00",
        timeMillis = 1_796_000_000_000L,
        note = note,
        source = "test",
    )
}
