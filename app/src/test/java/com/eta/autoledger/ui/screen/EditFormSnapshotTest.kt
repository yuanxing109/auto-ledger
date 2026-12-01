package com.eta.autoledger.ui.screen

import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.NoteOrigin
import org.junit.Assert.assertEquals
import org.junit.Test

/** issue 5 回归：编辑保存必须保留备注与其它未改动字段。 */
class EditFormSnapshotTest {

    private val original = LedgerEntry(
        id = 42L,
        amount = 12.34,
        type = "expense",
        category = "餐饮",
        subCategory = "外卖",
        time = "2026-11-30 12:00",
        timeMillis = 1_764_475_200_000L,
        note = "老王面馆 午饭",
        source = "手动记账",
        externalId = "manual-42",
    )

    @Test
    fun `只改分类时备注与时间保持不变`() {
        val snapshot = EditFormSnapshot(
            amount = original.amount,
            type = original.type,
            category = "购物",
            subCategory = null,
            time = original.time,
            timeMillis = original.timeMillis,
            note = original.note,
        )

        val updated = snapshot.applyTo(original)
        assertEquals("只改分类后备注必须保留", "老王面馆 午饭", updated.note)
        assertEquals("购物", updated.category)
        assertEquals("原时间保持不变", original.time, updated.time)
        assertEquals("原时间戳保持不变", original.timeMillis, updated.timeMillis)
        assertEquals(original.noteOrigin, updated.noteOrigin)
    }

    @Test
    fun `金额与备注同时修改时都写入`() {
        val snapshot = EditFormSnapshot(
            amount = 99.99,
            type = original.type,
            category = original.category,
            subCategory = "奶茶咖啡",
            time = "2026-11-30 18:30",
            timeMillis = 1_764_498_600_000L,
            note = "瑞幸咖啡",
        )

        val updated = snapshot.applyTo(original)
        assertEquals(99.99, updated.amount, 0.001)
        assertEquals("瑞幸咖啡", updated.note)
        assertEquals("奶茶咖啡", updated.subCategory)
        assertEquals("2026-11-30 18:30", updated.time)
        assertEquals(NoteOrigin.MANUAL, updated.noteOrigin)
    }

    @Test
    fun `备注为空时不会被快照恢复成旧值`() {
        val snapshot = EditFormSnapshot(
            amount = original.amount,
            type = original.type,
            category = original.category,
            subCategory = original.subCategory,
            time = original.time,
            timeMillis = original.timeMillis,
            note = "",
        )

        assertEquals("用户主动清空备注应生效", "", snapshot.applyTo(original).note)
    }

    @Test
    fun `快照不改动身份字段`() {
        val snapshot = EditFormSnapshot(
            amount = 1.0,
            type = "expense",
            category = "其他",
            subCategory = null,
            time = "2026-11-30 20:00",
            timeMillis = 1_764_504_000_000L,
            note = "测试",
        )

        val updated = snapshot.applyTo(original)
        assertEquals(42L, updated.id)
        assertEquals("手动记账", updated.source)
        assertEquals("manual-42", updated.externalId)
    }
}
