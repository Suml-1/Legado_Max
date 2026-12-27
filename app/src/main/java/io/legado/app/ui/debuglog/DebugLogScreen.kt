package io.legado.app.ui.debuglog

import io.legado.app.lib.theme.eInkGrayscale

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.SourceSubCategory
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.debug.DebugToolsActivity
import io.legado.app.ui.debuglog.DebugFloatingBallManager
import io.legado.app.ui.debuglog.components.DebugCategoryTabs
import io.legado.app.ui.debuglog.components.DebugCategoryVisibilityDialog
import io.legado.app.ui.debuglog.components.DebugLogItem
import io.legado.app.ui.debuglog.components.DebugLogDetailDialog
import io.legado.app.ui.debuglog.components.FlowLogDetailDialog
import io.legado.app.ui.debuglog.components.EntityDisplay
import io.legado.app.ui.debuglog.components.RssSourceEntityDisplay
import io.legado.app.ui.debuglog.components.RssExecutionStatus
import io.legado.app.ui.debuglog.components.FlowLogList
import io.legado.app.ui.debuglog.components.FlowStageFilter
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageCardElevatedContainerColor
import io.legado.app.ui.theme.pageHeaderContainerColor
import io.legado.app.ui.debuglog.viewmodel.DebugLogViewModel
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppSearchBar
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.share

/**
 * 调试日志主界面
 *
 * 显示应用运行过程中的各类调试日志，支持分类筛选、搜索、导出等功能。
 * 主要包含以下分类：
 * - 全部：显示所有日志
 * - 应用：来自 AppLog 的一般性日志
 * - 网络：来自 OkHttp 拦截器的网络访问记录
 * - 书源：与书源相关的操作（包含子分类）
 * - RSS：与 RSS 源相关的操作
 * - Toast：应用内所有 Toast 消息记录
 * - 校验：来自 CheckSource 的校验结果
 * - 崩溃：来自 CrashHandler 的崩溃信息
 *
 * @param viewModel 调试日志 ViewModel，默认使用 viewModel() 创建
 * @param onDismiss 关闭界面的回调
 * @param modifier 修饰符
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugLogScreen(
    viewModel: DebugLogViewModel = viewModel(),
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // 收集 ViewModel 中的状态
    val uiState by viewModel.uiState.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val selectedSubCategory by viewModel.selectedSubCategory.collectAsState()
    val selectedFlowStage by viewModel.selectedFlowStage.collectAsState()
    val isPaused by viewModel.isPaused.collectAsState()
    val filteredLogs by viewModel.filteredLogs.collectAsState()
    val filteredFlowLogs by viewModel.filteredFlowLogs.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val categoryCounts by viewModel.categoryCounts.collectAsState()
    val bookSources by viewModel.bookSources.collectAsState()
    val selectedBookSource by viewModel.selectedBookSource.collectAsState()
    val selectedBookSourceUrl by viewModel.selectedBookSourceUrl.collectAsState()
    val rssSources by viewModel.rssSources.collectAsState()
    val selectedRssSource by viewModel.selectedRssSource.collectAsState()
    val selectedRssSourceUrl by viewModel.selectedRssSourceUrl.collectAsState()
    val rssExecutionRecords by viewModel.rssExecutionRecords.collectAsState()
    val rssRuleRecords by viewModel.rssRuleRecords.collectAsState()
    val cardColor = pageCardElevatedContainerColor()
    val menuItemColors = MenuDefaults.itemColors(
        textColor = MaterialTheme.colorScheme.onSurface,
        leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // 搜索框显示状态
    var showSearch by remember { mutableStateOf(false) }
    // 订阅源执行情况显示状态
    var showExecutionStatus by remember { mutableStateOf(false) }
    var showCategoryVisibilityDialog by remember { mutableStateOf(false) }

    // 进入界面时刷新日志，确保显示最新数据
    LaunchedEffect(Unit) {
        viewModel.refreshLogs()
        viewModel.refreshFlowLogs()
        viewModel.refreshRssExecutionRecords()
        viewModel.refreshRssRuleRecords()
    }

    Scaffold(
        topBar = {
            Column {
                // 顶部工具栏
                AppPageTopBar(
                    title = stringResource(R.string.debug_log),
                    backIcon = Icons.Default.Close,
                    backContentDescription = stringResource(R.string.close),
                    onBackClick = onDismiss,
                    actions = {
                        // 刷新按钮：手动刷新日志列表
                        IconButton(onClick = {
                            viewModel.refreshLogs()
                            viewModel.refreshFlowLogs()
                            viewModel.refreshRssExecutionRecords()
                        }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.refresh),
                            )
                        }
                        // 搜索按钮：切换搜索框显示
                        IconButton(onClick = { showSearch = !showSearch }) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = stringResource(R.string.search),
                            )
                        }
                        // 暂停/继续按钮：控制日志采集
                        IconButton(onClick = { viewModel.togglePause() }) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (isPaused) stringResource(R.string.resume) else stringResource(R.string.pause),
                            )
                        }

                        // 清空按钮：清除所有日志
                        IconButton(onClick = { viewModel.clearLogs() }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.clear),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }

                        // 溢出菜单：包含导出操作
                        var showOverflowMenu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.more),
                                )
                            }
                            DropdownMenu(
                                modifier = Modifier.eInkGrayscale(),
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                containerColor = cardColor,
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_log)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val exportedText = viewModel.exportFilteredLogs()
                                        context.share(exportedText, "导出调试日志")
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Save, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )

                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.debug_tools)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        context.startActivity(
                                            Intent(context, DebugToolsActivity::class.java),
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.BugReport, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )

                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.precise_manage)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val intent = Intent(context, ConfigActivity::class.java)
                                        intent.putExtra("configTag", ConfigTag.PRECISE_MANAGE)
                                        context.startActivity(intent)
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Settings, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )

                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.other_settings)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val intent = Intent(context, ConfigActivity::class.java)
                                        intent.putExtra("configTag", ConfigTag.OTHER_CONFIG)
                                        context.startActivity(intent)
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Tune, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )

                                DropdownMenuItem(
                                    text = { Text("调试专属日志") },
                                    onClick = {
                                        showOverflowMenu = false
                                        showCategoryVisibilityDialog = true
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Visibility, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                DropdownMenuItem(
                                    text = { Text("关闭调试球") },
                                    onClick = {
                                        showOverflowMenu = false
                                        context.putPrefBoolean(PreferKey.debugLogFloatingBall, false)
                                        DebugFloatingBallManager.updateFloatingBallState(false)
                                        onDismiss()
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Cancel, contentDescription = null)
                                    },
                                    colors = menuItemColors,
                                )
                            }
                        }
                    },
                )

                AppSearchBar(
                    modifier = Modifier.padding(
                        horizontal = AppDimens.searchBarHorizontalPadding,
                        vertical = AppDimens.searchBarVerticalPadding,
                    ),
                    query = searchQuery.orEmpty(),
                    onQueryChange = { viewModel.setSearchQuery(it.ifBlank { null }) },
                    hint = stringResource(R.string.search),
                    visible = showSearch,
                    animateVisibility = true,
                    onSearch = { viewModel.setSearchQuery(searchQuery) },
                )
            }
        },
    ) { paddingValues ->
        if (showCategoryVisibilityDialog) {
            DebugCategoryVisibilityDialog(
                onDismiss = { showCategoryVisibilityDialog = false },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            // 分类标签页（排除 RULE，因为它作为 SOURCE 的子分类显示）
            DebugCategoryTabs(
                selectedCategory = selectedCategory,
                categories = DebugCategory.entries.filter {
                    it != DebugCategory.RULE
                },
                categoryCounts = categoryCounts,
                onCategorySelected = viewModel::selectCategory,
            )

            // 书源/订阅源分类的子分类选择器
            if (selectedCategory == DebugCategory.SOURCE || selectedCategory == DebugCategory.RSS) {
                SourceSubCategoryTabs(
                    selectedSubCategory = selectedSubCategory,
                    onSubCategorySelected = viewModel::selectSubCategory,
                )

                // 当切换到 FLOW 子分类时自动刷新流程日志
                LaunchedEffect(selectedSubCategory) {
                    if (selectedSubCategory == SourceSubCategory.FLOW) {
                        viewModel.refreshFlowLogs()
                    }
                }

                // 流程日志的阶段筛选器
                if (selectedSubCategory == SourceSubCategory.FLOW) {
                    FlowStageFilter(
                        selectedStage = selectedFlowStage,
                        onStageSelected = viewModel::selectFlowStage,
                        showExecutionStatus = if (selectedCategory == DebugCategory.RSS) showExecutionStatus else false,
                        onToggleExecutionStatus = if (selectedCategory == DebugCategory.RSS) {
                            { showExecutionStatus = !showExecutionStatus }
                        } else {
                            null
                        },
                    )
                }
            }

            HorizontalDivider()

            // 日志内容区域
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    // 加载中状态
                    uiState.isLoading -> {
                        LoadingIndicator()
                    }
                    // 书源实体显示视图
                    selectedCategory == DebugCategory.SOURCE && selectedSubCategory == SourceSubCategory.ENTITY -> {
                        EntityDisplay(
                            bookSources = bookSources,
                            selectedBookSource = selectedBookSource,
                            selectedBookSourceUrl = selectedBookSourceUrl,
                            onBookSourceSelected = viewModel::selectBookSource,
                        )
                    }
                    // 书源流程日志视图
                    selectedCategory == DebugCategory.SOURCE && selectedSubCategory == SourceSubCategory.FLOW -> {
                        if (filteredFlowLogs.isEmpty()) {
                            EmptyState(
                                message = if (searchQuery.isNullOrBlank()) {
                                    "暂无流程日志"
                                } else {
                                    "未找到匹配的日志"
                                },
                            )
                        } else {
                            FlowLogList(
                                logs = filteredFlowLogs,
                                onLogClick = viewModel::selectFlowLog,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    // 订阅源实体显示视图
                    selectedCategory == DebugCategory.RSS && selectedSubCategory == SourceSubCategory.ENTITY -> {
                        RssSourceEntityDisplay(
                            rssSources = rssSources,
                            selectedRssSource = selectedRssSource,
                            selectedRssSourceUrl = selectedRssSourceUrl,
                            onRssSourceSelected = viewModel::selectRssSource,
                        )
                    }
                    // 订阅源流程日志视图
                    selectedCategory == DebugCategory.RSS && selectedSubCategory == SourceSubCategory.FLOW -> {
                        if (showExecutionStatus) {
                            RssExecutionStatus(
                                records = rssExecutionRecords,
                                ruleRecords = rssRuleRecords,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (filteredFlowLogs.isEmpty()) {
                            EmptyState(
                                message = if (searchQuery.isNullOrBlank()) {
                                    "暂无流程日志"
                                } else {
                                    "未找到匹配的日志"
                                },
                            )
                        } else {
                            FlowLogList(
                                logs = filteredFlowLogs,
                                onLogClick = viewModel::selectFlowLog,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    // 空状态
                    uiState.isEmpty || filteredLogs.isEmpty() -> {
                        EmptyState(
                            message = if (searchQuery.isNullOrBlank()) {
                                "暂无调试日志"
                            } else {
                                "未找到匹配的日志"
                            },
                        )
                    }
                    // 普通日志列表
                    else -> {
                        DebugLogList(
                            logs = filteredLogs,
                            onLogClick = viewModel::selectLog,
                            onCopyLog = viewModel::copyLogDetail,
                        )
                    }
                }

                // 日志详情弹窗
                uiState.selectedLog?.let { log ->
                    DebugLogDetailDialog(
                        log = log,
                        onDismiss = { viewModel.clearSelection() },
                        onCopy = { viewModel.copyLogDetail(log) },
                    )
                }

                // 流程日志详情弹窗
                uiState.selectedFlowLog?.let { flowLog ->
                    FlowLogDetailDialog(
                        log = flowLog,
                        onDismiss = { viewModel.clearSelection() },
                        onCopy = { viewModel.copyFlowLogDetail(flowLog) },
                    )
                }
            }
        }
    }
}

/**
 * 加载指示器
 */
@Composable
private fun LoadingIndicator() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 空状态提示
 *
 * @param message 提示消息
 */
@Composable
private fun EmptyState(message: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 日志列表容器
 *
 * 使用 LazyColumn 实现高性能的日志列表滚动
 *
 * @param logs 日志列表
 * @param onLogClick 日志点击回调
 * @param onCopyLog 日志长按复制回调
 */
@Composable
private fun DebugLogList(
    logs: List<DebugEvent>,
    onLogClick: (DebugEvent) -> Unit,
    onCopyLog: (DebugEvent) -> Unit,
) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Box 包裹 LazyColumn + 可拖拽滚动条，滚动条对齐右侧
    Box(modifier = Modifier.fillMaxSize()) {
        androidx.compose.foundation.lazy.LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
        ) {
            items(
                count = logs.size,
                key = { index -> logs[index].id },
            ) { index ->
                val log = logs[index]
                DebugLogItem(
                    log = log,
                    onClick = onLogClick,
                    onLongClick = onCopyLog,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        io.legado.app.ui.widget.components.VerticalScrollbar(
            state = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

/**
 * 源日志子分类选择器
 *
 * 用于书源分类下的子分类筛选：
 * - 全部：显示所有书源相关日志
 * - 更新：书源更新相关
 * - 规则：规则调试相关
 * - 流程：书源操作流程日志
 *
 * 支持水平滚动，确保在手机上也能看到所有选项。
 *
 * @param selectedSubCategory 当前选中的子分类
 * @param onSubCategorySelected 子分类选择回调
 */
@Composable
private fun SourceSubCategoryTabs(
    selectedSubCategory: SourceSubCategory?,
    onSubCategorySelected: (SourceSubCategory?) -> Unit,
) {
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxWidth(),
        color = pageHeaderContainerColor(),
        tonalElevation = 2.dp,
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            // "全部"选项
            androidx.compose.material3.FilterChip(
                selected = selectedSubCategory == null,
                onClick = { onSubCategorySelected(null) },
                label = { Text("全部") },
            )
            // 各子分类选项
            SourceSubCategory.entries.forEach { subCategory ->
                androidx.compose.material3.FilterChip(
                    selected = selectedSubCategory == subCategory,
                    onClick = { onSubCategorySelected(subCategory) },
                    label = { Text(subCategory.displayName) },
                )
            }
        }
    }
}
