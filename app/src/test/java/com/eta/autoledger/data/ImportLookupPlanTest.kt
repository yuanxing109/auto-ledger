package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ImportLookupPlanTest {

    @Test
    fun `时间金额候选查询在单块内不随行数增长`() {
        val tenRows = rowsWithoutExternalIds(10)
        val hundredRows = rowsWithoutExternalIds(100)

        assertEquals(1, planImportLookups(tenRows).queryCount)
        assertEquals(1, planImportLookups(hundredRows).queryCount)
    }

    @Test
    fun `外部单号候选查询在单块内不随行数增长`() {
        val tenRows = rowsWithExternalIds(10)
        val hundredRows = rowsWithExternalIds(100)

        assertEquals(1, planImportLookups(tenRows).queryCount)
        assertEquals(1, planImportLookups(hundredRows).queryCount)
    }

    @Test
    fun `插入回查和转账候选按固定大小分块`() {
        assertEquals(1, importQueryChunkCount(10))
        assertEquals(1, importQueryChunkCount(100))
        assertEquals(2, importQueryChunkCount(IMPORT_QUERY_CHUNK_SIZE + 1))
    }

    private fun rowsWithoutExternalIds(count: Int): List<LedgerEntry> =
        List(count) { index ->
            entry(
                id = index + 1L,
                externalId = null,
                amountCents = 10_000L + index,
                timeMillis = 1_700_000_000_000L + index * 1_000L,
            )
        }

    private fun rowsWithExternalIds(count: Int): List<LedgerEntry> =
        List(count) { index ->
            entry(
                id = index + 1L,
                externalId = "ext-$index",
                amountCents = 10_000L + index,
                timeMillis = 1_700_000_000_000L + index * 1_000L,
            )
        }

    private fun entry(
        id: Long,
        externalId: String?,
        amountCents: Long,
        timeMillis: Long,
    ): LedgerEntry = LedgerEntry(
        id = id,
        amount = amountCents / 100.0,
        type = "expense",
        category = "其他",
        time = timeMillis.toString(),
        timeMillis = timeMillis,
        note = "测试",
        source = "测试",
        externalId = externalId,
    )
}
