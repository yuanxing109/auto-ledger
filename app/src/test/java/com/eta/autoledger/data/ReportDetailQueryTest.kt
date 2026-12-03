package com.eta.autoledger.data

import java.sql.Connection
import java.sql.DriverManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ReportDetailQueryTest {
    private lateinit var db: Connection

    @Before
    fun setUp() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        db.createStatement().use { statement ->
            statement.executeUpdate(
                "CREATE TABLE Bill(" +
                    "id INTEGER PRIMARY KEY," +
                    "type TEXT NOT NULL," +
                    "category TEXT NOT NULL," +
                    "sub_category TEXT," +
                    "timestamp INTEGER NOT NULL," +
                    "is_recurring INTEGER NOT NULL DEFAULT 0," +
                    "is_transfer INTEGER NOT NULL DEFAULT 0," +
                    "updated_at INTEGER NOT NULL DEFAULT 0," +
                    "is_deleted INTEGER NOT NULL DEFAULT 0)",
            )
            statement.executeUpdate(
                "INSERT INTO Bill(id,type,category,sub_category,timestamp,is_recurring,is_transfer) VALUES " +
                    "(1,'expense','购物',NULL,100,0,0)," +
                    "(2,'expense','餐饮',NULL,200,0,0)," +
                    "(3,'expense','餐饮','午餐',300,0,0)," +
                    "(4,'expense','餐饮','午餐',250,0,0)," +
                    "(5,'income','餐饮','午餐',400,0,0)," +
                    "(6,'expense','餐饮','午餐',500,0,1)," +
                    "(7,'expense','餐饮','午餐',600,1,0)",
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun 主分类合并来源可以一次查询全部分类账目() {
        val ids = query(
            categories = listOf("餐饮", "购物"),
            subCategoryMode = CategoryDetailSubCategoryFilter.ANY.ordinal,
        )

        assertEquals(listOf(3L, 4L, 2L, 1L), ids)
    }

    @Test
    fun 子分类可以精确过滤并区分未分类() {
        val exact = query(
            categories = listOf("餐饮"),
            subCategoryMode = CategoryDetailSubCategoryFilter.EXACT.ordinal,
            subCategory = "午餐",
        )
        val unclassified = query(
            categories = listOf("餐饮", "购物"),
            subCategoryMode = CategoryDetailSubCategoryFilter.UNCLASSIFIED.ordinal,
        )

        assertEquals(listOf(3L, 4L), exact)
        assertEquals(listOf(2L, 1L), unclassified)
    }

    @Test
    fun 游标分页不会重复且按时间与主键稳定倒序() {
        val ids = query(
            categories = listOf("餐饮", "购物"),
            subCategoryMode = CategoryDetailSubCategoryFilter.ANY.ordinal,
            cursorTime = 300,
            cursorId = 3,
            limit = 2,
        )

        assertEquals(listOf(4L, 2L), ids)
    }

    private fun query(
        categories: List<String>,
        subCategoryMode: Int,
        subCategory: String? = null,
        cursorTime: Long = Long.MAX_VALUE,
        cursorId: Long = Long.MAX_VALUE,
        limit: Int = 30,
    ): List<Long> {
        val categorySql = categories.joinToString(",") { "'${it.replace("'", "''")}'" }
        val sql = LedgerDaoSql.CATEGORY_DETAIL_PAGE
            .replace(":categories", categorySql)
            .replace(":subCategoryMode", subCategoryMode.toString())
            .replace(":subCategory", subCategory?.let { "'${it.replace("'", "''")}'" } ?: "NULL")
            .replace(":cursorTime", cursorTime.toString())
            .replace(":cursorId", cursorId.toString())
            .replace(":start", "0")
            .replace(":end", "1000")
            .replace(":limit", limit.toString())
            .replace(":type", "'expense'")

        return db.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList {
                    while (rows.next()) add(rows.getLong("id"))
                }
            }
        }
    }
}
