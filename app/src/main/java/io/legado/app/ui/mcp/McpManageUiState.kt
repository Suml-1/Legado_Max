package io.legado.app.ui.mcp

import androidx.annotation.StringRes

/*
 * MCP 服务管理页的状态与动作模型。
 *
 * 这里刻意不放任何平台依赖：Screen 只读状态、只抛动作，启停服务、剪贴板、浏览器、
 * 端口重启等全部由 Activity 执行（与 `MySettingsUiState` 的分工一致）。
 */

/** 工具模块行：名称/工具数/开关全部来自 [io.legado.app.web.mcp.McpToolCatalog]，页面不自行维护清单 */
data class McpManageModule(
    /** 与 `PreferKey.mcpDisabledToolModules` 中记录的值一致 */
    val id: String,
    @StringRes val titleRes: Int,
    val toolCount: Int,
    /** 展开行时展示的具体工具名（MCP 调用用的原始标识，不做本地化） */
    val toolNames: List<String>,
    val enabled: Boolean,
)

/**
 * 保活权限行：[granted] 是现查的真实状态，[required] 区分"缺了保活就失效"与"缺了只是体验差"。
 * 名称与用途文案来自 [McpKeepAlivePermission]，页面不另存一份。
 */
data class McpManagePermission(
    val permission: McpKeepAlivePermission,
    val granted: Boolean,
    val required: Boolean,
)

/**
 * MCP 服务管理页状态。
 *
 * [running] 与 [addresses] 一律来自服务真实状态（`McpService.isRun` / `hostAddress`），
 * 不看偏好：进程被回收后偏好可能残留 true，偏好值会显示成"已开启但无地址"的假状态。
 */
data class McpManageUiState(
    val running: Boolean = false,
    /** 运行中的访问地址（`http://ip:port/mcp`），多网卡时全部列出；未运行时为空 */
    val addresses: List<String> = emptyList(),
    /** 当前生效端口（`AppConfig.mcpPort`） */
    val port: Int = DEFAULT_MCP_PORT,
    /** 输入框草稿：允许用户先输入非法值再确认，刷新时不覆盖正在编辑的内容 */
    val portDraft: String = DEFAULT_MCP_PORT.toString(),
    /** 端口校验失败（非法范围或与 Web 服务端口冲突） */
    val portError: Boolean = false,
    val modules: List<McpManageModule> = emptyList(),
    val enabledToolCount: Int = 0,
    val totalToolCount: Int = 0,
    /** 后台保活悬浮球开关（`PreferKey.mcpKeepAliveBall`） */
    val keepAliveBall: Boolean = false,
    /** 当前系统上需要关心的保活权限及其授予状态 */
    val keepAlivePermissions: List<McpManagePermission> = emptyList(),
    /** 开启开关后弹出的权限清单提醒弹窗 */
    val keepAlivePermissionDialogVisible: Boolean = false,
) {

    /** 没有地址时复制配置只会得到一条无法使用的 JSON，因此按钮要禁用 */
    val canCopyConfig: Boolean get() = running && addresses.isNotEmpty()

    /** 卡片上的"已授予 x/y"，只统计当前系统适用的项 */
    val grantedPermissionCount: Int get() = keepAlivePermissions.count { it.granted }

    /** 缺少且必需的权限项数；开启开关时据此决定是否弹提醒 */
    val missingRequiredPermissionCount: Int
        get() = keepAlivePermissions.count { it.required && !it.granted }

    companion object {
        /** 与 `AppConfig.mcpPort` 的默认值一致，仅用于首帧与预览 */
        const val DEFAULT_MCP_PORT = 1124
    }
}

/** 端口输入的提交结果：Activity 据此决定是否需要停掉再启动服务 */
sealed interface McpPortCommit {

    /** 端口已变更并写入偏好 */
    data class Changed(val port: Int) : McpPortCommit

    /** 与当前端口相同，不需要重启 */
    data object Unchanged : McpPortCommit

    /** 输入非法，已标记 [McpManageUiState.portError]，端口未变 */
    data object Invalid : McpPortCommit
}

/** Screen 向上抛的一次性动作，平台操作全部由 Activity 执行 */
sealed interface McpManageAction {

    data object Back : McpManageAction

    /** 服务开关（与开关控件等价，先写偏好再启停服务） */
    data class SetServiceEnabled(val enabled: Boolean) : McpManageAction

    /** 点击地址行：复制 */
    data class CopyAddress(val address: String) : McpManageAction

    /** 点击「打开」：交给外部浏览器 */
    data class OpenAddress(val address: String) : McpManageAction

    /** 端口输入框变化（只更新草稿，不写偏好） */
    data class EditPort(val text: String) : McpManageAction

    /** 确认端口修改 */
    data object ConfirmPort : McpManageAction

    /** 模块开关：写 `PreferKey.mcpDisabledToolModules` */
    data class SetModuleEnabled(val moduleId: String, val enabled: Boolean) : McpManageAction

    /** 复制 MCP 客户端配置片段 */
    data object CopyClientConfig : McpManageAction

    /** 后台保活悬浮球开关：先写偏好，缺必需权限时随即弹出权限清单提醒 */
    data class SetKeepAliveBall(val enabled: Boolean) : McpManageAction

    /** 打开权限清单提醒弹窗（卡片内的「权限清单」入口） */
    data object ShowPermissionDialog : McpManageAction

    /** 关闭权限清单提醒弹窗 */
    data object DismissPermissionDialog : McpManageAction

    /** 申请单项保活权限 */
    data class GrantPermission(val permission: McpKeepAlivePermission) : McpManageAction

    /** 按清单顺序申请全部缺失的保活权限 */
    data object GrantMissingPermissions : McpManageAction

    /** 顶栏帮助图标：查看 MCP 帮助文档 */
    data object ShowHelp : McpManageAction
}
