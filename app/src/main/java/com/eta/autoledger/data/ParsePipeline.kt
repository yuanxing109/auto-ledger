package com.eta.autoledger.data

import android.util.Log
import com.eta.autoledger.util.AppDateFormats

/**
 * 解析总入口：**全局词库 -> 我的规则 -> 系统规则 -> 内置兜底**。
 *
 * 全局词库直接决定“是否允许继续解析”：认账词先于拦截词，命中后把置信度抬到 1.0；
 * 未命中则先跑用户规则，再跑系统规则，最后由编译期内置模板兜底。
 *
 * 为什么兜底不能去掉：`rule` 表是 v4 才建的，老版本升上来的库可能因为迁移异常、用户误删、
 * 或规则 JSON 写坏而一条都不可用。这时如果只走数据库规则，自动记账会**整体静默失效** ——
 * 用户看到的是「以前能记，现在一条都不记了」，且没有任何报错。保留内置兜底是最低成本的保险。
 *
 * 这个 object 只做编排，不含任何正则与词表：
 * - 规则怎么编译、怎么匹配 → [RuleEngine]
 * - 正则安不安全 → [RuleSafety]
 * - 内置规则长什么样 → [NotificationRules]
 */
object ParsePipeline {

    private const val TAG = "AutoLedger"

    private enum class GlobalVocabularyDecision {
        FORCE,
        PASS,
        BLOCK,
    }

    /** 动态规则产出的账单用这个前缀，与内置规则的 `ntf` / `sms` 区分开，便于排查。 */
    private const val PREFIX_RULE = "rul"

    /**
     * 解析一条通知。
     *
     * @param dao 用来加载规则；传 null 表示只走内置规则（测试与降级场景）
     */
    suspend fun parse(
        raw: NotifyRaw,
        expenseCats: List<String>,
        incomeCats: List<String>,
        otherCats: List<String>,
        context: android.content.Context? = null,
        ignoreKeywords: Set<String> = emptySet(),
        forceKeywords: Set<String> = emptySet(),
        dao: RuleDao? = null,
    ): NotifyBill? {
        val body = NotificationRules.normalize(NotificationRules.bodyForParsing(raw))
        if (body.isBlank()) return null
        val o2oDecision = NotificationRules.o2oGuardDecision(raw)
        if (o2oDecision != NotificationRules.O2OGuardDecision.ALLOW) {
            Log.i(TAG, "忽略 O2O 通知 pkg=${raw.pkg} reason=$o2oDecision")
            return null
        }
        val channel = NotificationRules.channelOf(raw.pkg) ?: return null
        val vocabulary = evaluateGlobalVocabulary(body, ignoreKeywords, forceKeywords)
        if (vocabulary == GlobalVocabularyDecision.BLOCK) return null
        val pendingOnly = NotificationRules.isPendingOrder(body) &&
            vocabulary != GlobalVocabularyDecision.FORCE
        val bill = parseNoticeBill(
            raw, channel, body, expenseCats, incomeCats, otherCats,
            context, ignoreKeywords, forceKeywords, dao,
            allowPending = pendingOnly,
            forcedByVocabulary = vocabulary == GlobalVocabularyDecision.FORCE,
        )
        return settlePending(raw.pkg, body, pendingOnly, bill)
    }

    /**
     * 解析一条短信。
     *
     * 发送方闸门（[NotificationRules.isPlausibleSender]）在**动态规则之前**就要过：
     * 内置的银行短信规则 `app` 为 null，代表「任意来源」，不拦的话 106 营销短信会直接
     * 命中金额正则。这个闸门只看发送方与正文金融词，与规则无关，所以对两条路都适用。
     */
    suspend fun parseSms(
        sender: String,
        body: String,
        postTime: Long,
        expenseCats: List<String>,
        incomeCats: List<String>,
        otherCats: List<String>,
        context: android.content.Context? = null,
        ignoreKeywords: Set<String> = emptySet(),
        forceKeywords: Set<String> = emptySet(),
        dao: RuleDao? = null,
    ): NotifyBill? {
        val text = NotificationRules.normalize(body).trim()
        if (text.isEmpty()) return null
        // 漏斗第一层：全局词库在发送方闸门、自定义规则和系统规则之前执行。
        val vocabulary = evaluateGlobalVocabulary(text, ignoreKeywords, forceKeywords)
        if (vocabulary == GlobalVocabularyDecision.BLOCK) return null
        if (!NotificationRules.isPlausibleSender(sender, text)) return null
        val pendingOnly = NotificationRules.isPendingOrder(text) &&
            vocabulary != GlobalVocabularyDecision.FORCE
        val raw = NotifyRaw(
            pkg = sender,
            title = sender,
            text = text,
            bigText = "",
            postTime = postTime,
        )
        val userHit = matchUserRule(RuleType.SMS, sender, text, dao)
        val systemHit = if (userHit == null) {
            matchSystemRule(RuleType.SMS, sender, text, dao)
        } else {
            null
        }
        val bill = if (userHit != null) {
            toBill(
                userHit, NotifyChannel.SMS, raw, text, expenseCats, incomeCats, otherCats, context,
                forcedByVocabulary = vocabulary == GlobalVocabularyDecision.FORCE,
                refineBroadSystemCategory = false,
            )
        } else if (systemHit != null) {
            toBill(
                systemHit, NotifyChannel.SMS, raw, text, expenseCats, incomeCats, otherCats, context,
                forcedByVocabulary = vocabulary == GlobalVocabularyDecision.FORCE,
                refineBroadSystemCategory = true,
            )
        } else {
            NotificationRules.parseSms(
                sender = sender,
                body = body,
                postTime = postTime,
                expenseCats = expenseCats,
                incomeCats = incomeCats,
                otherCats = otherCats,
                context = context,
                ignoreKeywords = ignoreKeywords,
                forceKeywords = forceKeywords,
                allowPending = pendingOnly,
            ).let { applyVocabularyConfidence(it, vocabulary == GlobalVocabularyDecision.FORCE) }
        }
        return settlePending(sender, text, pendingOnly, bill)
    }

    private suspend fun parseNoticeBill(
        raw: NotifyRaw,
        channel: NotifyChannel,
        body: String,
        expenseCats: List<String>,
        incomeCats: List<String>,
        otherCats: List<String>,
        context: android.content.Context?,
        ignoreKeywords: Set<String>,
        forceKeywords: Set<String>,
        dao: RuleDao?,
        allowPending: Boolean,
        forcedByVocabulary: Boolean,
    ): NotifyBill? {
        val userHit = matchUserRule(RuleType.NOTICE, raw.pkg, body, dao)
        if (userHit != null) {
            return toBill(
                userHit, channel, raw, body, expenseCats, incomeCats, otherCats, context,
                forcedByVocabulary = forcedByVocabulary,
                refineBroadSystemCategory = false,
            )
        }
        val systemHit = matchSystemRule(RuleType.NOTICE, raw.pkg, body, dao)
        if (systemHit != null) {
            return toBill(
                systemHit, channel, raw, body, expenseCats, incomeCats, otherCats, context,
                forcedByVocabulary = forcedByVocabulary,
                refineBroadSystemCategory = true,
            )
        }
        return NotificationRules.parse(
            raw = raw,
            expenseCats = expenseCats,
            incomeCats = incomeCats,
            otherCats = otherCats,
            context = context,
            ignoreKeywords = ignoreKeywords,
            forceKeywords = forceKeywords,
            allowPending = allowPending,
        ).let { applyVocabularyConfidence(it, forcedByVocabulary) }
    }

    /**
     * 两阶段确认：未支付订单只进入内存 pending，不生成账单；确认消息到达后把下单阶段
     * 更有信息量的分类/备注合并到实付结果。无确认或超过 5 分钟时由 [PendingMap] 静默丢弃。
     */
    private fun settlePending(
        packageName: String,
        body: String,
        pendingOnly: Boolean,
        bill: NotifyBill?,
    ): NotifyBill? {
        if (bill == null) return null
        if (pendingOnly) {
            if (bill.autoRecord) {
                PendingMap.prune()
                PendingMap.put(
                    PendingBill(
                        packageName = packageName,
                        amountCents = ParseDedup.amountFen(bill.amount),
                        type = bill.type,
                        category = bill.category,
                        note = bill.note,
                        timeMillis = bill.timeMillis,
                        source = bill.source,
                        channel = bill.channel,
                        subCategory = bill.subCategory,
                        accountTail = bill.accountTail,
                        noteOrigin = bill.noteOrigin,
                        dedupeSubject = bill.dedupeSubject,
                    ),
                )
            }
            return null
        }
        if (!NotificationRules.hasPaymentProof(body)) return bill

        PendingMap.prune()
        val pending = PendingMap.consume(packageName, ParseDedup.amountFen(bill.amount))
        if (pending == null || pending.type != bill.type) return bill
        val mergedCategory = if (bill.category == FALLBACK) pending.category else bill.category
        val mergedSubCategory = when {
            bill.subCategory != null -> CategoryStore.validSubCategory(mergedCategory, bill.subCategory)
            mergedCategory == pending.category ->
                CategoryStore.validSubCategory(mergedCategory, pending.subCategory)
            // 跨主分类确认：pending 的子分类不能带过来，但自动记账默认绑定
            // 子类的契约仍在——挂到合并后主分类的第一个子分类上。
            else -> CategoryStore.validSubCategory(
                mergedCategory,
                CategoryStore.subCategories(mergedCategory).firstOrNull(),
            )
        }
        val pendingRank = NoteOrigin.rank(pending.noteOrigin)
        val billRank = NoteOrigin.rank(bill.noteOrigin)
        val mergedNote = when {
            pendingRank > billRank -> pending.note
            billRank > pendingRank -> bill.note
            pending.note.length > bill.note.length -> pending.note
            else -> bill.note
        }
        val mergedNoteOrigin = when {
            pendingRank > billRank -> pending.noteOrigin
            billRank > pendingRank -> bill.noteOrigin
            pending.note.length > bill.note.length -> pending.noteOrigin
            else -> bill.noteOrigin
        }
        return bill.copy(
            category = mergedCategory,
            note = mergedNote,
            noteOrigin = mergedNoteOrigin,
            dedupeSubject = bill.dedupeSubject ?: pending.dedupeSubject,
            subCategory = mergedSubCategory,
            accountTail = bill.accountTail ?: pending.accountTail,
        )
    }

    /** 全局词库必须先于所有规则执行；强制认账词对忽略词拥有一票否决权。 */
    private fun evaluateGlobalVocabulary(
        body: String,
        ignoreKeywords: Set<String>,
        forceKeywords: Set<String>,
    ): GlobalVocabularyDecision {
        val forced = forceKeywords.any { it.isNotBlank() && body.contains(it) }
        if (forced) return GlobalVocabularyDecision.FORCE
        val ignored = ignoreKeywords.any { it.isNotBlank() && body.contains(it) }
        return if (ignored) GlobalVocabularyDecision.BLOCK else GlobalVocabularyDecision.PASS
    }

    /** 漏斗第二层：只运行用户自建规则。 */
    private suspend fun matchUserRule(
        type: String,
        app: String?,
        body: String,
        dao: RuleDao?,
    ): RuleHit? = matchRuleLayer(type, app, body, dao, RuleEntity.CREATOR_USER)

    /** 漏斗第三层：只运行系统规则。 */
    private suspend fun matchSystemRule(
        type: String,
        app: String?,
        body: String,
        dao: RuleDao?,
    ): RuleHit? = matchRuleLayer(type, app, body, dao, RuleEntity.CREATOR_SYSTEM)

    private suspend fun matchRuleLayer(
        type: String,
        app: String?,
        body: String,
        dao: RuleDao?,
        creator: String,
    ): RuleHit? {
        if (dao == null) return null
        return runCatching {
            RuleEngine.ensureLoaded(dao)
            RuleEngine.match(type, app, body, creator)
        }.getOrElse {
            Log.w(TAG, "$creator 规则匹配失败，继续下一层", it)
            null
        }
    }

    private fun applyVocabularyConfidence(bill: NotifyBill?, forced: Boolean): NotifyBill? =
        if (forced && bill != null) bill.copy(confidence = 1f) else bill

    /** 把规则命中结果翻译成可落库的 [NotifyBill]。分类要按当前分类表校验一遍。 */
    private fun toBill(
        hit: RuleHit,
        channel: NotifyChannel,
        raw: NotifyRaw,
        body: String,
        expenseCats: List<String>,
        incomeCats: List<String>,
        otherCats: List<String>,
        context: android.content.Context?,
        forcedByVocabulary: Boolean,
        refineBroadSystemCategory: Boolean,
    ): NotifyBill? {
        if (hit.amount <= 0.0 || hit.amount > 1_000_000.0) return null
        // 冷启动时分类树可能尚未载入内存，先确保自定义子分类可用，
        // 否则兜底默认子类只会拿到内置树，用户自定义的子类会丢失。
        context?.let(CategoryStore::ensureSubCategoriesLoaded)
        val cats = when (hit.type) {
            "income" -> incomeCats
            "other" -> otherCats
            else -> expenseCats
        }.ifEmpty { listOf(FALLBACK) }
        // 规则里写的分类可能已经被用户在设置页删掉了。规则命中代表金额与方向可信，
        // 失效分类仍按既有契约回退“其他”。系统规则的“消费”是宽泛兜底，遇到
        // 商户/关键词能给出更具体主分类时应让推断结果收窄，用户规则仍保持最高优先级。
        val inferred = CategoryInference.infer(
            text = body,
            allowedCategories = cats,
            customSubCategoryOwners = dynamicSubCategoryOwners(cats, hit.type, context),
        )
        val rawRuleCategory = hit.category
        val ruleCategory = rawRuleCategory?.takeIf(cats::contains)
        val inferredSpecificCategory = inferred.category.takeIf {
            refineBroadSystemCategory &&
                ruleCategory == GENERIC_EXPENSE_CATEGORY &&
                inferred.source != MatchSource.FALLBACK &&
                it != GENERIC_EXPENSE_CATEGORY &&
                it in cats
        }
        val category = inferredSpecificCategory
            ?: ruleCategory
            ?: inferred.category.takeIf { rawRuleCategory == null && it in cats }
            ?: if (cats.contains(FALLBACK)) FALLBACK else cats.first()
        val subCategory = inferred.subCategory
            .takeIf { inferred.category == category }
            ?: CategoryStore.validSubCategory(category, CategoryStore.subCategories(category).firstOrNull())
        val defaultNote = noteOf(body)
        val renderedNote = hit.noteTemplate?.let { template ->
            RuleNoteTemplate.render(
                template = template,
                merchant = hit.matchedMerchant,
                amount = hit.amount,
                direction = hit.type,
                category = category,
                mode = hit.noteMode ?: RuleNoteTemplate.MODE_TEMPLATE,
            )
        }
        val millis = raw.postTime.takeIf { it > 0 } ?: System.currentTimeMillis()
        return NotifyBill(
            amount = hit.amount,
            type = hit.type,
            category = category,
            subCategory = subCategory,
            note = renderedNote ?: defaultNote,
            noteOrigin = if (renderedNote != null) NoteOrigin.RULE else NoteOrigin.AUTO,
            dedupeSubject = hit.matchedMerchant ?: defaultNote,
            time = formatTime(millis),
            timeMillis = millis,
            source = NotificationRules.sourceOf(channel),
            externalId = externalId(hit, raw, channel),
            channel = channel,
            confidence = if (forcedByVocabulary) 1f else hit.confidence,
            autoRecord = hit.autoRecord,
            accountTail = ParseDedup.accountTailFromText(body),
        )
    }

    /**
     * 规则产出的去重号。
     *
     * 与内置规则用不同的前缀，并且把 `ruleId` 拼进种子：同一条通知如果先后被两条不同规则
     * 命中（用户刚改过规则），会得到两个 externalId，唯一索引挡不住 —— 这是刻意的，
     * 改规则后重放同一批通知本来就该按新规则重新判一次。同一规则对同一输入始终产出同一个值。
     */
    private fun externalId(hit: RuleHit, raw: NotifyRaw, channel: NotifyChannel): String {
        val seed = "${hit.ruleId}|${NotificationRules.dedupeKey(raw)}|${FingerprintCodec.amountFenToken(hit.amount)}|${hit.type}"
        val digest = FingerprintCodec.md5Hex(seed)
        return PREFIX_RULE + (if (channel == NotifyChannel.SMS) "s" else "n") + digest.take(20)
    }

    /** 备注：与内置规则同样的策略 —— 超过 60 字截断，避免整段营销文塞进备注。 */
    private fun noteOf(body: String): String =
        if (body.length <= 60) body else body.take(60) + "…"

    /** 把当前收支组已配置的子分类纳入动态层，并保留其所属主分类。 */
    private fun dynamicSubCategoryOwners(
        allowedCategories: List<String>,
        typeValue: String,
        context: android.content.Context?,
    ): Map<String, Set<String>> = if (context == null) {
        emptyMap()
    } else {
        val type = when (typeValue) {
            "income" -> 1
            "other" -> 2
            else -> 0
        }
        CategoryStore.customSubCategoryOwners(context, type, allowedCategories)
    }

    private fun formatTime(millis: Long): String =
        AppDateFormats.format(millis, AppDateFormats.dateTime)

    private const val FALLBACK = "其他"
    private const val GENERIC_EXPENSE_CATEGORY = "消费"
}
