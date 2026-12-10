package io.legado.app.ui.mcp

import androidx.lifecycle.ViewModel
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.service.McpService
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefStringSet
import io.legado.app.web.mcp.McpToolCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import splitties.init.appCtx

/**
 * MCP 服务管理页状态持有者。
 *
 * 平台动作（启停服务、剪贴板、浏览器、重启）留在 Activity；这里只负责：
 * 读服务真实状态与偏好、拼装状态、写端口与模块开关偏好。
 *
 * 端口与模块开关的默认值由 `AppConfig.mcpPort` / `PreferKey.mcpDisabledToolModules` 提供，
 * 页面不维护第二份清单，避免"页面显示数与 `tools/list` 实际数不一致"。
 */
class McpManageViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(McpManageUiState())
    val uiState: StateFlow<McpManageUiState> = _uiState.asStateFlow()

    /** 由 Activity 在 `onActivityCreated` / `onResume` / `EventBus.MCP_SERVICE` 回调时调用 */
    fun refresh() {
        _uiState.update { buildState(it) }
    }

    /** 端口草稿：只允许数字并限制长度，非法字符直接丢弃 */
    fun updatePortDraft(text: String) {
        val draft = text.filter { it.isDigit() }.take(MAX_PORT_DIGITS)
        _uiState.update { it.copy(portDraft = draft, portError = false) }
    }

    /**
     * 校验并提交端口草稿。
     *
     * 只在校验通过时写 `AppConfig.mcpPort`；是否重启服务由 Activity 根据返回值决定。
     */
    fun commitPortDraft(): McpPortCommit {
        val draft = _uiState.value.portDraft
        val port = draft.toIntOrNull()
        if (port == null || !isPortAvailable(port)) {
            _uiState.update { it.copy(portError = true) }
            return McpPortCommit.Invalid
        }
        if (port == AppConfig.mcpPort) {
            _uiState.update { it.copy(port = port, portDraft = port.toString(), portError = false) }
            return McpPortCommit.Unchanged
        }
        AppConfig.mcpPort = port
        _uiState.update { it.copy(port = port, portDraft = port.toString(), portError = false) }
        return McpPortCommit.Changed(port)
    }

    /**
     * 模块开关。
     *
     * `PreferKey.mcpDisabledToolModules` 的语义是"禁用集合，空集合 = 全开"，
     * 因此启用时要从中移除。`tools/list` 由服务侧按同一份集合过滤，页面无需通知服务。
     */
    fun setModuleEnabled(moduleId: String, enabled: Boolean) {
        val disabled = disabledModuleIds().toMutableSet()
        if (enabled) {
            disabled.remove(moduleId)
        } else {
            disabled.add(moduleId)
        }
        appCtx.putPrefStringSet(PreferKey.mcpDisabledToolModules, disabled)
        refresh()
    }

    /**
     * 后台保活悬浮球开关。
     *
     * 开启时若缺少必需权限，立刻把权限清单弹窗置为可见——这是"主动提醒"的触发点；
     * 用户选择稍后关闭弹窗也不回滚开关，卡片里的权限清单会持续显示缺口。
     */
    fun setKeepAliveBall(enabled: Boolean) {
        appCtx.putPrefBoolean(PreferKey.mcpKeepAliveBall, enabled)
        refresh()
        if (enabled && uiState.value.missingRequiredPermissionCount > 0) {
            showPermissionDialog()
        }
    }

    fun showPermissionDialog() {
        _uiState.update { it.copy(keepAlivePermissionDialogVisible = true) }
    }

    fun dismissPermissionDialog() {
        _uiState.update { it.copy(keepAlivePermissionDialogVisible = false) }
    }

    /** 授权结果回来后重新现查状态，弹窗与卡片同步刷新 */
    fun onPermissionResult() {
        refresh()
    }

    /** 按清单顺序返回仍缺失的权限（含建议项）；Activity 据此逐个发起申请 */
    fun missingPermissions(): List<McpKeepAlivePermission> = McpKeepAlivePermission.applicable().filter { !it.isGranted() }

    private fun buildState(current: McpManageUiState): McpManageUiState {
        val port = effectivePort()
        val disabled = disabledModuleIds()
        val modules = McpToolCatalog.modules.map { module ->
            McpManageModule(
                id = module.id,
                titleRes = module.titleRes,
                toolCount = module.toolNames.size,
                // 展开行展示用：MCP 调用用的原始工具名，排序保证每次展开顺序稳定
                toolNames = module.toolNames.sorted(),
                enabled = module.id !in disabled,
            )
        }
        // 端口被提交或外部改动后草稿要跟随新端口；只是服务状态刷新时保留用户正在编辑的内容
        val portDraft = current.portDraft.takeIf { current.port == port && it.isNotEmpty() }
            ?: port.toString()
        return current.copy(
            running = McpService.isRun,
            addresses = if (McpService.isRun) buildAddresses(port) else emptyList(),
            port = port,
            portDraft = portDraft,
            portError = current.portError && current.port == port,
            modules = modules,
            enabledToolCount = modules.filter { it.enabled }.sumOf { it.toolCount },
            totalToolCount = modules.sumOf { it.toolCount },
            keepAliveBall = AppConfig.mcpKeepAliveBall,
            keepAlivePermissions = McpKeepAlivePermission.applicable().map {
                McpManagePermission(it, it.isGranted(), it.required)
            },
        )
    }

    /**
     * 多网卡时列出全部地址。
     *
     * 首位用 `McpService.hostAddress`（服务已按 `mcp_service_url_format` 拼好的完整地址），
     * 不能用本机网卡枚举出的 `http://ip:port` 再套一次格式，否则会得到 `.../mcp/mcp`；
     * 枚举只为补齐其它网卡。服务刚启动时两者都可能暂时为空，页面会显示"运行中但暂无地址"。
     */
    private fun buildAddresses(port: Int): List<String> = buildList {
        McpService.hostAddress
            .takeIf { it.startsWith("http") }
            ?.let { add(it) }
        NetworkUtils.getLocalIPAddress().forEach { address ->
            address.hostAddress?.let { host ->
                add(
                    appCtx.getString(
                        R.string.mcp_service_url_format,
                        appCtx.getString(R.string.http_ip, host, port),
                    ),
                )
            }
        }
    }.distinct()

    private fun disabledModuleIds(): Set<String> = appCtx.getPrefStringSet(PreferKey.mcpDisabledToolModules)?.toSet() ?: emptySet()

    /** 读取端与 `McpService.getPort()` 同规则：越界偏好值回退默认端口 */
    private fun effectivePort(): Int {
        val port = AppConfig.mcpPort
        return if (port in MIN_PORT..MAX_PORT) port else McpManageUiState.DEFAULT_MCP_PORT
    }

    /**
     * 端口不能与 Web 服务的 HTTP / WebSocket 端口相邻冲突。
     *
     * Web 服务占 `webPort` 与 `webPort + 1`；`WebService.getPort()` 会把越界偏好值回退成
     * [DEFAULT_WEB_PORT]，这里必须用同一个"有效端口"判断，否则偏好残留脏值时会放行真的被占用的端口。
     */
    private fun isPortAvailable(port: Int): Boolean {
        if (port !in MIN_PORT..MAX_PORT) return false
        val rawWebPort = AppConfig.webPort
        val webPort = if (rawWebPort in MIN_PORT..MAX_PORT) rawWebPort else DEFAULT_WEB_PORT
        return port != webPort && port != webPort + 1
    }

    companion object {
        private const val MIN_PORT = 1024
        private const val MAX_PORT = 65530

        /** 与 `WebService.getPort()` 的回退值一致 */
        private const val DEFAULT_WEB_PORT = 1122

        /** 65530 是 5 位，输入长度上限按它取 */
        private const val MAX_PORT_DIGITS = 5
    }
}
