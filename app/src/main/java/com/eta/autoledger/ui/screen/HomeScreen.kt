package com.eta.autoledger.ui.screen

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.components.EntryEditDialog
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilCardTone
import com.eta.autoledger.ui.components.OilIconBadge
import com.eta.autoledger.ui.components.OilIconButton
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.model.DayGroupUi
import com.eta.autoledger.ui.model.EntryUi
import com.eta.autoledger.ui.model.formatCategoryLabel
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.theme.oilPageSurface
import com.eta.autoledger.ui.window.LocalSnackbar
import com.eta.autoledger.util.AppDateFormats
import com.eta.autoledger.viewmodel.HomeViewModel
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Immutable
private data class HomeOverviewUi(
    val todayExpense: Double,
    val todayIncome: Double,
    val monthExpense: Double,
    val monthIncome: Double,
    val totalCount: Int,
    val dailyAverageExpense: Double,
    val dateLabel: String,
    val budget: Double,
    val budgetSpent: Double,
    val budgetStartDay: Int,
    val showBudget: Boolean,
    val autoRecordEnabled: Boolean,
)

/**
 * 概览卡右上角的日期。提到文件级：原先写在 item 的 lambda 里，
 * 日期格式统一来自 AppDateFormats，避免每次概览卡重组都构造重量级 formatter。
 */
@Composable
fun HomeScreen(modifier: Modifier = Modifier, onSearch: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val prefs = remember { AppPrefs.get(context) }
    var editingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    // 弹窗需要「常驻组合、只切 show」才能播完退场动画，所以关掉后还要留一份数据给退场帧渲染。
    // 直接读 editingEntry 会在关闭瞬间变成 null，弹窗内容当场清空。
    var lastEditingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    LaunchedEffect(editingEntry) { if (editingEntry != null) lastEditingEntry = editingEntry }
    val vm: HomeViewModel = viewModel()
    val billsState by vm.billsState.collectAsStateWithLifecycle()
    val summary by vm.summaryState.collectAsStateWithLifecycle()
    val dataVersion by vm.dataVersion.collectAsStateWithLifecycle()
    val now = remember { Calendar.getInstance() }
    val dateLabel = remember(now.timeInMillis) {
        AppDateFormats.format(now.timeInMillis, AppDateFormats.monthDayChinese)
    }
    val todayExpense = summary.todayExpense
    var todayIncome by remember { mutableStateOf(0.0) }
    LaunchedEffect(dataVersion) {
        todayIncome = try {
            LedgerRepository.todayIncome(context)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            0.0
        }
    }
    val monthExpense = summary.monthExpense
    val monthIncome = summary.monthIncome
    val dayOfMonth = now.get(Calendar.DAY_OF_MONTH).coerceAtLeast(1)
    val dailyAverageExpense = monthExpense / dayOfMonth
    val autoRecordEnabled = prefs.smsEnabled || prefs.alipayEnabled || prefs.wechatEnabled || prefs.otherEnabled
    val budgetAmount = prefs.budgetAmount.toDoubleOrNull() ?: 0.0
    val showBudget = prefs.homeBudgetCard

    // 预算按「起始日」定义的周期算，与自然月分开：发薪日 25 号时，
    // 预算周期 = 25 号 ~ 次月 24 号，而首页月度收支仍按自然月展示。
    val budgetStartDay = prefs.budgetStartDay
    var budgetSpent by remember { mutableStateOf<Double?>(null) }
    // 依赖「内容版本号」而不是 entries.size：翻页只让 entries 变长，账目内容没变，
    // 原先每翻一页都白跑一次预算汇总 SQL。现在只有新增/删除（count 变）
    // 或编辑（editTick 变）才重算。
    LaunchedEffect(budgetStartDay, dataVersion, showBudget, budgetAmount) {
        budgetSpent = if (showBudget && budgetAmount > 0.0) {
            try {
                LedgerRepository.budgetCycleExpense(context, budgetStartDay)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
        } else {
            monthExpense
        }
    }
    val overview = remember(
        todayExpense,
        todayIncome,
        monthExpense,
        monthIncome,
        billsState.totalCount,
        dailyAverageExpense,
        dateLabel,
        budgetAmount,
        budgetSpent,
        budgetStartDay,
        showBudget,
        autoRecordEnabled,
    ) {
        HomeOverviewUi(
            todayExpense = todayExpense,
            todayIncome = todayIncome,
            monthExpense = monthExpense,
            monthIncome = monthIncome,
            totalCount = billsState.totalCount,
            dailyAverageExpense = dailyAverageExpense,
            dateLabel = dateLabel,
            budget = budgetAmount,
            budgetSpent = budgetSpent ?: monthExpense,
            budgetStartDay = budgetStartDay,
            showBudget = showBudget,
            autoRecordEnabled = autoRecordEnabled,
        )
    }
    val onEntryClick = remember {
        { entry: LedgerEntry -> editingEntry = entry }
    }
    val loadMore = remember(vm) { { vm.loadMore() } }

    HomeLedgerList(
        modifier = modifier,
        overview = overview,
        groups = billsState.groups,
        hasMore = billsState.hasMore,
        onLoadMore = loadMore,
        onSearch = onSearch,
        onEntryClick = onEntryClick,
    )

    lastEditingEntry?.let { entry ->
        EntryEditDialog(
            show = editingEntry != null,
            entry = entry,
            onDismiss = { editingEntry = null },
            onSave = { amount, category, note ->
                vm.updateEntry(
                    entry.copy(
                        amount = amount,
                        category = category,
                        note = note,
                        isTransfer = false,
                        transferPairId = null,
                    ),
                )
                editingEntry = null
                scope.launch { snackbar.show("已更新") }
            },
            onReleaseTransfer = entry.transferPairId?.let { pairId ->
                {
                    editingEntry = null
                    scope.launch {
                        val released = runCatching { vm.releaseTransferPair(pairId).await() }.getOrNull()
                        if (released != null && released > 0) {
                            snackbar.show("已解除内部转账合并")
                        }
                    }
                }
            },
            onDelete = {
                val removed = entry
                editingEntry = null
                scope.launch {
                    // 先等删除真正落库，再弹撤销——否则用户可能在 delete 未完成时点撤销，
                    // restoreEntry 的 insert 会因 id 冲突被 IGNORE 丢弃，随后 delete 又把记录删掉。
                    val snapshot = vm.deleteEntry(removed.id).await()
                    val undone = snackbar.showUndo("已删除")
                    if (undone) vm.restoreEntry(snapshot ?: removed)
                }
            },
        )
    }
}

@Composable
private fun HomeLedgerList(
    modifier: Modifier,
    overview: HomeOverviewUi,
    groups: ImmutableList<DayGroupUi>,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onSearch: () -> Unit,
    onEntryClick: (LedgerEntry) -> Unit,
) {
    val listState = rememberLazyListState()
    val currentLoadMore by rememberUpdatedState(onLoadMore)
    val currentSearch by rememberUpdatedState(onSearch)
    val searchAction = remember { { currentSearch() } }
    val loadMoreAction = remember { { currentLoadMore() } }
    val colors = OilTheme.colors

    LaunchedEffect(listState, hasMore) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            Triple(last?.index ?: -1, info.totalItemsCount, last?.contentType == "entry")
        }
            .distinctUntilChanged()
            .collect { (lastIndex, total, lastIsEntry) ->
                if (hasMore && lastIsEntry && lastIndex >= total - 3) {
                    loadMoreAction()
                }
            }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().oilPageSurface(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "overview", contentType = "overview") {
            CoreAssetCard(
                todayExpense = overview.todayExpense,
                todayIncome = overview.todayIncome,
                monthExpense = overview.monthExpense,
                monthIncome = overview.monthIncome,
                totalCount = overview.totalCount,
                dailyAverageExpense = overview.dailyAverageExpense,
                dateLabel = overview.dateLabel,
                budget = overview.budget,
                budgetSpent = overview.budgetSpent,
                budgetStartDay = overview.budgetStartDay,
                showBudget = overview.showBudget,
                autoRecordEnabled = overview.autoRecordEnabled,
            )
        }
        item(key = "recent_header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OilText(
                    text = "最近账目",
                    style = OilTheme.typography.sectionTitle,
                    color = colors.ink,
                )
                Spacer(Modifier.width(6.dp))
                OilText(
                    text = "共 ${overview.totalCount} 笔",
                    style = OilTheme.typography.caption,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.weight(1f))
                OilIconButton(
                    icon = OilIcons.Search,
                    contentDescription = "搜索",
                    onClick = searchAction,
                )
            }
        }

        if (groups.isEmpty()) {
            item(key = "empty", contentType = "empty") { EmptyCard() }
        } else {
            groups.forEach { group ->
                item(key = "h_${group.dayKey}", contentType = "header") { DayHeader(group) }
                items(
                    items = group.entries,
                    key = { it.ledger.id },
                    contentType = { "entry" },
                ) { entry ->
                    OilCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(),
                        contentPadding = PaddingValues(0.dp),
                        onClick = { onEntryClick(entry.ledger) },
                    ) {
                        EntryRow(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyCard() {
    val colors = OilTheme.colors
    OilCard(modifier = Modifier.fillMaxWidth()) {
        OilText(
            text = "还没有账目",
            style = OilTheme.typography.sectionTitle,
            color = colors.ink,
        )
        Spacer(Modifier.height(6.dp))
        OilText(
            text = "开启通知记账，或用控制中心截屏记第一笔",
            style = OilTheme.typography.body,
            color = colors.inkMuted,
        )
    }
}

@Composable
private fun CoreAssetCard(
    todayExpense: Double,
    todayIncome: Double,
    monthExpense: Double,
    monthIncome: Double,
    totalCount: Int,
    dailyAverageExpense: Double,
    dateLabel: String,
    budget: Double,
    budgetSpent: Double,
    budgetStartDay: Int,
    showBudget: Boolean,
    autoRecordEnabled: Boolean,
) {
    var visible by rememberSaveable { mutableStateOf(true) }
    val colors = OilTheme.colors
    val typography = OilTheme.typography
    val dimen = OilTheme.dimens
    val remaining = (budget - budgetSpent).coerceAtLeast(0.0)
    val progress = if (visible && budget > 0.0) {
        (budgetSpent / budget).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val budgetLabel = if (budgetStartDay == 1) "月预算" else "本期预算"
    OilCard(
        modifier = Modifier.fillMaxWidth(),
        tone = OilCardTone.Hero,
        contentPadding = PaddingValues(0.dp),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = dimen.cardPadding,
                vertical = 10.dp,
            ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    OilText(
                        text = dateLabel,
                        style = typography.caption,
                        color = colors.onHero,
                    )
                    Spacer(Modifier.height(2.dp))
                    OilText(
                        text = "本月支出",
                        style = typography.body,
                        color = colors.onHero,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(OilTheme.shapes.capsule)
                        .background(colors.heroMuted)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (autoRecordEnabled) colors.income else colors.warning),
                    )
                    Spacer(Modifier.width(5.dp))
                    OilText(
                        text = if (autoRecordEnabled) "自动记账开启" else "自动记账关闭",
                        style = typography.label,
                        color = colors.onHero,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TodayMetric(
                    label = "今日支出",
                    value = if (visible) "¥ %,.2f".format(todayExpense) else "¥ ****",
                    color = colors.expense,
                    modifier = Modifier.weight(1f),
                )
                TodayMetric(
                    label = "今日收入",
                    value = if (visible) "¥ %,.2f".format(todayIncome) else "¥ ****",
                    color = colors.income,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OilText(
                    text = if (visible) "¥ %,.2f".format(monthExpense) else "¥ ****",
                    style = typography.heroAmount,
                    color = colors.onHero,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                OilIconButton(
                    icon = if (visible) OilIcons.Hide else OilIcons.Show,
                    contentDescription = if (visible) "隐藏金额" else "显示金额",
                    onClick = { visible = !visible },
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(dimen.gapLarge)) {
                HeroMetric(
                    label = "本月收入",
                    value = if (visible) "¥ %,.2f".format(monthIncome) else "¥ ****",
                    markerColor = colors.income,
                    modifier = Modifier.weight(1f),
                )
                HeroMetric(
                    label = "全部笔数",
                    value = "$totalCount 笔",
                    markerColor = colors.onHero,
                    modifier = Modifier.weight(1f),
                )
                HeroMetric(
                    label = "日均支出",
                    value = if (visible) "¥ %,.2f".format(dailyAverageExpense) else "¥ ****",
                    markerColor = colors.expense,
                    modifier = Modifier.weight(1f),
                )
            }

            if (showBudget) {
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.heroMuted),
                )
                Spacer(Modifier.height(4.dp))
                OilText(
                    text = when {
                        budget <= 0.0 -> "$budgetLabel 未设置 · 可前往预算管理配置"
                        visible -> "$budgetLabel ¥ %,.2f · 剩余 ¥ %,.2f".format(budget, remaining)
                        else -> "$budgetLabel · 金额已隐藏"
                    },
                    style = typography.caption,
                    color = colors.onHero,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.heroMuted),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress)
                            .height(5.dp)
                            .background(colors.onHero),
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayMetric(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(OilTheme.shapes.control)
            .background(OilTheme.colors.heroMuted)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(6.dp))
        Column {
            OilText(label, style = OilTheme.typography.label, color = OilTheme.colors.onHeroMuted)
            OilText(value, style = OilTheme.typography.metric, color = OilTheme.colors.onHero, maxLines = 1)
        }
    }
}

@Composable
private fun HeroMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    markerColor: Color,
) {
    val colors = OilTheme.colors
    val typography = OilTheme.typography
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(width = 16.dp, height = 3.dp)
                .background(markerColor),
        )
        Spacer(Modifier.height(2.dp))
        OilText(
            text = label,
            style = typography.label,
            color = colors.onHero,
        )
        Spacer(Modifier.height(2.dp))
        OilText(
            text = value,
            style = typography.metric,
            color = colors.onHero,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DayHeader(group: DayGroupUi) {
    val summary = buildString {
        if (group.expense > 0) append("支出 %,.2f".format(group.expense))
        if (group.expense > 0 && group.income > 0) append(" · ")
        if (group.income > 0) append("收入 %,.2f".format(group.income))
        if (group.entries.any { it.ledger.isTransfer }) {
            if (isNotEmpty()) append(" · ")
            append("含内部转账")
        }
    }
    val colors = OilTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        OilText(
            text = group.dateLabel,
            style = OilTheme.typography.bodyStrong,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alignByBaseline(),
        )
        Spacer(Modifier.width(8.dp))
        OilText(
            text = summary,
            style = OilTheme.typography.caption.copy(
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum",
            ),
            color = colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
            textAlign = TextAlign.End,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(entry: EntryUi) {
    val colors = OilTheme.colors
    val typography = OilTheme.typography
    val amountColor = when {
        entry.ledger.isTransfer -> colors.inkMuted
        entry.signedAmount > 0 -> colors.income
        else -> colors.expense
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            OilIconBadge(
                size = 36.dp,
                borderColor = colors.surfaceMuted,
                backgroundColor = colors.surfaceMuted,
            ) {
                OilText(text = entry.emoji, style = typography.bodyStrong, color = colors.ink)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(entry.categoryColor),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OilText(
                    text = if (entry.ledger.isTransfer) {
                        "内部转账"
                    } else {
                        formatCategoryLabel(entry.category, entry.ledger.subCategory)
                    },
                    style = typography.bodyStrong,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(2.dp))
            OilText(
                text = entry.noteLine,
                style = typography.caption,
                color = colors.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        OilText(
            text = entry.amountText,
            style = typography.listAmount.copy(textAlign = TextAlign.End),
            color = amountColor,
            modifier = Modifier.widthIn(min = 82.dp, max = 128.dp),
            maxLines = 1,
        )
    }
}
