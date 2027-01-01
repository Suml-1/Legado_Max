package io.legado.app.ui.config.detailpage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.legado.app.R
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.DetailTemplateType
import io.legado.app.help.config.visibleKeys
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.config.detailpage.components.DetailPageEditCallbacks
import io.legado.app.ui.config.detailpage.components.DetailPageEditDialog
import io.legado.app.ui.config.widget.ConfigActionButton
import io.legado.app.ui.config.widget.ConfigActionIconMenu
import io.legado.app.ui.config.widget.ConfigAddBottomBar
import io.legado.app.ui.config.widget.ConfigItemMoreButton
import io.legado.app.ui.config.widget.ConfigList
import io.legado.app.ui.config.widget.ConfigManageCard
import io.legado.app.ui.config.widget.ConfigManageScaffold
import io.legado.app.ui.config.widget.ConfigManageState
import io.legado.app.ui.config.widget.ConfigMenuItem
import io.legado.app.ui.config.widget.ConfigMultiSelectTextAction
import io.legado.app.ui.config.widget.ConfigNameDialog
import io.legado.app.ui.config.widget.rememberConfigManageState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.VerticalScrollbar
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog
import io.legado.app.utils.startActivity
import java.io.File

/** 详情页模板管理页的对外回调。 */
data class DetailPageManageActions(
    val onBackClick: () -> Unit = {},
    val onToast: (Int) -> Unit = {},
    val onToastArgs: (Int, List<Any>) -> Unit = { _, _ -> },
    val onToastMsg: (String) -> Unit = {},
    val onHelp: () -> Unit = {},
    /** 请求选择模板 JSON 文件导入 */
    val onImportTemplates: () -> Unit = {},
    /** 导出完成：拿导出文件走 SAF 另存 */
    val onExportTemplateLaunch: (File) -> Unit = {},
    /** 分享完成：拿模板 JSON 文本走系统分享 */
    val onShareTemplateText: (String) -> Unit = {},
)

/**
 * 详情页模板管理页。
 *
 * 结构照抄气泡管理页：列表卡片（模板名 + 内置/已应用胶囊 + 摘要：组件模板显示
 * 信息项/字号，HTML 模板显示字符数或说明）、长按多选删除（仅用户模板）、底部「新建」
 * （选底稿：空白/复制 HTML 模板进 HTML 代码编辑器，复制组件模板进显隐字号对话框）、
 * 卡片上直接「应用」并实时生效。内置模板不可删不可改名，可「复制」为用户模板后编辑。
 */
@Composable
fun DetailPageManageScreen(
    viewModel: DetailPageManageViewModel,
    actions: DetailPageManageActions,
    modifier: Modifier = Modifier,
) {
    val state = rememberConfigManageState()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val activeId by viewModel.activeId.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var pendingDelete by remember { mutableStateOf<List<DetailPageTemplate>>(emptyList()) }
    var pendingDuplicate by remember { mutableStateOf<DetailPageTemplate?>(null) }
    var showBaseChoice by remember { mutableStateOf(false) }

    // HTML 编辑器是独立 Activity，保存后返回本页需要重载列表（ON_RESUME 每次刷新）
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.load()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openHtmlEditor(templateId: String? = null, sourceId: String? = null) {
        context.startActivity<DetailHtmlEditActivity> {
            templateId?.let { putExtra(DetailHtmlEditActivity.EXTRA_TEMPLATE_ID, it) }
            sourceId?.let { putExtra(DetailHtmlEditActivity.EXTRA_SOURCE_ID, it) }
        }
    }

    /** 打开详情页预览：以指定模板渲染（不改变激活配置），有书架书用第一本，否则用示例书 */
    fun openPreview(event: DetailPageEvent.Preview) {
        context.startActivity<BookInfoActivity> {
            putExtra(BookInfoActivity.EXTRA_PREVIEW_TEMPLATE_ID, event.templateId)
            val book = event.book
            if (book != null) {
                putExtra("name", book.name)
                putExtra("author", book.author)
                putExtra("bookUrl", book.bookUrl)
                putExtra("origin", book.origin)
            } else {
                putExtra("name", context.getString(R.string.detail_preview_sample_name))
                putExtra("author", context.getString(R.string.detail_preview_sample_author))
                putExtra("bookUrl", "preview://sample-book")
                putExtra("origin", "")
            }
        }
    }

    LaunchedEffect(Unit) { viewModel.load() }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is DetailPageEvent.Toast ->
                        if (event.args.isEmpty()) {
                            actions.onToast(event.resId)
                        } else {
                            actions.onToastArgs(event.resId, event.args)
                        }
                    is DetailPageEvent.ToastMsg -> actions.onToastMsg(event.msg)
                    is DetailPageEvent.ExitMultiSelect -> state.exitMultiSelect()
                    is DetailPageEvent.Preview -> openPreview(event)
                    is DetailPageEvent.ExportTemplate -> actions.onExportTemplateLaunch(event.file)
                    is DetailPageEvent.ShareTemplate -> actions.onShareTemplateText(event.json)
                }
            }
        }
    }

    val visibleKeys = remember(items) { items.map { it.id } }

    ConfigManageScaffold(
        title = stringResource(R.string.detail_page_manage),
        isMultiSelectMode = state.isMultiSelectMode,
        selectedCount = state.selectedCount,
        onBackClick = actions.onBackClick,
        onExitMultiSelect = state::exitMultiSelect,
        modifier = modifier,
        actions = {
            ConfigActionIconMenu(
                icon = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more),
                items = listOf(
                    ConfigMenuItem(
                        text = stringResource(R.string.import_str),
                        onClick = actions.onImportTemplates,
                    ),
                    ConfigMenuItem(
                        text = stringResource(R.string.help),
                        onClick = actions.onHelp,
                    ),
                ),
            )
        },
        multiSelectActions = {
            val selected = items.filter { it.id in state.multiSelect.selectedKeys }
            ConfigMultiSelectTextAction(stringResource(R.string.select_all)) {
                state.toggleSelectAllVisible(visibleKeys)
            }
            ConfigMultiSelectTextAction(stringResource(R.string.delete)) {
                pendingDelete = selected
            }
        },
        bottomBar = {
            ConfigAddBottomBar(
                text = stringResource(R.string.detail_template_new),
                onClick = { showBaseChoice = true },
            )
        },
    ) { contentPadding ->
        TemplateList(
            items = items,
            state = state,
            activeId = activeId,
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            onApply = viewModel::applyTemplate,
            onPreview = viewModel::requestPreview,
            onEdit = { template ->
                if (template.type == DetailTemplateType.HTML) {
                    openHtmlEditor(templateId = template.id)
                } else {
                    viewModel.startEdit(template)
                }
            },
            onDuplicate = { pendingDuplicate = it },
            onDelete = { pendingDelete = listOf(it) },
            onExport = viewModel::exportTemplate,
            onShare = viewModel::shareTemplate,
            onLongClick = { state.enterMultiSelect(it.id) },
            onToggleSelect = { state.toggleSelection(it.id) },
        )
    }

    draft?.let { template ->
        DetailPageEditDialog(
            template = template,
            isEdit = viewModel.isEditingExisting,
            callbacks = DetailPageEditCallbacks(
                onDraftChange = viewModel::updateDraft,
                onSave = viewModel::saveDraft,
                onDismiss = viewModel::clearDraft,
            ),
        )
    }

    if (showBaseChoice) {
        BaseTemplateChoiceDialog(
            items = items,
            onPick = { base ->
                showBaseChoice = false
                when {
                    // 空白模板 → 进入 HTML 编辑器（内置基础骨架）
                    base == null -> openHtmlEditor()
                    // 以 HTML 模板为底稿 → 打开 HTML 编辑器并预填其文档
                    base.type == DetailTemplateType.HTML ->
                        openHtmlEditor(sourceId = base.id)
                    // 以组件模板为底稿 → 沿用原有的 section/字号编辑对话框
                    else -> viewModel.startCreate(base)
                }
            },
            onDismissRequest = { showBaseChoice = false },
        )
    }

    pendingDuplicate?.let { template ->
        ConfigNameDialog(
            title = stringResource(R.string.copy),
            initialName = stringResource(R.string.detail_template_copy_name, template.name),
            hint = stringResource(R.string.detail_template_name),
            onConfirm = { name ->
                pendingDuplicate = null
                viewModel.duplicate(template, name)
            },
            onDismissRequest = { pendingDuplicate = null },
        )
    }

    if (pendingDelete.isNotEmpty()) {
        AppConfirmDialog(
            title = stringResource(R.string.delete),
            text = stringResource(R.string.sure_del),
            confirmText = stringResource(R.string.ok),
            destructive = true,
            onConfirm = {
                viewModel.deleteTemplates(pendingDelete)
                pendingDelete = emptyList()
                state.exitMultiSelect()
            },
            onDismissRequest = { pendingDelete = emptyList() },
        )
    }
}

@Composable
private fun TemplateList(
    items: List<DetailPageTemplate>,
    state: ConfigManageState,
    activeId: String,
    modifier: Modifier = Modifier,
    onApply: (DetailPageTemplate) -> Unit,
    onPreview: (DetailPageTemplate) -> Unit,
    onEdit: (DetailPageTemplate) -> Unit,
    onDuplicate: (DetailPageTemplate) -> Unit,
    onDelete: (DetailPageTemplate) -> Unit,
    onExport: (DetailPageTemplate) -> Unit,
    onShare: (DetailPageTemplate) -> Unit,
    onLongClick: (DetailPageTemplate) -> Unit,
    onToggleSelect: (DetailPageTemplate) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier = modifier) {
        ConfigList(
            items = items,
            listState = listState,
            itemKey = { it.id },
            emptyText = stringResource(R.string.empty),
        ) { item ->
            TemplateCard(
                template = item,
                isCurrent = item.id == activeId,
                state = state,
                onApply = { onApply(item) },
                onPreview = { onPreview(item) },
                onEdit = { onEdit(item) },
                onDuplicate = { onDuplicate(item) },
                onDelete = { onDelete(item) },
                onExport = { onExport(item) },
                onShare = { onShare(item) },
                onLongClick = { onLongClick(item) },
                onToggleSelect = { onToggleSelect(item) },
            )
        }
        VerticalScrollbar(
            state = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun TemplateCard(
    template: DetailPageTemplate,
    isCurrent: Boolean,
    state: ConfigManageState,
    onApply: () -> Unit,
    onPreview: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
) {
    val isBuiltin = template.builtin
    val summary = when {
        template.type == DetailTemplateType.HTML && isBuiltin ->
            stringResource(builtinHtmlSummaryRes(template.id))
        template.type == DetailTemplateType.HTML ->
            stringResource(R.string.detail_template_html_chars, template.html.length)
        isBuiltin -> stringResource(R.string.detail_template_default_summary)
        else -> stringResource(
            R.string.detail_template_summary,
            template.visibleKeys().size,
            template.sections.size,
            template.nameFontSize,
            template.infoFontSize,
            template.introFontSize,
        )
    }
    ConfigManageCard(
        title = template.name,
        summary = summary,
        isCurrent = isCurrent,
        showBuiltinBadge = isBuiltin,
        isMultiSelectMode = state.isMultiSelectMode,
        isSelected = template.id in state.multiSelect.selectedKeys,
        onLongClick = if (isBuiltin) null else onLongClick,
        onToggleSelect = onToggleSelect,
        actions = {
            ConfigActionButton(
                text = stringResource(R.string.apply),
                onClick = onApply,
                highlighted = isCurrent,
            )
            ConfigActionButton(
                text = stringResource(R.string.detail_template_preview),
                onClick = onPreview,
            )
            if (!isBuiltin) {
                ConfigActionButton(
                    text = stringResource(R.string.edit),
                    onClick = onEdit,
                )
            }
            ConfigItemMoreButton(
                items = buildList {
                    add(ConfigMenuItem(stringResource(R.string.apply), onApply))
                    add(ConfigMenuItem(stringResource(R.string.detail_template_preview), onPreview))
                    if (!isBuiltin) {
                        add(ConfigMenuItem(stringResource(R.string.edit), onEdit))
                    }
                    add(ConfigMenuItem(stringResource(R.string.copy), onDuplicate))
                    add(ConfigMenuItem(stringResource(R.string.export_str), onExport))
                    add(ConfigMenuItem(stringResource(R.string.share), onShare))
                    if (!isBuiltin && !isCurrent) {
                        add(ConfigMenuItem(stringResource(R.string.delete), onDelete))
                    }
                },
            )
        },
    )
}

/** 内置 HTML 风格模板的副标题资源（按模板 id 映射各自的风格说明） */
private fun builtinHtmlSummaryRes(templateId: String): Int = when (templateId) {
    DetailPageTemplateConfig.BUILTIN_HTML_ANIME_ID -> R.string.detail_template_anime_summary
    DetailPageTemplateConfig.BUILTIN_HTML_NEWSPAPER_ID -> R.string.detail_template_newspaper_summary
    DetailPageTemplateConfig.BUILTIN_HTML_MAGAZINE_ID -> R.string.detail_template_magazine_summary
    DetailPageTemplateConfig.BUILTIN_HTML_NEON_ID -> R.string.detail_template_neon_summary
    else -> R.string.detail_template_html_chars
}

/**
 * 「新建」的第一步：选择底稿（空白默认或复制某个现有模板的布局与排版参数）。
 */
@Composable
private fun BaseTemplateChoiceDialog(
    items: List<DetailPageTemplate>,
    onPick: (DetailPageTemplate?) -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.detail_template_new_base)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                BaseTemplateRow(
                    label = stringResource(R.string.detail_template_blank),
                    isBuiltin = false,
                    onClick = { onPick(null) },
                )
                items.forEach { template ->
                    BaseTemplateRow(
                        label = template.name,
                        isBuiltin = template.builtin,
                        onClick = { onPick(template) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun BaseTemplateRow(
    label: String,
    isBuiltin: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                MaterialTheme.shapes.small,
            )
            .clickable(onClick = onClick)
            .padding(
                horizontal = AppDimens.panelRowHorizontalPadding,
                vertical = AppDimens.panelRowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (isBuiltin) {
            Text(
                text = stringResource(R.string.builtin),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
