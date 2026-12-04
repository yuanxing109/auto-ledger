package com.eta.autoledger.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilChoiceChip
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilDialogTransition
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTextField
import com.eta.autoledger.ui.theme.OilTheme
import java.util.Locale

internal data class ScreenshotDialogState(
    val entries: List<ParsedEntry>,
    val error: String? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
)

private data class DraftEntry(
    val amount: String,
    val type: Int,
    val category: String,
    val subCategory: String,
    val note: String,
    val time: String,
) {
    val amountValue: Double get() = amount.trim().toDoubleOrNull() ?: 0.0
    val isValid: Boolean get() = amountValue > 0.0 && category.isNotBlank() && note.isNotBlank()

    fun toParsedEntry(): ParsedEntry = ParsedEntry(
        amount = amountValue,
        type = if (type == 1) "income" else "expense",
        category = category,
        subCategory = subCategory.trim().takeIf(String::isNotEmpty),
        note = note.trim(),
        time = time,
    )

    companion object {
        fun from(entry: ParsedEntry): DraftEntry = DraftEntry(
            amount = "%.2f".format(Locale.US, entry.amount),
            type = if (entry.type == "income") 1 else 0,
            category = entry.category,
            subCategory = entry.subCategory.orEmpty(),
            note = entry.note,
            time = entry.time,
        )
    }
}

@Composable
internal fun ScreenshotConfirmationDialog(
    show: Boolean,
    entries: List<ParsedEntry>,
    error: String? = null,
    saving: Boolean = false,
    saveError: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (List<ParsedEntry>) -> Unit,
) {
    var drafts by remember(entries) { mutableStateOf(entries.map(DraftEntry::from)) }
    val context = LocalContext.current
    val hasError = !error.isNullOrBlank()
    val title = when {
        hasError -> "识图失败"
        entries.isEmpty() -> "未识别到交易"
        entries.size > 1 -> "确认 ${entries.size} 笔账单"
        else -> "确认识图账单"
    }
    val allValid = drafts.isNotEmpty() && drafts.all(DraftEntry::isValid)

    OilDialog(
        show = show,
        title = title,
        summary = when {
            hasError -> null
            entries.isEmpty() -> "图片中没有识别到明确发生的账单"
            else -> "请核对 AI 识别结果，可直接修改收支、金额、分类和备注。"
        },
        maxWidth = 560.dp,
        outsideMargin = DpSize(12.dp, 20.dp),
        align = androidx.compose.ui.Alignment.BottomCenter,
        transition = OilDialogTransition.SlideFromBottom,
        dismissEnabled = !saving,
        onDismissRequest = onDismiss,
    ) {
        if (hasError || entries.isEmpty()) {
            OilText(
                text = error ?: "图片中没有识别到明确发生的账单",
                style = OilTheme.typography.body,
                color = OilTheme.colors.inkMuted,
            )
            Spacer(Modifier.height(16.dp))
            OilButton(
                text = "关闭",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Secondary,
            )
            return@OilDialog
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(items = drafts, key = { index, _ -> index }) { index, draft ->
                    val categories = CategoryStore.manualNames(context, draft.type)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(OilTheme.colors.surfaceMuted)
                            .border(1.dp, OilTheme.colors.line, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        OilText(
                            text = if (drafts.size == 1) "识别结果" else "第 ${index + 1} 笔",
                            style = OilTheme.typography.bodyStrong,
                            color = OilTheme.colors.ink,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OilChoiceChip(
                                text = "支出",
                                selected = draft.type == 0,
                                onClick = {
                                    val fallback = CategoryStore.manualNames(context, 0).firstOrNull() ?: "其他"
                                    drafts = drafts.toMutableList().also {
                                        it[index] = draft.copy(type = 0, category = fallback, subCategory = "")
                                    }
                                },
                            )
                            OilChoiceChip(
                                text = "收入",
                                selected = draft.type == 1,
                                onClick = {
                                    val fallback = CategoryStore.manualNames(context, 1).firstOrNull() ?: "其他"
                                    drafts = drafts.toMutableList().also {
                                        it[index] = draft.copy(type = 1, category = fallback, subCategory = "")
                                    }
                                },
                            )
                        }
                        OilTextField(
                            value = draft.amount,
                            onValueChange = { value ->
                                drafts = drafts.toMutableList().also {
                                    it[index] = draft.copy(amount = value)
                                }
                            },
                            label = "金额",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                        OilText(
                            text = "分类",
                            style = OilTheme.typography.label,
                            color = OilTheme.colors.inkMuted,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            itemsIndexed(categories) { _, category ->
                                OilChoiceChip(
                                    text = category,
                                    selected = draft.category == category,
                                    onClick = {
                                        drafts = drafts.toMutableList().also {
                                            it[index] = draft.copy(category = category, subCategory = "")
                                        }
                                    },
                                )
                            }
                        }
                        OilTextField(
                            value = draft.subCategory,
                            onValueChange = { value ->
                                drafts = drafts.toMutableList().also {
                                    it[index] = draft.copy(subCategory = value)
                                }
                            },
                            label = "二级分类",
                            placeholder = "可选",
                        )
                        OilTextField(
                            value = draft.note,
                            onValueChange = { value ->
                                drafts = drafts.toMutableList().also {
                                    it[index] = draft.copy(note = value)
                                }
                            },
                            label = "备注",
                            singleLine = false,
                            minLines = 2,
                        )
                        OilTextField(
                            value = draft.time,
                            onValueChange = {},
                            label = "时间",
                            readOnly = true,
                        )
                    }
            }
        }
        if (!saveError.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            OilText(saveError, style = OilTheme.typography.caption, color = OilTheme.colors.danger)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OilButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                variant = OilButtonVariant.Secondary,
                enabled = !saving,
            )
            OilButton(
                text = if (saving) "正在入账…" else "确认入账",
                onClick = { onConfirm(drafts.map(DraftEntry::toParsedEntry)) },
                modifier = Modifier.weight(1f),
                enabled = allValid && !saving,
                loading = saving,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}
