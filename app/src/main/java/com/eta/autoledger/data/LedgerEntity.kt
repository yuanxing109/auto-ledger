package com.eta.autoledger.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.compose.runtime.Immutable

/** 备注来源决定跨源合并时谁能覆盖谁。数值只在内部比较，字符串便于数据库备份和排查。 */
object NoteOrigin {
    const val AUTO = "auto"
    const val RULE = "rule"
    const val MANUAL = "manual"

    internal val legacyAutoSources = setOf(
        "支付宝通知",
        "微信通知",
        "银行通知",
        "短信记账",
        "通知记账",
    )

    fun normalize(value: String?): String = when (value) {
        RULE -> RULE
        MANUAL -> MANUAL
        else -> AUTO
    }

    fun rank(value: String?): Int = when (normalize(value)) {
        MANUAL -> 20
        RULE -> 10
        else -> 0
    }

    /** 旧数据没有来源字段时，按历史 source 保守推断备注归属。 */
    fun fromLegacySource(source: String?): String =
        if (source?.trim()?.let(legacyAutoSources::contains) == true) AUTO else MANUAL
}

@Entity(
    tableName = "Bill",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["external_id"], unique = true),
        Index(value = ["transfer_pair_id"]),
        Index(value = ["updated_at"]),
        Index(value = ["is_deleted", "timestamp"]),
    ],
)
@Immutable
data class LedgerEntry(
    /**
     * 主键由 SQLite 自增分配，调用方一律传 0。
     * 之前用 `System.currentTimeMillis()` 当主键，同一毫秒内的两条账单（连点保存、
     * 批量导入同一时间戳）会撞键，配合 REPLACE 就是静默覆盖旧账。
     */
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val amount: Double,
    val type: String,
    val category: String,
    @ColumnInfo(name = "time_text") val time: String,
    @ColumnInfo(name = "timestamp") val timeMillis: Long = 0L,
    @ColumnInfo(name = "remark") val note: String,
    val source: String,
    @ColumnInfo(name = "external_id") val externalId: String? = null,

    /**
     * 周期账单模板标记。
     *
     * 模板记录本身也会入库（否则用户看不到自己设了什么），
     * 但报表/首页汇总必须排除它们——所以 [RecurringWorker] 生成的实账
     * 走 [recurringRule] = null 的普通记录，模板永远不参与统计。
     */
    @ColumnInfo(name = "is_recurring", defaultValue = "0")
    val isRecurring: Boolean = false,

    /**
     * 重复规则，格式 "WEEKLY_1" / "MONTHLY_5" / "YEARLY_3-15"。
     *
     * null 表示这不是模板。模板行保留规则用于下次匹配；
     * Worker 生成的实账把规则写回同一字段的 [recurringFrom] 溯源字段太绕，
     * 这里简化：实账不写规则（null），只写 note 前缀与 source = "recurring"。
     */
    @ColumnInfo(name = "recurring_rule")
    val recurringRule: String? = null,

    /**
     * 子分类。主分类继续由 [category] 保存。
     *
     * 历史账单没有这层信息，迁移后保持 NULL。报表在无子分类数据时展示明确空态，
     * 不从商户名或备注自动推导，避免产生不可审计的分类结果。
     */
    @ColumnInfo(name = "sub_category")
    val subCategory: String? = null,

    /**
     * 内部资金转移标记。
     *
     * 信用卡还款、跨卡转账会在两个账户各产生一笔方向相反、金额相同的流水。
     * 列表仍保留两行方便对账，但所有收支统计都会排除这些行。
     * 原始 [category] 保持不变，解除合并后可直接恢复原分类语义。
     */
    @ColumnInfo(name = "is_transfer", defaultValue = "0")
    val isTransfer: Boolean = false,

    /** 成对转账共享的标识；非转账或用户解除合并后为 NULL。 */
    @ColumnInfo(name = "transfer_pair_id")
    val transferPairId: String? = null,

    /** 当前备注由原文、规则模板还是手动编辑产生。 */
    @ColumnInfo(name = "note_origin", defaultValue = "'auto'")
    val noteOrigin: String = NoteOrigin.AUTO,

    /** 最后一次本地修改时间。跨设备合并使用毫秒时间戳做 last-write-wins。 */
    @ColumnInfo(name = "updated_at", defaultValue = "0")
    val updatedAt: Long = 0L,

    /** 软删除墓碑。同步文件必须保留，普通查询必须全部过滤。 */
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Boolean = false,
)
