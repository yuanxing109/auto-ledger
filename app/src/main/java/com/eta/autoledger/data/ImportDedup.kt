package com.eta.autoledger.data

import android.content.Context
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.network.AiClient
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 导入去重：先按「金额相同 + 时间相近」在本地挑出疑似重复，再用 AI 语义判定，
 * 最后交给调用方在预览页选择保留 / 跳过 / 合并。
 */
object ImportDedup {

    /** 时间窗：通知入账与 CSV 导出之间通常差几分钟，30 分钟足够覆盖又不至于误伤。 */
    const val WINDOW_MS = 30L * 60L * 1000L

    private const val AMOUNT_EPS = 0.005
    private const val NAME_THRESHOLD = 0.45

    /**
     * 宽松规则：金额相同 + 时间差 5 分钟以内 → 无条件判为疑似重复，不看商户名。
     *
     * 依据是「同一笔钱被两条通道各记一次」的真实形态：微信/支付宝的通知先入账，
     * 导出的 CSV 里时间只精确到秒甚至分钟，两者差几十秒到几分钟；
     * 但商户名一边是通知标题（「微信支付」）、一边是账单商品说明（「美团」），
     * 靠名字相似度根本对不上，只能靠「同金额 + 挨得很近」兜住。
     */
    private const val LOOSE_WINDOW_MS = 5L * 60L * 1000L

    /** 宽松规则只在最近 30 天的账目里比对，避免把几个月前的同额消费误判成重复。 */
    private const val LOOSE_LOOKBACK_MS = 30L * 24L * 60L * 60L * 1000L
    private const val AI_LIMIT = 12
    private const val AI_CONFIDENT_SCORE = 0.75

    enum class Action { KEEP, SKIP, MERGE }

    data class Suspect(
        val incoming: LedgerEntry,
        val existing: LedgerEntry,
        val minutesApart: Int,
        val nameScore: Double,
        val aiVerdict: Boolean? = null,
        val aiNote: String? = null,
    )

    data class Plan(
        val fresh: List<LedgerEntry>,
        val suspects: List<Suspect>,
        /** 解析出来但直接丢掉的条数：外部单号已在库里，或同一文件内完全相同。 */
        val skipped: Int = 0,
    ) {
        /** 文件里一共解析出多少条（含被跳过的）。 */
        val total: Int get() = skipped + fresh.size + suspects.size
        val duplicateCount: Int get() = suspects.size
        val isEmpty: Boolean get() = total == 0

        /** 预览弹窗顶部那句话，措辞固定，便于用户一眼看出三个数各自含义。 */
        val summary: String
            get() = "共解析 " + total + " 条，已存在或文件内重复 " + skipped + " 条，" +
                "发现 " + suspects.size + " 条疑似与其他来源重复"
    }

    data class CommitResult(val added: Int, val merged: Int, val skipped: Int)

    internal data class CommitPlan(
        val updates: List<LedgerEntry>,
        val inserts: List<LedgerEntry>,
        val skipped: Int,
    )

    data class DecisionSummary(
        val added: Int,
        val merged: Int,
        val skipped: Int,
    ) {
        val hasWrites: Boolean get() = added > 0 || merged > 0

        val actionText: String
            get() = buildString {
                append("导入 ").append(added).append(" 条")
                if (merged > 0) append("，合并 ").append(merged).append(" 条")
                append("，跳过 ").append(skipped).append(" 条")
            }
    }

    /** 时间戳缺失的账目先补上，否则时间窗比较永远对不上。 */
    fun stamp(entry: LedgerEntry): LedgerEntry {
        if (entry.timeMillis > 0L) return entry
        val cal = LedgerRepository.parseTime(entry.time)
        val millis = cal?.timeInMillis ?: System.currentTimeMillis()
        return entry.copy(timeMillis = millis)
    }

    suspend fun plan(
        context: Context,
        incoming: List<LedgerEntry>,
        aiCheck: Boolean = true,
        onCheckProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
        onAiProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): Plan {
        if (incoming.isEmpty()) return Plan(emptyList(), emptyList(), 0)
        val dao = LedgerRepository.dao(context)
        val fresh = mutableListOf<LedgerEntry>()
        val suspects = mutableListOf<Suspect>()
        val claimed = HashSet<Long>()
        val seen = HashSet<String>()
        // 库里已有的外部单号：CSV 再导一遍时这些行是「老数据」，不必进候选比对。
        val existingIds = try {
            dao.importRows().mapNotNull { it.externalId }.toHashSet()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            HashSet()
        }
        val looseSince = System.currentTimeMillis() - LOOSE_LOOKBACK_MS
        val stamped = incoming.map(::stamp)
        val earliest = stamped.minOf { it.timeMillis } - WINDOW_MS
        val latest = stamped.maxOf { it.timeMillis } + WINDOW_MS
        val candidatesByAmount = dao.importDedupCandidates(earliest, latest)
            .groupBy { candidateKey(it.type, it.amount) }
        var skipped = 0

        stamped.forEachIndexed { index, entry ->
            currentCoroutineContext().ensureActive()
            onCheckProgress(index, stamped.size)
            val fingerprint = fileIdentity(entry)
            // 老数据：外部单号已经在库里，直接跳过（重复导入同一份 CSV 就靠这条兜住）
            val ext = entry.externalId
            if (!ext.isNullOrBlank() && existingIds.contains(ext)) {
                skipped++
                onCheckProgress(index + 1, stamped.size)
                return@forEachIndexed
            }
            // 只跳过同一文件里逐字段完全相同的行。同分钟同金额的两笔真实交易必须都保留。
            if (!seen.add(fingerprint)) {
                skipped++
                onCheckProgress(index + 1, stamped.size)
                return@forEachIndexed
            }
            val candidates = candidateKeys(entry.type, entry.amount)
                .asSequence()
                .flatMap { key -> candidatesByAmount[key].orEmpty().asSequence() }
                .filter { candidate ->
                    abs(candidate.timeMillis - entry.timeMillis) <= WINDOW_MS &&
                        abs(candidate.amount - entry.amount) <= AMOUNT_EPS
                }
                .sortedWith(compareBy<LedgerEntry> { it.timeMillis }.thenBy { it.id })
                .toList()
            var best: LedgerEntry? = null
            var bestRank = Double.NEGATIVE_INFINITY
            var bestScore = 0.0
            for (candidate in candidates) {
                if (claimed.contains(candidate.id)) continue
                val gap = abs(candidate.timeMillis - entry.timeMillis)
                val score = nameScore(entry.note, candidate.note) +
                    nameScore(entry.category, candidate.category) * 0.2
                // 宽松规则优先：近 30 天内、金额相同、时间差 5 分钟内，无条件算疑似。
                val loose = gap <= LOOSE_WINDOW_MS && candidate.timeMillis >= looseSince
                if (!loose && score < NAME_THRESHOLD) continue
                val rank = score + (if (loose) 1.0 else 0.0) - gap.toDouble() / WINDOW_MS * 0.1
                if (rank > bestRank) {
                    bestRank = rank
                    bestScore = score
                    best = candidate
                }
            }
            if (best == null) {
                fresh.add(entry)
            } else {
                claimed.add(best.id)
                suspects.add(
                    Suspect(
                        incoming = entry,
                        existing = best,
                        minutesApart = (abs(entry.timeMillis - best.timeMillis) / 60_000L).toInt(),
                        nameScore = bestScore,
                    ),
                )
            }
            onCheckProgress(index + 1, stamped.size)
        }
        if (aiCheck && suspects.isNotEmpty()) {
            aiVerdicts(context, suspects, onAiProgress)
        }
        return Plan(fresh = fresh, suspects = suspects, skipped = skipped)
    }

    /** 只把「本地判断不够确定」的几条交给模型，避免一次导入打满请求。 */
    private suspend fun aiVerdicts(
        context: Context,
        suspects: MutableList<Suspect>,
        onProgress: (processed: Int, total: Int) -> Unit,
    ) {
        val prefs = AppPrefs.get(context)
        if (prefs.aiBaseUrl.isBlank() || prefs.aiModel.isBlank()) return
        val targets = suspects.indices.filter { index ->
            val suspect = suspects[index]
            suspect.nameScore < AI_CONFIDENT_SCORE || suspect.minutesApart > 5
        }.take(AI_LIMIT)
        if (targets.isEmpty()) return
        onProgress(0, targets.size)
        targets.forEachIndexed { position, index ->
            currentCoroutineContext().ensureActive()
            val suspect = suspects[index]
            val verdict = askModel(prefs, suspect)
            if (verdict != null) {
                suspects[index] = suspect.copy(aiVerdict = verdict.first, aiNote = verdict.second)
            }
            onProgress(position + 1, targets.size)
        }
    }

    private fun askModel(prefs: AppPrefs, suspect: Suspect): Pair<Boolean, String>? {
        val prompt = "判断这两条记录是否属于同一笔消费。只回复 YES 或 NO。\n" +
            "A：" + suspect.existing.time + " · " + suspect.existing.note + " · " +
            suspect.existing.category + " · " + suspect.existing.amount + " 元（" +
            suspect.existing.source + "）\n" +
            "B：" + suspect.incoming.time + " · " + suspect.incoming.note + " · " +
            suspect.incoming.category + " · " + suspect.incoming.amount + " 元（" +
            suspect.incoming.source + "）"
        val answer = try {
            AiClient.textCompletion(prefs, prompt, 8)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
        val text = answer.uppercase()
        val verdict = when {
            text.contains("YES") -> true
            text.contains("NO") -> false
            text.contains("是") -> true
            text.contains("否") -> false
            else -> return null
        }
        return Pair(verdict, answer.trim().take(40))
    }

    suspend fun commit(
        context: Context,
        plan: Plan,
        decisions: List<Action>,
        onWriteProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): CommitResult {
        val batch = prepareCommit(plan, decisions)
        val added = LedgerRepository.commitImportBatch(
            context = context,
            updates = batch.updates,
            inserts = batch.inserts,
            onProgress = onWriteProgress,
        )
        return CommitResult(added = added, merged = batch.updates.size, skipped = batch.skipped)
    }

    internal fun prepareCommit(plan: Plan, decisions: List<Action>): CommitPlan {
        val keep = mutableListOf<LedgerEntry>().apply { addAll(plan.fresh) }
        val merge = mutableListOf<LedgerEntry>()
        var skipped = 0
        plan.suspects.forEachIndexed { index, suspect ->
            when (decisions.getOrElse(index) { Action.SKIP }) {
                Action.KEEP -> keep.add(suspect.incoming)
                Action.SKIP -> skipped++
                Action.MERGE -> merge.add(mergeInto(suspect.existing, suspect.incoming))
            }
        }
        return CommitPlan(updates = merge, inserts = keep, skipped = skipped)
    }

    /** 合并时保留库里那条的身份（id / 来源 / 时间），只把更完整的描述补进去。 */
    fun mergeInto(existing: LedgerEntry, incoming: LedgerEntry): LedgerEntry {
        val noteSource = when {
            incoming.note.isBlank() -> existing
            existing.note.isBlank() -> incoming
            NoteOrigin.rank(incoming.noteOrigin) > NoteOrigin.rank(existing.noteOrigin) -> incoming
            NoteOrigin.rank(existing.noteOrigin) > NoteOrigin.rank(incoming.noteOrigin) -> existing
            incoming.note.length > existing.note.length -> incoming
            else -> existing
        }
        val category = when {
            existing.category.isBlank() || existing.category == "其他" -> incoming.category
            incoming.category.isBlank() || incoming.category == "其他" -> existing.category
            else -> existing.category
        }
        val subCategory = when {
            category != existing.category -> incoming.subCategory
            existing.subCategory.isNullOrBlank() -> incoming.subCategory
            incoming.subCategory.isNullOrBlank() -> existing.subCategory
            else -> existing.subCategory
        }
        return existing.copy(
            note = noteSource.note,
            noteOrigin = noteSource.noteOrigin,
            category = category,
            subCategory = subCategory,
            externalId = existing.externalId ?: incoming.externalId,
            time = if (existing.time.isBlank()) incoming.time else existing.time,
            timeMillis = if (existing.timeMillis <= 0L) incoming.timeMillis else existing.timeMillis,
        )
    }

    fun decisions(
        plan: Plan,
        globalAction: Action,
        overrides: Map<Int, Action> = emptyMap(),
    ): List<Action> = List(plan.suspects.size) { index -> overrides[index] ?: globalAction }

    fun summarize(plan: Plan, decisions: List<Action>): DecisionSummary {
        var added = plan.fresh.size
        var merged = 0
        var skipped = 0
        plan.suspects.forEachIndexed { index, _ ->
            when (decisions.getOrElse(index) { Action.SKIP }) {
                Action.KEEP -> added++
                Action.MERGE -> merged++
                Action.SKIP -> skipped++
            }
        }
        return DecisionSummary(added = added, merged = merged, skipped = skipped)
    }

    /** 文件内身份：精确时间、金额、方向、备注、分类、子类与来源都相同才算同一行。 */
    internal fun fileIdentity(entry: LedgerEntry): String = buildString {
        append(entry.timeMillis)
        append('|')
        append(entry.type)
        append('|')
        append(FingerprintCodec.amountFenToken(entry.amount))
        append('|')
        append(entry.note.trim())
        append('|')
        append(entry.category)
        append('|')
        append(entry.subCategory.orEmpty())
        append('|')
        append(entry.source)
        append('|')
        append(entry.externalId.orEmpty())
    }

    /**
     * 预览确认后的落库身份。外部单号存在时唯一，否则必须比较整行内容，
     * 不能只靠时间和金额吞掉备注不同的独立交易。
     */
    internal fun persistenceIdentity(entry: LedgerEntry): String =
        entry.externalId?.takeIf { it.isNotBlank() }
            ?.let { "external:$it" }
            ?: "row:${fileIdentity(entry)}"

    /** 过滤库中已存在项和本批完全重复项，但保留同金额、同时间的独立交易。 */
    internal fun selectNewForPersistence(
        incoming: List<LedgerEntry>,
        existing: Collection<LedgerEntry>,
    ): List<LedgerEntry> {
        val seen = existing.mapTo(HashSet(existing.size)) { persistenceIdentity(it) }
        return incoming.filter { seen.add(persistenceIdentity(it)) }
    }

    /** 商户名相似度：包含关系给高分，否则用二元组重合率。 */
    fun nameScore(a: String, b: String): Double {
        val x = normalizeName(a)
        val y = normalizeName(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        val short = if (x.length <= y.length) x else y
        val long = if (x.length <= y.length) y else x
        if (long.contains(short)) return 0.1 + 0.9 * short.length.toDouble() / long.length
        val bx = bigrams(x)
        val by = bigrams(y)
        if (bx.isEmpty() || by.isEmpty()) return 0.0
        val common = bx.count { by.contains(it) }
        return common.toDouble() / max(bx.size, by.size)
    }

    private fun normalizeName(raw: String): String {
        val sb = StringBuilder()
        for (c in raw.lowercase()) {
            if (c.isLetterOrDigit()) sb.append(c)
        }
        return sb.toString()
    }

    private fun bigrams(text: String): Set<String> {
        if (text.length < 2) return setOf(text)
        val set = HashSet<String>()
        for (i in 0 until text.length - 1) set.add(text.substring(i, i + 2))
        return set
    }

    private fun candidateKey(type: String, amount: Double): String =
        candidateKey(type, FingerprintCodec.amountFen(amount))

    private fun candidateKeys(type: String, amount: Double): List<String> {
        val fen = FingerprintCodec.amountFen(amount)
        return listOf(fen - 1L, fen, fen + 1L).map { candidateKey(type, it) }
    }

    private fun candidateKey(type: String, fen: Long): String = type + '|' + fen
}
