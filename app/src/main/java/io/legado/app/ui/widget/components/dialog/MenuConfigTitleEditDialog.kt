package io.legado.app.ui.widget.components.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.R
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme

/**
 * 修改菜单项显示名称的弹窗；留空表示恢复默认名。
 * 只负责收集输入，持久化由调用方在 [onConfirm] 里完成。
 *
 * @param title 当前名称，作为输入框初始值；变化时输入框重置
 * @param defaultTitle 默认名，作为输入框占位提示展示
 * @param onDismiss 取消/点外部关闭
 * @param onConfirm 确认，参数为输入的原始文本（可能为空或全空白）
 */
@Composable
fun MenuConfigTitleEditDialog(
    title: String,
    defaultTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(title) { mutableStateOf(title) }

    AlertDialog(
        modifier = Modifier.eInkGrayscale(),
        onDismissRequest = onDismiss,
        shape = RectangleShape,
        title = {
            Text(text = stringResource(R.string.text_menu_edit_title))
        },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RectangleShape,
                    label = {
                        Text(text = stringResource(R.string.text_menu_edit_name))
                    },
                    placeholder = {
                        Text(text = defaultTitle)
                    },
                )
                Text(
                    text = stringResource(R.string.text_menu_edit_name_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = AppDimens.menuConfigHelperVerticalPadding),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) {
                Text(text = stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(android.R.string.cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun MenuConfigTitleEditDialogPreview() {
    LegadoTheme {
        MenuConfigTitleEditDialog(
            title = "添加书签",
            defaultTitle = "添加书签",
            onDismiss = {},
            onConfirm = {},
        )
    }
}
