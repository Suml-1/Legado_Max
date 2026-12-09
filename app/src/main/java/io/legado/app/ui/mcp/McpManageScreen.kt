package io.legado.app.ui.mcp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.ui.widget.components.AppPageTopBar
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.navigationBarBottomInset

/**
 * MCP 服务管理页（入口：我的 - 精准管理 - MCP 服务管理）。
 *
 * 单列可滚动，自上而下：服务（开关/状态/地址）、端口、工具模块、客户端配置、说明。
 * 只读 [McpManageUiState]、只抛 [McpManageAction]，平台操作由 `McpManageActivity` 执行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpManageScreen(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    AppScaffold(
        topBar = {
            AppPageTopBar(
                title = stringResource(R.string.mcp_manage),
                subtitle = stringResource(R.string.mcp_manage_desc),
                onBackClick = { onAction(McpManageAction.Back) }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.padding(paddingValues),
            contentPadding = PaddingValues(
                top = AppDimens.cardSpacing,
                bottom = AppDimens.screenPadding + navigationBarBottomInset,
                start = AppDimens.screenPadding,
                end = AppDimens.screenPadding
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)
        ) {
            item { McpManageServiceCard(state, onAction) }
            item { McpManagePortCard(state, onAction) }
            item { McpManageModuleCard(state, onAction) }
            item { McpManageClientConfigCard(state, onAction) }
            item { McpManageNoteCard() }
        }
    }
}

/** 服务区块：开关、真实运行状态、全部访问地址（点地址复制，右侧按钮打开浏览器） */
@Composable
private fun McpManageServiceCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    McpManageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                McpManageCardTitle(stringResource(R.string.mcp_service))
                Text(
                    text = stringResource(R.string.mcp_service_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = state.running,
                onCheckedChange = { onAction(McpManageAction.SetServiceEnabled(it)) }
            )
        }
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        // 状态文案只跟服务真实状态走，不看偏好：偏好可能残留在进程被回收前
        Text(
            text = stringResource(
                if (state.running) R.string.mcp_status_running else R.string.mcp_status_stopped
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.running) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        if (state.addresses.isNotEmpty()) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
                thickness = AppDimens.dividerThickness
            )
            state.addresses.forEach { address ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAction(McpManageAction.CopyAddress(address)) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = address,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = { onAction(McpManageAction.OpenAddress(address)) }) {
                        Text(stringResource(R.string.open))
                    }
                }
            }
        }
    }
}

/** 端口区块：当前端口 + 数字输入 + 校验失败提示；提交动作交给 Activity 处理重启 */
@Composable
private fun McpManagePortCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    // 显式声明可空 composable 类型，避免 if 分支里的 lambda 推断成非空类型
    val errorText: (@Composable () -> Unit)? = if (state.portError) {
        { Text(stringResource(R.string.mcp_port_invalid)) }
    } else {
        null
    }
    McpManageCard {
        McpManageCardTitle(stringResource(R.string.mcp_port_title))
        Text(
            text = stringResource(R.string.mcp_port_summary, state.port),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.portDraft,
                onValueChange = { onAction(McpManageAction.EditPort(it)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                isError = state.portError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = errorText
            )
            TextButton(onClick = { onAction(McpManageAction.ConfirmPort) }) {
                Text(stringResource(R.string.ok))
            }
        }
    }
}

/** 工具模块区块：模块名 + 工具数 + 开关，顶部展示已启用/总工具数 */
@Composable
private fun McpManageModuleCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    McpManageCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.mcp_tool_modules),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = stringResource(
                    R.string.mcp_enabled_tool_count,
                    state.enabledToolCount,
                    state.totalToolCount
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.modules.forEach { module ->
            HorizontalDivider(
                modifier = Modifier.padding(vertical = AppDimens.manageRowSpacing),
                thickness = AppDimens.dividerThickness
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(module.titleRes),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "(${module.toolCount})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(AppDimens.panelRowTrailingSpacing))
                Switch(
                    checked = module.enabled,
                    onCheckedChange = {
                        onAction(McpManageAction.SetModuleEnabled(module.id, it))
                    }
                )
            }
        }
    }
}

/** 客户端配置区块：一键复制可直接粘进 MCP 客户端的 JSON 片段 */
@Composable
private fun McpManageClientConfigCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    McpManageCard {
        McpManageCardTitle(stringResource(R.string.mcp_client_config_title))
        state.addresses.firstOrNull()?.let { address ->
            Text(
                text = address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(AppDimens.manageRowSpacing))
        Button(
            onClick = { onAction(McpManageAction.CopyClientConfig) },
            modifier = Modifier.fillMaxWidth(),
            enabled = state.canCopyConfig
        ) {
            Icon(Icons.Default.ContentCopy, contentDescription = null)
            Spacer(Modifier.width(AppDimens.manageActionSpacing))
            Text(stringResource(R.string.mcp_copy_config))
        }
    }
}

/** 静态说明：用途边界与"关闭后不监听端口"的承诺 */
@Composable
private fun McpManageNoteCard() {
    McpManageCard {
        Text(
            text = stringResource(R.string.mcp_local_network_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun McpManageCardTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Medium
    )
}

/** 统一卡片容器，配色与其它管理页一致（页面级内容，背景由外层承载，故不加 elevation） */
@Composable
private fun McpManageCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = pageCardContainerColor())
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppDimens.manageCardPadding),
            content = content
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun McpManageScreenPreview() {
    MaterialTheme {
        McpManageScreen(
            state = McpManageUiState(
                running = true,
                addresses = listOf("http://192.168.1.10:1124/mcp"),
                modules = listOf(
                    McpManageModule("general", R.string.mcp_module_general, 2, true),
                    McpManageModule("tags", R.string.mcp_module_tags, 13, false)
                ),
                enabledToolCount = 2,
                totalToolCount = 15
            ),
            onAction = {}
        )
    }
}
