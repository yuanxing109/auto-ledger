package com.eta.autoledger.ui.screen

import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.NoteOrigin

/**
 * 编辑保存用的不可变表单快照。
 *
 * issue 5 的根因是 save() 在 scope.launch 之后同步清空表单，
 * 而协程体内才读 note，导致 remark 被覆盖成空串。
 * 把「提交前必须捕获哪些字段」显式建模，后续新增字段也不会漏捕获。
 */
internal data class EditFormSnapshot(
    val amount: Double,
    val type: String,
    val category: String,
    val subCategory: String?,
    val time: String,
    val timeMillis: Long,
    val note: String,
) {
    /** 把快照写回原账目，保留未在表单里编辑的字段（id / source / externalId 等）。 */
    fun applyTo(original: LedgerEntry): LedgerEntry = original.copy(
        amount = amount,
        type = type,
        category = category,
        subCategory = subCategory,
        time = time,
        timeMillis = timeMillis,
        note = note,
        noteOrigin = if (note != original.note) NoteOrigin.MANUAL else original.noteOrigin,
    )
}
