package io.legado.app.ui.widget.components.dialog

import android.os.Bundle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import io.legado.app.R
import io.legado.app.help.config.OverflowMenuConfig
import io.legado.app.help.config.OverflowPageConfig
import io.legado.app.help.config.withHidden
import io.legado.app.help.config.withTitle
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.MenuConfigItemRow
import io.legado.app.utils.toastOnUi
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** 一行数据：[name] 是稳定标识（资源 entry name），[defaultTitle] 是未改名时的名称 */
private data class ManageItem(val name: String, val defaultTitle: String)

/**
 * 顶栏溢出菜单管理弹窗：勾选显示/隐藏、长按拖动排序、点编辑图标改名、恢复默认。
 *
 * 每次改动立即写入 [OverflowMenuConfig]；菜单本身的刷新由宿主在弹窗关闭后完成
 * （见 OverflowMenuManager），弹窗不直接碰 Menu 对象。
 */
class OverflowMenuManageDialog : BaseComposeDialogFragment() {

    @Composable
    override fun DialogContent() {
        val args = requireArguments()
        OverflowMenuManageContent(
            pageKey = args.getString(ARG_PAGE_KEY).orEmpty(),
            itemNames = args.getStringArrayList(ARG_NAMES)?.toList().orEmpty(),
            defaultTitles = args.getStringArrayList(ARG_TITLES)?.toList().orEmpty(),
            onDismiss = { dismiss() },
        )
    }

    companion object {
        private const val ARG_PAGE_KEY = "pageKey"
        private const val ARG_NAMES = "names"
        private const val ARG_TITLES = "titles"

        /**
         * @param pageKey 页面键（Activity 类名），与 [OverflowMenuConfig] 的持久化键一致
         * @param itemNames 受管菜单项的资源 entry name，按菜单默认顺序
         * @param defaultTitles 各项未改名时的名称，与 [itemNames] 一一对应
         */
        fun newInstance(
            pageKey: String,
            itemNames: List<String>,
            defaultTitles: List<String>,
        ): OverflowMenuManageDialog {
            // bundleOf 会把 ArrayList 一律当成 IntegerArrayList 存，这里必须显式用 putStringArrayList
            val bundle = Bundle().apply {
                putString(ARG_PAGE_KEY, pageKey)
                putStringArrayList(ARG_NAMES, ArrayList(itemNames))
                putStringArrayList(ARG_TITLES, ArrayList(defaultTitles))
            }
            return OverflowMenuManageDialog().apply { arguments = bundle }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OverflowMenuManageContent(
    pageKey: String,
    itemNames: List<String>,
    defaultTitles: List<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val defaultOrderedItems = remember(itemNames, defaultTitles) {
        itemNames.mapIndexed { index, name ->
            ManageItem(name, defaultTitles.getOrElse(index) { name })
        }
    }
    var config by remember { mutableStateOf(OverflowMenuConfig.getPageConfig(context, pageKey)) }
    var items by remember {
        mutableStateOf(OverflowMenuConfig.applyOrder(defaultOrderedItems, config.order) { it.name })
    }
    // 改名子弹窗的显隐用可保存的键而不是对象：弹窗进程重建后仍能按名字找回正在编辑的项
    var editingName by rememberSaveable { mutableStateOf<String?>(null) }
    val editingItem = items.firstOrNull { it.name == editingName }
    // 只在真正拖过时才写回顺序，否则打开一次弹窗就把该页配置标成"非默认"
    var orderChanged by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val hapticFeedback = LocalHapticFeedback.current
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        items = items.toMutableList().apply {
            if (isEmpty()) return@apply
            val fromIndex = from.index.coerceIn(0, lastIndex)
            val toIndex = to.index.coerceIn(0, lastIndex)
            add(toIndex, removeAt(fromIndex))
        }
        orderChanged = true
    }

    LaunchedEffect(reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging && orderChanged) {
            val orderedNames = items.map { it.name }
            OverflowMenuConfig.updatePageConfig(context, pageKey) { it.copy(order = orderedNames) }
            config = OverflowMenuConfig.getPageConfig(context, pageKey)
        }
    }

    editingItem?.let { editing ->
        MenuConfigTitleEditDialog(
            title = OverflowMenuConfig.displayTitle(editing.name, config, editing.defaultTitle),
            defaultTitle = editing.defaultTitle,
            onDismiss = { editingName = null },
            onConfirm = { newTitle ->
                OverflowMenuConfig.updatePageConfig(context, pageKey) {
                    it.withTitle(editing.name, newTitle)
                }
                config = OverflowMenuConfig.getPageConfig(context, pageKey)
                editingName = null
            },
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        AppDialogScaffold(
            // 弹层是独立窗口，页面那层灰阶罩不到，这里再贴一次
            modifier = Modifier
                .eInkGrayscale()
                .fillMaxWidth()
                .wrapContentHeight(),
            title = stringResource(R.string.manage_menu),
            onDismiss = onDismiss,
            navigationContentDescription = stringResource(R.string.close),
            bottomBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(AppDimens.screenPadding),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = {
                        OverflowMenuConfig.resetPageConfig(context, pageKey)
                        config = OverflowPageConfig()
                        items = defaultOrderedItems
                        orderChanged = false
                        context.toastOnUi(R.string.manage_menu_reset_done)
                    }) {
                        Text(text = stringResource(R.string.reset_to_default))
                    }

                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.close))
                    }
                }
            },
        ) {
            Text(
                text = stringResource(R.string.manage_menu_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = AppDimens.screenPadding,
                    vertical = AppDimens.searchBarVerticalPadding,
                ),
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = AppDimens.dialogListMaxHeight),
            ) {
                items(items, key = { it.name }) { item ->
                    ReorderableItem(reorderableState, key = item.name) { isDragging ->
                        MenuConfigItemRow(
                            itemName = item.name,
                            title = OverflowMenuConfig.displayTitle(item.name, config, item.defaultTitle),
                            isChecked = item.name !in config.hidden,
                            onEditClick = { editingName = item.name },
                            onCheckedChange = { checked ->
                                OverflowMenuConfig.updatePageConfig(context, pageKey) {
                                    it.withHidden(item.name, !checked)
                                }
                                config = OverflowMenuConfig.getPageConfig(context, pageKey)
                            },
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
            }
        }
    }
}
