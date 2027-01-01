package io.legado.app.ui.widget.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.lib.theme.EInkRender
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

/**
 * 顶栏的操作菜单（默认用三点按钮）。顶栏提供图标内容色，弹层单独跟随页面主题。
 * 菜单项仍由页面定义；点击后要关闭的菜单项调用 [content] 收到的 `closeMenu`。
 */
@Composable
internal fun AppTopBarActionMenu(
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.MoreVert,
    iconTint: Color = LocalContentColor.current,
    contentDescription: String = stringResource(R.string.more),
    content: @Composable ColumnScope.(closeMenu: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val closeMenu = { expanded = false }
    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(imageVector = icon, contentDescription = contentDescription, tint = iconTint)
        }
        AppTopBarMenuPopup(expanded = expanded, onDismissRequest = closeMenu) {
            content(closeMenu)
        }
    }
}

/** 与顶栏操作菜单同样式的子菜单。放在按钮所在的 Box 内，沿用同一锚点。 */
@Composable
internal fun AppTopBarMenuPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val eInk = !LocalInspectionMode.current && EInkRender.enabled
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = if (eInk) Modifier.eInkGrayscale() else Modifier,
        shape = composePanelShape(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        shadowElevation = if (eInk) 0.dp else AppDimens.topBarMenuShadowElevation,
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun AppTopBarActionMenuPreview() {
    MaterialTheme {
        AppTopBarActionMenu { closeMenu ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.help)) },
                onClick = closeMenu,
            )
        }
    }
}
