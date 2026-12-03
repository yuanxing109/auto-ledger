package com.eta.autoledger.data

import java.sql.Connection
import java.sql.DriverManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ImportCandidateQueryTest {

    private lateinit var db: Connection

    @Before
    fun setUp() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { statement ->
            statement.execute(
                """
                CREATE TABLE Bill (
                    id INTEGER PRIMARY KEY,
                    type TEXT NOT NULL,
                    amount REAL NOT NULL,
                    timestamp INTEGER NOT NULL,
                    is_recurring INTEGER NOT NULL DEFAULT 0,
                    is_deleted INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
        }
        insert(id = 1L, timestamp = 1_500L, recurring = false, deleted = false)
        insert(id = 2L, timestamp = 1_600L, recurring = true, deleted = false)
        insert(id = 3L, timestamp = 1_700L, recurring = false, deleted = true)
        insert(id = 4L, timestamp = 2_100L, recurring = false, deleted = false)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `批量候选查询只返回时间范围内未删除的非周期账单`() {
        val ids = db.prepareStatement(LedgerDaoSql.IMPORT_DEDUP_CANDIDATES).use { statement ->
            statement.setLong(1, 1_000L)
            statement.setLong(2, 2_000L)
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(rows.getLong("id"))
                }
            }
        }

        assertEquals(listOf(1L), ids)
    }

    private fun insert(id: Long, timestamp: Long, recurring: Boolean, deleted: Boolean) {
        db.prepareStatement(
            "INSERT INTO Bill(id,type,amount,timestamp,is_recurring,is_deleted) VALUES (?,?,?,?,?,?)",
        ).use { statement ->
            statement.setLong(1, id)
            statement.setString(2, "expense")
            statement.setDouble(3, 10.0)
            statement.setLong(4, timestamp)
            statement.setInt(5, if (recurring) 1 else 0)
            statement.setInt(6, if (deleted) 1 else 0)
            statement.executeUpdate()
        }
    }
}
