package com.eta.autoledger.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * [RuleEntity] 的访问接口。
 *
 * 这一版只有存取，没有「按规则解析」的方法 —— 解析内核仍然是 [NotificationRules]。
 * 等内核切换（D2）时再在这里加 `match(type, app)` 之类的查询，届时改的只是 DAO 与内核，
 * 表结构不用再动一次。
 */
@Dao
interface RuleDao {

    /**
     * 全量规则，按 creator 再按 type 排。
     *
     * DAO 只提供稳定基础顺序。引擎加载后会先按「商户规则优先于宽泛规则」重排，
     * 同一具体级别再沿用这里的 type/name 顺序，避免 SQL 与运行时各维护一套比较器。
     */
    @Query("SELECT * FROM rule ORDER BY creator DESC, type ASC, name ASC")
    suspend fun getAll(): List<RuleEntity>

    /**
     * 按 creator 取启用中的规则。
     *
     * 按 creator 分层读取保证用户规则始终先于系统规则。层内由 RuleEngine 按具体性排序。
     */
    @Query("SELECT * FROM rule WHERE creator = :creator AND enabled = 1 ORDER BY type ASC, name ASC")
    suspend fun getEnabledByCreator(creator: String): List<RuleEntity>

    /**
     * 写入或覆盖。
     *
     * 用户规则走 REPLACE：同一个 id 就是同一条规则，编辑即覆盖。
     * 内置规则的播种走 [insertIgnore]，两者不能混用 —— 详见 [RuleSeed] 的注释。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: RuleEntity)

    /**
     * 播种专用：已存在就跳过，绝不覆盖。
     *
     * 为什么内置规则不能用 REPLACE：用户可能把某条内置规则关掉（enabled = false），
     * 或者改过它的 JSON。REPLACE 会在每次升级时把这些改动抹掉，
     * 表现为「我明明关了这条规则，更新后又自己开了」。IGNORE 让用户的改动永远赢。
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(rules: List<RuleEntity>): List<Long>

    @Query("DELETE FROM rule WHERE id = :id")
    suspend fun delete(id: String)

    /** 只允许删用户规则；内置规则不可删。返回删除行数。 */
    @Query("DELETE FROM rule WHERE id = :id AND creator = 'user'")
    suspend fun deleteUserRule(id: String): Int

    @Query("SELECT COUNT(*) FROM rule")
    suspend fun count(): Int
}
