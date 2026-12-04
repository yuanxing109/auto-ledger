package com.eta.autoledger.data

import kotlin.math.abs

internal const val IMPORT_QUERY_CHUNK_SIZE = 400

internal data class ImportLookupPlan(
    val externalIdChunks: List<List<String>>,
    val amountCentsChunks: List<List<Long>>,
) {
    val queryCount: Int
        get() = externalIdChunks.size + amountCentsChunks.size
}

internal fun planImportLookups(entries: List<LedgerEntry>): ImportLookupPlan {
    val externalIds = entries
        .mapNotNull { it.externalId?.takeIf(String::isNotBlank) }
        .distinct()
        .chunked(IMPORT_QUERY_CHUNK_SIZE)
    val amountCents = entries
        .asSequence()
        .filter { it.externalId.isNullOrBlank() }
        .map { abs(FingerprintCodec.amountFen(it.amount)) }
        .distinct()
        .toList()
        .chunked(IMPORT_QUERY_CHUNK_SIZE)
    return ImportLookupPlan(externalIds, amountCents)
}

internal fun importQueryChunkCount(itemCount: Int): Int {
    if (itemCount <= 0) return 0
    return (itemCount + IMPORT_QUERY_CHUNK_SIZE - 1) / IMPORT_QUERY_CHUNK_SIZE
}
