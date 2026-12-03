package com.eta.autoledger.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.data.WebDavClient
import com.eta.autoledger.data.WebDavSyncManager
import com.eta.autoledger.service.BackupJobService
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilChoiceChip
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilDialogTransition
import com.eta.autoledger.ui.components.OilProgressBar
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTextField
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.window.LocalSnackbar
import com.eta.autoledger.util.AppDateFormats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackupPage(prefs: AppPrefs) {
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val stageState = remember { MutableStateFlow<WebDavSyncManager.Stage?>(null) }
    val stage by stageState.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var safetyTrip by remember { mutableStateOf<WebDavSyncManager.SafetyTrip?>(null) }
    var backupFiles by remember { mutableStateOf<List<WebDavSyncManager.BackupFile>>(emptyList()) }
    var showBackupList by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<WebDavSyncManager.BackupFile?>(null) }

    fun runOperation(
        operation: suspend ((WebDavSyncManager.Stage) -> Unit) -> WebDavSyncManager.Result,
    ) {
        if (busy) return
        busy = true
        scope.launch {
            var resultMessage: String? = null
            try {
                val result = operation { nextStage -> stageState.value = nextStage }
                if (result.safetyTrip != null) {
                    safetyTrip = result.safetyTrip
                } else {
                    resultMessage = result.message
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                resultMessage = "操作失败：${error.message ?: error.javaClass.simpleName}"
            } finally {
                stageState.value = null
                busy = false
            }
            resultMessage?.let { snackbar.showLong(it) }
        }
    }

    fun runSync(forceOverride: Boolean) = runOperation { onStage ->
        WebDavSyncManager.sync(
            context = context,
            prefs = prefs,
            forceOverride = forceOverride,
            onStage = onStage,
        )
    }

    fun createSnapshot() = runOperation { onStage ->
        WebDavSyncManager.createSnapshot(context, prefs, onStage)
    }

    fun testConnection() {
        if (busy) return
        busy = true
        stageState.value = WebDavSyncManager.Stage.CHECK_DIRECTORY
        scope.launch {
            var message: String? = null
            try {
                message = withContext(Dispatchers.IO) {
                    val target = WebDavClient.target(prefs)
                    if (target == null) {
                        "请先填写地址、账号与应用密码"
                    } else {
                        try {
                            WebDavClient.test(target)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            error.message ?: error.javaClass.simpleName
                        }
                    }
                }
            } finally {
                stageState.value = null
                busy = false
            }
            message?.let { snackbar.showLong(it) }
        }
    }

    fun loadBackups() {
        if (busy) return
        busy = true
        stageState.value = WebDavSyncManager.Stage.BACKUP_LIST
        scope.launch {
            var message: String? = null
            try {
                backupFiles = WebDavSyncManager.listBackups(prefs)
                if (backupFiles.isEmpty()) {
                    message = "云端还没有历史备份"
                } else {
                    showBackupList = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = "读取备份列表失败：${error.message ?: error.javaClass.simpleName}"
            } finally {
                stageState.value = null
                busy = false
            }
            message?.let { snackbar.showLong(it) }
        }
    }

    OilSettingsPageColumn {
        OilText("WebDAV 连接", style = OilTheme.typography.sectionTitle, color = OilTheme.colors.ink)
        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OilChoiceChip(
                        text = "坚果云",
                        selected = prefs.davUrl.startsWith("https://dav.jianguoyun.com"),
                        onClick = { prefs.davUrl = "https://dav.jianguoyun.com/dav/auto-ledger" },
                        modifier = Modifier.weight(1f),
                    )
                    OilChoiceChip(
                        text = "群晖",
                        selected = prefs.davUrl.contains(":5006"),
                        onClick = { prefs.davUrl = "https://你的域名:5006/auto-ledger" },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(14.dp))
                OilTextField(
                    value = prefs.davUrl,
                    onValueChange = { prefs.davUrl = it },
                    label = "目录地址",
                    placeholder = "https://dav.jianguoyun.com/dav/auto-ledger",
                )
                Spacer(Modifier.height(12.dp))
                OilTextField(
                    value = prefs.davUser,
                    onValueChange = { prefs.davUser = it },
                    label = "账号",
                    placeholder = "坚果云邮箱 / 群晖用户名",
                )
                Spacer(Modifier.height(12.dp))
                OilTextField(
                    value = prefs.davPass,
                    onValueChange = { prefs.davPass = it },
                    label = "应用密码",
                    placeholder = "坚果云请使用应用密码",
                    visualTransformation = PasswordVisualTransformation(),
                )
                Spacer(Modifier.height(12.dp))
                OilButton(
                    text = if (busy && stage == WebDavSyncManager.Stage.CHECK_DIRECTORY) "正在测试连接…" else "测试连接",
                    onClick = ::testConnection,
                    modifier = Modifier.fillMaxWidth(),
                    variant = OilButtonVariant.Secondary,
                    enabled = !busy,
                )
            }
        }

        OilText("多端同步", style = OilTheme.typography.sectionTitle, color = OilTheme.colors.ink)
        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                OilText(
                    text = "拉取 autoledger-sync.json，合并本地与云端变化，并检查异常删除后条件上传。",
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
                Spacer(Modifier.height(12.dp))
                OilButton(
                    text = if (busy && stage in syncStages) "正在同步…" else "立即同步",
                    onClick = { runSync(forceOverride = false) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
            }
            OilSettingsDivider()
            OilInfoRow("上次同步", formatDavTime(prefs.davLastSyncAt))
        }

        stage?.let { current ->
            OilSettingsGroup {
                Column(modifier = Modifier.padding(16.dp)) {
                    OilText(current.label, style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
                    Spacer(Modifier.height(9.dp))
                    OilProgressBar(
                        progress = current.progress,
                        indeterminate = current in indeterminateStages,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        OilText("历史备份", style = OilTheme.typography.sectionTitle, color = OilTheme.colors.ink)
        OilSettingsGroup {
            Column(modifier = Modifier.padding(16.dp)) {
                OilText(
                    text = "每次创建 backups/autoledger-backup-yyyyMMdd-HHmmss.json 新文件，绝不复用同步文件，最多保留 30 份。",
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
                Spacer(Modifier.height(12.dp))
                OilButton(
                    text = if (busy && stage == WebDavSyncManager.Stage.BACKUP_UPLOAD) "正在创建备份…" else "立即创建备份快照",
                    onClick = ::createSnapshot,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                )
                Spacer(Modifier.height(8.dp))
                OilButton(
                    text = if (busy && stage == WebDavSyncManager.Stage.BACKUP_LIST) "正在读取备份…" else "查看云端历史备份",
                    onClick = ::loadBackups,
                    modifier = Modifier.fillMaxWidth(),
                    variant = OilButtonVariant.Secondary,
                    enabled = !busy,
                )
            }
            OilSettingsDivider()
            OilInfoRow("上次备份", formatDavTime(prefs.davLastBackupAt))
            OilSettingsDivider()
            OilSwitchSettingsRow(
                title = "每天自动创建快照",
                summary = "间隔至少 20 小时，仅新增历史文件，不执行双向同步",
                checked = prefs.davAuto,
                onCheckedChange = {
                    prefs.davAuto = it
                    if (it) BackupJobService.schedule(context)
                },
            )
        }

        OilSettingsGroup {
            OilInfoRow("上次结果", prefs.davLastResult.ifBlank { "尚无云端操作" })
        }

        OilExpandableHint(
            title = "WebDAV 配置帮助",
            text = "坚果云：网页版「账户信息 → 安全选项 → 添加应用密码」，用应用密码填写上方密码。\n\n" +
                "群晖：控制面板启用 WebDAV Server 后，地址填写 https://你的域名:5006/备份目录。\n\n" +
                "同步文件固定在目录根部的 autoledger-sync.json。历史快照位于 backups/ 子目录，只新增、不覆盖。",
        )
    }

    safetyTrip?.let { trip ->
        OilDialog(
            show = true,
            title = "云端数据已触发安全熔断",
            summary = "自动覆盖已经中止",
            maxWidth = 560.dp,
            outsideMargin = DpSize(20.dp, 20.dp),
            panelColor = OilTheme.colors.surfaceRaised,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            onDismissRequest = { safetyTrip = null },
        ) {
            Spacer(Modifier.height(12.dp))
            OilText(
                text = trip.message,
                style = OilTheme.typography.body,
                color = OilTheme.colors.ink,
            )
            Spacer(Modifier.height(16.dp))
            OilButton(
                text = "取消",
                onClick = { safetyTrip = null },
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Secondary,
            )
            Spacer(Modifier.height(8.dp))
            OilButton(
                text = "我已确认，强制覆盖云端",
                onClick = {
                    safetyTrip = null
                    runSync(forceOverride = true)
                },
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Danger,
                enabled = !busy,
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    OilDialog(
        show = showBackupList,
        title = "云端历史备份",
        summary = "共 ${backupFiles.size} 个快照，最近备份优先",
        maxWidth = 560.dp,
        heightFraction = 0.84f,
        outsideMargin = DpSize(12.dp, 12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        align = androidx.compose.ui.Alignment.BottomCenter,
        transition = OilDialogTransition.SlideFromBottom,
        panelColor = OilTheme.colors.surfaceRaised,
        dismissEnabled = !busy,
        onDismissRequest = { showBackupList = false },
    ) {
        val listState = rememberLazyListState()
        Spacer(Modifier.height(10.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            items(backupFiles, key = { it.name }) { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        OilText(
                            text = formatDavTime(file.createdAt),
                            style = OilTheme.typography.bodyStrong,
                            color = OilTheme.colors.ink,
                        )
                        OilText(
                            text = file.name,
                            style = OilTheme.typography.caption,
                            color = OilTheme.colors.inkMuted,
                            maxLines = 1,
                        )
                    }
                    OilButton(
                        text = "恢复",
                        onClick = {
                            showBackupList = false
                            pendingRestore = file
                        },
                        modifier = Modifier.height(48.dp),
                        variant = OilButtonVariant.Secondary,
                    )
                }
            }
        }
        OilButton(
            text = "关闭",
            onClick = { showBackupList = false },
            modifier = Modifier.fillMaxWidth(),
            variant = OilButtonVariant.Secondary,
        )
        Spacer(Modifier.height(14.dp))
    }

    pendingRestore?.let { file ->
        OilDialog(
            show = true,
            title = "确认恢复历史备份",
            summary = file.name,
            maxWidth = 560.dp,
            outsideMargin = DpSize(20.dp, 20.dp),
            panelColor = OilTheme.colors.surfaceRaised,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
            onDismissRequest = { pendingRestore = null },
        ) {
            Spacer(Modifier.height(12.dp))
            OilText(
                text = "恢复将覆盖本地当前全部数据，是否继续？",
                style = OilTheme.typography.bodyStrong,
                color = OilTheme.colors.danger,
            )
            Spacer(Modifier.height(10.dp))
            OilText(
                text = "此操作只恢复本机数据，不会覆盖云端 autoledger-sync.json。恢复失败时数据库会整体回滚。",
                style = OilTheme.typography.caption,
                color = OilTheme.colors.inkMuted,
            )
            Spacer(Modifier.height(16.dp))
            OilButton(
                text = "取消",
                onClick = { pendingRestore = null },
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Secondary,
            )
            Spacer(Modifier.height(8.dp))
            OilButton(
                text = "确认恢复",
                onClick = {
                    pendingRestore = null
                    runOperation { onStage ->
                        WebDavSyncManager.restoreBackup(context, prefs, file.name, onStage)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                variant = OilButtonVariant.Danger,
                enabled = !busy,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

private val syncStages = setOf(
    WebDavSyncManager.Stage.DOWNLOAD,
    WebDavSyncManager.Stage.SAFETY_CHECK,
    WebDavSyncManager.Stage.MERGE,
    WebDavSyncManager.Stage.UPLOAD,
    WebDavSyncManager.Stage.PURGE,
)

private val indeterminateStages = setOf(
    WebDavSyncManager.Stage.BACKUP_LIST,
    WebDavSyncManager.Stage.RESTORE_DOWNLOAD,
)

private fun formatDavTime(value: Long): String =
    if (value > 0L) AppDateFormats.format(value, AppDateFormats.dateTime) else "尚无记录"
