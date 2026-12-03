package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.json.JSONObject

class BackupCodecTest {

    @Test
    fun `备份往返保留规则备注来源`() {
        val entry = LedgerEntry(
            id = 9L,
            amount = 25.0,
            type = "expense",
            category = "餐饮",
            time = "2026-12-01 12:00",
            timeMillis = 1_764_561_600_000L,
            note = "老王面馆 · 午餐",
            source = "微信通知",
            externalId = "rul-test",
            noteOrigin = NoteOrigin.RULE,
            updatedAt = 1_764_561_600_500L,
            isDeleted = true,
        )

        val encoded = BackupCodec.encode(listOf(entry))
        assertEquals(BackupCodec.VERSION, JSONObject(encoded.toString(Charsets.UTF_8)).getInt("version"))
        val restored = BackupCodec.decode(encoded).single()

        assertEquals(entry.note, restored.note)
        assertEquals(NoteOrigin.RULE, restored.noteOrigin)
        assertEquals(entry.updatedAt, restored.updatedAt)
        assertEquals(true, restored.isDeleted)
    }

    @Test
    fun `旧备份缺少来源字段时按历史 source 保守推断`() {
        val raw = """
            {"app":"auto-ledger","version":3,"bills":[
              {"amount":1.0,"type":"expense","category":"其他","time":"12-01 12:00","note":"通知原文","source":"微信通知"},
              {"amount":2.0,"type":"expense","category":"其他","time":"12-01 12:01","note":"手工补充","source":"手动记账"}
            ]}
        """.trimIndent().toByteArray()

        val restored = BackupCodec.decode(raw)

        assertEquals(NoteOrigin.AUTO, restored[0].noteOrigin)
        assertEquals(NoteOrigin.MANUAL, restored[1].noteOrigin)
        assertEquals(0L, restored[0].updatedAt)
        assertEquals(false, restored[0].isDeleted)
    }

    @Test
    fun `旧数据库来源推断覆盖自动与人工路径`() {
        assertEquals(NoteOrigin.AUTO, NoteOrigin.fromLegacySource("微信通知"))
        assertEquals(NoteOrigin.MANUAL, NoteOrigin.fromLegacySource("手动记账"))
        assertEquals(NoteOrigin.MANUAL, NoteOrigin.fromLegacySource("CSV 导入"))
        assertEquals(NoteOrigin.MANUAL, NoteOrigin.fromLegacySource("截屏记账"))
    }

    @Test
    fun `旧 ledger db 行转换保留来源优先级`() {
        val automatic = legacyLedgerEntry(
            1L, 10.0, "expense", "其他", "12-01 12:00", 1L, "通知原文", "微信通知",
        )
        val manual = legacyLedgerEntry(
            2L, 20.0, "expense", "其他", "12-01 12:01", 2L, "手工备注", "手动记账",
        )

        assertEquals(NoteOrigin.AUTO, automatic.noteOrigin)
        assertEquals(NoteOrigin.MANUAL, manual.noteOrigin)
    }
}
