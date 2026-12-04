package com.eta.autoledger.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportCommitStateMachineTest {

    @Test
    fun `提交返回后立刻取消仍保持 COMMITTED 且提示不回滚`() {
        val machine = ImportCommitStateMachine()
        val notice = machine.markCommitted(
            added = 2,
            merged = 1,
            skipped = 3,
            duplicateSkipped = 2,
        )

        val accepted = machine.requestCancel()

        assertFalse(accepted)
        assertEquals(ImportRunStage.COMMITTED, machine.stage)
        assertEquals(ImportRunStage.COMMITTED, notice.stage)
        assertTrue(notice.message.contains("已提交"))
        assertTrue(notice.message.contains("部分跳过 3 笔"))
        assertTrue(notice.message.contains("2 条因重复单号跳过"))
        assertFalse(notice.message.contains("回滚"))
    }

    @Test
    fun `提交前取消仍是未提交终态并提示真回滚`() {
        val machine = ImportCommitStateMachine()

        assertTrue(machine.requestCancel())
        val notice = machine.markCancelledBeforeCommit()

        assertEquals(ImportRunStage.FAILED, machine.stage)
        assertEquals(ImportRunStage.FAILED, notice.stage)
        assertTrue(notice.message.contains("未提交"))
        assertTrue(notice.message.contains("数据已回滚"))
    }
}
