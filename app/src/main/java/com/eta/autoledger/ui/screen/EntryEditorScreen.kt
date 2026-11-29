package com.eta.autoledger.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilScaffold
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTopBar
import com.eta.autoledger.ui.theme.OilTheme

@Composable
fun EntryEditorScreen(
    entry: LedgerEntry,
    onClose: () -> Unit,
    onSave: (LedgerEntry) -> Unit,
    onDelete: () -> Unit,
    onReleaseTransfer: (() -> Unit)? = null,
    onManageCategories: (Int) -> Unit = {},
) {
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }
    var confirmRelease by remember(entry.id) { mutableStateOf(false) }

    BackHandler(onBack = onClose)

    OilScaffold(
        topBar = {
            OilTopBar(
                title = "编辑账目",
                navigationIcon = OilIcons.Back,
                onNavigationClick = onClose,
            )
        },
    ) {
        if (entry.isTransfer) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(OilTheme.dimens.pagePadding),
                verticalArrangement = Arrangement.spacedBy(OilTheme.dimens.gap),
            ) {
                OilCard(modifier = Modifier.fillMaxWidth()) {
                    OilText(
                        text = "这笔记录已参与内部转账配对",
                        style = OilTheme.typography.sectionTitle,
                        color = OilTheme.colors.ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    OilText(
                        text = "解除合并后才能修改金额、收支方向、分类、时间和备注。",
                        style = OilTheme.typography.body,
                        color = OilTheme.colors.inkMuted,
                    )
                }
                if (onReleaseTransfer != null) {
                    OilButton(
                        text = "解除合并",
                        onClick = { confirmRelease = true },
                        modifier = Modifier.fillMaxWidth(),
                        variant = OilButtonVariant.Danger,
                    )
                }
                OilButton(
                    text = "删除这笔账目",
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth(),
                    variant = OilButtonVariant.Danger,
                )
                OilButton(
                    text = "关闭",
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth(),
                    variant = OilButtonVariant.Secondary,
                )
            }
        } else {
            AddScreen(
                onDone = onClose,
                initialEntry = entry,
                onEditSave = onSave,
                onEditDelete = { confirmDelete = true },
                onManageCategories = onManageCategories,
            )
        }
    }

    OilDialog(
        show = confirmDelete,
        title = "删除这笔账目？",
        summary = "删除后仍可在底部提示中撤销。",
        onDismissRequest = { confirmDelete = false },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OilButton(
                text = "取消",
                onClick = { confirmDelete = false },
                modifier = Modifier.weight(1f),
                variant = OilButtonVariant.Secondary,
            )
            OilButton(
                text = "删除",
                onClick = {
                    confirmDelete = false
                    onDelete()
                },
                modifier = Modifier.weight(1f),
                variant = OilButtonVariant.Danger,
            )
        }
    }

    OilDialog(
        show = confirmRelease,
        title = "解除内部转账合并？",
        summary = "两笔记录会恢复原有分类，并重新计入日常收支统计。",
        onDismissRequest = { confirmRelease = false },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OilButton(
                text = "取消",
                onClick = { confirmRelease = false },
                modifier = Modifier.weight(1f),
                variant = OilButtonVariant.Secondary,
            )
            OilButton(
                text = "解除合并",
                onClick = {
                    confirmRelease = false
                    onReleaseTransfer?.invoke()
                },
                modifier = Modifier.weight(1f),
                variant = OilButtonVariant.Danger,
            )
        }
    }
}
