package io.legado.app.ui.widget.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.zIndex
import io.legado.app.ui.theme.LegadoTheme
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * 可拖拽排序的菜单配置行：把 [MenuConfigItemRow] 包进 ReorderableItem，并统一处理拖拽起停的触感反馈。
 * 划词菜单与溢出菜单的管理弹窗共用，拖拽手柄的 Modifier 只在这里拼一次。
 * 必须在 LazyColumn 的 items 块里调用（库要求 LazyItemScope）。
 *
 * @param reorderableState 与外层 LazyColumn 共用的拖拽状态
 * @param key 必须与外层 LazyColumn 里这一项的 item key 相同，否则拖拽映射会错位
 * 其余参数含义同 [MenuConfigItemRow]
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LazyItemScope.MenuConfigReorderableItem(
    reorderableState: ReorderableLazyListState,
    key: Any,
    itemName: String,
    title: String,
    isChecked: Boolean,
    onEditClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    ReorderableItem(reorderableState, key = key) { isDragging ->
        MenuConfigItemRow(
            itemName = itemName,
            title = title,
            isChecked = isChecked,
            onEditClick = onEditClick,
            onCheckedChange = onCheckedChange,
            dragModifier = Modifier
                .zIndex(if (isDragging) 1f else 0f)
                .longPressDraggableHandle(
                    onDragStarted = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    },
                    onDragStopped = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.GestureEnd)
                    },
                ),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MenuConfigReorderableItemPreview() {
    LegadoTheme {
        val listState = rememberLazyListState()
        val reorderableState = rememberReorderableLazyListState(listState) { _, _ -> }
        LazyColumn(state = listState) {
            item(key = "menu_a") {
                MenuConfigReorderableItem(
                    reorderableState = reorderableState,
                    key = "menu_a",
                    itemName = "menu_a",
                    title = "添加书签",
                    isChecked = true,
                    onEditClick = {},
                    onCheckedChange = {},
                )
            }
        }
    }
}
