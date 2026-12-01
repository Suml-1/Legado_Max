package io.legado.app.ui.widget.components.modalBottomSheet

import io.legado.app.lib.theme.eInkGrayscale

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * 全项目统一的底部弹窗壳。
 *
 * 头部以阅读日历为基准：标题顶对齐、紧贴拖动条，不被两侧的图标按钮垂直居中往下挤。
 * 灰阶必须贴在内容根（见 theme-styles.md §7.10），insets 只保留 Bottom 侧以切断抖动反馈；
 * 不在内容根叠加 statusBars 高度的 top padding，避免所有弹窗标题被满屏补偿推离拖动条；
 * 确需满屏顶部保护的调用方在自己的 contentModifier 里补。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppModalBottomSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    title: String?,
    modifier: Modifier = Modifier,
    titleCentered: Boolean = false,
    subtitle: String? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    skipPartiallyExpanded: Boolean = true,
    startAction: (@Composable () -> Unit)? = null,
    endAction: (@Composable () -> Unit)? = null,
    contentModifier: Modifier = Modifier,
    enableContentScroll: Boolean = true,
    sheetGesturesEnabled: Boolean = true,
    dragHandle: (@Composable () -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    val scrollState = rememberScrollState()

    if (show) {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            modifier = modifier,
            containerColor = containerColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
            sheetGesturesEnabled = sheetGesturesEnabled,
            dragHandle = dragHandle,
        ) {
            val rootModifier = Modifier
                .fillMaxWidth()
                .eInkGrayscale()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .then(contentModifier)
            Column(
                modifier = if (enableContentScroll) {
                    rootModifier.verticalScroll(scrollState)
                } else {
                    rootModifier
                },
            ) {
                if (title != null) {
                    if (titleCentered) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (subtitle != null) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        textAlign = TextAlign.Center,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            if (startAction != null) {
                                Box(modifier = Modifier.align(Alignment.TopStart)) {
                                    startAction.invoke()
                                }
                            }
                            if (endAction != null) {
                                Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                    endAction.invoke()
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            startAction?.invoke()
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (subtitle != null) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            endAction?.invoke()
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
                content()
            }
        }
    }
}
