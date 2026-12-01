package com.eta.autoledger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v6 → v7：按历史来源区分自动与手动备注，规则模板写入后可提高合并优先级。 */
class LedgerMigrationV7Test {

    private lateinit var db: Connection

    @Before
    fun setUp() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { st ->
            st.execute(
                """
                CREATE TABLE `Bill` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `amount` REAL NOT NULL,
                    `type` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `time_text` TEXT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `remark` TEXT NOT NULL,
                    `source` TEXT NOT NULL,
                    `external_id` TEXT,
                    `is_recurring` INTEGER NOT NULL DEFAULT 0,
                    `recurring_rule` TEXT,
                    `sub_category` TEXT,
                    `is_transfer` INTEGER NOT NULL DEFAULT 0,
                    `transfer_pair_id` TEXT
                )
                """.trimIndent(),
            )
            st.execute(
                "INSERT INTO Bill " +
                    "(amount,type,category,time_text,timestamp,remark,source) " +
                    "VALUES (25.0,'expense','餐饮','12-01 12:00',1764561600000,'午餐','微信通知')",
            )
            st.execute(
                "INSERT INTO Bill " +
                    "(amount,type,category,time_text,timestamp,remark,source) " +
                    "VALUES (30.0,'expense','购物','12-01 13:00',1764565200000,'手工补充','手动记账')",
            )
        }
    }

    @Test
    fun `迁移按历史来源区分自动与手动备注`() {
        LedgerSchema.V7_ADD_NOTE_ORIGIN.forEach { sql ->
            db.createStatement().use { it.execute(sql) }
        }

        db.createStatement().use { st ->
            st.executeQuery("SELECT remark,note_origin FROM Bill ORDER BY id").use { rs ->
                assertTrue(rs.next())
                assertEquals("午餐", rs.getString("remark"))
                assertEquals(NoteOrigin.AUTO, rs.getString("note_origin"))
                assertTrue(rs.next())
                assertEquals("手工补充", rs.getString("remark"))
                assertEquals(NoteOrigin.MANUAL, rs.getString("note_origin"))
            }
            st.executeQuery("PRAGMA table_info(`Bill`)").use { rs ->
                var checked = false
                while (rs.next()) {
                    if (rs.getString("name") == "note_origin") {
                        checked = true
                        assertEquals("TEXT", rs.getString("type"))
                        assertEquals(1, rs.getInt("notnull"))
                        assertEquals("'auto'", rs.getString("dflt_value"))
                    }
                }
                assertTrue(checked)
            }
        }
    }
}
