package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportDedupMergeTest {

    @Test
    fun `导入空备注不能清空已有规则备注`() {
        val ruled = entry("老王面馆 · 午餐", NoteOrigin.RULE, "微信通知")
        val blankImport = entry("", NoteOrigin.MANUAL, "CSV 导入")

        val merged = ImportDedup.mergeInto(ruled, blankImport)

        assertEquals("老王面馆 · 午餐", merged.note)
        assertEquals(NoteOrigin.RULE, merged.noteOrigin)
    }

    private fun entry(note: String, origin: String, source: String): LedgerEntry = LedgerEntry(
        id = 1L,
        amount = 25.0,
        type = "expense",
        category = "餐饮",
        time = "2026-12-01 12:00",
        timeMillis = 1_764_561_600_000L,
        note = note,
        noteOrigin = origin,
        source = source,
    )
}
