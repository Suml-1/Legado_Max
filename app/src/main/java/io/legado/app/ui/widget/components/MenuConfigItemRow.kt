package io.legado.app.ui.widget.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R

/**
 * 菜单配置列表的一行：拖动手柄 + 名称/ID + 改名按钮 + 显示开关。
 * 划词菜单与顶栏溢出菜单的管理弹窗共用；拖拽手柄的 Modifier 由调用方生成后传入 [dragModifier]。
 *
 * @param itemName 稳定标识（资源 entry name），作为副标题展示，方便用户分辨同名项
 * @param title 当前显示名称（可能已被用户改过）
 * @param isChecked 该项是否显示
 * @param onEditClick 点击改名按钮
 * @param onCheckedChange 切换显示状态；点击整行或复选框都会触发，参数为目标状态
 * @param dragModifier 拖拽排序用的 Modifier，插在整行点击区域之前
 */
@Composable
fun MenuConfigItemRow(
    modifier: Modifier = Modifier,
    itemName: String,
    title: String,
    isChecked: Boolean,
    onEditClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    dragModifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(dragModifier)
            .clickable { onCheckedChange(!isChecked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.DragHandle,
            contentDescription = stringResource(R.string.text_menu_drag_sort),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.menu_item_id, itemName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        IconButton(onClick = onEditClick) {
            Icon(
                imageVector = Icons.Filled.Edit,
                contentDescription = stringResource(R.string.text_menu_edit_title),
            )
        }

        Checkbox(
            checked = isChecked,
            onCheckedChange = onCheckedChange,
        )
    }
}
