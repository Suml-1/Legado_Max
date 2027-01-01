package io.legado.app.ui.widget.components.dialog

import android.content.Context
import android.os.Bundle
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.os.BundleCompat
import io.legado.app.R
import io.legado.app.help.config.OverflowItemInfo
import io.legado.app.help.config.OverflowMenuConfig
import io.legado.app.help.config.OverflowPageConfig
import io.legado.app.help.config.withHidden
import io.legado.app.help.config.withTitle
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.widget.components.MenuConfigReorderableItem
import io.legado.app.utils.toastOnUi
import sh.calvin.reorderable.rememberReorderableLazyListState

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
            items = BundleCompat.getParcelableArrayList(args, ARG_ITEMS, OverflowItemInfo::class.java)
                ?.toList().orEmpty(),
            onDismiss = { dismiss() },
        )
    }

    companion object {
        private const val ARG_PAGE_KEY = "pageKey"
        private const val ARG_ITEMS = "items"

        /**
         * @param pageKey 页面键（Activity 类名），与 [OverflowMenuConfig] 的持久化键一致
         * @param items 受管菜单项，按菜单默认顺序
         */
        fun newInstance(pageKey: String, items: List<OverflowItemInfo>): OverflowMenuManageDialog {
            val bundle = Bundle().apply {
                putString(ARG_PAGE_KEY, pageKey)
                putParcelableArrayList(ARG_ITEMS, ArrayList(items))
            }
            return OverflowMenuManageDialog().apply { arguments = bundle }
        }
    }
}

/**
 * 管理弹窗的状态持有者：所有可变状态与持久化都收在这里，Composable 只负责收集与分发。
 * 改名子弹窗的显隐就是 [editingItem] 是否为空（UI State 条件渲染）；
 * "正在改名的是哪一项"通过 [editingName] 跨弹窗重建保留，其余状态重建后都能从偏好重新读回。
 */
private class OverflowMenuManageState(
    private val context: Context,
    private val pageKey: String,
    val defaultOrderedItems: List<OverflowItemInfo>,
    private val editingName: MutableState<String?>,
) {
    var config by mutableStateOf(OverflowMenuConfig.getPageConfig(context, pageKey))
        private set
    var items by mutableStateOf(OverflowMenuConfig.applyOrder(defaultOrderedItems, config.order) { it.name })
        private set
    val editingItem: OverflowItemInfo?
        get() = defaultOrderedItems.firstOrNull { it.name == editingName.value }

    // 只在真正拖过时才写回顺序，否则打开一次弹窗就把该页配置标成"非默认"
    private var orderChanged = false

    fun setHidden(item: OverflowItemInfo, isHidden: Boolean) = mutate { it.withHidden(item.name, isHidden) }

    fun startRename(item: OverflowItemInfo) {
        editingName.value = item.name
    }

    fun cancelRename() {
        editingName.value = null
    }

    fun confirmRename(newTitle: String?) {
        val item = editingItem ?: return
        mutate { it.withTitle(item.name, newTitle) }
        editingName.value = null
    }

    fun move(fromIndex: Int, toIndex: Int) {
        items = items.toMutableList().apply {
            if (isEmpty()) return@apply
            add(toIndex.coerceIn(0, lastIndex), removeAt(fromIndex.coerceIn(0, lastIndex)))
        }
        orderChanged = true
    }

    /** 拖拽结束后调用；没拖过就不写 */
    fun persistOrderIfMoved() {
        if (!orderChanged) return
        val orderedNames = items.map { it.name }
        mutate { it.copy(order = orderedNames) }
    }

    fun reset() {
        OverflowMenuConfig.resetPageConfig(context, pageKey)
        config = OverflowPageConfig()
        items = defaultOrderedItems
        orderChanged = false
    }

    fun titleOf(item: OverflowItemInfo): String =
        OverflowMenuConfig.displayTitle(item.name, config, item.defaultTitle)

    private fun mutate(transform: (OverflowPageConfig) -> OverflowPageConfig) {
        OverflowMenuConfig.updatePageConfig(context, pageKey, transform)
        config = OverflowMenuConfig.getPageConfig(context, pageKey)
    }
}

@Composable
private fun OverflowMenuManageContent(
    pageKey: String,
    items: List<OverflowItemInfo>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val editingName = rememberSaveable(pageKey, items) { mutableStateOf<String?>(null) }
    val state = remember(pageKey, items, editingName) {
        OverflowMenuManageState(context, pageKey, items, editingName)
    }

    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        state.move(from.index, to.index)
    }

    LaunchedEffect(reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging) state.persistOrderIfMoved()
    }

    state.editingItem?.let { editing ->
        MenuConfigTitleEditDialog(
            title = state.titleOf(editing),
            defaultTitle = editing.defaultTitle,
            onDismiss = { state.cancelRename() },
            onConfirm = { state.confirmRename(it) },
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
                        state.reset()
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
                    vertical = AppDimens.menuConfigHelperVerticalPadding,
                ),
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = AppDimens.dialogListMaxHeight),
            ) {
                items(state.items, key = { it.name }) { item ->
                    MenuConfigReorderableItem(
                        reorderableState = reorderableState,
                        key = item.name,
                        itemName = item.name,
                        title = state.titleOf(item),
                        isChecked = item.name !in state.config.hidden,
                        onEditClick = { state.startRename(item) },
                        onCheckedChange = { state.setHidden(item, !it) },
                    )
                }
            }
        }
    }
}
