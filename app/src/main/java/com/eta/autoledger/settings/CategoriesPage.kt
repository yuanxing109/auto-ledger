package com.eta.autoledger.settings

import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.OilIcon
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.LedgerRepository
import com.eta.autoledger.ui.LedgerTheme
import com.eta.autoledger.ui.LocalDimens
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilIconBadge
import com.eta.autoledger.ui.components.OilTextField
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilChoiceChip
import com.eta.autoledger.ui.theme.LedgerDimens
import com.eta.autoledger.ui.window.LocalSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ManagedCategory(
    val name: String,
    val color: Color,
    val emoji: String,
    val isSystem: Boolean = false,
)

private data class PrimaryCategoryTarget(
    val sessionId: Int,
    val typeIndex: Int,
    val oldName: String?,
)

private data class SubCategoryTarget(
    val sessionId: Int,
    val typeIndex: Int,
    val category: String,
    val name: String?,
)

private data class SubCategoryDeleteRequest(
    val sessionId: Int,
    val typeIndex: Int,
    val category: String,
    val name: String,
    val billCount: Int,
    val targets: List<String>,
)

@Composable
internal fun LedgerCategoriesPage() {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val storeRevision by CategoryStore.revision.collectAsStateWithLifecycle()

    val expense = remember(storeRevision, context) { managedCategories(context, 0) }
    val income = remember(storeRevision, context) { managedCategories(context, 1) }
    val other = remember(storeRevision, context) { managedCategories(context, 2) }

    var selectedCategory by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var lastSelectedCategory by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var detailRevision by remember { mutableIntStateOf(0) }

    var editorTarget by remember { mutableStateOf<SubCategoryTarget?>(null) }
    var lastEditorTarget by remember { mutableStateOf<SubCategoryTarget?>(null) }
    var editorSession by remember { mutableIntStateOf(0) }
    var editorBusy by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }

    var deleteRequest by remember { mutableStateOf<SubCategoryDeleteRequest?>(null) }
    var lastDeleteRequest by remember { mutableStateOf<SubCategoryDeleteRequest?>(null) }
    var deleteSession by remember { mutableIntStateOf(0) }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }

    var primaryTarget by remember { mutableStateOf<PrimaryCategoryTarget?>(null) }
    var lastPrimaryTarget by remember { mutableStateOf<PrimaryCategoryTarget?>(null) }
    var primarySession by remember { mutableIntStateOf(0) }
    var primaryBusy by remember { mutableStateOf(false) }
    var primaryError by remember { mutableStateOf<String?>(null) }

    var primaryDeleteTarget by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var lastPrimaryDeleteTarget by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var primaryDeleteDestination by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedCategory) {
        if (selectedCategory != null) lastSelectedCategory = selectedCategory
    }
    LaunchedEffect(editorTarget) {
        if (editorTarget != null) lastEditorTarget = editorTarget
    }
    LaunchedEffect(deleteRequest) {
        if (deleteRequest != null) lastDeleteRequest = deleteRequest
    }
    LaunchedEffect(primaryTarget) {
        if (primaryTarget != null) lastPrimaryTarget = primaryTarget
    }
    LaunchedEffect(primaryDeleteTarget) {
        if (primaryDeleteTarget != null) lastPrimaryDeleteTarget = primaryDeleteTarget
    }

    fun closeEditor() {
        editorTarget = null
        editorBusy = false
        editorError = null
    }

    fun closeDeleteRequest() {
        deleteRequest = null
        deleteBusy = false
        deleteError = null
    }

    fun closePrimaryEditor() {
        primaryTarget = null
        primaryBusy = false
        primaryError = null
    }

    OilSettingsPageColumn {
        OilHintText("系统分类不可修改。点击分类管理子分类，也可以新增自定义分类。")
        CategorySection(
            "支出管理",
            expense,
            onManage = { selectedCategory = 0 to it },
            onAdd = {
                primaryError = null
                primarySession++
                primaryTarget = PrimaryCategoryTarget(primarySession, 0, null)
            },
        )
        CategorySection(
            "收入管理",
            income,
            onManage = { selectedCategory = 1 to it },
            onAdd = {
                primaryError = null
                primarySession++
                primaryTarget = PrimaryCategoryTarget(primarySession, 1, null)
            },
        )
        CategorySection(
            "其他管理",
            other,
            onManage = { selectedCategory = 2 to it },
            onAdd = {
                primaryError = null
                primarySession++
                primaryTarget = PrimaryCategoryTarget(primarySession, 2, null)
            },
        )
    }

    lastSelectedCategory?.let { (typeIndex, category) ->
        CategoryDetailSheet(
            show = selectedCategory != null,
            typeIndex = typeIndex,
            category = category,
            revision = detailRevision,
            onDismiss = { selectedCategory = null },
            onAdd = {
                editorError = null
                editorSession++
                editorTarget = SubCategoryTarget(editorSession, typeIndex, category, null)
            },
            onEdit = { name ->
                editorError = null
                editorSession++
                editorTarget = SubCategoryTarget(editorSession, typeIndex, category, name)
            },
            onEditPrimary = {
                primaryError = null
                primarySession++
                primaryTarget = PrimaryCategoryTarget(primarySession, typeIndex, category)
            },
            onDeletePrimary = {
                val targets = CategoryStore.defaults(typeIndex).filterNot { it == category }
                primaryDeleteDestination = targets.firstOrNull { it == "其他" } ?: targets.firstOrNull()
                primaryDeleteTarget = typeIndex to category
            },
        )
    }

    lastPrimaryTarget?.let { target ->
        PrimaryCategoryEditorDialog(
            show = primaryTarget != null,
            target = target,
            busy = primaryBusy,
            error = primaryError,
            onClearError = { primaryError = null },
            onDismiss = { if (!primaryBusy) closePrimaryEditor() },
            onSave = { rawName ->
                val value = CategoryStore.normalizePrimaryCategoryName(rawName)
                when {
                    value == null -> primaryError = "请输入分类名称"
                    target.oldName == value -> closePrimaryEditor()
                    else -> {
                        val validation = CategoryStore.primaryCategoryValidationError(
                            context,
                            target.typeIndex,
                            value,
                            target.oldName,
                        )
                        if (validation != null) {
                            primaryError = validation
                        } else if (target.oldName == null) {
                            if (CategoryStore.addPrimaryCategory(context, target.typeIndex, value)) {
                                detailRevision++
                                closePrimaryEditor()
                                scope.launch { snackbar.show("分类已保存：$value") }
                            } else {
                                primaryError = "保存失败，请稍后重试"
                            }
                        } else {
                            val oldName = target.oldName
                            primaryBusy = true
                            scope.launch {
                                val renamed = CategoryStore.renamePrimaryCategory(
                                    context,
                                    target.typeIndex,
                                    oldName,
                                    value,
                                )
                                if (!renamed) {
                                    primaryBusy = false
                                    primaryError = "重命名失败，请稍后重试"
                                    return@launch
                                }
                                val moved = withContext(Dispatchers.IO) {
                                    runCatching {
                                        LedgerRepository.movePrimaryCategoryBills(
                                            context = context,
                                            type = typeValue(target.typeIndex),
                                            source = oldName,
                                            target = value,
                                        )
                                    }
                                }
                                if (moved.isSuccess) {
                                    detailRevision++
                                    if (selectedCategory == (target.typeIndex to oldName)) {
                                        selectedCategory = target.typeIndex to value
                                    }
                                    closePrimaryEditor()
                                    snackbar.show("已重命名，并同步历史账单")
                                } else {
                                    CategoryStore.renamePrimaryCategory(
                                        context,
                                        target.typeIndex,
                                        value,
                                        oldName,
                                    )
                                    primaryBusy = false
                                    primaryError = "历史账单同步失败，请稍后重试"
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    lastPrimaryDeleteTarget?.let { (typeIndex, category) ->
        val targetCategories = CategoryStore.defaults(typeIndex).filterNot { it == category }
        val fallbackCategory = primaryDeleteDestination
            ?.takeIf { it in targetCategories }
            ?: targetCategories.firstOrNull { it == "其他" }
            ?: targetCategories.firstOrNull()
            ?: CategoryStore.defaults(typeIndex).first()
        PrimaryCategoryDeleteDialog(
            show = primaryDeleteTarget != null,
            category = category,
            fallbackCategory = fallbackCategory,
            targets = targetCategories,
            onTarget = { primaryDeleteDestination = it },
            busy = primaryBusy,
            onDismiss = {
                if (!primaryBusy) {
                    primaryDeleteTarget = null
                    primaryDeleteDestination = null
                }
            },
            onConfirm = {
                if (!primaryBusy) {
                    primaryBusy = true
                    scope.launch {
                        val children = CategoryStore.subCategories(context, typeIndex, category)
                        val deleted = CategoryStore.deletePrimaryCategory(context, typeIndex, category)
                        if (!deleted) {
                            primaryBusy = false
                            snackbar.show("删除失败，请稍后重试")
                            return@launch
                        }
                        val moved = withContext(Dispatchers.IO) {
                            runCatching {
                                LedgerRepository.movePrimaryCategoryToFallbackBills(
                                    context = context,
                                    type = typeValue(typeIndex),
                                    source = category,
                                    target = fallbackCategory,
                                )
                            }
                        }
                        if (moved.isSuccess) {
                            detailRevision++
                            selectedCategory = null
                            primaryDeleteTarget = null
                            primaryDeleteDestination = null
                            primaryBusy = false
                            snackbar.show("已删除分类，${moved.getOrDefault(0)} 笔账目迁移至 $fallbackCategory")
                        } else {
                            CategoryStore.addPrimaryCategory(context, typeIndex, category)
                            children.forEach { child ->
                                CategoryStore.addSubCategory(context, typeIndex, category, child)
                            }
                            primaryBusy = false
                            snackbar.show("迁移失败，已恢复分类定义")
                        }
                    }
                }
            },
        )
    }

    lastEditorTarget?.let { target ->
        SubCategoryEditorDialog(
            show = editorTarget != null,
            target = target,
            busy = editorBusy,
            error = editorError,
            onClearError = { editorError = null },
            onDismiss = { if (!editorBusy) closeEditor() },
            onSave = { rawName ->
                val value = CategoryStore.normalizeSubCategoryName(rawName)
                when {
                    value == null -> editorError = "请输入分类名称"
                    target.name == value -> closeEditor()
                    else -> {
                        val validation = CategoryStore.subCategoryValidationError(
                            context,
                            target.typeIndex,
                            target.category,
                            value,
                        )
                        if (validation != null) {
                            editorError = validation
                        } else if (target.name == null) {
                            if (CategoryStore.addSubCategory(context, target.typeIndex, target.category, value)) {
                                detailRevision++
                                closeEditor()
                                scope.launch { snackbar.show("已添加子分类：$value") }
                            } else {
                                editorError = "添加失败，请稍后重试"
                            }
                        } else {
                            editorBusy = true
                            val renamed = CategoryStore.renameSubCategory(
                                context,
                                target.typeIndex,
                                target.category,
                                target.name,
                                value,
                            )
                            if (!renamed) {
                                editorBusy = false
                                editorError = "重命名失败，请稍后重试"
                            } else {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching {
                                            LedgerRepository.moveSubCategoryBills(
                                                context = context,
                                                type = typeValue(target.typeIndex),
                                                category = target.category,
                                                source = target.name,
                                                target = value,
                                            )
                                        }
                                    }
                                    if (result.isSuccess) {
                                        detailRevision++
                                        closeEditor()
                                        snackbar.show("已重命名，并同步历史账单")
                                    } else {
                                        CategoryStore.renameSubCategory(
                                            context,
                                            target.typeIndex,
                                            target.category,
                                            value,
                                            target.name,
                                        )
                                        editorBusy = false
                                        editorError = "重命名失败，请稍后重试"
                                    }
                                }
                            }
                        }
                    }
                }
            },
            onDelete = target.name?.let { oldName ->
                {
                    if (!editorBusy) {
                        editorBusy = true
                        scope.launch {
                            val count = withContext(Dispatchers.IO) {
                                runCatching {
                                    LedgerRepository.countSubCategoryBills(
                                        context,
                                        typeValue(target.typeIndex),
                                        target.category,
                                        oldName,
                                    )
                                }
                            }
                            if (count.isFailure) {
                                editorBusy = false
                                editorError = "无法查询分类使用情况"
                                return@launch
                            }
                            val billCount = count.getOrDefault(0)
                            if (billCount == 0) {
                                val deleted = CategoryStore.deleteSubCategory(
                                    context,
                                    target.typeIndex,
                                    target.category,
                                    oldName,
                                )
                                val cleared = if (deleted) {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            LedgerRepository.moveSubCategoryBills(
                                                context = context,
                                                type = typeValue(target.typeIndex),
                                                category = target.category,
                                                source = oldName,
                                                target = null,
                                            )
                                        }
                                    }.isSuccess
                                } else {
                                    false
                                }
                                if (deleted && cleared) {
                                    detailRevision++
                                    closeEditor()
                                    snackbar.show("已删除子分类：$oldName")
                                } else {
                                    if (deleted) {
                                        CategoryStore.addSubCategory(
                                            context,
                                            target.typeIndex,
                                            target.category,
                                            oldName,
                                        )
                                    }
                                    editorBusy = false
                                    editorError = "删除失败，请稍后重试"
                                }
                            } else {
                                val targets = CategoryStore.subCategories(
                                    context,
                                    target.typeIndex,
                                    target.category,
                                )
                                    .filterNot { it == oldName }
                                editorBusy = false
                                closeEditor()
                                deleteError = null
                                deleteSession++
                                deleteRequest = SubCategoryDeleteRequest(
                                    sessionId = deleteSession,
                                    typeIndex = target.typeIndex,
                                    category = target.category,
                                    name = oldName,
                                    billCount = billCount,
                                    targets = targets,
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    lastDeleteRequest?.let { request ->
        SubCategoryDeleteDialog(
            show = deleteRequest != null,
            request = request,
            busy = deleteBusy,
            error = deleteError,
            onDismiss = { if (!deleteBusy) closeDeleteRequest() },
            onConfirm = { targetName ->
                if (!deleteBusy) {
                    deleteBusy = true
                    deleteError = null
                    scope.launch {
                        val deleted = CategoryStore.deleteSubCategory(
                            context,
                            request.typeIndex,
                            request.category,
                            request.name,
                        )
                        val moved = if (deleted) {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    LedgerRepository.moveSubCategoryBills(
                                        context = context,
                                        type = typeValue(request.typeIndex),
                                        category = request.category,
                                        source = request.name,
                                        target = targetName,
                                    )
                                }
                            }
                        } else {
                            Result.failure(IllegalStateException("分类树写入失败"))
                        }
                        if (deleted && moved.isSuccess) {
                            detailRevision++
                            closeDeleteRequest()
                            snackbar.show("已迁移 ${request.billCount} 笔账单并删除子分类")
                        } else {
                            if (deleted) {
                                CategoryStore.addSubCategory(
                                    context,
                                    request.typeIndex,
                                    request.category,
                                    request.name,
                                )
                            }
                            deleteBusy = false
                            deleteError = "迁移失败，请稍后重试"
                        }
                    }
                }
            },
        )
    }
}

private fun managedCategories(context: android.content.Context, typeIndex: Int): List<ManagedCategory> =
    CategoryStore.manualNames(context, typeIndex).map { name ->
        managedCategory(name, CategoryStore.isSystemPrimary(typeIndex, name))
    }

private fun managedCategory(name: String, isSystem: Boolean) = ManagedCategory(
    name = name,
    color = CategoryStore.color(name),
    emoji = CategoryStore.emoji(name),
    isSystem = isSystem,
)

private fun typeValue(typeIndex: Int): String = when (typeIndex) {
    1 -> "income"
    2 -> "other"
    else -> "expense"
}

@Composable
private fun CategorySection(
    title: String,
    items: List<ManagedCategory>,
    onManage: (String) -> Unit,
    onAdd: () -> Unit,
) {
    val cells = items + ManagedCategory(
        name = "添加",
        color = OilTheme.colors.accent,
        emoji = "+",
        isSystem = false,
    )
    OilText(
        text = title,
        style = OilTheme.typography.bodyStrong,
        color = OilTheme.colors.ink,
        modifier = Modifier.padding(start = LedgerDimens.xs, top = LedgerDimens.xs),
    )
    OilSettingsGroup {
        Column(
            modifier = Modifier.padding(
                horizontal = LocalDimens.current.gap,
                vertical = LocalDimens.current.gap,
            ),
        ) {
            cells.chunked(5).forEachIndexed { rowIndex, rowItems ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    rowItems.forEach { item ->
                        PrimaryCategoryCell(
                            item = item,
                            onClick = {
                                if (item.name == "添加") onAdd() else onManage(item.name)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(5 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
                if (rowIndex != cells.chunked(5).lastIndex) {
                    Spacer(Modifier.height(LocalDimens.current.gap))
                }
            }
        }
    }
}

@Composable
private fun PrimaryCategoryCell(
    item: ManagedCategory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dimens = LocalDimens.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(dimens.radiusSmall))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = dimens.gapSmall),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OilIconBadge(size = LedgerDimens.minTouch, borderColor = item.color) {
            OilText(
                text = item.emoji,
                style = OilTheme.typography.bodyStrong,
                color = if (item.name == "添加") OilTheme.colors.accent else OilTheme.colors.ink,
            )
        }
        Spacer(Modifier.height(LedgerDimens.xs))
        OilText(
            text = item.name,
            style = OilTheme.typography.caption,
            color = if (item.name == "添加" || !item.isSystem) {
                OilTheme.colors.accent
            } else {
                OilTheme.colors.inkMuted
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CategoryDetailSheet(
    show: Boolean,
    typeIndex: Int,
    category: String,
    revision: Int,
    onDismiss: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onEditPrimary: () -> Unit,
    onDeletePrimary: () -> Unit,
) {
    val context = LocalContext.current
    val dimens = LocalDimens.current
    val color = remember(category) { CategoryStore.color(category) }
    val emoji = remember(category) { CategoryStore.emoji(category) }
    val subCategories = remember(context, typeIndex, category, revision) {
        CategoryStore.subCategories(context, typeIndex, category)
    }
    val isSystemPrimary = CategoryStore.isSystemPrimary(typeIndex, category)
    val shape = RoundedCornerShape(topStart = dimens.radiusSheet, topEnd = dimens.radiusSheet)

    OilDialog(
        show = show,
        align = Alignment.BottomCenter,
        widthFraction = 1f,
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(dimens.cardPadding, dimens.cardPadding),
        panelColor = OilTheme.colors.surface,
        shape = shape,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    OilIconBadge(size = 56.dp, borderColor = color) {
                        OilText(text = emoji, style = OilTheme.typography.sectionTitle)
                    }
                    Spacer(Modifier.height(dimens.gapSmall))
                    OilText(text = category, style = OilTheme.typography.sectionTitle, color = OilTheme.colors.ink)
                    Spacer(Modifier.height(dimens.gapSmall))
                    OilText(
                        text = if (isSystemPrimary) {
                            "系统一级分类不可修改，可添加用户子分类"
                        } else {
                            "用户自定义一级分类，可重命名或删除"
                        },
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkMuted,
                        textAlign = TextAlign.Center,
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .heightIn(min = LedgerDimens.minTouch)
                        .clip(RoundedCornerShape(dimens.radiusSmall))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClick = onDismiss,
                        )
                        .padding(horizontal = dimens.gap),
                    contentAlignment = Alignment.Center,
                ) {
                    OilText(
                        text = "关闭",
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkMuted,
                    )
                }
            }

            if (!isSystemPrimary) {
                Spacer(Modifier.height(dimens.cardPadding))
                Row(horizontalArrangement = Arrangement.spacedBy(dimens.gap)) {
                    OilButton(
                        text = "重命名主分类",
                        onClick = onEditPrimary,
                        modifier = Modifier.weight(1f),
                        variant = OilButtonVariant.Secondary,
                    )
                    OilButton(
                        text = "删除主分类",
                        onClick = onDeletePrimary,
                        modifier = Modifier.weight(1f),
                        variant = OilButtonVariant.Danger,
                    )
                }
            }

            Spacer(Modifier.height(dimens.cardPadding))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(OilTheme.colors.divider),
            )
            Spacer(Modifier.height(dimens.cardPadding))

            Row(verticalAlignment = Alignment.CenterVertically) {
                OilText(
                    text = "子分类",
                    style = OilTheme.typography.bodyStrong,
                    color = OilTheme.colors.ink,
                )
                Spacer(Modifier.width(dimens.gapSmall))
                OilText(
                    text = if (isSystemPrimary) "默认项只读，用户新增项可管理" else "点击管理用户子分类",
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
            }
            Spacer(Modifier.height(dimens.cardPadding))

            if (subCategories.isEmpty()) {
                OilText(
                    text = "暂无二级分类，点击 + 添加。",
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
                Spacer(Modifier.height(dimens.gap))
            }

            SubCategoryGrid(
                typeIndex = typeIndex,
                category = category,
                color = color,
                names = subCategories,
                onAdd = onAdd,
                onEdit = onEdit,
            )
        }
    }
}

@Composable
private fun SubCategoryGrid(
    typeIndex: Int,
    category: String,
    color: Color,
    names: List<String>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
) {
    val dimens = LocalDimens.current
    val cells: List<String?> = names + listOf(null)
    Column(modifier = Modifier.fillMaxWidth()) {
        cells.chunked(5).forEachIndexed { rowIndex, rowItems ->
            Row(modifier = Modifier.fillMaxWidth()) {
                rowItems.forEach { name ->
                    SubCategoryCell(
                        category = category,
                        name = name,
                        editable = name == null || CategoryStore.isCustomSubCategory(typeIndex, category, name),
                        color = color,
                        emoji = name?.let(CategoryStore::subCategoryEmoji).orEmpty(),
                        onClick = { if (name == null) onAdd() else onEdit(name) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(5 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
            if (rowIndex != cells.chunked(5).lastIndex) {
                Spacer(Modifier.height(dimens.gap))
            }
        }
    }
}

@Composable
private fun SubCategoryCell(
    category: String,
    name: String?,
    editable: Boolean,
    color: Color,
    emoji: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dimens = LocalDimens.current
    val isAdd = name == null
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(dimens.radiusSmall))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                enabled = editable,
                onClick = onClick,
            )
            .padding(vertical = dimens.gapSmall),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OilIconBadge(
            size = LedgerDimens.minTouch,
            borderColor = if (isAdd) OilTheme.colors.accent else color,
        ) {
            if (isAdd) {
                OilIcon(
                    imageVector = OilIcons.Add,
                    contentDescription = "添加$category 子分类",
                    tint = OilTheme.colors.accent,
                    modifier = Modifier.size(LedgerDimens.lg),
                )
            } else {
                OilText(text = emoji, style = OilTheme.typography.bodyStrong)
            }
        }
        Spacer(Modifier.height(LedgerDimens.xs))
        OilText(
            text = name ?: "添加",
            style = OilTheme.typography.caption,
            color = if (editable) OilTheme.colors.inkMuted else OilTheme.colors.inkFaint,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PrimaryCategoryEditorDialog(
    show: Boolean,
    target: PrimaryCategoryTarget,
    busy: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val dimens = LocalDimens.current
    var name by remember(target.sessionId) { mutableStateOf(target.oldName.orEmpty()) }
    var localError by remember(target.sessionId) { mutableStateOf<String?>(null) }
    val shownError = localError ?: error

    OilDialog(
        show = show,
        dismissEnabled = !busy,
        title = if (target.oldName == null) "添加主分类" else "重命名主分类",
        summary = when (target.typeIndex) {
            1 -> "收入分类"
            2 -> "其他分类"
            else -> "支出分类"
        },
        outsideMargin = DpSize(dimens.pagePadding, dimens.cardPadding),
        panelColor = OilTheme.colors.surface,
        onDismissRequest = onDismiss,
    ) {
        OilTextField(
            value = name,
            onValueChange = {
                name = it
                localError = null
                onClearError()
            },
            placeholder = "输入主分类名称",
            supportingText = shownError,
            isError = shownError != null,
            enabled = !busy,
            singleLine = true,
        )
        Spacer(Modifier.height(dimens.cardPadding))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.gap)) {
            DialogAction(
                label = "取消",
                variant = OilButtonVariant.Secondary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            DialogAction(
                label = if (busy) "处理中…" else "保存",
                variant = OilButtonVariant.Primary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (name.isBlank()) localError = "请输入分类名称" else onSave(name)
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrimaryCategoryDeleteDialog(
    show: Boolean,
    category: String,
    fallbackCategory: String,
    targets: List<String>,
    onTarget: (String) -> Unit,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val dimens = LocalDimens.current
    OilDialog(
        show = show,
        dismissEnabled = !busy,
        title = "删除主分类？",
        summary = "删除“$category”后，相关账目会迁移至“$fallbackCategory”，用户子分类将清空。",
        outsideMargin = DpSize(dimens.pagePadding, dimens.cardPadding),
        panelColor = OilTheme.colors.surface,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(dimens.gapSmall),
                verticalArrangement = Arrangement.spacedBy(dimens.gapSmall),
            ) {
                targets.forEach { target ->
                    OilChoiceChip(
                        text = target,
                        selected = target == fallbackCategory,
                        onClick = { onTarget(target) },
                    )
                }
            }
        }
        Spacer(Modifier.height(dimens.cardPadding))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.gap)) {
            DialogAction(
                label = "取消",
                variant = OilButtonVariant.Secondary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            DialogAction(
                label = if (busy) "删除中…" else "删除分类",
                variant = OilButtonVariant.Danger,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = onConfirm,
            )
        }
    }
}

@Composable
private fun SubCategoryEditorDialog(
    show: Boolean,
    target: SubCategoryTarget,
    busy: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val dimens = LocalDimens.current
    var name by remember(target.sessionId) { mutableStateOf(target.name.orEmpty()) }
    var localError by remember(target.sessionId) { mutableStateOf<String?>(null) }
    val shownError = localError ?: error
    OilDialog(
        show = show,
        dismissEnabled = !busy,
        title = if (target.name == null) "添加子分类" else "管理子分类",
        summary = "所属一级分类：${target.category}",
        outsideMargin = DpSize(dimens.pagePadding, dimens.cardPadding),
        panelColor = OilTheme.colors.surface,
        onDismissRequest = onDismiss,
    ) {
        OilTextField(
            value = name,
            onValueChange = {
                name = it
                localError = null
                onClearError()
            },
            placeholder = "输入子分类名称",
            supportingText = shownError,
            isError = shownError != null,
            enabled = !busy,
            singleLine = true,
        )
        Spacer(Modifier.height(dimens.cardPadding))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.gap)) {
            if (onDelete != null) {
                DialogAction(
                    label = "删除",
                    variant = OilButtonVariant.Danger,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = onDelete,
                )
            }
            DialogAction(
                label = "取消",
                variant = OilButtonVariant.Secondary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            DialogAction(
                label = if (busy) "处理中…" else "保存",
                variant = OilButtonVariant.Primary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (name.isBlank()) {
                        localError = "请输入分类名称"
                    } else {
                        onSave(name)
                    }
                },
            )
        }
    }
}

@Composable
private fun SubCategoryDeleteDialog(
    show: Boolean,
    request: SubCategoryDeleteRequest,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    val dimens = LocalDimens.current
    var destination by remember(request.sessionId) {
        mutableStateOf<String?>(request.targets.firstOrNull())
    }
    val shape = RoundedCornerShape(dimens.radiusSmall)

    OilDialog(
        show = show,
        dismissEnabled = !busy,
        title = "迁移并删除",
        summary = "“${request.name}”下有 ${request.billCount} 笔账单引用，是否转移到其他分类？",
        outsideMargin = DpSize(dimens.pagePadding, dimens.cardPadding),
        panelColor = OilTheme.colors.surface,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState())
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(dimens.gapSmall),
        ) {
            listOf<String?>(null).plus(request.targets).forEach { target ->
                val selected = destination == target
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = LedgerDimens.minTouch)
                        .clip(shape)
                        .background(if (selected) OilTheme.colors.surfaceMuted else OilTheme.colors.surface)
                        .border(
                            1.dp,
                            if (selected) OilTheme.colors.accent else OilTheme.colors.line,
                            shape,
                        )
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            enabled = !busy,
                            onClick = { destination = target },
                        )
                        .padding(horizontal = dimens.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OilText(
                        text = target ?: "未分类",
                        style = OilTheme.typography.body,
                        color = if (selected) OilTheme.colors.accent else OilTheme.colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        OilText(
                            text = "已选",
                            style = OilTheme.typography.caption,
                            color = OilTheme.colors.accent,
                        )
                    }
                }
            }
        }
        if (error != null) {
            Spacer(Modifier.height(dimens.gapSmall))
            OilText(
                text = error,
                style = OilTheme.typography.caption,
                color = OilTheme.colors.danger,
            )
        }
        Spacer(Modifier.height(dimens.cardPadding))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.gap)) {
            DialogAction(
                label = "取消",
                variant = OilButtonVariant.Secondary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            )
            DialogAction(
                label = if (busy) "迁移中…" else "迁移并删除",
                variant = OilButtonVariant.Primary,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { onConfirm(destination) },
            )
        }
    }
}

@Composable
private fun DialogAction(
    label: String,
    variant: OilButtonVariant,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OilButton(
        text = label,
        onClick = onClick,
        modifier = modifier,
        variant = variant,
        enabled = enabled,
    )
}
