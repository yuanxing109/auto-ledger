package com.eta.autoledger.ui


import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilDialogTransition
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilIconBadge
import com.eta.autoledger.ui.components.OilScaffold
import com.eta.autoledger.ui.components.OilBottomBar
import com.eta.autoledger.ui.components.OilNavItem
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTopBar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.ui.screen.AddScreen
import com.eta.autoledger.ui.screen.EntryEditorScreen
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.screenshot.VisionHelper
import com.eta.autoledger.screenshot.ScreenshotConfirmationDialog
import com.eta.autoledger.screenshot.ScreenshotDialogState
import com.eta.autoledger.screenshot.ScreenshotEntryCommitter
import com.eta.autoledger.screenshot.ScreenshotResultMode
import com.eta.autoledger.settings.SettingsPage
import com.eta.autoledger.settings.SettingsScreen
import com.eta.autoledger.ui.screen.HomeScreen
import com.eta.autoledger.ui.screen.ReportDetailScreen
import com.eta.autoledger.ui.screen.ReportDetailTarget
import com.eta.autoledger.ui.screen.ReportScreen
import com.eta.autoledger.ui.screen.ReportScreenState
import com.eta.autoledger.ui.screen.SearchScreen
import com.eta.autoledger.ui.theme.AppTheme
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.theme.LocalOilWallpaperActive
import com.eta.autoledger.ui.window.LedgerSnackbar
import com.eta.autoledger.ui.window.LedgerSnackbarHost
import com.eta.autoledger.ui.window.LocalSnackbar
import com.eta.autoledger.viewmodel.HomeViewModel
import java.util.UUID

private data class Tab(
    val label: String,
    val icon: ImageVector,
)


@Composable
fun LedgerApp(
    openAiSettings: Boolean = false,
    openAddRequest: Int = 0,
    openEditEntry: LedgerEntry? = null,
    onEditEntryConsumed: () -> Unit = {},
    editEntryError: String? = null,
    onEditEntryErrorConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val prefs = remember { AppPrefs.get(context) }
    // 全站唯一主题根：解析「外观」模式并注入 Oil 色板与字体 Token。
    AppTheme(mode = prefs.themeMode) {
        var selected by rememberSaveable { mutableIntStateOf(0) }
        var showSettings by rememberSaveable { mutableStateOf(openAiSettings) }
        var settingsPage by rememberSaveable {
            mutableStateOf(if (openAiSettings) SettingsPage.Ai else SettingsPage.Main)
        }
        var showAiSheet by remember { mutableStateOf(false) }
        var showSearch by remember { mutableStateOf(false) }
        var screenshotDialog by remember { mutableStateOf<ScreenshotDialogState?>(null) }
        var editingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
        var lastEditingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
        var reportDetailTarget by remember { mutableStateOf<ReportDetailTarget?>(null) }
        var lastReportDetailTarget by remember { mutableStateOf<ReportDetailTarget?>(null) }
        LaunchedEffect(editingEntry) {
            if (editingEntry != null) lastEditingEntry = editingEntry
        }
        LaunchedEffect(reportDetailTarget) {
            if (reportDetailTarget != null) lastReportDetailTarget = reportDetailTarget
        }
        val homeViewModel: HomeViewModel = viewModel()
        val ledgerDataVersion by homeViewModel.dataVersion.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        // 全局 Snackbar：自己维护「同一时刻只有一条」的模型（见 LedgerSnackbar），
        // 新提示直接顶掉旧的，不会在屏幕里排队堆叠。
        val snackbar = remember { LedgerSnackbar() }
        val openEditor = remember {
            { entry: LedgerEntry -> editingEntry = entry }
        }

        LaunchedEffect(openAddRequest) {
            if (openAddRequest > 0) {
                showSettings = false
                showSearch = false
                showAiSheet = false
                selected = 1
            }
        }
        // 通知「编辑」动作直达编辑层；账目对象由 MainActivity 从库里读出后传入。
        LaunchedEffect(openEditEntry) {
            if (openEditEntry != null) {
                showSettings = false
                showSearch = false
                selected = 0
                editingEntry = openEditEntry
                // 编辑页已打开，立刻消费这次一次性导航请求
                onEditEntryConsumed()
            }
        }
        // 通知「编辑」对应的账单已被删除时，用统一 Snackbar 提示，避免静默失败
        LaunchedEffect(editEntryError) {
            editEntryError?.let { message ->
                snackbar.show(message)
                onEditEntryErrorConsumed()
            }
        }
        fun analyzeImage(uri: Uri) {
            scope.launch {
                Toast.makeText(context, "正在交给 AI 识别…", Toast.LENGTH_SHORT).show()
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val prefs = AppPrefs.get(context)
                        if (prefs.aiBaseUrl.isBlank() || prefs.aiModel.isBlank()) {
                            error("请先在设置中配置 AI 模型")
                        }
                        val base64 = VisionHelper.readImageBase64(context, uri)
                        VisionHelper.callVisionModel(
                            prefs = prefs,
                            base64 = base64,
                            mime = VisionHelper.MIME_JPEG,
                            expenseCategories = CategoryStore.names(context, 0),
                            incomeCategories = CategoryStore.names(context, 1),
                        )
                    }
                }
                val mode = AppPrefs.get(context).screenshotResultMode
                result.onSuccess { entries ->
                    if (mode == ScreenshotResultMode.DIALOG) {
                        screenshotDialog = ScreenshotDialogState(entries)
                    } else {
                        VisionHelper.postResult(context, entries, null)
                    }
                }
                    .onFailure { t ->
                        val message = VisionHelper.userFacingError(t)
                        if (mode == ScreenshotResultMode.DIALOG) {
                            screenshotDialog = ScreenshotDialogState(emptyList(), message)
                        } else {
                            VisionHelper.postResult(context, null, message)
                        }
                    }
            }
        }
        val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let { analyzeImage(it) }
        }
        var cameraUri by remember { mutableStateOf<Uri?>(null) }
        val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            cameraUri?.let { if (ok) analyzeImage(it) }
        }
        fun pickImageVision() {
            showAiSheet = false
            imagePicker.launch("image/*")
        }
        fun captureVision() {
            showAiSheet = false
            val photos = File(context.cacheDir, "photos").apply { mkdirs() }
            val file = File(photos, "photo_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            cameraUri = uri
            cameraLauncher.launch(uri)
        }
        BackHandler(enabled = selected != 0) { selected = 0 }
        BackHandler(enabled = reportDetailTarget != null) { reportDetailTarget = null }

        var reportTab by rememberSaveable { mutableIntStateOf(1) }
        val reportScreenState = remember { ReportScreenState() }
        val reportShareRequests = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
        val tabs = listOf(
            Tab("记账", OilIcons.Home),
            Tab("记一笔", OilIcons.Add),
            Tab("报表", OilIcons.GridView),
        )

        // 系统「移除动画」开关：开发者选项 / 无障碍里的 animator_duration_scale 为 0 时，
        // ValueAnimator.getDurationScale() 返回 0f。此时把过渡时长压到 0，等价于瞬时切换。
        // 三处转场（overlay / 底部页签 / 报表周期）共用 rememberMotionDuration，
        // 避免出现「主页动画关了、报表页还在淡入」这种不一致。
        val overlayDuration = rememberMotionDuration(200)
        val pageDuration = rememberMotionDuration(180)
        val overlay = when {
            editingEntry != null -> 3
            reportDetailTarget != null -> 4
            showSettings -> 1
            showSearch -> 2
            else -> 0
        }
        OilAppShell {
            CompositionLocalProvider(
                LocalSnackbar provides snackbar,
                LocalOilWallpaperActive provides prefs.customBackgroundPath.isNotBlank(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LedgerBackdrop(path = prefs.customBackgroundPath)
                AnimatedContent(
                    targetState = overlay,
                    transitionSpec = { fadeIn(tween(overlayDuration)) togetherWith fadeOut(tween(overlayDuration)) },
                    label = "overlay",
                ) { page ->
                    when (page) {
                        1 -> SettingsScreen(
                            initialPage = settingsPage,
                            onClose = { showSettings = false },
                        )

                        2 -> SearchScreen(
                            onClose = { showSearch = false },
                            onEditEntry = openEditor,
                        )

                        3 -> lastEditingEntry?.let { entry ->
                            EntryEditorScreen(
                                entry = entry,
                                onClose = { editingEntry = null },
                                onSave = { updated ->
                                    homeViewModel.updateEntry(updated)
                                    editingEntry = null
                                    scope.launch { snackbar.show("已更新") }
                                },
                                onDelete = {
                                    editingEntry = null
                                    scope.launch {
                                        val snapshot = homeViewModel.deleteEntry(entry.id).await()
                                        if (snackbar.showUndo("已删除")) {
                                            homeViewModel.restoreEntry(snapshot ?: entry)
                                        }
                                    }
                                },
                                onReleaseTransfer = entry.transferPairId?.let { pairId ->
                                    {
                                        editingEntry = null
                                        scope.launch {
                                            val released = runCatching {
                                                homeViewModel.releaseTransferPair(pairId).await()
                                            }.getOrNull()
                                            if (released != null && released > 0) {
                                                snackbar.show("已解除内部转账合并")
                                            }
                                        }
                                    }
                                },
                            )
                        } ?: Box(Modifier.fillMaxSize())

                        4 -> lastReportDetailTarget?.let { target ->
                            ReportDetailScreen(
                                target = target,
                                contentVersion = ledgerDataVersion.count.toLong() * 1_000_000L +
                                    ledgerDataVersion.editTick,
                                onBack = { reportDetailTarget = null },
                                onEditEntry = openEditor,
                                onTargetChange = { reportDetailTarget = it },
                            )
                        } ?: Box(Modifier.fillMaxSize())

                        else -> OilScaffold(
                            containerColor = Color.Transparent,
                            topBar = {
                                if (selected == 2) {
                                    OilTopBar(
                                        title = "收支报表",
                                        actions = {
                                            com.eta.autoledger.ui.components.OilIconButton(
                                                icon = ReportShareIcon,
                                                contentDescription = "分享报表",
                                                onClick = { reportShareRequests.tryEmit(Unit) },
                                            )
                                        },
                                    )
                                } else {
                                    OilTopBar(
                                        title = tabs[selected].label,
                                        navigationIcon = if (selected == 1) OilIcons.Back else null,
                                        onNavigationClick = { selected = 0 },
                                        actions = {
                                            com.eta.autoledger.ui.components.OilIconButton(
                                                icon = AiScanIcon,
                                                contentDescription = "AI识图",
                                                onClick = { showAiSheet = true },
                                            )
                                            if (selected == 0) {
                                                com.eta.autoledger.ui.components.OilIconButton(
                                                    icon = OilIcons.Settings,
                                                    contentDescription = "设置",
                                                    onClick = {
                                                        settingsPage = SettingsPage.Main
                                                        showSettings = true
                                                    },
                                                )
                                            }

                                        },
                                    )
                                }
                            },
                            bottomBar = {
                                if (selected != 1) {
                                    OilBottomBar(
                                        items = tabs.map { OilNavItem(it.label, it.icon) },
                                        selectedIndex = selected,
                                        onSelected = { selected = it },
                                    )
                                }
                            },
                        ) { padding ->
                            AnimatedContent(
                                targetState = selected,
                                transitionSpec = {
                                    // 左右滑动 + 淡入淡出：让用户感知「往左/往右切了一页」。
                                    // 方向由目标页与当前页的序号差决定 —— 从首页点到报表往左滑，
                                    // 从报表回首页往右滑，符合底部导航的空间隐喻。
                                    // 纯 fade 的问题是没有方向感，三个页签看起来像同一个页面在换内容。
                                    val forward = targetState > initialState
                                    val dir = if (forward) 1 else -1
                                    // 滑动距离只用页宽的 1/6：整屏平移在快速连点时会显得晃，
                                    // 小位移 + 淡入足够表达方向，也更接近系统页签切换的手感。
                                    (slideInHorizontally(tween(pageDuration)) { full -> dir * full / 6 } +
                                        fadeIn(tween(pageDuration)))
                                        .togetherWith(
                                            slideOutHorizontally(tween(pageDuration)) { full -> -dir * full / 6 } +
                                                fadeOut(tween(pageDuration))
                                        )
                                },
                                label = "page",
                            ) { tab ->
                                when (tab) {
                                    0 -> HomeScreen(
                                        Modifier.padding(padding),
                                        onSearch = { showSearch = true },
                                        onEditEntry = openEditor,
                                    )
                                    1 -> AddScreen(
                                        modifier = Modifier.padding(padding),
                                        onDone = { selected = 0 },
                                        onManageCategories = {
                                            settingsPage = SettingsPage.Categories
                                            showSettings = true
                                        },
                                    )
                                    else -> ReportScreen(
                                        modifier = Modifier.padding(padding),
                                        tab = reportTab,
                                        onTab = { reportTab = it },
                                        shareRequests = reportShareRequests,
                                        onOpenCategoryDetail = { reportDetailTarget = it },
                                        state = reportScreenState,
                                    )
                                }
                            }
                        }
                    }
                }

                // 全局提示宿主挂在根层：主页 / 设置页 / 搜索页共用同一个出口，
                // 而且始终叠在内容之上，不会再像列表项一样堆进账目里。
                LedgerSnackbarHost(
                    snackbar = snackbar,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                    // 常驻组合、只切 show：这样关闭时 OilDialog 内部能播完退场再摘掉窗口。
                    // 外面再包一层 if (showAiSheet) 的话，一点关闭组件就被移出组合，退场动画没机会播。
                    AiActionSheet(
                        show = showAiSheet,
                        onDismiss = { showAiSheet = false },
                        onCamera = { captureVision() },
                        onGallery = { pickImageVision() },
                    )
                    val currentScreenshotDialog = screenshotDialog
                    ScreenshotConfirmationDialog(
                        show = currentScreenshotDialog != null,
                        entries = currentScreenshotDialog?.entries.orEmpty(),
                        error = currentScreenshotDialog?.error,
                        saving = currentScreenshotDialog?.saving == true,
                        saveError = currentScreenshotDialog?.saveError,
                        onDismiss = {
                            if (currentScreenshotDialog?.saving != true) screenshotDialog = null
                        },
                        onConfirm = { entries ->
                            val state = screenshotDialog
                            if (state != null && !state.saving && entries.isNotEmpty()) {
                                screenshotDialog = state.copy(saving = true, saveError = null)
                                scope.launch {
                                    val result = runCatching {
                                        withContext(Dispatchers.IO) {
                                            ScreenshotEntryCommitter.commitAndNotify(
                                                context,
                                                entries,
                                                UUID.randomUUID().toString(),
                                                preserveProvidedCategory = true,
                                            )
                                        }
                                    }
                                    result.onSuccess { committed ->
                                        if (committed) {
                                            screenshotDialog = null
                                            snackbar.show("已入账")
                                        } else {
                                            screenshotDialog = screenshotDialog?.copy(
                                                saving = false,
                                                saveError = "入账失败，请稍后重试",
                                            )
                                        }
                                    }.onFailure { failure ->
                                        screenshotDialog = screenshotDialog?.copy(
                                            saving = false,
                                            saveError = failure.message ?: failure.javaClass.simpleName,
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 静态位图背景。图片只解码一次，滚动和页面切换期间复用同一份 ImageBitmap。 */
@Composable
private fun LedgerBackdrop(path: String) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) {
            if (path.isBlank()) null else runCatching { decodeBackgroundBitmap(path) }.getOrNull()
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(OilTheme.colors.page)) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

private fun decodeBackgroundBitmap(path: String): ImageBitmap? {
    val file = File(path)
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (
        bounds.outWidth / sampleSize > MAX_BACKGROUND_EDGE ||
        bounds.outHeight / sampleSize > MAX_BACKGROUND_EDGE
    ) {
        sampleSize *= 2
    }
    val bitmap: Bitmap = BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    return bitmap.asImageBitmap()
}

private const val MAX_BACKGROUND_EDGE = 2048

@Composable
private fun AiActionSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
) {
    OilDialog(
        show = show,
        align = Alignment.BottomCenter,
        transition = OilDialogTransition.SlideFromBottom,
        widthFraction = 1f,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(14.dp, 12.dp),
        title = "识图记账",
        summary = "拍照或从相册选择账单图片。",
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AiSheetOption(OilIcons.Scan, "拍照识图", Modifier.weight(1f), onCamera)
            AiSheetOption(OilIcons.Photos, "从相册选择", Modifier.weight(1f), onGallery)
        }
        Spacer(Modifier.height(8.dp))
        OilButton(
            text = "取消",
            variant = OilButtonVariant.Secondary,
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AiSheetOption(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(OilTheme.shapes.control)
            .background(OilTheme.colors.surfaceMuted)
            .border(1.dp, OilTheme.colors.line, OilTheme.shapes.control)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OilIconBadge(
            size = 32.dp,
            borderColor = OilTheme.colors.line,
            backgroundColor = OilTheme.colors.surfaceMuted,
        ) {
            OilIcon(
                imageVector = icon,
                contentDescription = null,
                tint = OilTheme.colors.accent,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        OilText(
            text = label,
            style = OilTheme.typography.bodyStrong,
            color = OilTheme.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
