package com.eta.autoledger.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eta.autoledger.data.ImportStage
import com.eta.autoledger.ui.components.ImportPreviewDialog
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilCardTone
import com.eta.autoledger.ui.components.OilChoiceChip
import com.eta.autoledger.ui.components.OilProgressBar
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.window.LocalSnackbar

internal data class ImportGuide(
    val title: String,
    val detail: String,
)

internal val importGuides = listOf(
    ImportGuide(
        title = "微信",
        detail = "微信 → 我 → 服务 → 钱包 → 账单 → 右上角「常见问题」→「下载账单」→ 选「用于个人对账」→ 填邮箱收 CSV",
    ),
    ImportGuide(
        title = "支付宝",
        detail = "支付宝 → 我的 → 账单 → 右上角「⋯」→「开具交易流水证明」→ 选「用于个人对账」→ 填邮箱收 CSV",
    ),
    ImportGuide(
        title = "其他平台",
        detail = "各银行或电商 App 一般在「我的 → 账单 / 订单」里提供导出或邮件发送 CSV / Excel。也可以在对应 App 内搜索「账单导出」查看官方指引。",
    ),
)

@Composable
internal fun ImportPage(viewModel: ImportViewModel = viewModel()) {
    val snackbar = LocalSnackbar.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var guideTitle by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.startImport(uri)
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { snackbar.showLong(it) }
    }

    OilSettingsPageColumn {
        OilCard(
            modifier = Modifier.fillMaxWidth(),
            tone = OilCardTone.Raised,
            contentPadding = PaddingValues(0.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                OilText(
                    text = "导入账单文件",
                    style = OilTheme.typography.sectionTitle,
                    color = OilTheme.colors.ink,
                )
                Spacer(Modifier.height(6.dp))
                OilText(
                    text = "支持微信、支付宝、银行与通用 CSV / XLSX 账单",
                    style = OilTheme.typography.body,
                    color = OilTheme.colors.inkMuted,
                )
                Spacer(Modifier.height(16.dp))
                OilButton(
                    text = if (state.isRunning) "正在处理账单…" else "选择本地文件",
                    onClick = { launcher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isRunning,
                    loading = state.isRunning,
                )
                if (state.isRunning) {
                    Spacer(Modifier.height(14.dp))
                    OilText(
                        text = state.fileName.ifBlank { "正在准备文件" },
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.ink,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(5.dp))
                    OilText(
                        text = state.stageLabel(),
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    OilProgressBar(
                        progress = state.progress,
                        indeterminate = state.indeterminate,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OilButton(
                        text = "取消导入",
                        onClick = viewModel::cancelImport,
                        modifier = Modifier.fillMaxWidth(),
                        variant = OilButtonVariant.Secondary,
                    )
                }
            }
        }

        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                OilText(
                    text = "从哪里导出",
                    style = OilTheme.typography.label,
                    color = OilTheme.colors.inkMuted,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    importGuides.forEach { guide ->
                        OilChoiceChip(
                            text = guide.title,
                            selected = guideTitle == guide.title,
                            onClick = {
                                guideTitle = if (guideTitle == guide.title) null else guide.title
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                val selectedGuide = importGuides.firstOrNull { it.title == guideTitle }
                AnimatedVisibility(visible = selectedGuide != null) {
                    selectedGuide?.let { guide ->
                        Column {
                            Spacer(Modifier.height(12.dp))
                            OilSettingsDivider(startPadding = 0)
                            Spacer(Modifier.height(12.dp))
                            OilText(
                                text = guide.detail,
                                style = OilTheme.typography.caption,
                                color = OilTheme.colors.inkMuted,
                            )
                        }
                    }
                }
            }
        }

        OilExpandableHint(
            title = "导入前准备",
            text = "先从微信、支付宝或银行 App 导出 CSV / XLSX 账单，再回到这里选择文件。解析完成后会先显示预览，只有确认后才会写入账目。",
        )
    }

    val plan = state.plan
    if (plan != null) {
        ImportPreviewDialog(
            show = true,
            fileName = state.fileName,
            formatNotice = state.formatNotice,
            plan = plan,
            busy = state.isRunning,
            reviewOpen = state.reviewOpen,
            globalAction = state.globalAction,
            actionOverrides = state.actionOverrides,
            listState = viewModel.suspectListState,
            writeLabel = state.stageLabel(),
            writeProgress = state.progress,
            writeIndeterminate = state.indeterminate,
            onDismiss = viewModel::dismissPreview,
            onOpenReview = viewModel::openReview,
            onCloseReview = viewModel::closeReview,
            onCancelImport = viewModel::cancelImport,
            onGlobalAction = viewModel::setGlobalAction,
            onOverrideAction = viewModel::overrideAction,
            onCommit = viewModel::commit,
        )
    }
}

private fun ImportUiState.stageLabel(): String = when (stage) {
    ImportStage.READING -> "正在读取文件"
    ImportStage.PARSING -> countLabel("正在解析账单")
    ImportStage.CHECKING_DUPLICATES -> countLabel("正在检查重复")
    ImportStage.AI_REVIEW -> countLabel("正在进行 AI 复核")
    ImportStage.WRITING -> buildString {
        append("正在写入 · 新增 ")
        append(writeAdded)
        append(" · 合并 ")
        append(writeMerged)
        append(" · 跳过 ")
        append(writeSkipped)
        total?.takeIf { it > 0L }?.let { append(" · ").append(current).append(" / ").append(it) }
    }
    null -> "处理中"
}

private fun ImportUiState.countLabel(prefix: String): String = buildString {
    append(prefix)
    total?.takeIf { it > 0L }?.let { append("  ").append(current).append(" / ").append(it) }
}
