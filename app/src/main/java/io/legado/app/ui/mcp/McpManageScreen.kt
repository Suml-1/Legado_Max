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
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
                onBackClick = { onAction(McpManageAction.Back) },
                actions = {
                    IconButton(onClick = { onAction(McpManageAction.ShowHelp) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = stringResource(R.string.help)
                        )
                    }
                }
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

/** 工具模块区块：模块名 + 工具数 + 开关，点击行展开具体工具清单，顶部展示已启用/总工具数 */
@Composable
private fun McpManageModuleCard(
    state: McpManageUiState,
    onAction: (McpManageAction) -> Unit
) {
    // 展开状态是纯展示态：跨重组保留（rememberSaveable）即可，不必进 UiState 污染状态机
    var expandedIds by rememberSaveable { mutableStateOf(emptySet<String>()) }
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
            val expanded = module.id in expandedIds
            // 整行点击切换展开；开关自身消费点击事件，不会误触展开
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        expandedIds = if (expanded) expandedIds - module.id else expandedIds + module.id
                    },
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
            if (expanded) {
                // 工具名是 MCP 客户端实际调用的标识，保持原文不本地化；等宽排版更易读
                Text(
                    text = module.toolNames.joinToString("\n"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = AppDimens.manageRowSpacing),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    McpManageModule(
                        "bookshelf",
                        R.string.mcp_module_bookshelf,
                        51,
                        listOf("bookshelf_tag_list", "bookshelf_stats_get"),
                        true
                    ),
                    McpManageModule(
                        "developer",
                        R.string.mcp_module_developer,
                        6,
                        listOf("debug_log_list", "debug_log_get", "debug_log_clear"),
                        false
                    )
                ),
                enabledToolCount = 51,
                totalToolCount = 57
            ),
            onAction = {}
        )
    }
}
