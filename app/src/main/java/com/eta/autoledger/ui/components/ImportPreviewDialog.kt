package com.eta.autoledger.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.eta.autoledger.data.ImportDedup
import com.eta.autoledger.data.LedgerEntry
import com.eta.autoledger.ui.LedgerTheme
import com.eta.autoledger.ui.theme.LedgerDimens
import com.eta.autoledger.ui.theme.OilTheme

/**
 * 导入预览分为紧凑决策层和逐条审核层。
 *
 * 审核列表使用 LazyColumn，只组合屏幕附近的疑似重复项。全局动作与少量单项覆盖共同决定最终结果，
 * 不再因为 1970 条数据而一次性创建 1970 个可点击卡片。
 */
@Composable
fun ImportPreviewDialog(
    show: Boolean,
    fileName: String,
    formatNotice: String?,
    plan: ImportDedup.Plan,
    busy: Boolean,
    reviewOpen: Boolean,
    globalAction: ImportDedup.Action,
    actionOverrides: Map<Int, ImportDedup.Action>,
    listState: LazyListState,
    writeLabel: String,
    writeProgress: Float,
    writeIndeterminate: Boolean,
    onDismiss: () -> Unit,
    onOpenReview: () -> Unit,
    onCloseReview: () -> Unit,
    onCancelImport: () -> Unit,
    onGlobalAction: (ImportDedup.Action) -> Unit,
    onOverrideAction: (Int, ImportDedup.Action) -> Unit,
    onCommit: () -> Unit,
) {
    val decisions = remember(plan, globalAction, actionOverrides) {
        ImportDedup.decisions(plan, globalAction, actionOverrides)
    }
    val summary = remember(plan, decisions) { ImportDedup.summarize(plan, decisions) }

    OilDialog(
        show = show && !reviewOpen,
        title = "导入预览",
        summary = fileName,
        maxWidth = 560.dp,
        outsideMargin = DpSize(20.dp, 20.dp),
        panelColor = LedgerTheme.card,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        dismissEnabled = !busy,
        onDismissRequest = onDismiss,
    ) {
        Spacer(Modifier.height(12.dp))
        if (!formatNotice.isNullOrBlank()) {
            OilText(
                text = formatNotice,
                style = OilTheme.typography.label,
                color = OilTheme.colors.accent,
            )
            Spacer(Modifier.height(10.dp))
        }
        ImportMetrics(plan)
        if (plan.skipped > 0) {
            Spacer(Modifier.height(8.dp))
            OilText(
                text = "其中 ${plan.skipped} 条已存在或文件内重复，将自动跳过",
                style = OilTheme.typography.caption,
                color = OilTheme.colors.inkMuted,
            )
        }
        if (plan.suspects.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            OilText(
                text = "疑似重复处理",
                style = OilTheme.typography.label,
                color = OilTheme.colors.inkMuted,
            )
            Spacer(Modifier.height(8.dp))
            StrategyOption(
                text = "跳过疑似重复（推荐）",
                selected = globalAction == ImportDedup.Action.SKIP,
                enabled = !busy,
                onClick = { onGlobalAction(ImportDedup.Action.SKIP) },
            )
            Spacer(Modifier.height(6.dp))
            StrategyOption(
                text = "保留为独立账单",
                selected = globalAction == ImportDedup.Action.KEEP,
                enabled = !busy,
                onClick = { onGlobalAction(ImportDedup.Action.KEEP) },
            )
            Spacer(Modifier.height(6.dp))
            StrategyOption(
                text = "合并并补充原账单",
                selected = globalAction == ImportDedup.Action.MERGE,
                enabled = !busy,
                onClick = { onGlobalAction(ImportDedup.Action.MERGE) },
            )
            Spacer(Modifier.height(12.dp))
            OilButton(
                text = "逐条审核 ${plan.suspects.size} 条疑似重复",
                onClick = onOpenReview,
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Secondary,
                enabled = !busy,
            )
        }

        if (busy) {
            Spacer(Modifier.height(14.dp))
            OilText(
                text = writeLabel,
                style = OilTheme.typography.caption,
                color = OilTheme.colors.inkMuted,
            )
            Spacer(Modifier.height(7.dp))
            OilProgressBar(
                progress = writeProgress,
                indeterminate = writeIndeterminate,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(16.dp))
        OilButton(
            text = when {
                busy -> "正在写入…"
                !summary.hasWrites -> "没有需要写入的账目"
                else -> summary.actionText
            },
            onClick = onCommit,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && summary.hasWrites,
        )
        Spacer(Modifier.height(8.dp))
        OilButton(
            text = if (busy) "取消写入" else "取消",
            onClick = if (busy) onCancelImport else onDismiss,
            modifier = Modifier.fillMaxWidth(),
            variant = OilButtonVariant.Secondary,
        )
        Spacer(Modifier.height(16.dp))
    }

    OilDialog(
        show = show && reviewOpen,
        title = "逐条审核",
        summary = summary.actionText,
        maxWidth = 560.dp,
        heightFraction = 0.88f,
        outsideMargin = DpSize(12.dp, 12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        align = Alignment.BottomCenter,
        transition = OilDialogTransition.SlideFromBottom,
        panelColor = LedgerTheme.card,
        dismissEnabled = !busy,
        onDismissRequest = onCloseReview,
    ) {
        Spacer(Modifier.height(10.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(
                items = plan.suspects,
                key = { index, suspect -> suspectKey(index, suspect) },
                contentType = { _, _ -> "entry" },
            ) { index, suspect ->
                val action = actionOverrides[index] ?: globalAction
                SuspectCard(
                    index = index,
                    suspect = suspect,
                    action = action,
                    enabled = !busy,
                    onCycle = { onOverrideAction(index, nextAction(action)) },
                )
            }
        }
        if (busy) {
            OilText(
                text = writeLabel,
                style = OilTheme.typography.caption,
                color = OilTheme.colors.inkMuted,
            )
            Spacer(Modifier.height(7.dp))
            OilProgressBar(
                progress = writeProgress,
                indeterminate = writeIndeterminate,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
        }
        OilButton(
            text = when {
                busy -> "正在写入…"
                !summary.hasWrites -> "没有需要写入的账目"
                else -> summary.actionText
            },
            onClick = onCommit,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && summary.hasWrites,
        )
        Spacer(Modifier.height(8.dp))
        OilButton(
            text = if (busy) "取消写入" else "返回预览",
            onClick = if (busy) onCancelImport else onCloseReview,
            modifier = Modifier.fillMaxWidth(),
            variant = OilButtonVariant.Secondary,
        )
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun ImportMetrics(plan: ImportDedup.Plan) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MetricTile("解析", plan.total, Modifier.weight(1f))
        MetricTile("新增", plan.fresh.size, Modifier.weight(1f))
        MetricTile("疑似重复", plan.suspects.size, Modifier.weight(1f))
    }
}

@Composable
private fun MetricTile(label: String, value: Int, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(LedgerTheme.inset)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        OilText(
            text = value.toString(),
            style = OilTheme.typography.bodyStrong,
            color = OilTheme.colors.ink,
        )
        Spacer(Modifier.height(2.dp))
        OilText(
            text = label,
            style = OilTheme.typography.caption,
            color = OilTheme.colors.inkMuted,
        )
    }
}

@Composable
private fun StrategyOption(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    OilChoiceChip(
        text = text,
        selected = selected,
        onClick = { if (enabled) onClick() },
        modifier = Modifier.fillMaxWidth().heightIn(min = LedgerDimens.minTouch),
        role = Role.RadioButton,
    )
}

@Composable
private fun SuspectCard(
    index: Int,
    suspect: ImportDedup.Suspect,
    action: ImportDedup.Action,
    enabled: Boolean,
    onCycle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(LedgerTheme.inset)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OilText(
                text = "#${index + 1} · 相差 ${suspect.minutesApart} 分钟",
                style = OilTheme.typography.caption.copy(color = LedgerTheme.textSecondary),
                modifier = Modifier.weight(1f),
            )
            val label = when (action) {
                ImportDedup.Action.KEEP -> "保留"
                ImportDedup.Action.SKIP -> "跳过"
                ImportDedup.Action.MERGE -> "合并"
            }
            OilChoiceChip(
                text = "$label · ${if (enabled) "切换" else "处理中"}",
                selected = action != ImportDedup.Action.SKIP,
                onClick = { if (enabled) onCycle() },
                modifier = Modifier.heightIn(min = LedgerDimens.minTouch),
                role = Role.Button,
            )
        }
        CompareLine("现有", suspect.existing)
        CompareLine("待导入", suspect.incoming)
        suspect.aiVerdict?.let { verdict ->
            OilText(
                text = if (verdict) "AI 判断：同一笔消费" else "AI 判断：不是同一笔",
                style = OilTheme.typography.caption.copy(
                    color = if (verdict) LedgerTheme.accent else LedgerTheme.textSecondary,
                ),
            )
        }
    }
}

@Composable
private fun CompareLine(label: String, entry: LedgerEntry) {
    Row(verticalAlignment = Alignment.Top) {
        OilText(
            text = label,
            style = OilTheme.typography.caption.copy(color = LedgerTheme.textSecondary),
            modifier = Modifier.width(48.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            OilText(
                text = entry.note.ifBlank { entry.category },
                style = OilTheme.typography.body.copy(color = LedgerTheme.text),
            )
            OilText(
                text = entry.time + " · " + entry.category + " · " +
                    "%.2f".format(entry.amount) + " 元 · " + entry.source,
                style = OilTheme.typography.caption.copy(color = LedgerTheme.textSecondary),
            )
        }
    }
}

private fun nextAction(action: ImportDedup.Action): ImportDedup.Action = when (action) {
    ImportDedup.Action.MERGE -> ImportDedup.Action.SKIP
    ImportDedup.Action.SKIP -> ImportDedup.Action.KEEP
    ImportDedup.Action.KEEP -> ImportDedup.Action.MERGE
}

private fun suspectKey(index: Int, suspect: ImportDedup.Suspect): String =
    "${suspect.incoming.timeMillis}|${suspect.incoming.amount}|$index"
