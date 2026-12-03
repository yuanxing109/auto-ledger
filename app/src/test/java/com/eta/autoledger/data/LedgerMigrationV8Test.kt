package com.eta.autoledger.data

import java.sql.Connection
import java.sql.DriverManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LedgerMigrationV8Test {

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
                    `transfer_pair_id` TEXT,
                    `note_origin` TEXT NOT NULL DEFAULT 'auto'
                )
                """.trimIndent(),
            )
            st.execute("CREATE UNIQUE INDEX index_Bill_external_id ON Bill(external_id)")
            st.execute(
                "INSERT INTO Bill (amount,type,category,time_text,timestamp,remark,source) " +
                    "VALUES (10.0,'expense','餐饮','12-01 12:00',1764561600000,'A','微信通知')",
            )
            st.execute(
                "INSERT INTO Bill (amount,type,category,time_text,timestamp,remark,source,external_id) " +
                    "VALUES (20.0,'expense','购物','12-01 13:00',1764565200000,'B','手动记账','stable-b')",
            )
        }
    }

    @Test
    fun `迁移补齐同步字段和稳定外部ID`() {
        LedgerSchema.V8_ADD_SYNC_FIELDS.forEach { sql ->
            db.createStatement().use { it.execute(sql) }
        }

        db.createStatement().use { st ->
            st.executeQuery("SELECT external_id,updated_at,is_deleted FROM Bill ORDER BY id").use { rs ->
                assertTrue(rs.next())
                val firstExternal = rs.getString("external_id")
                assertNotNull(firstExternal)
                assertTrue(firstExternal.startsWith("legacy-"))
                assertTrue(rs.getLong("updated_at") > 0L)
                assertEquals(0, rs.getInt("is_deleted"))

                assertTrue(rs.next())
                assertEquals("stable-b", rs.getString("external_id"))
                assertTrue(rs.getLong("updated_at") > 0L)
                assertEquals(0, rs.getInt("is_deleted"))
                assertNotEquals(firstExternal, rs.getString("external_id"))
            }
            st.executeQuery(
                "SELECT name FROM sqlite_master WHERE type='index' AND name='index_Bill_updated_at'",
            ).use { rs -> assertTrue(rs.next()) }
        }
    }
}
