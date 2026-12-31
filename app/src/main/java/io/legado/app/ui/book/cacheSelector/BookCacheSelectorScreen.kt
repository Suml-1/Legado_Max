package io.legado.app.ui.book.cacheSelector

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.R
import io.legado.app.ui.book.cacheSelector.components.BookCacheItemCard
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageAccentColor
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset
import io.legado.app.utils.ConvertUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookCacheSelectorScreen(
    viewModel: BookCacheSelectorViewModel = viewModel(),
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val bookItems by viewModel.bookItems.collectAsState()
    val selectedCount by viewModel.selectedCount.collectAsState()
    val totalSelectedSize by viewModel.totalSelectedSize.collectAsState()
    var searchKey by rememberSaveable { mutableStateOf("") }
    var searchVisible by rememberSaveable { mutableStateOf(false) }

    val accentColor = pageAccentColor()
    val visibleBookItems = bookItems.filter { item ->
        searchKey.isBlank() ||
                item.book.name.contains(searchKey, ignoreCase = true) ||
                item.book.getRealAuthor().contains(searchKey, ignoreCase = true)
    }
    val visibleAllSelected = viewModel.isAllSelected(visibleBookItems)

    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.bcs_title),
                onBackClick = onBackClick,
                actions = {
                    IconButton(onClick = {
                        if (searchVisible || searchKey.isNotEmpty()) {
                            searchKey = ""
                            searchVisible = false
                        } else {
                            searchVisible = true
                        }
                    }) {
                        Icon(Icons.Default.Search, contentDescription = stringResource(R.string.action_search))
                    }
                    IconButton(onClick = onHelpClick) {
                        Icon(Icons.Default.Help, contentDescription = stringResource(R.string.help))
                    }
                    TextButton(onClick = {
                        if (visibleAllSelected) {
                            viewModel.deselectBooks(visibleBookItems.map { it.book })
                        } else {
                            viewModel.selectBooks(visibleBookItems.map { it.book })
                        }
                    }) {
                        Text(
                            text = if (visibleAllSelected) stringResource(R.string.bcs_deselect_all) else stringResource(R.string.select_all),
                            color = accentColor
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                // 背景延伸到导航条后面保持铺满，栏内按钮避开导航条以免被压住
                modifier = Modifier.navigationBarsPadding(),
                color = pageCardContainerColor(),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onSaveClick,
                        modifier = Modifier.weight(1f),
                        enabled = selectedCount > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Text(stringResource(R.string.bcs_save_selection))
                    }
                    OutlinedButton(
                        onClick = onExportClick,
                        modifier = Modifier.weight(1f),
                        enabled = selectedCount > 0,
                        border = BorderStroke(
                            1.dp,
                            if (selectedCount > 0) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = accentColor,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Text(stringResource(R.string.bcs_export_selected))
                    }
                }
            }
        }
    ) { paddingValues ->
        when (uiState) {
            is BookCacheSelectorUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = accentColor)
                }
            }
            is BookCacheSelectorUiState.Idle -> {
                LazyColumn(
                    modifier = Modifier.padding(paddingValues),
                    contentPadding = PaddingValues(
                        top = AppDimens.searchBarVerticalPadding,
                        bottom = 16.dp + navigationBarBottomInset,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 汇总条
                    item {
                        AppSearchBar(
                            modifier = Modifier.padding(
                                horizontal = AppDimens.searchBarHorizontalPadding,
                                vertical = AppDimens.searchBarVerticalPadding,
                            ),
                            query = searchKey,
                            onQueryChange = { searchKey = it },
                            hint = stringResource(R.string.action_search),
                            visible = searchVisible || searchKey.isNotEmpty(),
                            animateVisibility = true,
                        )
                        SummaryBar(
                            selectedCount = selectedCount,
                            totalSize = totalSelectedSize
                        )
                        Spacer(Modifier.height(4.dp))
                    }

                    if (visibleBookItems.isEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.no_book),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(
                            items = visibleBookItems,
                            key = { it.book.bookUrl }
                        ) { item ->
                            BookCacheItemCard(
                                item = item,
                                onToggleSelect = { viewModel.toggleSelect(item.book) },
                                accentColor = accentColor
                            )
                        }
                    }

                    item {
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            is BookCacheSelectorUiState.Exporting -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = accentColor)
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = (uiState as BookCacheSelectorUiState.Exporting).message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            is BookCacheSelectorUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = (uiState as BookCacheSelectorUiState.Error).message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryBar(
    selectedCount: Int,
    totalSize: Long
) {
    val accentColor = pageAccentColor()
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
        color = cacheSelectorTintContainerColor(accentColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.bcs_selected_count, selectedCount),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.bcs_total_size, ConvertUtils.formatFileSize(totalSize)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = accentColor
            )
        }
    }
}

@Composable
internal fun cacheSelectorTintContainerColor(accentColor: Color): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.18f
    return if (isDark) {
        accentColor.copy(alpha = 0.16f)
    } else {
        accentColor.copy(alpha = 0.10f)
    }
}
