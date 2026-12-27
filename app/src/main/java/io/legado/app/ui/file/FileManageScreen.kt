package io.legado.app.ui.file

import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.ui.file.components.FileList
import io.legado.app.ui.file.components.PathBreadcrumb
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset
import androidx.compose.foundation.layout.navigationBarsPadding
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog

/**
 * 文件管理主界面 (Compose 版本)
 *
 * 功能：
 * - 显示文件和文件夹列表
 * - 支持进入子目录、返回上级目录
 * - 路径导航条可点击跳转
 * - 搜索过滤文件
 * - 点击文件可打开，长按可删除
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileManageScreen(
    viewModel: FileManageViewModel,
    initialPath: String? = null,
    onBackClick: () -> Unit
) {
    // 从 ViewModel 收集状态
    val files by viewModel.files.collectAsStateWithLifecycle()
    val subDocs by viewModel.subDocsFlow.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()

    // UI 状态（承载删除确认 Dialog 显隐，state-events.md §4.5）
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showSearch by rememberSaveable { mutableStateOf(false) }

    val topBarColors = pageTopBarColors()

    LaunchedEffect(initialPath) {
        initialPath?.let { viewModel.openPath(it) }
    }

    // 返回键拦截：有 Dialog 时先关闭 Dialog，无则正常返回（§4.5）
    val hasDialog = uiState.dialog != null
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(hasDialog, backDispatcher) {
        val callback = object : OnBackPressedCallback(hasDialog) {
            override fun handleOnBackPressed() = viewModel.dismissDialog()
        }
        backDispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }

    // 删除确认对话框（UiState 条件渲染）
    when (val dialog = uiState.dialog) {
        is FileDialogState.DeleteConfirm -> DeleteConfirmDialog(
            fileName = dialog.file.name,
            onConfirm = { viewModel.confirmDelete(dialog.file) },
            onDismiss = { viewModel.dismissDialog() }
        )
        null -> Unit
    }

    AppScaffold(
        topBar = {
            // 顶栏与搜索栏连体渲染，背景由外层容器统一承载（theme-styles.md §14.2）
            Column(modifier = Modifier.pageTopBarBackground(topBarColors)) {
                AppPageTopBar(
                    title = stringResource(R.string.file_manage),
                    onBackClick = onBackClick,
                    showBackground = false
                ) {
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = stringResource(R.string.search)
                        )
                    }
                    IconButton(onClick = { viewModel.copyCurrentPath() }) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = stringResource(R.string.copy_current_path)
                        )
                    }
                }
                // 搜索栏
                AppSearchBar(
                    modifier = Modifier.padding(
                        horizontal = AppDimens.searchBarHorizontalPadding,
                        vertical = AppDimens.searchBarVerticalPadding,
                    ),
                    query = searchQuery,
                    onQueryChange = { viewModel.updateSearchQuery(it) },
                    hint = stringResource(R.string.search_file),
                    visible = showSearch,
                    animateVisibility = true,
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .navigationBarsPadding()
        ) {
            // 路径导航条
            PathBreadcrumb(
                subDocs = subDocs,
                onRootClick = { viewModel.goToRoot() },
                onPathClick = { index -> viewModel.goToPath(index) }
            )

            // 文件列表或空提示
            if (files.isEmpty()) {
                EmptyMessage()
            } else {
                FileList(
                    files = files,
                    currentDir = viewModel.currentDir,
                    onFileClick = { file ->
                        when {
                            file == viewModel.currentDir -> viewModel.gotoParentDir()  // 点击 ".." 返回上级
                            file.isDirectory -> viewModel.enterDir(file)         // 进入文件夹
                            else -> viewModel.openFile(file)                     // 打开文件
                        }
                    },
                    onFileLongClick = { file ->
                        if (file != viewModel.currentDir) {
                            viewModel.requestDelete(file)
                        }
                    }
                )
            }
        }
    }
}

/**
 * 空提示
 * 当文件列表为空时显示
 */
@Composable
private fun EmptyMessage() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 删除确认对话框
 */
@Composable
private fun DeleteConfirmDialog(
    fileName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AppConfirmDialog(
        title = stringResource(R.string.delete),
        text = stringResource(R.string.file_delete_confirm, fileName),
        confirmText = stringResource(R.string.delete),
        destructive = true,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss
    )
}
