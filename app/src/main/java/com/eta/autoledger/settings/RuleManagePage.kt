package com.eta.autoledger.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import com.eta.autoledger.ui.theme.OilTheme
import com.eta.autoledger.ui.components.OilText
import com.eta.autoledger.ui.components.OilTabBar
import com.eta.autoledger.ui.OilIcons
import com.eta.autoledger.ui.OilIcon
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eta.autoledger.AppPrefs
import com.eta.autoledger.data.LedgerDatabase
import com.eta.autoledger.data.CategoryStore
import com.eta.autoledger.data.RuleEntity
import com.eta.autoledger.data.RuleEngine
import com.eta.autoledger.data.RuleNoteTemplate
import com.eta.autoledger.data.RuleSafety
import com.eta.autoledger.data.RuleSeed
import com.eta.autoledger.data.RuleType
import com.eta.autoledger.data.MoneyPatterns
import com.eta.autoledger.ui.LedgerTheme
import com.eta.autoledger.ui.LocalDimens
import com.eta.autoledger.ui.theme.LedgerDimens
import com.eta.autoledger.ui.components.OilDialog
import com.eta.autoledger.ui.components.OilDialogTransition
import com.eta.autoledger.ui.components.OilCard
import com.eta.autoledger.ui.components.OilButton
import com.eta.autoledger.ui.components.OilButtonVariant
import com.eta.autoledger.ui.components.OilChoiceChip
import com.eta.autoledger.ui.components.OilIconButton
import com.eta.autoledger.ui.components.OilTextField
import com.eta.autoledger.ui.rememberMotionDuration
import com.eta.autoledger.ui.window.LocalSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 高级解析规则管理页（设置 → 自动记账 → 高级解析规则）。
 *
 * 分两个 Tab：系统规则（随版本播种，只读，仅允许启停）与我的规则（可新建、编辑、删除、测试）。
 *
 * 为什么规则页自己维护一份 JSON 组装与解析，而不复用 RuleSeed 的 buildJson：
 * 那个函数是 private 且只服务播种；这里是用户输入，需要校验、需要把拒绝理由回显给人，
 * 语义不同，硬复用会把两件事绑死。
 */

/** 新建规则时预填的金额正则：优先带千分位的写法，其次普通小数，末尾必须带「元」。 */
private const val DEFAULT_AMOUNT_REGEX =
    MoneyPatterns.EDITOR_DEFAULT

private const val NOTE_MODE_RAW = "raw"
private const val NOTE_MODE_FIXED = "fixed"
private const val NOTE_MODE_TEMPLATE = "template"
private const val APP_CUSTOM = "__custom_app__"

private enum class RuleEditorPreset {
    MERCHANT,
    ADVANCED_REGEX,
    BLANK,
}

private val MERCHANT_TEMPLATE_BLOCK_WORDS = listOf(
    "验证码",
    "广告",
    "推广",
    "营销",
    "账单已出",
    "即将到期",
)

private val MERCHANT_TEMPLATE_AMOUNT_PATTERNS = listOf(
    MoneyPatterns.NEAR_VERB,
    MoneyPatterns.WITH_YUAN,
    MoneyPatterns.WITH_SYMBOL,
)

internal val RuleEntitySaver = listSaver<RuleEntity?, Any?>(
    save = { rule ->
        if (rule == null) {
            emptyList()
        } else {
            listOf(
                rule.id,
                rule.app ?: "",
                rule.type,
                rule.name,
                rule.creator,
                rule.patternJson,
                rule.enabled,
                rule.autoRecord,
                rule.updatedAt,
            )
        }
    },
    restore = { values ->
        runCatching {
            if (values.isEmpty()) return@runCatching null
            require(values.size == 9) { "规则恢复状态版本不兼容" }
            RuleEntity(
                id = values[0] as String,
                app = (values[1] as String).ifBlank { null },
                type = values[2] as String,
                name = values[3] as String,
                creator = values[4] as String,
                patternJson = values[5] as String,
                enabled = values[6] as Boolean,
                autoRecord = values[7] as Boolean,
                updatedAt = values[8] as Long,
            )
        }.getOrNull()
    },
)

@Composable
fun RuleManagePage() {
    val context = LocalContext.current
    val dao = remember(context) { LedgerDatabase.get(context).ruleDao() }
    val prefs = remember(context) { AppPrefs.get(context) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val ruleViewModel: RuleManageViewModel = viewModel()
    val mutationBusy by ruleViewModel.busy.collectAsState()
    val mutationEvent by ruleViewModel.event.collectAsState()
    val dimens = LocalDimens.current

    var rules by remember { mutableStateOf<List<RuleEntity>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var reloadKey by rememberSaveable { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    var editorShow by rememberSaveable { mutableStateOf(false) }
    var editorSeed by rememberSaveable(stateSaver = RuleEntitySaver) {
        mutableStateOf<RuleEntity?>(null)
    }
    var editorPresetName by rememberSaveable { mutableStateOf(RuleEditorPreset.BLANK.name) }
    val editorPreset = runCatching { RuleEditorPreset.valueOf(editorPresetName) }
        .getOrDefault(RuleEditorPreset.BLANK)
    var templatePickerShow by rememberSaveable { mutableStateOf(false) }
    var editorSessionId by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(reloadKey) {
        rules = withContext(Dispatchers.IO) { dao.getAll() }
        loaded = true
    }

    LaunchedEffect(mutationEvent) {
        mutationEvent?.let { event ->
            when (event) {
                is RuleMutationEvent.Saved -> {
                    reloadKey++
                    if (event.editorSessionId == editorSessionId) {
                        editorShow = false
                        editorSessionId = ""
                    }
                    scope.launch { snackbar.show("已保存「${event.ruleName}」") }
                }
                is RuleMutationEvent.Deleted -> {
                    reloadKey++
                    if (event.editorSessionId == editorSessionId) {
                        editorShow = false
                        editorSessionId = ""
                    }
                    scope.launch { snackbar.show("已删除「${event.ruleName}」") }
                }
                is RuleMutationEvent.Toggled -> {
                    reloadKey++
                    scope.launch {
                        snackbar.show(if (event.enabled) "已启用规则" else "已停用规则")
                    }
                }
                is RuleMutationEvent.Failed -> {
                    scope.launch { snackbar.showLong("规则操作失败：${event.message}") }
                }
            }
            ruleViewModel.acknowledge()
        }
    }

    val systemRules = rules.filter { it.creator == RuleEntity.CREATOR_SYSTEM }
    val userRules = rules.filter { it.creator == RuleEntity.CREATOR_USER }
    val visible = if (tab == 0) systemRules else userRules
    val pageTitle = when (tab) {
        0 -> "系统规则"
        1 -> "我的规则"
        else -> "全局词库"
    }
    val pageSummary = when (tab) {
        0 -> "系统规则由内置规则库维护，只能启停。"
        1 -> "自定义解析规则，可新建、编辑、测试与删除。"
        else -> "维护所有短信与通知共用的拦截词和强制认账词。"
    }

    OilSettingsPageColumn {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                OilText(pageTitle, style = OilTheme.typography.sectionTitle, color = OilTheme.colors.ink)
                Spacer(Modifier.height(4.dp))
                OilText(
                    pageSummary,
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
            }
            if (tab == 1) {
                OilButton(
                    text = "新建规则",
                    leadingIcon = OilIcons.Add,
                    variant = OilButtonVariant.Secondary,
                    onClick = { templatePickerShow = true },
                )
            }
        }

        RuleTabStrip(
            tab = tab,
            systemCount = systemRules.size,
            userCount = userRules.size,
            onTab = { tab = it },
        )

        if (tab == 2) {
            GlobalWordLibraryContent(prefs)
        } else {
            if (!loaded) {
                OilHintText("正在加载规则…")
            } else if (visible.isEmpty()) {
                OilSettingsGroup {
                    Column(Modifier.fillMaxWidth().padding(dimens.cardPadding)) {
                        OilText(
                            if (tab == 0) "没有系统规则" else "还没有自定义规则",
                            style = OilTheme.typography.body,
                            color = OilTheme.colors.ink,
                        )
                        Spacer(Modifier.height(4.dp))
                        OilText(
                            if (tab == 0) {
                                "内置规则会在应用启动时自动播种。"
                            } else {
                                "点右上角「新建规则」，可以从商户模板开始。"
                            },
                            style = OilTheme.typography.caption,
                            color = OilTheme.colors.inkMuted,
                        )
                    }
                }
            } else {
                OilSettingsGroup {
                    visible.forEachIndexed { index, rule ->
                        if (index > 0) OilSettingsDivider()
                        RuleRow(
                            rule = rule,
                            onToggle = {
                                if (!ruleViewModel.toggle(rule, it)) {
                                    scope.launch { snackbar.show("正在处理另一项规则操作") }
                                }
                            },
                            onEdit = if (rule.creator == RuleEntity.CREATOR_USER) {
                                {
                                    editorSeed = rule
                                    editorPresetName = RuleEditorPreset.BLANK.name
                                    editorSessionId = UUID.randomUUID().toString()
                                    editorShow = true
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            OilHintText(
                "先由全局词库决定继续解析或直接忽略，同时命中时认账词优先。" +
                    "之后依次匹配我的规则和系统规则，商户规则优先于宽泛规则。",
            )
        }
    }

    RuleEditorDialog(
        show = editorShow,
        seed = editorSeed,
        preset = editorPreset,
        saving = mutationBusy,
        onDismiss = {
            editorShow = false
            editorSessionId = ""
        },
        onSave = { rule ->
            if (!ruleViewModel.save(rule, editorSessionId)) {
                scope.launch { snackbar.show("正在处理另一项规则操作") }
            }
        },
        onDelete = { rule ->
            if (!ruleViewModel.delete(rule, editorSessionId)) {
                scope.launch { snackbar.show("正在处理另一项规则操作") }
            }
        },
    )

    RuleTemplatePicker(
        show = templatePickerShow,
        onDismiss = { templatePickerShow = false },
        onChoose = { preset ->
            templatePickerShow = false
            editorSeed = null
            editorPresetName = preset.name
            editorSessionId = UUID.randomUUID().toString()
            editorShow = true
        },
    )
}

/** 全局词库与具体规则解耦：所有短信和通知共用同一份拦截词/认账词。 */
@Composable
private fun GlobalWordLibraryContent(prefs: AppPrefs) {
    val dimens = LocalDimens.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var ignoreInput by rememberSaveable { mutableStateOf("") }
    var forceInput by rememberSaveable { mutableStateOf("") }
    var resetConfirm by rememberSaveable { mutableStateOf(false) }

    OilHintText("此处的拦截词和认账词优先级最高，会直接决定 App 是否启动后续的解析。")

    OilSettingsGroup {
        Column(modifier = Modifier.padding(dimens.cardPadding)) {
            OilText(
                "忽略（拦截）关键词",
                style = OilTheme.typography.body.copy(color = OilTheme.colors.ink),
            )
            Spacer(Modifier.height(dimens.gapSmall / 2))
            OilText(
                "短信或通知里出现这些词就不记账。「下单」「先用后付」这类只是占额度、钱还没扣。",
                style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkMuted),
            )
            Spacer(Modifier.height(dimens.gap))
            KeywordChips(
                words = prefs.ignoreKeywords,
                onRemove = { word -> prefs.ignoreKeywords = prefs.ignoreKeywords - word },
            )
            Spacer(Modifier.height(dimens.gap))
            KeywordInput(
                value = ignoreInput,
                placeholder = "输入词语后回车添加，如「抖音月付」",
                onValueChange = { ignoreInput = it },
                onSubmit = {
                    addKeyword(
                        raw = ignoreInput,
                        current = prefs.ignoreKeywords,
                        label = "拦截词",
                        onSet = { prefs.ignoreKeywords = it },
                        onDuplicate = { message ->
                            scope.launch { snackbar.show(message) }
                        },
                    )
                    ignoreInput = ""
                },
            )
        }
    }

    OilSettingsGroup {
        Column(modifier = Modifier.padding(dimens.cardPadding)) {
            OilText(
                "强制认账关键词",
                style = OilTheme.typography.body.copy(color = OilTheme.colors.ink),
            )
            Spacer(Modifier.height(dimens.gapSmall / 2))
            OilText(
                "出现这些词就认定钱真的动了，即使同时命中拦截词也会入账。",
                style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkMuted),
            )
            Spacer(Modifier.height(dimens.gap))
            KeywordChips(
                words = prefs.forceKeywords,
                onRemove = { word -> prefs.forceKeywords = prefs.forceKeywords - word },
            )
            Spacer(Modifier.height(dimens.gap))
            KeywordInput(
                value = forceInput,
                placeholder = "输入词语后回车添加，如「扣费成功」",
                onValueChange = { forceInput = it },
                onSubmit = {
                    addKeyword(
                        raw = forceInput,
                        current = prefs.forceKeywords,
                        label = "认账词",
                        onSet = { prefs.forceKeywords = it },
                        onDuplicate = { message ->
                            scope.launch { snackbar.show(message) }
                        },
                    )
                    forceInput = ""
                },
            )
        }
    }

    OilSettingsGroup {
        OilSettingsRow(
            title = "恢复默认词库",
            summary = "把两组词都还原成内置预设，你手动加的会被清掉",
            danger = true,
            onClick = { resetConfirm = true },
        )
    }

    OilDialog(
        show = resetConfirm,
        title = "恢复默认词库？",
        summary = "你手动添加的拦截词和认账词都会被清空。",
        onDismissRequest = { resetConfirm = false },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DialogButton(
                text = "取消",
                primary = false,
                modifier = Modifier.weight(1f),
                onClick = { resetConfirm = false },
            )
            DialogButton(
                text = "恢复默认",
                primary = false,
                danger = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    resetConfirm = false
                    prefs.ignoreKeywords = AppPrefs.DEFAULT_IGNORE_KEYWORDS
                    prefs.forceKeywords = AppPrefs.DEFAULT_FORCE_KEYWORDS
                    scope.launch { snackbar.show("已恢复默认词库") }
                },
            )
        }
    }

}

private fun addKeyword(
    raw: String,
    current: Set<String>,
    label: String,
    onSet: (Set<String>) -> Unit,
    onDuplicate: (String) -> Unit,
) {
    val word = raw.trim()
    if (word.isEmpty()) return
    if (word in current) {
        onDuplicate("「$word」已在${label}里")
        return
    }
    onSet(current + word)
}

/** 词条以可删除 Chip 展示，FlowRow 保证长词和大量词自动换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeywordChips(words: Set<String>, onRemove: (String) -> Unit) {
    val dimens = LocalDimens.current
    if (words.isEmpty()) {
        OilText(
            "还没有任何词，短信将完全走内置规则。",
            style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkFaint),
        )
        return
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(dimens.gapSmall),
        verticalArrangement = Arrangement.spacedBy(dimens.gapSmall),
    ) {
        words.forEach { word ->
            val shape = RoundedCornerShape(dimens.radiusCapsule)
            Row(
                modifier = Modifier
                    .heightIn(min = LedgerDimens.minTouch)
                    .clip(shape)
                    .background(OilTheme.colors.surfaceMuted)
                    .border(1.dp, OilTheme.colors.line, shape)
                    .padding(start = dimens.gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OilText(
                    word,
                    style = OilTheme.typography.caption.copy(color = OilTheme.colors.ink),
                )
                Box(
                    modifier = Modifier
                        .size(LedgerDimens.minTouch)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LocalIndication.current,
                            onClickLabel = "删除「$word」",
                        ) { onRemove(word) },
                    contentAlignment = Alignment.Center,
                ) {
                    OilText(
                        "×",
                        style = OilTheme.typography.caption.copy(color = OilTheme.colors.inkFaint),
                    )
                }
            }
        }
    }
}

/** 单行输入，回车或右侧「添加」提交。 */
@Composable
private fun KeywordInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val enabled = value.isNotBlank()
    OilTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        trailingContent = {
            Box(
                modifier = Modifier
                    .heightIn(min = LedgerDimens.minTouch)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (enabled) OilTheme.colors.accent else OilTheme.colors.surfacePressed,
                    )
                    .clickable(enabled = enabled, onClickLabel = "添加词条", onClick = onSubmit)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                OilText(
                    "添加",
                    style = OilTheme.typography.caption,
                    color = if (enabled) OilTheme.colors.onAccent else OilTheme.colors.inkFaint,
                )
            }
        },
    )
}

@Composable
private fun RuleTabStrip(tab: Int, systemCount: Int, userCount: Int, onTab: (Int) -> Unit) {
    OilTabBar(
        labels = listOf(
            "系统规则 $systemCount",
            "我的规则 $userCount",
            "全局词库",
        ),
        selectedIndex = tab,
        onSelected = onTab,
        modifier = Modifier.padding(horizontal = 0.dp),
    )
}

@Composable
private fun RuleRow(rule: RuleEntity, onToggle: (Boolean) -> Unit, onEdit: (() -> Unit)?) {
    val dimens = LocalDimens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onEdit == null) {
                    Modifier
                } else {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LocalIndication.current,
                    ) { onEdit() }
                }
            )
            .padding(horizontal = dimens.cardPadding, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            OilText(rule.name, style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
            Spacer(Modifier.height(2.dp))
            OilText(ruleSubtitle(rule), style = OilTheme.typography.caption, color = OilTheme.colors.inkMuted)
        }
        Spacer(Modifier.width(12.dp))
        com.eta.autoledger.ui.components.OilSwitch(
            checked = rule.enabled,
            onCheckedChange = onToggle,
        )
    }
}

/** 列表副标题：类型 · 目标应用 · 是否自动入账。 */
private fun ruleSubtitle(rule: RuleEntity): String {
    val type = when (rule.type) {
        RuleType.NOTICE -> "通知"
        RuleType.SMS -> "短信"
        RuleType.OCR -> "识图"
        else -> rule.type
    }
    val target = when (rule.app) {
        null -> "全部来源"
        "com.tencent.mm" -> "微信"
        "com.eg.android.AlipayGphone" -> "支付宝"
        else -> rule.app
    }
    val mode = if (rule.autoRecord) "自动入账" else "静默忽略"
    val pattern = runCatching { JSONObject(rule.patternJson) }.getOrNull()
    val merchantCount = pattern?.optJSONArray("merchant")?.length() ?: 0
    val noteMode = pattern?.optString("note")
        ?.takeIf(String::isNotBlank)
        ?.let { RuleNoteTemplate.normalizeMode(pattern.optString("noteMode"), it) }
    val extras = buildList {
        if (merchantCount > 0) add("商户限定 $merchantCount")
        if (noteMode != null) {
            add(if (noteMode == RuleNoteTemplate.MODE_FIXED) "固定备注" else "模板备注")
        }
    }
    return (listOf(type, target, mode) + extras).joinToString(" · ")
}

@Composable
private fun RuleTemplatePicker(
    show: Boolean,
    onDismiss: () -> Unit,
    onChoose: (RuleEditorPreset) -> Unit,
) {
    OilDialog(
        show = show,
        title = "新建解析规则",
        summary = "先选择最接近你需求的创建方式，后续仍可修改。",
        align = Alignment.BottomCenter,
        widthFraction = 1f,
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(20.dp, 16.dp),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        transition = OilDialogTransition.SlideFromBottom,
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(OilTheme.dimens.gap),
            ) {
                RuleTemplateChoice(
                    title = "按商户名匹配",
                    summary = "适合瑞幸、星巴克这类固定商户，只需填写商户名并选择分类。",
                    onClick = { onChoose(RuleEditorPreset.MERCHANT) },
                )
                RuleTemplateChoice(
                    title = "按固定金额或短信模板",
                    summary = "适合固定话术、银行模板或需要自行提取金额的高级规则。",
                    onClick = { onChoose(RuleEditorPreset.ADVANCED_REGEX) },
                )
                RuleTemplateChoice(
                    title = "从空白开始",
                    summary = "完整配置短信或通知规则，高级正则默认折叠。",
                    onClick = { onChoose(RuleEditorPreset.BLANK) },
                )
            }
            Spacer(Modifier.height(OilTheme.dimens.gap))
            DialogButton(
                text = "取消",
                primary = false,
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun RuleTemplateChoice(title: String, summary: String, onClick: () -> Unit) {
    OilCard(
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button },
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                OilText(title, style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
                Spacer(Modifier.height(4.dp))
                OilText(summary, style = OilTheme.typography.caption, color = OilTheme.colors.inkMuted)
            }
            Spacer(Modifier.width(OilTheme.dimens.gapSmall))
            OilIcon(
                imageVector = OilIcons.ChevronForward,
                contentDescription = null,
                tint = OilTheme.colors.inkMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun RuleEditorSection(
    title: String,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    OilCard(modifier = Modifier.fillMaxWidth()) {
        OilText(title, style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
        if (summary != null) {
            Spacer(Modifier.height(3.dp))
            OilText(summary, style = OilTheme.typography.caption, color = OilTheme.colors.inkMuted)
        }
        Spacer(Modifier.height(OilTheme.dimens.gap))
        Column(verticalArrangement = Arrangement.spacedBy(OilTheme.dimens.gap), content = content)
    }
}

@Composable
private fun AdvancedAmountSection(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    amountText: String,
    onAmountTextChange: (String) -> Unit,
) {
    val duration = rememberMotionDuration(180)
    val rotation by animateFloatAsState(
        targetValue = if (expanded) -90f else 90f,
        animationSpec = tween(duration),
        label = "advanced-rule-chevron",
    )
    val customized = amountText.trim() != DEFAULT_AMOUNT_REGEX.trim()
    Column(Modifier.fillMaxWidth()) {
        OilSettingsDivider(startPadding = 0)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = LedgerDimens.minTouch)
                .semantics {
                    role = Role.Button
                    stateDescription = if (expanded) "已展开" else "已收起"
                }
                .clickable(
                    onClickLabel = if (expanded) "收起高级配置" else "展开高级配置",
                    onClick = { onExpandedChange(!expanded) },
                )
                .padding(vertical = OilTheme.dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OilText("高级配置", style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
                    Spacer(Modifier.width(OilTheme.dimens.gapSmall))
                    OilText(
                        if (customized) "已自定义" else "默认",
                        style = OilTheme.typography.label,
                        color = if (customized) OilTheme.colors.accent else OilTheme.colors.inkFaint,
                    )
                }
                Spacer(Modifier.height(2.dp))
                OilText(
                    "除非系统无法自动提取金额，\n否则请保持默认",
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.inkMuted,
                )
            }
            OilIcon(
                imageVector = OilIcons.ChevronForward,
                contentDescription = if (expanded) "收起高级配置" else "展开高级配置",
                tint = OilTheme.colors.inkMuted,
                modifier = Modifier.size(20.dp).rotate(rotation),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(duration)) + expandVertically(tween(duration)),
            exit = fadeOut(tween(duration)) + shrinkVertically(tween(duration)),
        ) {
            Column(
                modifier = Modifier.padding(bottom = OilTheme.dimens.gap),
            ) {
                EditorField(
                    label = "金额正则（每行一条，第 1 个分组即金额）",
                    value = amountText,
                    onValueChange = onAmountTextChange,
                    placeholder = DEFAULT_AMOUNT_REGEX,
                    minLines = 3,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryMappingEditor(
    mapping: Map<String, List<String>>,
    onAdd: () -> Unit,
    onEdit: (String, List<String>) -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = OilTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mapping.isEmpty()) {
            OilText(
                text = "可选。添加后，正文命中关键词时会自动归入对应分类。",
                style = OilTheme.typography.body,
                color = colors.inkMuted,
            )
        } else {
            mapping.entries.forEach { (category, keywords) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceMuted)
                        .clickable { onEdit(category, keywords) }
                        .padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        OilText(category, style = OilTheme.typography.bodyStrong, color = colors.ink)
                        Spacer(Modifier.height(2.dp))
                        OilText(
                            keywords.joinToString("，"),
                            style = OilTheme.typography.caption,
                            color = colors.inkMuted,
                        )
                    }
                    OilIconButton(
                        icon = OilIcons.Close,
                        contentDescription = "删除 $category 分类映射",
                        onClick = { onRemove(category) },
                        size = 36.dp,
                    )
                }
            }
        }
        OilButton(
            text = "添加分类映射",
            onClick = onAdd,
            modifier = Modifier.fillMaxWidth(),
            variant = OilButtonVariant.Secondary,
            leadingIcon = OilIcons.Add,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryMappingDialog(
    show: Boolean,
    selectedCategory: String,
    keywords: String,
    onCategoryChange: (String) -> Unit,
    onKeywordsChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val categories = remember(show) {
        (CategoryStore.names(context, 0) + CategoryStore.names(context, 1) + CategoryStore.names(context, 2))
            .distinct()
    }
    LaunchedEffect(show, categories) {
        if (show && selectedCategory.isBlank()) {
            categories.firstOrNull()?.let(onCategoryChange)
        }
    }
    OilDialog(
        show = show,
        title = "分类映射",
        summary = "正文命中关键词时，把账单归入选中的分类。",
        align = Alignment.BottomCenter,
        widthFraction = 1f,
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(20.dp, 16.dp),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        transition = OilDialogTransition.SlideFromBottom,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OilText("选择分类", style = OilTheme.typography.label, color = OilTheme.colors.inkMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { category ->
                    OilChoiceChip(
                        text = category,
                        selected = selectedCategory == category,
                        onClick = { onCategoryChange(category) },
                    )
                }
            }
            EditorField(
                label = "触发关键词",
                value = keywords,
                onValueChange = onKeywordsChange,
                placeholder = "例如：服务费，项目费",
                minLines = 2,
                supportingText = "命中任意一个关键词即可归入该分类。",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DialogButton(
                    text = "取消",
                    primary = false,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                DialogButton(
                    text = "保存映射",
                    primary = true,
                    modifier = Modifier.weight(1f),
                    enabled = selectedCategory.isNotBlank() && tokens(keywords).isNotEmpty(),
                    onClick = onSave,
                )
            }
        }
    }
}

@Composable
private fun RuleTestSheet(
    show: Boolean,
    body: String,
    onBodyChange: (String) -> Unit,
    result: String?,
    passed: Boolean?,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    OilDialog(
        show = show,
        title = "测试当前规则",
        summary = "粘贴一条真实短信或通知，只验证当前规则本身。",
        align = Alignment.BottomCenter,
        widthFraction = 1f,
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(20.dp, 16.dp),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        transition = OilDialogTransition.SlideFromBottom,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EditorField(
                label = "短信或通知原文",
                value = body,
                onValueChange = onBodyChange,
                placeholder = "【招商银行】您账户…向您支付项目服务费19.40元",
                minLines = 4,
            )
            result?.let {
                OilCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (passed == true) {
                        lerp(OilTheme.colors.income, OilTheme.colors.surface, 0.84f)
                    } else {
                        lerp(OilTheme.colors.danger, OilTheme.colors.surface, 0.84f)
                    },
                ) {
                    OilText(
                        text = it,
                        style = OilTheme.typography.body,
                        color = if (passed == true) OilTheme.colors.income else OilTheme.colors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DialogButton(
                    text = "关闭",
                    primary = false,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                DialogButton(
                    text = "开始测试",
                    primary = true,
                    modifier = Modifier.weight(1f),
                    enabled = body.isNotBlank(),
                    onClick = onTest,
                )
            }
        }
    }
}

@Composable
private fun MerchantRuleDialog(
    show: Boolean,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (RuleEntity) -> Unit,
) {
    val context = LocalContext.current
    val categories = remember(show, context) {
        CategoryStore.names(context, 0).ifEmpty { listOf("其他") }
    }
    var merchantText by rememberSaveable(show) { mutableStateOf("") }
    var selectedCategory by rememberSaveable(show) { mutableStateOf("") }
    var error by rememberSaveable(show) { mutableStateOf<String?>(null) }
    val merchantTokens = tokens(merchantText)

    OilDialog(
        show = show,
        maxWidth = 520.dp,
        outsideMargin = DpSize(20.dp, 24.dp),
        panelColor = OilTheme.colors.surface,
        dismissEnabled = !saving,
        onDismissRequest = { if (!saving) onDismiss() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(OilTheme.dimens.gap),
            ) {
                OilText("新建商户规则", style = OilTheme.typography.bodyStrong, color = OilTheme.colors.ink)
                OilHintText("系统会自动准备金额提取、支出方向和常见拦截词。你只需要填写商户并选择分类。")

                RuleEditorSection(
                    title = "识别条件",
                    summary = "正文出现任一商户名时命中，支持微信、支付宝和银行的支付通知。",
                ) {
                    EditorField(
                        label = "商户名",
                        value = merchantText,
                        onValueChange = {
                            merchantText = it
                            error = null
                        },
                        placeholder = "瑞幸，星巴克",
                        minLines = 2,
                        supportingText = "多个商户用逗号或换行分隔。",
                    )
                }

                RuleEditorSection(
                    title = "输出结果",
                    summary = "命中后自动记为支出，并套用所选主分类。",
                ) {
                    OilText("选择分类", style = OilTheme.typography.label, color = OilTheme.colors.inkMuted)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(OilTheme.dimens.gapSmall),
                    ) {
                        categories.forEach { category ->
                            OilChoiceChip(
                                text = category,
                                selected = selectedCategory == category,
                                onClick = {
                                    selectedCategory = category
                                    error = null
                                },
                                modifier = Modifier.heightIn(min = LedgerDimens.minTouch),
                                role = Role.RadioButton,
                            )
                        }
                    }
                    OilText(
                        "分类较多时可左右滑动选择。",
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkFaint,
                    )
                }
            }

            error?.let {
                Spacer(Modifier.height(OilTheme.dimens.gapSmall))
                OilText(
                    it,
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            Spacer(Modifier.height(OilTheme.dimens.gap))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DialogButton(
                    text = "取消",
                    primary = false,
                    modifier = Modifier.weight(1f),
                    enabled = !saving,
                    onClick = onDismiss,
                )
                DialogButton(
                    text = "保存",
                    primary = true,
                    modifier = Modifier.weight(1f),
                    enabled = !saving && merchantTokens.isNotEmpty() && selectedCategory.isNotBlank(),
                    onClick = {
                        val built = buildMerchantTemplateRule(merchantTokens, selectedCategory)
                        val rule = built.first
                        if (rule == null) {
                            error = built.second
                        } else {
                            error = null
                            onSave(rule)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun RuleEditorDialog(
    show: Boolean,
    seed: RuleEntity?,
    preset: RuleEditorPreset,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (RuleEntity) -> Unit,
    onDelete: (RuleEntity) -> Unit,
) {
    val context = LocalContext.current
    if (preset == RuleEditorPreset.MERCHANT) {
        MerchantRuleDialog(
            show = show,
            saving = saving,
            onDismiss = onDismiss,
            onSave = onSave,
        )
        return
    }
    val scope = rememberCoroutineScope()
    val initial = remember(show, seed) { readRuleFields(seed) }

    var name by rememberSaveable(show, seed?.id) { mutableStateOf(seed?.name ?: "") }
    var type by rememberSaveable(show, seed?.id) {
        mutableStateOf(seed?.type ?: RuleType.SMS)
    }
    var app by rememberSaveable(show, seed?.id) { mutableStateOf(seed?.app ?: "") }
    var customApp by rememberSaveable(show, seed?.id) {
        mutableStateOf(
            seed?.app?.let { it !in setOf("com.tencent.mm", "com.eg.android.AlipayGphone") }
                ?: false,
        )
    }
    var autoRecord by rememberSaveable(show, seed?.id) { mutableStateOf(seed?.autoRecord ?: true) }
    var amountText by rememberSaveable(show, seed?.id) {
        mutableStateOf(initial.amount.ifEmpty { listOf(DEFAULT_AMOUNT_REGEX) }.joinToString("\n"))
    }
    var expenseText by rememberSaveable(show, seed?.id) { mutableStateOf(initial.expense.joinToString("，")) }
    var incomeText by rememberSaveable(show, seed?.id) { mutableStateOf(initial.income.joinToString("，")) }
    var blockText by rememberSaveable(show, seed?.id) { mutableStateOf(initial.block.joinToString("，")) }
    var merchantText by rememberSaveable(show, seed?.id) { mutableStateOf(initial.merchant.joinToString("，")) }
    var noteMode by rememberSaveable(show, seed?.id) {
        mutableStateOf(
            initial.note?.let { initial.noteMode ?: RuleNoteTemplate.normalizeMode(null, it) }
                ?: NOTE_MODE_RAW,
        )
    }
    var noteText by rememberSaveable(show, seed?.id) { mutableStateOf(initial.note.orEmpty()) }
    var catsText by rememberSaveable(show, seed?.id) { mutableStateOf(formatCategories(initial.categories)) }
    var direction by rememberSaveable(show, seed?.id) { mutableStateOf(initial.direction ?: "") }
    var testBody by rememberSaveable(show) { mutableStateOf("") }
    var testResult by rememberSaveable(show) { mutableStateOf<String?>(null) }
    var testPassed by rememberSaveable(show) { mutableStateOf<Boolean?>(null) }
    var previewRequest by rememberSaveable(show) { mutableIntStateOf(0) }
    var error by rememberSaveable(show) { mutableStateOf<String?>(null) }
    var advancedExpanded by rememberSaveable(show, seed?.id, preset.name) {
        mutableStateOf(preset == RuleEditorPreset.ADVANCED_REGEX)
    }
    var step by rememberSaveable(show, seed?.id, preset.name) { mutableIntStateOf(0) }
    var testSheetVisible by rememberSaveable(show) { mutableStateOf(false) }
    var mappingDialogVisible by rememberSaveable(show) { mutableStateOf(false) }
    var mappingOriginalCategory by rememberSaveable(show) { mutableStateOf<String?>(null) }
    var mappingCategoryDraft by rememberSaveable(show) { mutableStateOf("") }
    var mappingKeywordsDraft by rememberSaveable(show) { mutableStateOf("") }

    fun invalidatePreview() {
        previewRequest++
        testResult = null
        testPassed = null
        error = null
    }

    val merchantTokens = tokens(merchantText)
    val noteValidationError = if (noteMode == NOTE_MODE_RAW) {
        null
    } else {
        RuleNoteTemplate.validationError(
            template = noteText,
            hasMerchant = merchantTokens.isNotEmpty(),
            mode = if (noteMode == NOTE_MODE_FIXED) {
                RuleNoteTemplate.MODE_FIXED
            } else {
                RuleNoteTemplate.MODE_TEMPLATE
            },
        )
    }

    fun runRulePreview() {
        if (noteValidationError != null) {
            testPassed = false
            testResult = noteValidationError
            return
        }
        if (testBody.isBlank()) {
            testPassed = false
            testResult = "请先粘贴一条短信或通知原文"
            return
        }
        val patternJson = buildRulePatternJson(
            type = type,
            app = app.trim().ifBlank { null },
            amount = lines(amountText),
            expense = tokens(expenseText),
            income = tokens(incomeText),
            block = tokens(blockText),
            merchant = merchantTokens,
            note = noteText.takeIf { noteMode != NOTE_MODE_RAW },
            noteMode = noteMode.takeIf { noteMode != NOTE_MODE_RAW },
            categories = parseCategories(catsText),
            direction = direction.ifBlank { null },
        )
        val requestId = ++previewRequest
        scope.launch {
            val hit = withContext(Dispatchers.IO) {
                RuleEngine.previewRule(
                    patternJson = patternJson,
                    text = testBody,
                    type = type,
                    app = app.trim().ifBlank { null },
                )
            }
            if (requestId != previewRequest) return@launch
            testResult = if (hit == null) {
                testPassed = false
                "未命中，请检查商户关键词、拦截词、方向证据、金额正则和来源类型。"
            } else {
                testPassed = true
                val directionText = when (hit.type) {
                    "income" -> "收入"
                    "expense" -> "支出"
                    else -> "其他"
                }
                val allowedCategories = CategoryStore.names(
                    context,
                    when (hit.type) {
                        "income" -> 1
                        "other" -> 2
                        else -> 0
                    },
                )
                val category = hit.category?.takeIf(allowedCategories::contains)
                    ?: allowedCategories.firstOrNull { it == "其他" }
                    ?: allowedCategories.firstOrNull()
                    ?: "其他"
                val note = hit.noteTemplate?.let { template ->
                    RuleNoteTemplate.render(
                        template = template,
                        merchant = hit.matchedMerchant,
                        amount = hit.amount,
                        direction = hit.type,
                        category = category,
                        mode = hit.noteMode ?: RuleNoteTemplate.MODE_TEMPLATE,
                    )
                } ?: "沿用原文"
                "命中金额 ${String.format(java.util.Locale.ROOT, "%.2f", hit.amount)} 元\n" +
                    "方向 $directionText · 分类 $category\n" +
                    "商户 ${hit.matchedMerchant ?: "未限制"} · 备注 $note"
            }
        }
    }

    OilDialog(
        show = show,
        widthFraction = 1f,
        heightFraction = 1f,
        outsideMargin = DpSize(0.dp, 0.dp),
        insideMargin = DpSize(0.dp, 0.dp),
        contentPadding = PaddingValues(0.dp),
        shape = RectangleShape,
        panelColor = OilTheme.colors.surface,
        transition = OilDialogTransition.SlideFromEnd,
        dismissEnabled = !saving,
        onDismissRequest = {
            if (!saving) {
                if (step > 0) step-- else onDismiss()
            }
        },
    ) {
        Column(Modifier.fillMaxSize().background(OilTheme.colors.surface)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OilIconButton(
                    icon = OilIcons.Close,
                    contentDescription = "关闭规则编辑",
                    onClick = onDismiss,
                    enabled = !saving,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    OilText(
                        text = if (seed == null) "新建规则" else "编辑规则",
                        style = OilTheme.typography.sectionTitle,
                        color = OilTheme.colors.ink,
                    )
                    Spacer(Modifier.height(2.dp))
                    OilText(
                        text = when (step) {
                            0 -> "第 1 步，确认识别来源"
                            1 -> "第 2 步，设置提取条件"
                            else -> "第 3 步，选择输出与测试"
                        },
                        style = OilTheme.typography.caption,
                        color = OilTheme.colors.inkMuted,
                    )
                }
                OilText(
                    text = "${step + 1}/3",
                    style = OilTheme.typography.label,
                    color = OilTheme.colors.accent,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(3) { index ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (index <= step) OilTheme.colors.accent else OilTheme.colors.line,
                            ),
                    )
                }
            }

            AnimatedContent(
                targetState = step,
                modifier = Modifier.fillMaxWidth().weight(1f),
                transitionSpec = {
                    val direction = if (targetState >= initialState) 1 else -1
                    (slideInHorizontally(tween(180)) { width -> direction * width / 5 } +
                        fadeIn(tween(180)))
                        .togetherWith(
                            slideOutHorizontally(tween(140)) { width -> -direction * width / 5 } +
                                fadeOut(tween(140)),
                        )
                },
                label = "rule-editor-step",
            ) { currentStep ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (currentStep) {
                        0 -> RuleEditorSection(
                            title = "识别条件",
                            summary = "选择规则来源和账单收支方向。",
                        ) {
                            EditorField(
                                label = "规则名称",
                                value = name,
                                onValueChange = { name = it; invalidatePreview() },
                                placeholder = "例如：招商银行入账",
                            )
                            OilText("规则类型", style = OilTheme.typography.label, color = OilTheme.colors.inkMuted)
                            if (type == RuleType.OCR) {
                                OilText(
                                    "识图（旧版规则，保留原类型）",
                                    style = OilTheme.typography.body,
                                    color = OilTheme.colors.inkMuted,
                                )
                            } else {
                                ChoiceRow(
                                    options = listOf("短信" to RuleType.SMS, "通知" to RuleType.NOTICE),
                                    selected = type,
                                    onSelect = { type = it; invalidatePreview() },
                                )
                            }
                            if (type == RuleType.NOTICE) {
                                val knownApps = setOf(
                                    "com.tencent.mm",
                                    "com.eg.android.AlipayGphone",
                                )
                                val selectedApp = if (customApp || app.isNotBlank() && app !in knownApps) {
                                    APP_CUSTOM
                                } else {
                                    app
                                }
                                OilText(
                                    "目标应用",
                                    style = OilTheme.typography.label,
                                    color = OilTheme.colors.inkMuted,
                                )
                                ChoiceRow(
                                    options = listOf(
                                        "全部来源" to "",
                                        "微信" to "com.tencent.mm",
                                        "支付宝" to "com.eg.android.AlipayGphone",
                                        "其他应用" to APP_CUSTOM,
                                    ),
                                    selected = selectedApp,
                                    onSelect = { selected ->
                                        if (selected == APP_CUSTOM) {
                                            if (app in knownApps) app = ""
                                            customApp = true
                                        } else {
                                            customApp = false
                                            app = selected
                                        }
                                        invalidatePreview()
                                    },
                                )
                                if (selectedApp == APP_CUSTOM) {
                                    EditorField(
                                        label = "应用包名",
                                        value = app,
                                        onValueChange = { app = it; invalidatePreview() },
                                        placeholder = "例如 com.example.app",
                                        supportingText = "留空表示该类型全部来源。",
                                    )
                                }
                            } else if (type == RuleType.SMS) {
                                EditorField(
                                    label = "短信发送方号码（可选）",
                                    value = app,
                                    onValueChange = { app = it; invalidatePreview() },
                                    placeholder = "留空表示全部发送方",
                                )
                            } else if (app.isNotBlank()) {
                                OilText(
                                    "旧版识图规则保留原来源：$app",
                                    style = OilTheme.typography.body,
                                    color = OilTheme.colors.inkMuted,
                                )
                            }
                            OilText("收支方向", style = OilTheme.typography.label, color = OilTheme.colors.inkMuted)
                            ChoiceRow(
                                options = listOf(
                                    "不指定" to "",
                                    "收入" to "income",
                                    "支出" to "expense",
                                    "其他" to "other",
                                ),
                                selected = direction,
                                onSelect = { direction = it; invalidatePreview() },
                            )
                        }

                        1 -> RuleEditorSection(
                            title = "提取规则",
                            summary = "设置正文中必须命中的关键词和金额提取方式。",
                        ) {
                            EditorField(
                                label = "商户或交易对方关键词",
                                value = merchantText,
                                onValueChange = { merchantText = it; invalidatePreview() },
                                placeholder = "老王面馆，瑞幸，Luckin",
                                minLines = 2,
                                supportingText = "至少命中一个关键词，多个词用逗号或换行分隔。",
                            )
                            EditorField(
                                label = "支出词",
                                value = expenseText,
                                onValueChange = { expenseText = it; invalidatePreview() },
                                placeholder = "支付，消费，扣款",
                                minLines = 2,
                            )
                            EditorField(
                                label = "收入词",
                                value = incomeText,
                                onValueChange = { incomeText = it; invalidatePreview() },
                                placeholder = "向您支付，您收到，入账",
                                minLines = 2,
                            )
                            EditorField(
                                label = "拦截词",
                                value = blockText,
                                onValueChange = { blockText = it; invalidatePreview() },
                                placeholder = "验证码，广告，账单已出",
                                minLines = 2,
                                supportingText = "命中任意一个词时，整条消息都不会入账。",
                            )
                            AdvancedAmountSection(
                                expanded = advancedExpanded,
                                onExpandedChange = { advancedExpanded = it },
                                amountText = amountText,
                                onAmountTextChange = {
                                    amountText = it
                                    invalidatePreview()
                                },
                            )
                        }

                        else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            RuleEditorSection(
                                title = "输出结果",
                                summary = "决定命中后的分类、备注和自动入账行为。",
                            ) {
                                CategoryMappingEditor(
                                    mapping = parseCategories(catsText),
                                    onAdd = {
                                        mappingOriginalCategory = null
                                        mappingCategoryDraft = ""
                                        mappingKeywordsDraft = ""
                                        mappingDialogVisible = true
                                    },
                                    onEdit = { category, keywords ->
                                        mappingOriginalCategory = category
                                        mappingCategoryDraft = category
                                        mappingKeywordsDraft = keywords.joinToString("，")
                                        mappingDialogVisible = true
                                    },
                                    onRemove = { category ->
                                        catsText = formatCategories(
                                            parseCategories(catsText) - category,
                                        )
                                        invalidatePreview()
                                    },
                                )
                                OilText("自动备注", style = OilTheme.typography.label, color = OilTheme.colors.inkMuted)
                                ChoiceRow(
                                    options = listOf(
                                        "沿用原文" to NOTE_MODE_RAW,
                                        "固定文本" to NOTE_MODE_FIXED,
                                        "模板" to NOTE_MODE_TEMPLATE,
                                    ),
                                    selected = noteMode,
                                    onSelect = { noteMode = it; invalidatePreview() },
                                )
                                if (noteMode != NOTE_MODE_RAW) {
                                    EditorField(
                                        label = if (noteMode == NOTE_MODE_FIXED) "备注文本" else "备注模板",
                                        value = noteText,
                                        onValueChange = { noteText = it; invalidatePreview() },
                                        placeholder = if (noteMode == NOTE_MODE_FIXED) "午餐" else "{merchant} · 午餐",
                                        minLines = 2,
                                        isError = noteValidationError != null,
                                        supportingText = noteValidationError ?: if (noteMode == NOTE_MODE_FIXED) {
                                            "按固定文本写入备注，最多 ${RuleNoteTemplate.MAX_LENGTH} 字。"
                                        } else {
                                            "支持 {merchant}、{amount}、{direction}、{category}，最多 ${RuleNoteTemplate.MAX_LENGTH} 字。"
                                        },
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        OilText("命中后自动入账", style = OilTheme.typography.body, color = OilTheme.colors.ink)
                                        Spacer(Modifier.height(2.dp))
                                        OilText(
                                            "关闭后，命中该规则的通知将被静默忽略",
                                            style = OilTheme.typography.caption,
                                            color = OilTheme.colors.inkMuted,
                                        )
                                    }
                                    com.eta.autoledger.ui.components.OilSwitch(
                                        checked = autoRecord,
                                        onCheckedChange = { autoRecord = it; invalidatePreview() },
                                        modifier = Modifier.semantics {
                                            contentDescription = "命中后自动入账"
                                        },
                                    )
                                }
                            }
                            RuleEditorSection(
                                title = "验证规则",
                                summary = "使用一条真实短信或通知测试当前规则。",
                            ) {
                                OilText(
                                    "测试独立进行，不会运行全局词库和系统规则。",
                                    style = OilTheme.typography.body,
                                    color = OilTheme.colors.inkMuted,
                                )
                                OilButton(
                                    text = "测试当前规则",
                                    onClick = { testSheetVisible = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    variant = OilButtonVariant.Secondary,
                                )
                            }
                            if (seed != null) {
                                OilButton(
                                    text = "删除规则",
                                    onClick = { onDelete(seed) },
                                    modifier = Modifier.fillMaxWidth(),
                                    variant = OilButtonVariant.Danger,
                                    enabled = !saving,
                                )
                            }
                        }
                    }
                }
            }

            error?.let {
                OilText(
                    text = it,
                    style = OilTheme.typography.caption,
                    color = OilTheme.colors.danger,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OilTheme.colors.surfaceRaised)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DialogButton(
                    text = if (step == 0) "取消" else "上一步",
                    primary = false,
                    modifier = Modifier.weight(1f),
                    enabled = !saving,
                    onClick = { if (step == 0) onDismiss() else step-- },
                )
                DialogButton(
                    text = if (step < 2) "下一步" else "保存",
                    primary = true,
                    modifier = Modifier.weight(1f),
                    enabled = !saving,
                    onClick = {
                        if (step < 2) {
                            step++
                            return@DialogButton
                        }
                        val built = buildUserRule(
                            seed = seed,
                            name = name,
                            type = type,
                            app = app,
                            autoRecord = autoRecord,
                            amount = lines(amountText),
                            expense = tokens(expenseText),
                            income = tokens(incomeText),
                            block = tokens(blockText),
                            merchant = tokens(merchantText),
                            note = noteText.takeIf { noteMode != NOTE_MODE_RAW },
                            noteMode = noteMode.takeIf { noteMode != NOTE_MODE_RAW },
                            categories = parseCategories(catsText),
                            direction = direction.ifBlank { null },
                        )
                        val rule = built.first
                        if (rule == null) {
                            error = built.second
                        } else {
                            error = null
                            onSave(rule)
                        }
                    },
                )
            }
        }
    }

    CategoryMappingDialog(
        show = mappingDialogVisible,
        selectedCategory = mappingCategoryDraft,
        keywords = mappingKeywordsDraft,
        onCategoryChange = { mappingCategoryDraft = it },
        onKeywordsChange = { mappingKeywordsDraft = it },
        onDismiss = { mappingDialogVisible = false },
        onSave = {
            val updates = parseCategories(catsText).toMutableMap()
            mappingOriginalCategory?.let(updates::remove)
            updates[mappingCategoryDraft] = tokens(mappingKeywordsDraft)
            catsText = formatCategories(updates)
            mappingDialogVisible = false
            invalidatePreview()
        },
    )

    RuleTestSheet(
        show = testSheetVisible,
        body = testBody,
        onBodyChange = {
            testBody = it
            invalidatePreview()
        },
        result = testResult,
        passed = testPassed,
        onTest = ::runRulePreview,
        onDismiss = { testSheetVisible = false },
    )
}

@Composable
private fun EditorField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minLines: Int = 1,
    supportingText: String? = null,
    isError: Boolean = false,
) {
    OilTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        supportingText = supportingText,
        isError = isError,
        singleLine = minLines == 1,
        minLines = minLines,
    )
}

@Composable
private fun ChoiceRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val dimens = LocalDimens.current
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.chunked(2).forEach { rowOptions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowOptions.forEach { pair ->
                    val label = pair.first
                    val value = pair.second
                    val active = selected == value
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = LedgerDimens.minTouch)
                            .clip(RoundedCornerShape(dimens.radiusSmall))
                            .background(if (active) OilTheme.colors.surfacePressed else OilTheme.colors.surfaceMuted)
                            .border(
                                1.dp,
                                if (active) OilTheme.colors.accent else OilTheme.colors.line,
                                RoundedCornerShape(dimens.radiusSmall),
                            )
                            .selectable(
                                selected = active,
                                role = Role.RadioButton,
                                onClick = { onSelect(value) },
                            )
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        OilText(
                            label,
                            style = OilTheme.typography.caption,
                            color = if (active) OilTheme.colors.accent else OilTheme.colors.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
                if (rowOptions.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DialogButton(
    text: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OilButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        variant = when {
            danger -> OilButtonVariant.Danger
            primary -> OilButtonVariant.Primary
            else -> OilButtonVariant.Secondary
        },
    )
}

// ── 纯函数区：JSON 组装/解析、测试匹配 ─────────────────────────────

/** 编辑弹窗读到的初始字段。 */
private class RuleFields(
    val amount: List<String>,
    val expense: List<String>,
    val income: List<String>,
    val block: List<String>,
    val merchant: List<String>,
    val note: String?,
    val noteMode: String?,
    val categories: Map<String, List<String>>,
    val direction: String?,
)

private fun emptyFields(): RuleFields =
    RuleFields(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null, null, emptyMap(), null)

private fun readRuleFields(seed: RuleEntity?): RuleFields {
    if (seed == null) return emptyFields()
    val json = runCatching { JSONObject(seed.patternJson) }.getOrNull() ?: return emptyFields()
    val note = json.optString("note").trim().takeIf(String::isNotEmpty)
    return RuleFields(
        amount = json.stringList("amount"),
        expense = json.stringList("expense"),
        income = json.stringList("income"),
        block = json.stringList("block"),
        merchant = json.stringList("merchant"),
        note = note,
        noteMode = note?.let { RuleNoteTemplate.normalizeMode(json.optString("noteMode"), it) },
        categories = json.stringMap("cats"),
        direction = json.optString("direction").takeIf { it in setOf("income", "expense", "other") },
    )
}

private fun JSONObject.stringList(name: String): List<String> {
    val array = optJSONArray(name) ?: return emptyList()
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.optString(i, "")
        if (value.isNotBlank()) out.add(value)
    }
    return out
}

private fun JSONObject.stringMap(name: String): Map<String, List<String>> {
    val obj = optJSONObject(name) ?: return emptyMap()
    val out = LinkedHashMap<String, List<String>>()
    for (key in obj.keys()) {
        out[key] = obj.stringList(key)
    }
    return out
}

/** 与 RuleSeed 的播种 JSON 同构；direction 为空时不写该键。 */
internal fun buildRulePatternJson(
    type: String,
    app: String?,
    amount: List<String>,
    expense: List<String>,
    income: List<String>,
    block: List<String>,
    merchant: List<String>,
    note: String?,
    noteMode: String?,
    categories: Map<String, List<String>>,
    direction: String?,
): String {
    val json = JSONObject()
    json.put("v", RuleSeed.PATTERN_VERSION)
    json.put("type", type)
    json.put("app", app ?: JSONObject.NULL)
    json.put("amount", JSONArray(amount))
    json.put("expense", JSONArray(expense))
    json.put("income", JSONArray(income))
    json.put("block", JSONArray(block))
    val necessaryFields = RuleSeed.DEFAULT_NECESSARY_FIELDS.toMutableList().apply {
        if (merchant.isNotEmpty()) add("merchant")
        if (!note.isNullOrBlank()) add("note")
    }
    json.put("necessaryFields", JSONArray(necessaryFields))
    json.put("merchant", JSONArray(merchant))
    if (!note.isNullOrBlank()) {
        json.put("note", note)
        json.put("noteMode", RuleNoteTemplate.normalizeMode(noteMode, note))
    }
    val cats = JSONObject()
    categories.forEach { entry -> cats.put(entry.key, JSONArray(entry.value)) }
    json.put("cats", cats)
    if (direction != null) json.put("direction", direction)
    return json.toString()
}

/**
 * 表单转实体。返回 rule to null 表示通过，null to 理由 表示被拒。
 *
 * 正则在保存前逐条过 RuleSafety，把拒绝理由原样回显——否则用户只会看到「保存失败」。
 */
internal fun buildUserRule(
    seed: RuleEntity?,
    name: String,
    type: String,
    app: String,
    autoRecord: Boolean,
    amount: List<String>,
    expense: List<String>,
    income: List<String>,
    block: List<String>,
    merchant: List<String>,
    note: String?,
    noteMode: String?,
    categories: Map<String, List<String>>,
    direction: String?,
): Pair<RuleEntity?, String?> {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return null to "规则名称不能为空"
    if (amount.isEmpty()) return null to "至少写一条金额正则"
    for (raw in amount) {
        val reason = RuleSafety.unsafeReason(raw)
        if (reason != null) return null to "正则被拒：$reason"
        if (RuleSafety.compile(raw) == null) return null to "正则无法编译：$raw"
    }
    if (direction == null && expense.isEmpty() && income.isEmpty()) {
        return null to "请指定收支方向，或至少填写一个支出词/收入词"
    }
    val cleanMerchant = merchant.map(String::trim).filter(String::isNotEmpty).distinct()
    val cleanNote = note?.trim()?.takeIf(String::isNotEmpty)
    val cleanNoteMode = cleanNote?.let { RuleNoteTemplate.normalizeMode(noteMode, it) }
    if (noteMode != null && cleanNote == null) return null to "自动备注不能为空"
    RuleNoteTemplate.validationError(
        cleanNote.orEmpty(),
        cleanMerchant.isNotEmpty(),
        cleanNoteMode.orEmpty(),
    )
        ?.takeIf { cleanNote != null }
        ?.let { return null to it }
    val cleanApp = app.trim().ifBlank { null }
    val id = seed?.id ?: RuleEntity.makeId(type, cleanApp, trimmed)
    return RuleEntity(
        id = id,
        app = cleanApp,
        type = type,
        name = trimmed,
        creator = RuleEntity.CREATOR_USER,
        patternJson = buildRulePatternJson(
            type,
            cleanApp,
            amount,
            expense,
            income,
            block,
            cleanMerchant,
            cleanNote,
            cleanNoteMode,
            categories,
            direction,
        ),
        enabled = seed?.enabled ?: true,
        autoRecord = autoRecord,
        updatedAt = System.currentTimeMillis(),
    ) to null
}

/** 商户模板只暴露商户名和分类，其他条件使用稳定默认值。 */
internal fun buildMerchantTemplateRule(
    merchantNames: List<String>,
    category: String,
): Pair<RuleEntity?, String?> {
    val merchants = merchantNames.map(String::trim).filter(String::isNotEmpty).distinct()
    if (merchants.isEmpty()) return null to "请至少填写一个商户名"
    val cleanCategory = category.trim()
    if (cleanCategory.isEmpty()) return null to "请选择一个分类"
    val generatedName = if (merchants.size == 1) {
        "${merchants.first()} · $cleanCategory"
    } else {
        "${merchants.first()}等${merchants.size}家商户 · $cleanCategory"
    }
    val built = buildUserRule(
        seed = null,
        name = generatedName,
        type = RuleType.NOTICE,
        app = "",
        autoRecord = true,
        amount = MERCHANT_TEMPLATE_AMOUNT_PATTERNS,
        expense = emptyList(),
        income = emptyList(),
        block = MERCHANT_TEMPLATE_BLOCK_WORDS,
        merchant = merchants,
        note = null,
        noteMode = null,
        categories = mapOf(cleanCategory to merchants),
        direction = "expense",
    )
    val rule = built.first ?: return built
    return rule.copy(id = "${rule.id}#${UUID.randomUUID().toString().take(8)}") to null
}

/** 按行切（正则里允许出现空格，所以金额正则只能按行分）。 */
private fun lines(raw: String): List<String> =
    raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

/** 按行/逗号/顿号切词。 */
private fun tokens(raw: String): List<String> =
    raw.split('\n', ',', '，', '、', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }

private fun parseCategories(raw: String): Map<String, List<String>> {
    val out = LinkedHashMap<String, List<String>>()
    lines(raw).forEach { line ->
        val index = line.indexOfFirst { it == ':' || it == '：' }
        if (index > 0) {
            val key = line.substring(0, index).trim()
            val words = line.substring(index + 1).split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }
            if (key.isNotEmpty()) out[key] = words
        }
    }
    return out
}

private fun formatCategories(map: Map<String, List<String>>): String =
    map.entries.joinToString("\n") { entry -> "${entry.key}: ${entry.value.joinToString("，")}" }
