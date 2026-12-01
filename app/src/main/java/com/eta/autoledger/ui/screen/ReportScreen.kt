package com.eta.autoledger.ui.screen

import android.util.Log
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.LocalDimens
import com.eta.autoledger.util.AppDateFormats
import com.eta.autoledger.ui.rememberMotionDuration
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilIconBadge
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTabBar
import com.eta.autoledger.ui.theme.OilPalette
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.theme.oilPageSurface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.eta.autoledger.data.CategoryAgg
import com.eta.autoledger.data.CategoryBreakdown
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.ReportAggregate
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.data.ReportRepository
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.data.SubCategoryShare
import com.eta.autoledger.ui.share.ReportShareExporter
import com.eta.autoledger.ui.window.LocalSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
private val CurrentColors get() = OilPalette.of(OilTheme.dark)
private val TextPrimary: Color get() = CurrentColors.ink
private val TextSecondary: Color get() = CurrentColors.inkMuted
private val AccentBlue: Color get() = CurrentColors.accent
private val AccentSoft: Color get() = CurrentColors.surfaceMuted
private val TrackGray: Color get() = CurrentColors.divider

/**
 * 一次「周期 key + 渲染数据」的快照。
 *
 * 交给 AnimatedContent 当 targetState：内容相等即不触发转场，内容不同则进出两帧
 * 各自持有自己那份数据 —— 交叉淡入时看到的才是「上个月的图」淡成「这个月的图」，
 * 而不是同一张图淡给自己看。
 *
 * 用 data class 是为了拿结构相等：每帧新建实例也不会被误判成状态变化。
 */
@Immutable
private data class ReportFrame(
    val tab: Int,
    val offset: Int,
    val income: Boolean,
    val subCategory: Boolean,
    val data: ReportData,
)

/**
 * 一次查询的结果连同「是哪个周期、哪个口径查出来的」。
 *
 * 单存 aggregate 不够：界面上的 tab/offset 可能已经走到下一次查询了，
 * 光看 aggregate 分不清这份数字属于哪个周期。把 key 一起存下来，
 * 渲染时就不会出现「标题已是年报、数字还是月报」。
 */
@Immutable
internal data class LoadedReport(
    val tab: Int,
    val offset: Int,
    val income: Boolean,
    val aggregate: ReportAggregate,
)

@Immutable
internal data class ReportQueryKey(
    val tab: Int,
    val offset: Int,
    val income: Boolean,
    val startDay: Int,
)

@Immutable
internal data class ReportTabPreferences(
    val offset: Int = 0,
    val income: Boolean = false,
    val subCategory: Boolean = false,
)

@Stable
class ReportScreenState {
    internal var initializedStartDay: Int? = null
    internal val tabPreferences = mutableStateMapOf<Int, ReportTabPreferences>()
    internal val reportCache = mutableStateMapOf<ReportQueryKey, LoadedReport>()
    internal val lastLoadedByTab = mutableStateMapOf<Int, LoadedReport>()
    internal val scrollPositions = mutableStateMapOf<Int, Int>()
}

/**
 * 周期/口径变化后的合并窗口。只用于「已有数据」之后的切换：
 * 连点箭头、或切 Tab 触发 offset 归零时，把一次交互里的多次状态变化合成一次查询。
 * 首次进页面不等这个时间。
 */
private const val QUERY_DEBOUNCE_MS = 120L
private const val MAX_SHARE_DIMENSION = 8_192
private const val MAX_SHARE_PIXELS = 20_000_000L

@Immutable
private data class TrendPoint(
    val label: String,
    val value: Double,
    val bucketKey: String? = null,
)

/** 图表纵轴刻度：始终输出纯数字（带千分位），不做「千/万」缩写。 */
internal fun formatAxisValue(value: Double, step: Double = 1.0): String {
    val decimals = when {
        step >= 1.0 -> 0
        kotlin.math.abs(step * 10.0 - round(step * 10.0)) < 0.0001 -> 1
        else -> 2
    }
    return when (decimals) {
        0 -> "%,.0f".format(value)
        1 -> "%,.1f".format(value)
        else -> "%,.2f".format(value)
    }
}

@Immutable
internal data class ChartAxisScale(
    val step: Double,
    val maximum: Double,
    val intervals: Int,
)

/** 选 1/2/2.5/5 × 10ⁿ 的整齐间隔，避免出现 781、1,563 这类刻度。 */
internal fun niceChartAxisScale(rawMaximum: Double, targetIntervals: Int = 4): ChartAxisScale {
    val safeMaximum = rawMaximum.coerceAtLeast(1.0)
    val intervals = targetIntervals.coerceIn(2, 6)
    val roughStep = safeMaximum / intervals
    val magnitude = 10.0.pow(floor(log10(roughStep)))
    val normalized = roughStep / magnitude
    val niceNormalized = when {
        normalized <= 1.0 -> 1.0
        normalized <= 2.0 -> 2.0
        normalized <= 2.5 -> 2.5
        normalized <= 5.0 -> 5.0
        else -> 10.0
    }
    val step = niceNormalized * magnitude
    return ChartAxisScale(
        step = step,
        maximum = ceil(safeMaximum / step) * step,
        intervals = intervals,
    )
}

/** 横轴最多显示约 6 个非重叠标签，按数据点间隔抽样。 */
private fun visibleChartLabelIndices(count: Int, maxLabels: Int = 6): List<Int> {
    if (count <= maxLabels) return List(count) { it }
    val divisor = (maxLabels - 1).coerceAtLeast(1)
    val step = ((count - 1 + divisor - 1) / divisor).coerceAtLeast(1)
    return (0 until count step step).toList()
}

/** 把柱状图的 SQLite bucket 转换成本地时间范围，供环比分类联动。 */
internal fun barBucketRange(tab: Int, key: String?): Pair<Long, Long>? {
    if (key.isNullOrBlank()) return null
    val parts = key.split('-', limit = 2)
    val year = parts.firstOrNull()?.toIntOrNull() ?: return null
    val startDate: LocalDate
    val endDate: LocalDate
    when (tab) {
        0 -> {
            val week = parts.getOrNull(1)?.toIntOrNull() ?: return null
            val jan1 = LocalDate.of(year, 1, 1)
            var firstMonday = jan1
            while (firstMonday.dayOfWeek != DayOfWeek.MONDAY) {
                firstMonday = firstMonday.plusDays(1)
            }
            startDate = if (week == 0) jan1 else firstMonday.plusWeeks((week - 1).toLong())
            endDate = if (week == 0) firstMonday else startDate.plusWeeks(1)
        }
        1 -> {
            val month = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return null
            startDate = LocalDate.of(year, month, 1)
            endDate = startDate.plusMonths(1)
        }
        else -> {
            startDate = LocalDate.of(year, 1, 1)
            endDate = startDate.plusYears(1)
        }
    }
    val zone = ZoneId.systemDefault()
    return startDate.atStartOfDay(zone).toInstant().toEpochMilli() to
        endDate.atStartOfDay(zone).toInstant().toEpochMilli()
}

private val DonutPalette: List<Color> get() = CurrentColors.charts

@Immutable
internal data class CategorySlice(
    val name: String,
    val displayName: String = name,
    val emoji: String,
    val color: Color,
    val amount: Double,
    val count: Int,
    val percent: Float,
    val mainCategoryPercent: Float = percent,
    val subCategories: List<SubCategoryShare> = emptyList(),
    val sourceCategories: List<String> = listOf(name),
    val subCategoryName: String? = null,
    val subCategoryOnly: Boolean = false,
) {
    val hasSubCategories: Boolean
        get() = subCategories.any { !it.name.isNullOrBlank() }
}

@Immutable
private data class CategorySource(
    val aggregate: CategoryAgg,
    val subCategories: List<SubCategoryShare>,
    val sourceCategories: List<String>,
)

@Immutable
private data class ReportData(
    val periodLabel: String,
    val periodName: String,
    val compareLabel: String,
    val total: Double,
    val dailyAvg: Double,
    val changeAmount: Double,
    val balance: Double,
    val trend: List<TrendPoint>,
    val bars: List<TrendPoint>,
    val categories: List<CategorySlice>,
)

@Immutable
private data class LinkedBreakdownSnapshot(
    val startMillis: Long,
    val endMillis: Long,
    val income: Boolean,
    val breakdowns: List<CategoryBreakdown>,
)

private enum class ReportShareMode {
    CHARTS,
    FULL,
}

internal fun ReportAggregate.hasShareableData(): Boolean =
    expense > 0.0 ||
        income > 0.0 ||
        trend.any { it.total > 0.0 } ||
        bars.any { it.total > 0.0 } ||
        categories.any { it.total > 0.0 }

internal fun ReportAggregate.hasShareableChartData(): Boolean =
    trend.any { it.total > 0.0 } || bars.any { it.total > 0.0 }

@Composable
fun ReportScreen(
    modifier: Modifier = Modifier,
    tab: Int = 1,
    onTab: (Int) -> Unit = {},
    shareRequests: Flow<Unit> = emptyFlow(),
    onOpenCategoryDetail: (ReportDetailTarget) -> Unit = {},
    state: ReportScreenState? = null,
) {
    val screenState = state ?: remember { ReportScreenState() }
    val tabPreferences = screenState.tabPreferences
    val currentPreferences = tabPreferences[tab] ?: ReportTabPreferences()
    val offset = currentPreferences.offset
    val income = currentPreferences.income
    val subCategory = currentPreferences.subCategory
    fun updatePreferences(transform: (ReportTabPreferences) -> ReportTabPreferences) {
        tabPreferences[tab] = transform(tabPreferences[tab] ?: ReportTabPreferences())
    }
    var linkedBarPoint by remember { mutableStateOf<TrendPoint?>(null) }
    val context = LocalContext.current
    // 报表口径跟随「预算起始日」：起始日非 1 时，「本月」= 起始日 ~ 次月前一日。
    // 折线、柱状、分类环图、明细列表全部走同一个 range，保证四张图数据范围一致。
    val startDay = AppPrefs.get(context).budgetStartDay
    val currentRange = remember(tab, offset, startDay) {
        ReportRepository.periodRange(tab, offset, startDay)
    }
    val queryKey = remember(tab, offset, income, startDay) {
        ReportQueryKey(tab, offset, income, startDay)
    }
    val reportCache = screenState.reportCache
    val lastLoadedByTab = screenState.lastLoadedByTab
    val exactLoaded = reportCache[queryKey]
    val loaded = exactLoaded ?: lastLoadedByTab[tab]
    val linkedRange = remember(tab, linkedBarPoint?.bucketKey) {
        barBucketRange(tab, linkedBarPoint?.bucketKey)
    }
    val linkedBreakdownState by produceState<LinkedBreakdownSnapshot?>(
        initialValue = null,
        key1 = linkedRange,
        key2 = income,
    ) {
        value = null
        val range = linkedRange ?: return@produceState
        ReportRepository.observeCategoryBreakdowns(
            context = context,
            startMillis = range.first,
            endMillis = range.second,
            income = income,
        ).collect { breakdowns ->
            value = LinkedBreakdownSnapshot(
                startMillis = range.first,
                endMillis = range.second,
                income = income,
                breakdowns = breakdowns,
            )
        }
    }
    LaunchedEffect(tab, offset, income) {
        linkedBarPoint = null
    }

    LaunchedEffect(startDay) {
        if (screenState.initializedStartDay != startDay) {
            reportCache.clear()
            lastLoadedByTab.clear()
            screenState.initializedStartDay = startDay
        }
    }
    LaunchedEffect(queryKey) {
        // 首次进页面立刻查，不再无条件干等。
        // 之后周期/口径变化时等一小段，把「连点箭头」和「切 Tab 时 offset 归零」
        // 这类同一次交互里的多次状态变化合并成一次查询 —— 这是原先 delay(220)
        // 想做的事，但它连首屏也一起罚了 220ms。
        if (exactLoaded == null && lastLoadedByTab[queryKey.tab] != null) {
            delay(QUERY_DEBOUNCE_MS)
        }
        ReportRepository.observe(context, tab, offset, income, startDay).collect {
            val report = LoadedReport(tab, offset, income, it)
            reportCache.keys
                .filter { key -> key.tab == queryKey.tab && key != queryKey }
                .forEach(reportCache::remove)
            reportCache[queryKey] = report
            lastLoadedByTab[queryKey.tab] = report
        }
    }

    // 转场：周期/口径变化时整块内容淡入淡出。
    // 时长走 rememberMotionDuration，系统「移除动画」开启时压到 0。
    val motion = rememberMotionDuration(180)

    // 转场要淡出的是「上一份数据」，不是「新数据再画一遍」。
    // 只按 tab/offset 换 key、内容却读外层最新状态的话，进出两帧画面完全一致，
    // 交叉淡入等于什么都没发生，还白搭一次全量重组（4 张 Canvas + 分类列表）。
    // 这里把「周期 + 口径 + 算好的数据」整体打包成快照交给 AnimatedContent，
    // 正在淡出的那一帧天然持有旧快照，不用手动留存上一份。
    val frame = remember(loaded, subCategory) {
        loaded?.let {
            ReportFrame(
                tab = it.tab,
                offset = it.offset,
                income = it.income,
                subCategory = subCategory,
                data = toReportData(it.aggregate, it.tab, it.income, subCategory),
            )
        }
    }
    // 滚动位置放在 AnimatedContent 外面：放里面的话每次切周期都会新建一个
    // ScrollState，用户滚到一半换个月就弹回顶部。
    val reportScroll = rememberScrollState()
    val tabScrollPositions = screenState.scrollPositions
    LaunchedEffect(tab) {
        reportScroll.scrollTo(tabScrollPositions[tab] ?: 0)
    }
    LaunchedEffect(tab, reportScroll) {
        val ownerTab = tab
        snapshotFlow { reportScroll.value }.drop(1).collect { value ->
            tabScrollPositions[ownerTab] = value
        }
    }
    var shareDialogVisible by rememberSaveable { mutableStateOf(false) }
    var shareBusy by remember { mutableStateOf(false) }
    var captureMode by remember { mutableStateOf<ReportShareMode?>(null) }
    var captureReady by remember { mutableStateOf(false) }
    val reportShareLayer = rememberGraphicsLayer()
    val chartsShareLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val shareBackground = OilTheme.colors.canvas
    val hasShareableChartData = loaded?.aggregate?.hasShareableChartData() == true
    val latestLoaded by rememberUpdatedState(loaded)

    LaunchedEffect(shareRequests) {
        shareRequests.collect {
            val aggregate = latestLoaded?.aggregate
            when {
                latestLoaded == null -> snackbar.showLong("报表还在统计，请稍后再分享")
                aggregate == null || !aggregate.hasShareableData() -> snackbar.show("暂无数据可分享")
                else -> shareDialogVisible = true
            }
        }
    }

    fun shareReport(mode: ReportShareMode) {
        if (shareBusy) return
        val aggregate = loaded?.aggregate
        if (aggregate == null || !aggregate.hasShareableData()) {
            scope.launch { snackbar.show("暂无数据可分享") }
            shareDialogVisible = false
            return
        }
        if (mode == ReportShareMode.CHARTS && !aggregate.hasShareableChartData()) {
            scope.launch { snackbar.show("当前口径暂无图表数据") }
            shareDialogVisible = false
            return
        }
        captureMode = mode
        captureReady = false
        shareBusy = true
        scope.launch {
            try {
                // 等待目标分支完成布局，再跨一帧让背景、标题和水印完成绘制。
                checkNotNull(
                    withTimeoutOrNull(2_000L) {
                        snapshotFlow { captureReady }.first { it }
                    },
                ) { "报表分享图层准备超时" }
                withFrameNanos { }
                val image = when (mode) {
                    ReportShareMode.CHARTS -> chartsShareLayer
                    ReportShareMode.FULL -> reportShareLayer
                }.let { layer ->
                    requireShareCaptureSize(layer)
                    layer.toImageBitmap()
                }
                ReportShareExporter.share(context, image)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("AutoLedger", "报表分享图片生成失败", error)
                snackbar.showLong("分享图片生成失败，请重试")
            } finally {
                captureMode = null
                shareBusy = false
                shareDialogVisible = false
            }
        }
    }

    val reportCaptureActive = captureMode == ReportShareMode.FULL
    val chartsCaptureActive = captureMode == ReportShareMode.CHARTS

    Box(modifier = modifier.fillMaxSize().oilPageSurface()) {
        AnimatedContent(
            targetState = frame,
            transitionSpec = { fadeIn(tween(motion)) togetherWith fadeOut(tween(motion)) },
            // contentKey 只认「周期 + 口径」：同一周期内数据被刷新（别处记了一笔、
            // 周期账单补跑）时原地重组即可，不该整块淡一次 —— 那会让报表无端闪。
            contentKey = { it?.let { f -> listOf(f.tab, f.offset, f.income, f.subCategory) } },
            label = "report-period",
        ) { snapshot ->
            // 首帧还没有数据：给一句轻提示，而不是先画一屏 0 元、空折线、空环图。
            if (snapshot == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    OilText(
                        text = "正在统计…",
                        style = OilTheme.typography.caption,
                        color = TextSecondary,
                    )
                }
                return@AnimatedContent
            }
            val frameData = snapshot.data
            val linkedSnapshot = linkedBreakdownState?.takeIf { linked ->
                linked.startMillis == linkedRange?.first &&
                    linked.endMillis == linkedRange.second &&
                    linked.income == income
            }
            val linkedCategories = linkedBarPoint?.let { point ->
                linkedSnapshot?.let { linked ->
                    val breakdowns = linked.breakdowns
                    categorySlicesFromBreakdowns(breakdowns, subCategory)
                }
            }
            val compositionData = if (linkedCategories != null) {
                frameData.copy(categories = linkedCategories)
            } else {
                frameData
            }
            // 淡出帧用自己的 tab/income 渲染，否则「月报」淡出时标题已变成「年报」，
            // 画面自相矛盾。交互回调仍改外层 state，触发下一次查询。
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(reportScroll)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 72.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OilTabBar(
                        labels = listOf("周报", "月报", "年报"),
                        selectedIndex = snapshot.tab,
                        onSelected = onTab,
                        modifier = Modifier.padding(horizontal = 0.dp),
                    )
                    if (!reportCaptureActive) {
                        PeriodRow(
                            periodLabel = frameData.periodLabel,
                            income = snapshot.income,
                            onPrev = {
                                updatePreferences { it.copy(offset = it.offset + 1) }
                            },
                            onNext = {
                                updatePreferences {
                                    it.copy(offset = (it.offset - 1).coerceAtLeast(0))
                                }
                            },
                            onMode = { selected ->
                                updatePreferences { it.copy(income = selected) }
                            },
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .captureGraphicsLayer(reportShareLayer, reportCaptureActive)
                        .onGloballyPositioned {
                            if (reportCaptureActive) captureReady = true
                        }
                        .then(
                            if (reportCaptureActive) {
                                Modifier
                                    .background(shareBackground)
                                    .padding(12.dp)
                            } else {
                                Modifier
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (reportCaptureActive) {
                        ShareReportHeader(
                            data = frameData,
                            income = snapshot.income,
                            title = "收支报表",
                        )
                    }

                    SummaryCard(data = frameData, income = snapshot.income)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .captureGraphicsLayer(chartsShareLayer, chartsCaptureActive)
                            .onGloballyPositioned {
                                if (chartsCaptureActive) captureReady = true
                            }
                            .then(
                                if (chartsCaptureActive) {
                                    Modifier
                                        .background(shareBackground)
                                        .padding(12.dp)
                                } else {
                                    Modifier
                                },
                            ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (chartsCaptureActive) {
                            ShareReportHeader(
                                data = frameData,
                                income = snapshot.income,
                                title = "趋势图表",
                            )
                        }
                        if (frameData.trend.isNotEmpty()) {
                            LineCard(data = frameData, income = snapshot.income)
                        }
                        if (frameData.bars.isNotEmpty()) {
                            BarCard(
                                data = frameData,
                                income = snapshot.income,
                                animate = !reportCaptureActive,
                                selectedBucketKey = linkedBarPoint?.bucketKey,
                                onBarSelected = { point ->
                                    linkedBarPoint = point
                                },
                            )
                        }
                        if (frameData.trend.isEmpty() && frameData.bars.isEmpty()) {
                            TrendEmptyCard()
                        }
                        if (chartsCaptureActive) ShareWatermark()
                    }

                    if (reportCaptureActive) {
                        ShareDonutCard(data = frameData, income = snapshot.income)
                    } else {
                        DonutCard(
                            data = compositionData,
                            income = snapshot.income,
                            subCategory = subCategory,
                            onSubCategory = { selected ->
                                updatePreferences { it.copy(subCategory = selected) }
                            },
                            selectionLabel = if (linkedCategories != null) linkedBarPoint?.label else null,
                            detailsEnabled = linkedBarPoint == null || linkedSnapshot != null,
                            onOpenSlice = { slice ->
                                val range = linkedRange ?: currentRange
                                onOpenCategoryDetail(
                                    ReportDetailTarget(
                                        primaryCategories = slice.sourceCategories
                                            .ifEmpty { listOf(slice.name) },
                                        title = slice.name,
                                        initialSubCategory = slice.subCategoryName,
                                        subCategoryOnly = slice.subCategoryOnly,
                                        type = if (snapshot.income) "income" else "expense",
                                        startMillis = range.first,
                                        endMillis = range.second,
                                        periodLabel = linkedBarPoint
                                            ?.let { "${frameData.periodLabel} · ${it.label}" }
                                            ?: frameData.periodLabel,
                                        initialAmount = slice.amount,
                                        initialCount = slice.count,
                                        initialPercent = slice.percent,
                                        mainCategoryPercent = slice.mainCategoryPercent,
                                    ),
                                )
                            },
                        )
                    }

                    if (reportCaptureActive) ShareWatermark()
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }

    ReportShareDialog(
        show = shareDialogVisible,
        busy = shareBusy,
        chartEnabled = hasShareableChartData,
        onDismiss = { if (!shareBusy) shareDialogVisible = false },
        onSelect = ::shareReport,
    )
}

private fun Modifier.captureGraphicsLayer(
    layer: GraphicsLayer,
    enabled: Boolean,
): Modifier = drawWithContent {
    if (!enabled) {
        drawContent()
        return@drawWithContent
    }
    layer.record {
        this@drawWithContent.drawContent()
    }
    drawLayer(layer)
}

private fun requireShareCaptureSize(layer: GraphicsLayer) {
    val width = layer.size.width
    val height = layer.size.height
    require(width > 0 && height > 0) { "报表分享图层没有有效尺寸" }
    require(width <= MAX_SHARE_DIMENSION && height <= MAX_SHARE_DIMENSION) {
        "报表图片尺寸超过安全上限"
    }
    require(width.toLong() * height.toLong() <= MAX_SHARE_PIXELS) {
        "报表图片像素数量超过安全上限"
    }
}

@Composable
private fun ShareReportHeader(
    data: ReportData,
    income: Boolean,
    title: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OilText(
                text = "AutoLedger",
                style = OilTheme.typography.caption,
                color = CurrentColors.accent,
            )
            Spacer(Modifier.height(2.dp))
            OilText(
                text = title + " · " + (if (income) "收入" else "支出"),
                style = OilTheme.typography.sectionTitle,
                color = CurrentColors.text,
            )
        }
        OilText(
            text = data.periodLabel,
            style = OilTheme.typography.body,
            color = CurrentColors.textSecondary,
        )
    }
}

@Composable
private fun ShareWatermark() {
    val colors = OilTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, end = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        OilText(
            text = "由 AutoLedger 生成",
            style = OilTheme.typography.label,
            color = colors.inkMuted,
        )
    }
}

@Composable
private fun ShareDonutCard(data: ReportData, income: Boolean) {
    ReportCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sparkle()
                Spacer(Modifier.width(8.dp))
                OilText(
                    text = (if (income) "收入" else "支出") + "分类占比",
                    style = OilTheme.typography.body.copy(color = TextPrimary),
                )
            }
            Spacer(Modifier.height(4.dp))
            DonutChart(slices = data.categories, income = income)
        }
    }
}

@Composable
private fun ReportShareDialog(
    show: Boolean,
    busy: Boolean,
    chartEnabled: Boolean,
    onDismiss: () -> Unit,
    onSelect: (ReportShareMode) -> Unit,
) {
    OilDialog(
        show = show,
        dismissEnabled = !busy,
        title = "分享报表",
        summary = "选择图片范围，导出时会自动铺满 Oil 暖纸色或深墨色背景。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ReportShareOption(
                title = "分享当前图表",
                summary = if (chartEnabled) {
                    "仅包含当前折线图与柱状图"
                } else {
                    "当前口径暂无折线或柱状数据"
                },
                enabled = !busy && chartEnabled,
                onClick = { onSelect(ReportShareMode.CHARTS) },
            )
            ReportShareOption(
                title = "分享完整报表",
                summary = "包含收支总览、趋势图与分类占比",
                enabled = !busy,
                onClick = { onSelect(ReportShareMode.FULL) },
            )
            if (busy) {
                OilText(
                    text = "正在生成分享图片…",
                    style = OilTheme.typography.body,
                    color = CurrentColors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun ReportShareOption(
    title: String,
    summary: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val onClickOrNull = if (enabled) onClick else null
    OilCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClickOrNull,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                OilText(
                    text = title,
                    style = OilTheme.typography.body,
                    color = if (enabled) CurrentColors.text else CurrentColors.textTertiary,
                )
                Spacer(Modifier.height(4.dp))
                OilText(
                    text = summary,
                    style = OilTheme.typography.caption,
                    color = CurrentColors.textSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            ReportChevron(
                tint = if (enabled) CurrentColors.textSecondary else CurrentColors.textTertiary,
            )
        }
    }
}

@Composable
private fun ReportChevron(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = rememberVectorPainter(OilIcons.ChevronForward),
        contentDescription = null,
        modifier = modifier.size(16.dp),
        colorFilter = ColorFilter.tint(tint),
    )
}

@Composable
private fun PeriodRow(
    periodLabel: String,
    income: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onMode: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircleArrow(onClick = onPrev, forward = false)
        OilText(
            text = periodLabel,
            style = OilTheme.typography.bodyStrong.copy(
                color = TextPrimary,
                textAlign = TextAlign.Center,
            ),
            modifier = Modifier.weight(1f),
        )
        CircleArrow(onClick = onNext, forward = true)
        Spacer(Modifier.width(8.dp))
        ModePill(income = income, onMode = onMode)
    }
}

@Composable
private fun CircleArrow(onClick: () -> Unit, forward: Boolean) {
    com.eta.autoledger.ui.components.OilIconButton(
        icon = if (forward) OilIcons.ChevronForward else OilIcons.ChevronBackward,
        contentDescription = if (forward) "下一周期" else "上一周期",
        onClick = onClick,
        size = 34.dp,
    )
}

@Composable
private fun ModePill(income: Boolean, onMode: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AccentSoft)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(false to "支出", true to "收入").forEach { (isIncome, label) ->
            val selected = income == isIncome
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) AccentBlue else Color.Transparent)
                    .clickable { onMode(isIncome) }
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                OilText(
                    text = label,
                    style = OilTheme.typography.label,
                    color = if (selected) CurrentColors.onAccent else TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun ReportCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    OilCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp),
        content = { content() },
    )
}

@Composable
private fun Sparkle() {
    OilText(text = "✦", style = OilTheme.typography.body.copy(color = AccentBlue))
}

@Composable
private fun SummaryCard(data: ReportData, income: Boolean) {
    val compareColor = when {
        data.changeAmount == 0.0 -> TextSecondary
        income -> if (data.changeAmount > 0) CurrentColors.income else CurrentColors.expense
        else -> if (data.changeAmount > 0) CurrentColors.expense else CurrentColors.income
    }
    val balanceColor = when {
        data.balance > 0 -> CurrentColors.income
        data.balance < 0 -> CurrentColors.expense
        else -> TextSecondary
    }
    ReportCard {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
            OilText(
                text = "${data.periodName}${if (income) "收入" else "支出"}（元）",
                style = OilTheme.typography.caption,
                color = TextSecondary,
            )
            Spacer(Modifier.height(3.dp))
            OilText(
                text = "%,.2f".format(data.total),
                style = OilTheme.typography.heroAmount,
                color = TextPrimary,
            )
            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryMetric(
                    label = "日均",
                    value = "%,.2f".format(data.dailyAvg),
                    modifier = Modifier.weight(1f),
                )
                SummaryMetric(
                    label = data.compareLabel,
                    value = "%+,.2f".format(data.changeAmount),
                    valueColor = compareColor,
                    modifier = Modifier.weight(1f),
                )
                SummaryMetric(
                    label = "结余",
                    value = "%+,.2f".format(data.balance),
                    valueColor = balanceColor,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SummaryMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = TextPrimary,
) {
    Column(modifier = modifier) {
        OilText(text = label, style = OilTheme.typography.caption, color = TextSecondary)
        Spacer(Modifier.height(3.dp))
        OilText(text = value, style = OilTheme.typography.metric, color = valueColor)
    }
}

@Composable
private fun TrendEmptyCard() {
    ReportCard {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sparkle()
                Spacer(Modifier.width(8.dp))
                OilText(
                    text = "趋势图表",
                    style = OilTheme.typography.bodyStrong,
                    color = TextPrimary,
                )
            }
            ChartEmptyState("当前周期还没有可绘制的趋势或对比数据")
        }
    }
}

@Composable
private fun LineCard(data: ReportData, income: Boolean) {
    ReportCard {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sparkle()
                Spacer(Modifier.width(8.dp))
                OilText(
                    text = "${data.periodName}趋势",
                    style = OilTheme.typography.bodyStrong.copy(color = TextPrimary),
                )
            }
            Spacer(Modifier.height(5.dp))
            if (data.trend.isEmpty()) {
                ChartEmptyState("当前周期还没有趋势数据")
            } else {
                LineChart(points = data.trend, income = income)
            }
        }
    }
}

@Composable
private fun LineChart(points: List<TrendPoint>, income: Boolean) {
    val density = LocalDensity.current
    val padLeft = with(density) { 44.dp.toPx() }
    val padRight = with(density) { 8.dp.toPx() }
    val padTop = with(density) { 24.dp.toPx() }
    val padBottom = with(density) { 8.dp.toPx() }
    val chartHeight = 138.dp
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val textMeasurer = rememberTextMeasurer()
    val lineColor = CurrentColors.accent
    val gridColor = CurrentColors.line
    val labelStyle = OilTheme.typography.label.copy(
        color = TextSecondary,
        fontFeatureSettings = "tnum",
    )
    val bubbleValueStyle = OilTheme.typography.label.copy(
        color = CurrentColors.onAccent,
        fontFeatureSettings = "tnum",
    )
    val bubbleWidth = with(density) { 108.dp.toPx() }
    val bubbleHeight = with(density) { 44.dp.toPx() }
    val axisScale = remember(points) {
        niceChartAxisScale(points.maxOfOrNull { it.value } ?: 1.0)
    }

    fun xAt(index: Int): Float {
        if (points.size <= 1) return padLeft + (chartSize.width - padLeft - padRight) / 2f
        return padLeft + index * (chartSize.width - padLeft - padRight) / (points.size - 1)
    }

    fun yAt(value: Double, max: Double): Float {
        val usable = chartSize.height - padTop - padBottom
        return padTop + (1f - (value / max).toFloat()) * usable
    }

    fun pointIndexAt(x: Float): Int {
        if (points.isEmpty() || chartSize.width == 0) return -1
        if (points.size == 1) return 0
        val step = (chartSize.width - padLeft - padRight) / (points.size - 1)
        return ((x - padLeft) / step).roundToInt().coerceIn(0, points.size - 1)
    }

    fun applySelection(x: Float) {
        val i = pointIndexAt(x)
        if (i >= 0) selected = i
    }

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clipToBounds()
                .semantics { contentDescription = "${if (income) "收入" else "支出"}趋势折线图" },
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .onSizeChanged { chartSize = it }
                    .pointerInput(points) {
                        detectTapGestures { tap -> applySelection(tap.x) }
                    }
                    .pointerInput(points) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> applySelection(offset.x) },
                            onHorizontalDrag = { change, _ ->
                                applySelection(change.position.x)
                                change.consume()
                            },
                        )
                    },
            ) {
                if (points.isEmpty() || chartSize.width == 0) return@Canvas
                val max = axisScale.maximum
                drawLine(
                    color = gridColor,
                    start = Offset(padLeft, padTop),
                    end = Offset(padLeft, chartSize.height - padBottom),
                    strokeWidth = 1.dp.toPx(),
                )
                for (i in 0 until axisScale.intervals) {
                    val value = axisScale.step * i
                    val y = yAt(value, max)
                    drawLine(
                        color = gridColor,
                        start = Offset(padLeft, y),
                        end = Offset(chartSize.width - padRight, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val label = if (i == 0) "0" else formatAxisValue(value, axisScale.step)
                    val layout = textMeasurer.measure(label, labelStyle)
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(0f, y - layout.size.height / 2f),
                    )
                }

                val line = Path()
                points.forEachIndexed { index, point ->
                    val x = xAt(index)
                    val y = yAt(point.value, max)
                    if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
                }
                drawPath(
                    path = line,
                    color = lineColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
                val guideIndex = selected ?: -1
                if (guideIndex in points.indices) {
                    val gx = xAt(guideIndex)
                    drawLine(
                        color = CurrentColors.divider,
                        start = Offset(gx, padTop),
                        end = Offset(gx, chartSize.height - padBottom),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                    )
                }
                points.forEachIndexed { index, point ->
                    val center = Offset(xAt(index), yAt(point.value, max))
                    // 端点用 onAccent：浅色主题下是白点压在蓝线上，深色主题下是深点压在亮蓝线上，两个方向都清晰
                    drawCircle(CurrentColors.onAccent, radius = 4.dp.toPx(), center = center)
                    drawCircle(lineColor, radius = 2.5.dp.toPx(), center = center)
                }
            }

            val index = selected ?: -1
            if (index >= 0 && chartSize.width > 0 && points.isNotEmpty()) {
                val max = axisScale.maximum
                val px = xAt(index)
                val py = yAt(points[index].value, max)
                val left = (px - bubbleWidth / 2).coerceIn(0f, (chartSize.width - bubbleWidth).coerceAtLeast(0f))
                val top = (py - bubbleHeight - with(density) { 6.dp.toPx() }).coerceAtLeast(0f)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                        .width(108.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(lineColor)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    Column {
                        OilText(
                            text = "${points[index].label}${if (income) "收入" else "支出"}",
                            style = OilTheme.typography.label.copy(color = CurrentColors.onAccent),
                        )
                        OilText(
                            text = "%,.2f".format(points[index].value),
                            style = bubbleValueStyle,
                        )
                    }
                }
            }
        }

        Canvas(modifier = Modifier.fillMaxWidth().height(20.dp)) {
            if (points.isEmpty()) return@Canvas
            val left = 44.dp.toPx()
            val right = 8.dp.toPx()
            val plotWidth = size.width - left - right
            val lastIndex = points.lastIndex
            visibleChartLabelIndices(points.size).forEach { index ->
                val centerX = if (lastIndex == 0) left else left + plotWidth * index / lastIndex
                val layout = textMeasurer.measure(
                    text = points[index].label,
                    style = labelStyle,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
                val x = (centerX - layout.size.width / 2f)
                    .coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(x, 1.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun BarCard(
    data: ReportData,
    income: Boolean,
    animate: Boolean,
    selectedBucketKey: String?,
    onBarSelected: (TrendPoint?) -> Unit,
) {
    ReportCard {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sparkle()
                Spacer(Modifier.width(8.dp))
                OilText(
                    text = "${if (income) "收入" else "支出"}趋势",
                    style = OilTheme.typography.bodyStrong.copy(color = TextPrimary),
                )
            }
            Spacer(Modifier.height(8.dp))
            if (data.bars.isEmpty()) {
                ChartEmptyState("当前周期还没有对比数据")
            } else {
                BarChart(
                    points = data.bars,
                    income = income,
                    animate = animate,
                    selectedBucketKey = selectedBucketKey,
                    onSelected = onBarSelected,
                )
            }
        }
    }
}

@Composable
private fun BarChart(
    points: List<TrendPoint>,
    income: Boolean,
    animate: Boolean,
    selectedBucketKey: String?,
    onSelected: (TrendPoint?) -> Unit,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = OilTheme.typography.label.copy(
        color = TextSecondary,
        fontFeatureSettings = "tnum",
    )
    val bubbleValueStyle = OilTheme.typography.label.copy(
        color = CurrentColors.onAccent,
        fontFeatureSettings = "tnum",
    )
    val gridColor = CurrentColors.line
    val barColor = if (income) CurrentColors.income else CurrentColors.expense
    val barMutedColor = if (income) CurrentColors.incomeMuted else CurrentColors.expenseMuted
    val padLeftDp = 44.dp
    val chartHeight = 138.dp
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    val selected = remember(points, selectedBucketKey) {
        selectedBucketKey
            ?.let { key -> points.indexOfFirst { it.bucketKey == key } }
            ?.takeIf { it >= 0 }
    }
    val bubbleWidth = with(density) { 126.dp.toPx() }
    val bubbleHeight = with(density) { 28.dp.toPx() }
    val axisScale = remember(points) {
        niceChartAxisScale(points.maxOfOrNull { it.value } ?: 1.0)
    }
    val growthDuration = rememberMotionDuration(220)
    val growth = remember(points, animate) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(points, animate, growthDuration) {
        if (animate) {
            growth.snapTo(0f)
            growth.animateTo(1f, animationSpec = tween(growthDuration))
        } else {
            growth.snapTo(1f)
        }
    }

    fun barIndexAt(x: Float): Int {
        if (points.isEmpty() || chartSize.width == 0) return -1
        val left = with(density) { padLeftDp.toPx() }
        val right = with(density) { 4.dp.toPx() }
        val gap = with(density) { 8.dp.toPx() }
        val plotWidth = chartSize.width - left - right
        val barWidth = (plotWidth - gap * (points.size - 1)) / points.size
        return ((x - left) / (barWidth + gap)).toInt().coerceIn(0, points.size - 1)
    }

    fun applyBarSelection(x: Float) {
        val i = barIndexAt(x)
        if (i >= 0) {
            onSelected(points.getOrNull(i))
        }
    }

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clipToBounds()
                .semantics { contentDescription = "${if (income) "收入" else "支出"}趋势柱状图" },
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .onSizeChanged { chartSize = it }
                    .pointerInput(points) {
                        detectTapGestures { tap -> applyBarSelection(tap.x) }
                    }
                    .pointerInput(points) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset -> applyBarSelection(offset.x) },
                            onHorizontalDrag = { change, _ ->
                                applyBarSelection(change.position.x)
                                change.consume()
                            },
                        )
                    },
            ) {
                if (points.isEmpty() || chartSize.width == 0) return@Canvas
                val left = padLeftDp.toPx()
                val right = 4.dp.toPx()
                val bottom = size.height - 6.dp.toPx()
                val top = 24.dp.toPx()
                val max = axisScale.maximum
                drawLine(
                    color = gridColor,
                    start = Offset(left, top),
                    end = Offset(left, bottom),
                    strokeWidth = 1.dp.toPx(),
                )
                for (i in 0 until axisScale.intervals) {
                    val value = axisScale.step * i
                    val y = bottom - (value / max * (bottom - top)).toFloat()
                    drawLine(
                        color = gridColor,
                        start = Offset(left, y),
                        end = Offset(size.width - right, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val label = if (i == 0) "0" else formatAxisValue(value, axisScale.step)
                    val layout = textMeasurer.measure(label, labelStyle)
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(0f, y - layout.size.height / 2f),
                    )
                }

                val gap = 8.dp.toPx()
                val plotWidth = size.width - left - right
                val slotWidth = (plotWidth - gap * (points.size - 1)) / points.size
                val barWidth = (slotWidth * 0.81f).coerceAtMost(64.dp.toPx())
                val activeIndex = selected ?: -1
                points.forEachIndexed { index, point ->
                    val barHeight = (point.value / max * (bottom - top)).toFloat() * growth.value
                    val x = left + index * (slotWidth + gap) + (slotWidth - barWidth) / 2f
                    val isActive = index == activeIndex
                    drawRoundRect(
                        color = if (isActive) barColor else barMutedColor,
                        topLeft = Offset(x, bottom - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                    )
                }
            }

            val index = selected ?: -1
            if (index >= 0 && chartSize.width > 0 && points.isNotEmpty()) {
                val leftPad = with(density) { padLeftDp.toPx() }
                val rightPad = with(density) { 4.dp.toPx() }
                val gap = with(density) { 8.dp.toPx() }
                val plotWidth = chartSize.width - leftPad - rightPad
                val slotWidth = (plotWidth - gap * (points.size - 1)) / points.size
                val barWidth = (slotWidth * 0.81f).coerceAtMost(with(density) { 64.dp.toPx() })
                val max = axisScale.maximum
                val bottom = chartSize.height - with(density) { 6.dp.toPx() }
                val top = with(density) { 24.dp.toPx() }
                val barHeight = (points[index].value / max * (bottom - top)).toFloat() * growth.value
                val centerX = leftPad + index * (slotWidth + gap) + slotWidth / 2f
                val left = (centerX - bubbleWidth / 2f)
                    .coerceIn(0f, (chartSize.width - bubbleWidth).coerceAtLeast(0f))
                val topY = (bottom - barHeight - bubbleHeight - with(density) { 4.dp.toPx() })
                    .coerceAtLeast(0f)
                Box(
                    modifier = Modifier
                        .offset { IntOffset(left.roundToInt(), topY.roundToInt()) }
                        .width(126.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(barColor)
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    OilText(
                        text = points[index].label + " " + "%,.2f".format(points[index].value),
                        style = bubbleValueStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = padLeftDp, top = 4.dp, end = 4.dp),
        ) {
            points.forEach { point ->
                OilText(
                    text = point.label,
                    style = OilTheme.typography.label.copy(
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DonutCard(
    data: ReportData,
    income: Boolean,
    subCategory: Boolean,
    selectionLabel: String?,
    detailsEnabled: Boolean,
    onSubCategory: (Boolean) -> Unit,
    onOpenSlice: (CategorySlice) -> Unit,
) {
    val dimens = LocalDimens.current
    ReportCard {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sparkle()
                Spacer(Modifier.width(8.dp))
                OilText(
                    text = selectionLabel?.let { "$it${if (income) "收入" else "支出"}分类" }
                        ?: "${if (income) "收入" else "支出"}分类构成",
                    style = OilTheme.typography.body.copy(color = TextPrimary),
                )
                Spacer(Modifier.weight(1f))
                SubCategoryPill(subCategory = subCategory, onSelect = onSubCategory)
            }
            Spacer(Modifier.height(4.dp))
            if (data.categories.isEmpty()) {
                ChartEmptyState(
                    if (subCategory) "当前周期还没有子分类数据" else "当前周期还没有分类数据",
                )
            } else {
                DonutChart(slices = data.categories, income = income)
                Spacer(Modifier.height(5.dp))
                // 排序移进 remember：原来直接写在组合体里，DonutCard 每次重组（切 Tab、
                // 点切片、父级任意状态变化）都要重排一遍。categories 引用不变就不重排。
                val sortedSlices = remember(data.categories) {
                    data.categories.sortedByDescending { it.amount }
                }
                sortedSlices.forEachIndexed { index, slice ->
                    key(slice.displayName) {
                        CategoryRow(
                            rank = index + 1,
                            slice = slice,
                            detailEnabled = detailsEnabled,
                            onOpen = { onOpenSlice(slice) },
                        )
                        if (index != sortedSlices.lastIndex) Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChartEmptyState(message: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        OilText(
            text = "暂无数据",
            style = OilTheme.typography.bodyStrong,
            color = TextPrimary,
        )
        Spacer(Modifier.height(6.dp))
        OilText(
            text = message,
            style = OilTheme.typography.caption,
            color = TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun SubCategoryPill(subCategory: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AccentSoft)
            .padding(4.dp),
    ) {
        listOf(false to "主分类", true to "子分类").forEach { (isSub, label) ->
            val selected = subCategory == isSub
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) AccentBlue else Color.Transparent)
                    .clickable { onSelect(isSub) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                OilText(
                    text = label,
                    style =OilTheme.typography.label.copy(color = if (selected) CurrentColors.onAccent else TextSecondary),
                )
            }
        }
    }
}

@Composable
private fun DonutChart(slices: List<CategorySlice>, income: Boolean) {
    val textMeasurer = rememberTextMeasurer()
    val centerAmountStyle = OilTheme.typography.listAmount.copy(color = TextPrimary)
    val centerLabelStyle = OilTheme.typography.label.copy(color = CurrentColors.textTertiary)
    val total = slices.sumOf { it.amount }
    Box(modifier = Modifier.fillMaxWidth().height(176.dp)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            if (slices.isEmpty()) return@Canvas
            val stroke = 22.dp.toPx()
            val center = Offset(size.width / 2, size.height / 2)
            val radius = (size.height / 2 - stroke / 2 - 8.dp.toPx())
                .coerceAtMost(size.width / 2 - stroke / 2 - 8.dp.toPx())

            // 归一化到 360°，避免百分比累计误差在闭合处留下缺口
            val totalPercent = slices.sumOf { it.percent.toDouble() }.coerceAtLeast(0.0001)
            val sweeps = FloatArray(slices.size)
            var angle = -90f
            slices.forEachIndexed { i, slice ->
                val sweep = (slice.percent / totalPercent * 360.0).toFloat()
                sweeps[i] = sweep
                angle += sweep
            }

            var start = -90f
            slices.forEachIndexed { i, slice ->
                // 每段之间留一条细白间隙，小扇形按比例收窄，不再被切掉一大块
                val gap = (sweeps[i] * 0.14f).coerceIn(0.5f, 1.6f)
                drawArc(
                    color = slice.color,
                    startAngle = start + gap / 2f,
                    sweepAngle = (sweeps[i] - gap).coerceAtLeast(0.3f),
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = stroke, cap = StrokeCap.Butt),
                )
                start += sweeps[i]
            }

            // 中心留白：放置合计金额
            val amountLayout = textMeasurer.measure("%,.2f".format(total), centerAmountStyle)
            val capLayout = textMeasurer.measure(if (income) "收入合计" else "支出合计", centerLabelStyle)
            val blockHeight = amountLayout.size.height + 3.dp.toPx() + capLayout.size.height
            val blockTop = center.y - blockHeight / 2f
            drawText(
                textLayoutResult = amountLayout,
                topLeft = Offset(center.x - amountLayout.size.width / 2f, blockTop),
            )
            drawText(
                textLayoutResult = capLayout,
                topLeft = Offset(
                    center.x - capLayout.size.width / 2f,
                    blockTop + amountLayout.size.height + 3.dp.toPx(),
                ),
            )

        }
    }
}

@Composable
private fun CategoryRow(
    rank: Int,
    slice: CategorySlice,
    detailEnabled: Boolean,
    onOpen: () -> Unit,
) {
    val dimens = LocalDimens.current
    val rowShape = RoundedCornerShape(dimens.radiusSmall)
    val interactionSource = remember { MutableInteractionSource() }
    val actionLabel = "查看${slice.displayName}分类明细"
    val summaryText = remember(slice.percent, slice.amount) {
        "%.2f%% · %,.2f".format(slice.percent, slice.amount)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(rowShape)
                .clickable(
                    enabled = detailEnabled,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClickLabel = actionLabel.takeIf { detailEnabled },
                ) {
                    onOpen()
                }
                .semantics {
                    if (detailEnabled) {
                        role = Role.Button
                    }
                }
                .padding(vertical = dimens.gapSmall / 2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OilText(
                text = "$rank",
                style = OilTheme.typography.label.copy(color = TextSecondary),
                modifier = Modifier.width(20.dp),
            )
            OilIconBadge(size = 38.dp, borderColor = slice.color) {
                OilText(text = slice.emoji, style = OilTheme.typography.sectionTitle)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OilText(
                        text = slice.displayName,
                        style = OilTheme.typography.body.copy(color = TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    OilText(
                        text = "${slice.count}笔",
                        style = OilTheme.typography.label.copy(color = TextSecondary),
                    )
                    Spacer(Modifier.weight(1f))
                    OilText(
                        text = summaryText,
                        style = OilTheme.typography.label.copy(
                            color = TextPrimary,
                            fontFeatureSettings = "tnum",
                        ),
                    )
                    if (detailEnabled) {
                        ReportChevron(
                            tint = TextSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    } else {
                        Spacer(Modifier.width(14.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(TrackGray),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((slice.percent / 100f).coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .background(slice.color),
                    )
                }
            }
        }

    }
}

private fun toReportData(
    aggregate: ReportAggregate,
    tab: Int,
    income: Boolean,
    subCategory: Boolean,
): ReportData {
    val trend = when (tab) {
        0 -> aggregate.trend.map { TrendPoint(it.bucket.takeLast(5).replace("-", "."), it.total) }
        1 -> {
            if (aggregate.trend.isEmpty()) emptyList()
            else {
                val grouped = aggregate.trend.chunked(3).map { chunk ->
                    val label = chunk.first().bucket.takeLast(5).replace("-", ".")
                    TrendPoint(label, chunk.sumOf { it.total })
                }
                grouped
            }
        }
        else -> aggregate.trend.map { bucket ->
            val month = bucket.bucket.substringAfter("-").toIntOrNull() ?: 0
            TrendPoint("${month}月", bucket.total)
        }
    }
    val bars = aggregate.bars.map { bucket ->
        val label = when (tab) {
            0 -> bucket.bucket.substringAfter("-").toIntOrNull()?.let { "${it}周" } ?: bucket.bucket
            1 -> bucket.bucket.substringAfter("-").toIntOrNull()?.let { "${it}月" } ?: bucket.bucket
            else -> bucket.bucket
        }
        TrendPoint(label, bucket.total, bucketKey = bucket.bucket)
    }
    val categories = if (subCategory) {
        toSubCategorySlices(aggregate)
    } else {
        toMainCategorySlices(aggregate)
    }
    return ReportData(
        periodLabel = aggregate.periodLabel,
        periodName = aggregate.periodName,
        compareLabel = aggregate.compareLabel,
        total = aggregate.total,
        dailyAvg = if (aggregate.dayCount > 0) aggregate.total / aggregate.dayCount else 0.0,
        changeAmount = aggregate.total - aggregate.previousTotal,
        balance = aggregate.income - aggregate.expense,
        trend = trend,
        bars = bars,
        categories = categories,
    )
}

private fun categorySlicesFromBreakdowns(
    breakdowns: List<CategoryBreakdown>,
    subCategory: Boolean,
): List<CategorySlice> {
    val aggregate = ReportAggregate(
        total = breakdowns.sumOf { it.total },
        categories = breakdowns.map { CategoryAgg(it.name, it.total, it.count) },
        categoryBreakdowns = breakdowns,
    )
    return if (subCategory) {
        toSubCategorySlices(aggregate)
    } else {
        toMainCategorySlices(aggregate)
    }
}

/** 主分类模式保留 Top6 + 其他逻辑，同时把子分类挂到对应主分类。 */
internal fun toMainCategorySlices(aggregate: ReportAggregate): List<CategorySlice> {
    val total = aggregate.categories.sumOf { it.total }.coerceAtLeast(0.0001)
    val breakdowns = aggregate.categoryBreakdowns.associateBy { it.name }
    val sources = aggregate.categories.take(6)
        .map { category -> categorySource(category, breakdowns) }
        .toMutableList()
    val tail = aggregate.categories.drop(6)
    if (tail.isNotEmpty()) {
        val tailSources = tail.map { category -> categorySource(category, breakdowns) }
        val tailAmount = tail.sumOf { it.total }
        val tailCount = tail.sumOf { it.count }
        val otherIndex = sources.indexOfFirst { it.aggregate.name == "其他" }
        if (otherIndex >= 0) {
            val existing = sources[otherIndex]
            val mergedTotal = existing.aggregate.total + tailAmount
            sources[otherIndex] = CategorySource(
                aggregate = existing.aggregate.copy(
                    total = mergedTotal,
                    count = existing.aggregate.count + tailCount,
                ),
                subCategories = mergeSubCategories(
                    existing.subCategories + tailSources.flatMap { it.subCategories },
                    mergedTotal,
                ),
                sourceCategories = (existing.sourceCategories +
                    tailSources.flatMap { it.sourceCategories }).distinct(),
            )
        } else {
            sources += CategorySource(
                aggregate = tail.first().copy(
                    name = "其他",
                    total = tailAmount,
                    count = tailCount,
                ),
                subCategories = mergeSubCategories(
                    tailSources.flatMap { it.subCategories },
                    tailAmount,
                ),
                sourceCategories = tailSources.flatMap { it.sourceCategories }.distinct(),
            )
        }
    }

    val usedColors = mutableListOf<Color>()
    return sources.map { source ->
        val category = source.aggregate
        CategorySlice(
            name = category.name.ifBlank { "其他" },
            emoji = categoryEmoji(category.name),
            color = allocateCategoryColor(category.name, usedColors),
            amount = category.total,
            count = category.count,
            percent = (category.total / total * 100f).toFloat(),
            subCategories = source.subCategories,
            sourceCategories = source.sourceCategories,
        )
    }
}

/** 子分类模式把所有真实非空子分类展平，并用全量分类总额重算占比。 */
internal fun toSubCategorySlices(aggregate: ReportAggregate): List<CategorySlice> {
    if (aggregate.categoryBreakdowns.none { it.hasSubCategories }) return emptyList()
    val rows = aggregate.categoryBreakdowns.flatMap { breakdown ->
        breakdown.subCategories.map { child -> breakdown to child }
    }
    val total = rows.sumOf { it.second.total }.coerceAtLeast(0.0001)
    val mainTotal = aggregate.categories.sumOf { it.total }.coerceAtLeast(0.0001)
    val usedColors = mutableListOf<Color>()
    return rows.map { (breakdown, child) ->
        val childName = child.name?.takeIf { it.isNotBlank() } ?: "未分类"
        CategorySlice(
            name = breakdown.name.ifBlank { "其他" },
            displayName = "${breakdown.name.ifBlank { "其他" }} · $childName",
            emoji = CategoryStore.subCategoryEmoji(childName),
            color = allocateCategoryColor(breakdown.name, usedColors),
            amount = child.total,
            count = child.count,
            percent = (child.total / total * 100f).toFloat(),
            mainCategoryPercent = (breakdown.total / mainTotal * 100f).toFloat(),
            sourceCategories = listOf(breakdown.name.ifBlank { "其他" }),
            subCategoryName = child.name?.takeIf { it.isNotBlank() },
            subCategoryOnly = true,
        )
    }.sortedByDescending { it.amount }
}

private fun categorySource(
    category: CategoryAgg,
    breakdowns: Map<String, CategoryBreakdown>,
): CategorySource {
    val children = breakdowns[category.name]?.subCategories.orEmpty().ifEmpty {
        if (category.total > 0.0) {
            listOf(SubCategoryShare(null, category.total, category.count, 100f))
        } else {
            emptyList()
        }
    }
    return CategorySource(
        aggregate = category,
        subCategories = children,
        sourceCategories = listOf(category.name.ifBlank { "其他" }),
    )
}

private fun mergeSubCategories(
    shares: List<SubCategoryShare>,
    total: Double,
): List<SubCategoryShare> =
    shares.groupBy { it.name?.takeIf { name -> name.isNotBlank() } }
        .map { (name, group) ->
            val amount = group.sumOf { it.total }
            val count = group.sumOf { it.count }
            SubCategoryShare(
                name = name,
                total = amount,
                count = count,
                percent = if (total > 0.0) (amount / total * 100.0).toFloat() else 0f,
            )
        }
        .sortedWith(compareByDescending<SubCategoryShare> { it.total }.thenBy { it.name.orEmpty() })

private fun allocateCategoryColor(name: String, usedColors: MutableList<Color>): Color {
    val base = categoryColor(name)
    val color = if (base in usedColors) {
        DonutPalette.firstOrNull { it !in usedColors } ?: base
    } else {
        base
    }
    usedColors += color
    return color
}

private fun categoryEmoji(category: String): String = when (category) {
    "餐饮" -> "🍜"
    "购物" -> "🛍️"
    "转账" -> "💸"
    "交通" -> "🚌"
    "消费" -> "💳"
    "人情社交" -> "👥"
    "娱乐" -> "🎮"
    "教育" -> "📚"
    "通讯" -> "📱"
    "美容" -> "💄"
    "医疗" -> "🏥"
    "红包" -> "🧧"
    "旅行" -> "✈️"
    "宠物" -> "🐾"
    "住房" -> "🏠"
    "代付" -> "🤝"
    "投资" -> "📈"
    "借出" -> "📤"
    "还债" -> "💰"
    "亲子" -> "👨‍👩‍👧"
    "工资", "薪资" -> "💼"
    "退款" -> "↩️"
    "理财" -> "📈"
    "借入" -> "📥"
    "收债" -> "📤"
    "提现" -> "💵"
    "还款" -> "💳"
    "充值" -> "⚡"
    else -> "⚪"
}

private fun categoryColor(category: String): Color = when (category) {
    "餐饮" -> CurrentColors.chart3
    "购物" -> CurrentColors.chart4
    "转账" -> AccentBlue
    "交通" -> CurrentColors.chart5
    "红包" -> CurrentColors.danger
    "旅行" -> CurrentColors.chart5
    "医疗" -> CurrentColors.danger
    "教育" -> CurrentColors.chart4
    "娱乐" -> CurrentColors.chart3
    "薪资", "工资" -> CurrentColors.chart2
    "理财", "投资" -> CurrentColors.chart4
    "退款" -> CurrentColors.chart2
    "提现", "充值" -> CurrentColors.chart3
    else -> CurrentColors.chart5
}

private val detailNoteSpaceRegex = Regex("\\s+")
private val bankEnvelopeRegex = Regex("""^[【\[]?[^】\]]{1,20}(?:银行|信用社)[】\]]?\s*""")
private val accountRegex = Regex("""您(?:的)?账户\s*[\d*]+\s*""")
private val detailDateRegex = Regex("""(?:\d{4}[-/年])?\d{1,2}(?:月|[-/])\d{1,2}日?""")
private val detailTimeRegex = Regex("""(?:上午|下午)?\d{1,2}:\d{2}(?::\d{2})?""")
private val detailAmountRegex = Regex("""(?:人民币)?\s*[¥￥]?\s*\d[\d,]*(?:\.\d{1,2})?\s*元""")
private val currencyAmountRegex = Regex("""[¥￥]\s*\d[\d,]*(?:\.\d{1,2})?""")
private val transactionNoiseRegex = Regex(
    """发生快捷支付扣款|快捷支付扣款|快捷支付|交易成功|扣款成功|消费成功|消费|转账""",
)
private val merchantAfterFlowingRegex = Regex(
    """(?:在|给|向(?!您))\s*([^，,。；;\n]{1,40}?)\s*(?:消费|扣款|转账|支付)(?=\s*[¥￥]?\s*\d)""",
)
private val merchantAfterAmountRegex = Regex(
    """(?:快捷支付扣款|消费|支付|扣款)(?:人民币)?\s*[¥￥]?\s*\d[\d,]*(?:\.\d{1,2})?\s*元?[，,]\s*([^，,。；;]+)""",
)
private val merchantLabelRegex = Regex(
    """(?:商户(?:名称|信息)?|交易商户|收款方|对方户名)\s*[：:]?""",
)
private val leadingMerchantLabelRegex = Regex(
    """^(?:商户(?:名称|信息)?|交易商户|收款方|对方户名)\s*[：:]""",
)
private val bankBalanceNoiseRegex = Regex("""余额|可用额度|积分|客服|如有疑问|账单""")
private val implausibleMerchantPrefixes = listOf(
    "余额", "可用额度", "积分", "客服", "如有疑问", "账单", "累计", "交易",
)
private val meaninglessDetailTitles = setOf(
    "消费", "支付", "付款", "扣款", "转账", "余额", "可用额度",
)

/** 只供报表明细展示，不改变数据库里的原始备注。 */
internal fun formatLedgerEntryTitle(note: String, fallbackCategory: String): String {
    val normalized = normalizeDetailNote(note)
    if (normalized.isBlank()) return fallbackCategory
    if (!isBankDetailNote(normalized)) return normalized

    extractMerchant(normalized)?.let { return it }

    val cleaned = normalized
        .replace(bankEnvelopeRegex, "")
        .replace(accountRegex, "")
        .replace(detailDateRegex, " ")
        .replace(detailTimeRegex, " ")
        .replace(detailAmountRegex, " ")
        .replace(currencyAmountRegex, " ")
        .replace(transactionNoiseRegex, " ")
        .replace(merchantLabelRegex, " ")
        .replace(bankBalanceNoiseRegex, " ")
        .replace(detailNoteSpaceRegex, " ")
        .trim(' ', '，', ',', '。', '.', '；', ';', '：', ':')

    return cleaned.takeIf { it.length >= 2 && it !in meaninglessDetailTitles }
        ?: fallbackCategory
}

internal fun normalizeDetailNote(note: String): String =
    note.replace(detailNoteSpaceRegex, " ").trim()

private fun extractMerchant(note: String): String? {
    val labels = listOf(
        "商户名称：", "商户名称:",
        "商户信息：", "商户信息:",
        "交易商户：", "交易商户:",
        "收款方：", "收款方:",
        "对方户名：", "对方户名:",
        "商户：", "商户:",
    )
    labels.forEach { label ->
        val start = note.indexOf(label, ignoreCase = true)
        if (start >= 0) {
            val merchant = note
                .substring(start + label.length)
                .substringBefore('，')
                .substringBefore(',')
                .substringBefore('。')
                .substringBefore('；')
                .substringBefore(';')
                .trim()
            if (isPlausibleMerchant(merchant)) return merchant
        }
    }
    val flowing = merchantAfterFlowingRegex.find(note)?.groupValues?.getOrNull(1)?.trim()
    if (flowing != null && isPlausibleMerchant(flowing)) return flowing
    return merchantAfterAmountRegex.find(note)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.takeIf(::isPlausibleMerchant)
}

private fun isPlausibleMerchant(value: String): Boolean {
    val merchant = value.trim()
    return merchant.length in 2..40 &&
        !leadingMerchantLabelRegex.containsMatchIn(merchant) &&
        implausibleMerchantPrefixes.none { merchant.startsWith(it) } &&
        merchant !in meaninglessDetailTitles
}

internal fun isBankDetailNote(note: String): Boolean =
    bankEnvelopeRegex.containsMatchIn(note) ||
        accountRegex.containsMatchIn(note) ||
        transactionNoiseRegex.containsMatchIn(note)
