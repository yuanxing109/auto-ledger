package com.eta.autoledger.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.eta.autoledger.data.CategoryBreakdown
import com.eta.autoledger.data.CategoryDetailSubCategoryFilter
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.ReportRepository
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilCardTone
import com.eta.autoledger.ui.components.OilScaffold
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTopBar
import com.eta.autoledger.ui.model.DayGroupUi
import com.eta.autoledger.ui.model.categoryColor
import com.eta.autoledger.ui.model.categoryEmoji
import com.eta.autoledger.ui.model.groupEntries
import com.eta.autoledger.ui.model.mergeIntoTail
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.theme.oilPageSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val DETAIL_PAGE_SIZE = 30

@Immutable
private data class DetailSubCategoryUi(
    val name: String?,
    val amount: Double,
    val count: Int,
    val percent: Float,
) {
    val displayName: String get() = name?.takeIf(String::isNotBlank) ?: "未分类"
}

private data class DetailQueryKey(
    val primaryCategories: List<String>,
    val type: String,
    val startMillis: Long,
    val endMillis: Long,
    val subCategoryOnly: Boolean,
    val subCategory: String?,
    val contentVersion: Long,
)

@Composable
fun ReportDetailScreen(
    target: ReportDetailTarget,
    contentVersion: Long,
    onBack: () -> Unit,
    onEditEntry: (LedgerEntry) -> Unit,
    modifier: Modifier = Modifier,
    onTargetChange: (ReportDetailTarget) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var subCategoryOnly by remember(target) { mutableStateOf(target.subCategoryOnly) }
    var activeSubCategory by remember(target) { mutableStateOf(target.initialSubCategory) }
    val queryKey = remember(target, subCategoryOnly, activeSubCategory, contentVersion) {
        DetailQueryKey(
            primaryCategories = target.primaryCategories,
            type = target.type,
            startMillis = target.startMillis,
            endMillis = target.endMillis,
            subCategoryOnly = subCategoryOnly,
            subCategory = activeSubCategory,
            contentVersion = contentVersion,
        )
    }
    val subCategoryFilter = when {
        !subCategoryOnly -> CategoryDetailSubCategoryFilter.ANY
        activeSubCategory.isNullOrBlank() -> CategoryDetailSubCategoryFilter.UNCLASSIFIED
        else -> CategoryDetailSubCategoryFilter.EXACT
    }

    var entries by remember(queryKey) { mutableStateOf<List<LedgerEntry>>(emptyList()) }
    var groups by remember(queryKey) { mutableStateOf<List<DayGroupUi>>(emptyList()) }
    var initialLoading by remember(queryKey) { mutableStateOf(true) }
    var loadingMore by remember(queryKey) { mutableStateOf(false) }
    var hasMore by remember(queryKey) { mutableStateOf(true) }
    var loadError by remember(queryKey) { mutableStateOf<String?>(null) }
    var cursorTime by remember(queryKey) { mutableLongStateOf(Long.MAX_VALUE) }
    var cursorId by remember(queryKey) { mutableLongStateOf(Long.MAX_VALUE) }

    val allBreakdowns by produceState<List<CategoryBreakdown>?>(
        initialValue = null,
        target.primaryCategories,
        target.startMillis,
        target.endMillis,
        target.type,
        contentVersion,
    ) {
        ReportRepository.observeCategoryBreakdowns(
            context = context,
            startMillis = target.startMillis,
            endMillis = target.endMillis,
            income = target.type == "income",
        ).collect { value = it }
    }
    val breakdowns = remember(allBreakdowns, target.primaryCategories) {
        allBreakdowns?.filter { it.name in target.primaryCategories }
    }
    val subCategories = remember(breakdowns) {
        breakdowns?.let(::subCategoryRows).orEmpty()
    }
    val selectedSummary = remember(subCategories, subCategoryOnly, activeSubCategory) {
        if (subCategoryOnly) {
            subCategories.firstOrNull { it.name.orEmpty() == activeSubCategory.orEmpty() }
        } else {
            null
        }
    }
    val allCategoriesAmount = breakdowns?.sumOf { it.total } ?: target.initialAmount
    val allCategoriesCount = breakdowns?.sumOf { it.count } ?: target.initialCount
    val totalAmount = if (subCategoryOnly) {
        selectedSummary?.amount ?: if (breakdowns == null) target.initialAmount else 0.0
    } else {
        allCategoriesAmount
    }
    val totalCount = if (subCategoryOnly) {
        selectedSummary?.count ?: if (breakdowns == null) target.initialCount else 0
    } else {
        allCategoriesCount
    }
    val loadedBreakdowns = allBreakdowns
    val currentMainPercent = remember(breakdowns, loadedBreakdowns) {
        if (breakdowns == null || loadedBreakdowns == null) {
            target.mainCategoryPercent
        } else {
            val mainAmount = breakdowns.sumOf { it.total }
            val allAmount = loadedBreakdowns.sumOf { it.total }
            if (allAmount > 0.0) (mainAmount / allAmount * 100.0).toFloat() else 0f
        }
    }
    val totalPercent = if (subCategoryOnly) {
        selectedSummary?.percent ?: if (breakdowns == null) target.initialPercent else 0f
    } else {
        currentMainPercent
    }

    suspend fun fetchPage(): List<LedgerEntry> = withContext(Dispatchers.IO) {
        LedgerRepository.categoryDetailPage(
            context = context,
            type = target.type,
            categories = target.primaryCategories,
            subCategoryFilter = subCategoryFilter,
            subCategory = activeSubCategory,
            start = target.startMillis,
            end = target.endMillis,
            cursorTime = cursorTime,
            cursorId = cursorId,
            limit = DETAIL_PAGE_SIZE,
        )
    }

    fun requestMore() {
        if (initialLoading || loadingMore || !hasMore) return
        loadingMore = true
        val expected = queryKey
        scope.launch {
            try {
                val page = fetchPage()
                if (queryKey == expected) {
                    val previousIds = entries.asSequence().map(LedgerEntry::id).toHashSet()
                    val fresh = page.filterNot { it.id in previousIds }
                    entries = entries + fresh
                    groups = mergeIntoTail(groups, fresh)
                    page.lastOrNull()?.let { last ->
                        cursorTime = last.timeMillis
                        cursorId = last.id
                    }
                    hasMore = page.size == DETAIL_PAGE_SIZE
                    loadError = null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (queryKey == expected) loadError = error.message ?: "加载明细失败"
            } finally {
                if (queryKey == expected) loadingMore = false
            }
        }
    }

    LaunchedEffect(queryKey) {
        initialLoading = true
        loadingMore = false
        hasMore = true
        loadError = null
        entries = emptyList()
        groups = emptyList()
        cursorTime = Long.MAX_VALUE
        cursorId = Long.MAX_VALUE
        listState.scrollToItem(0)
        try {
            val page = fetchPage()
            entries = page
            groups = groupEntries(page)
            page.lastOrNull()?.let { last ->
                cursorTime = last.timeMillis
                cursorId = last.id
            }
            hasMore = page.size == DETAIL_PAGE_SIZE
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadError = error.message ?: "加载明细失败"
            hasMore = false
        } finally {
            initialLoading = false
        }
    }

    LaunchedEffect(listState, queryKey, hasMore) {
        if (!hasMore) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last to info.totalItemsCount
        }.distinctUntilChanged().collect { (last, total) ->
            if (total > 0 && last >= total - 5) requestMore()
        }
    }

    val subtitle = buildString {
        append(target.periodLabel)
        if (subCategoryOnly) append(" · ").append(activeSubCategory ?: "未分类")
    }

    OilScaffold(
        modifier = modifier.fillMaxSize().oilPageSurface(),
        topBar = {
            OilTopBar(
                title = target.title,
                subtitle = subtitle,
                navigationIcon = OilIcons.Back,
                onNavigationClick = onBack,
            )
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "summary") {
                DetailSummaryCard(
                    title = if (subCategoryOnly) activeSubCategory ?: "未分类" else target.title,
                    amount = totalAmount,
                    count = totalCount,
                    percent = totalPercent,
                    period = target.periodLabel,
                    onBackToAll = if (subCategoryOnly) {
                        {
                            subCategoryOnly = false
                            activeSubCategory = null
                            onTargetChange(
                                target.copy(
                                    initialSubCategory = null,
                                    subCategoryOnly = false,
                                    initialAmount = allCategoriesAmount,
                                    initialCount = allCategoriesCount,
                                    initialPercent = currentMainPercent,
                                ),
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            if (!subCategoryOnly && subCategories.isNotEmpty()) {
                item(key = "subcategories") {
                    SubCategoryBreakdownCard(
                        rows = subCategories,
                        onSelect = { row ->
                            activeSubCategory = row.name
                            subCategoryOnly = true
                            onTargetChange(
                                target.copy(
                                    initialSubCategory = row.name,
                                    subCategoryOnly = true,
                                    initialAmount = row.amount,
                                    initialCount = row.count,
                                    initialPercent = row.percent,
                                ),
                            )
                        },
                    )
                }
            }

            when {
                initialLoading -> item(key = "loading") {
                    DetailMessage("正在加载账目…")
                }

                loadError != null && entries.isEmpty() -> item(key = "error") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        DetailMessage(loadError.orEmpty())
                        OilButton(
                            text = "重新加载",
                            onClick = {
                                val retry = queryKey
                                scope.launch {
                                    initialLoading = true
                                    loadError = null
                                    try {
                                        val page = withContext(Dispatchers.IO) {
                                            LedgerRepository.categoryDetailPage(
                                                context = context,
                                                type = target.type,
                                                categories = target.primaryCategories,
                                                subCategoryFilter = subCategoryFilter,
                                                subCategory = activeSubCategory,
                                                start = target.startMillis,
                                                end = target.endMillis,
                                                cursorTime = Long.MAX_VALUE,
                                                cursorId = Long.MAX_VALUE,
                                                limit = DETAIL_PAGE_SIZE,
                                            )
                                        }
                                        if (queryKey == retry) {
                                            entries = page
                                            groups = groupEntries(page)
                                            cursorTime = page.lastOrNull()?.timeMillis ?: Long.MAX_VALUE
                                            cursorId = page.lastOrNull()?.id ?: Long.MAX_VALUE
                                            hasMore = page.size == DETAIL_PAGE_SIZE
                                        }
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        loadError = error.message ?: "加载明细失败"
                                    } finally {
                                        initialLoading = false
                                    }
                                }
                            },
                            variant = OilButtonVariant.Secondary,
                        )
                    }
                }

                entries.isEmpty() -> item(key = "empty") {
                    DetailMessage(if (subCategoryOnly) "该子分类在此期间没有账目" else "该分类在此期间没有账目")
                }
            }

            groups.forEach { group ->
                item(key = "day-${group.dayKey}") {
                    DayHeader(group = group, type = target.type)
                }
                items(
                    items = group.entries,
                    key = { it.ledger.id },
                    contentType = { "detail-entry" },
                ) { ui ->
                    DetailEntryCard(
                        ui = ui,
                        type = target.type,
                        onClick = { onEditEntry(ui.ledger) },
                    )
                }
            }

            if (loadingMore) {
                item(key = "loading-more") { DetailMessage("继续加载…") }
            } else if (loadError != null && entries.isNotEmpty()) {
                item(key = "load-more-error") {
                    OilButton(
                        text = "加载更多失败，点此重试",
                        onClick = ::requestMore,
                        modifier = Modifier.fillMaxWidth(),
                        variant = OilButtonVariant.Secondary,
                    )
                }
            }
        }
    }
}

private fun subCategoryRows(breakdowns: List<CategoryBreakdown>): List<DetailSubCategoryUi> {
    val grouped = linkedMapOf<String?, Pair<Double, Int>>()
    breakdowns.forEach { breakdown ->
        breakdown.subCategories.forEach { child ->
            val key = child.name?.takeIf(String::isNotBlank)
            val previous = grouped[key] ?: (0.0 to 0)
            grouped[key] = previous.first + child.total to previous.second + child.count
        }
    }
    val total = grouped.values.sumOf { it.first }.coerceAtLeast(0.0001)
    return grouped.map { (name, value) ->
        DetailSubCategoryUi(
            name = name,
            amount = value.first,
            count = value.second,
            percent = (value.first / total * 100.0).toFloat(),
        )
    }.sortedWith(
        compareByDescending<DetailSubCategoryUi> { it.amount }
            .thenBy { it.name.orEmpty() },
    )
}

@Composable
private fun DetailSummaryCard(
    title: String,
    amount: Double,
    count: Int,
    percent: Float,
    period: String,
    onBackToAll: (() -> Unit)?,
) {
    val colors = OilTheme.colors
    OilCard(modifier = Modifier.fillMaxWidth(), tone = OilCardTone.Raised) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                OilText(
                    text = title,
                    style = OilTheme.typography.sectionTitle,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                OilText(
                    text = "$period · $count 笔 · %.2f%%".format(percent),
                    style = OilTheme.typography.caption,
                    color = colors.inkMuted,
                )
            }
            OilText(
                text = "¥ %,.2f".format(amount),
                style = OilTheme.typography.sectionTitle,
                color = colors.ink,
            )
        }
        if (onBackToAll != null) {
            Spacer(Modifier.height(10.dp))
            OilButton(
                text = "查看全部分类",
                onClick = onBackToAll,
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Secondary,
            )
        }
    }
}

@Composable
private fun SubCategoryBreakdownCard(
    rows: List<DetailSubCategoryUi>,
    onSelect: (DetailSubCategoryUi) -> Unit,
) {
    val colors = OilTheme.colors
    OilCard(modifier = Modifier.fillMaxWidth()) {
        OilText(
            text = "子分类构成",
            style = OilTheme.typography.bodyStrong,
            color = colors.ink,
        )
        Spacer(Modifier.height(8.dp))
        rows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(OilTheme.shapes.control)
                    .clickable { onSelect(row) }
                    .padding(horizontal = 4.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceMuted),
                    contentAlignment = Alignment.Center,
                ) {
                    OilText(
                        text = CategoryStore.subCategoryEmoji(row.name ?: "未分类"),
                        style = OilTheme.typography.body,
                        color = colors.ink,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    OilText(
                        text = row.displayName,
                        style = OilTheme.typography.body,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OilText(
                        text = "%d 笔 · %.2f%%".format(row.count, row.percent),
                        style = OilTheme.typography.caption,
                        color = colors.inkMuted,
                    )
                }
                OilText(
                    text = "¥ %,.2f".format(row.amount),
                    style = OilTheme.typography.listAmount,
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
private fun DayHeader(group: DayGroupUi, type: String) {
    val colors = OilTheme.colors
    val total = if (type == "income") group.income else group.expense
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OilText(
            text = group.dateLabel,
            style = OilTheme.typography.label,
            color = colors.inkMuted,
            modifier = Modifier.weight(1f),
        )
        OilText(
            text = "¥ %,.2f".format(abs(total)),
            style = OilTheme.typography.caption,
            color = if (type == "income") colors.income else colors.expense,
        )
    }
}

@Composable
private fun DetailEntryCard(
    ui: com.eta.autoledger.ui.model.EntryUi,
    type: String,
    onClick: () -> Unit,
) {
    val colors = OilTheme.colors
    val note = remember(ui.note, ui.category) {
        formatLedgerEntryTitle(ui.note, ui.category)
    }
    val secondary = remember(ui.note, ui.category, ui.timeText) {
        val raw = normalizeDetailNote(ui.note)
        if (raw.isNotBlank() && raw != note && !isBankDetailNote(raw)) {
            "$raw · ${ui.timeText}"
        } else {
            "${ui.category}${ui.ledger.subCategory?.let { " · $it" }.orEmpty()} · ${ui.timeText}"
        }
    }
    OilCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(categoryColor(ui.ledger.category)),
                contentAlignment = Alignment.Center,
            ) {
                OilText(
                    text = ui.ledger.subCategory
                        ?.takeIf(String::isNotBlank)
                        ?.let(CategoryStore::subCategoryEmoji)
                        ?: categoryEmoji(ui.ledger.category),
                    style = OilTheme.typography.body,
                    color = colors.ink,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                OilText(
                    text = note,
                    style = OilTheme.typography.bodyStrong,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OilText(
                    text = secondary,
                    style = OilTheme.typography.caption,
                    color = colors.inkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            OilText(
                text = if (type == "income") "+¥ %,.2f".format(ui.ledger.amount)
                else "-¥ %,.2f".format(abs(ui.ledger.amount)),
                style = OilTheme.typography.listAmount,
                color = if (type == "income") colors.income else colors.ink,
            )
        }
    }
}

@Composable
private fun DetailMessage(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        OilText(
            text = text,
            style = OilTheme.typography.body,
            color = OilTheme.colors.inkMuted,
        )
    }
}
