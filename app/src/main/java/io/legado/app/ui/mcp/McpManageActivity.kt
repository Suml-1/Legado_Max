package io.legado.app.ui.mcp

import android.content.ClipData
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.service.McpService
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.observeEvent
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import splitties.systemservices.clipboardManager

/**
 * MCP 服务管理页（入口：我的 - 精准管理 - MCP 服务管理）。
 *
 * 页面状态由 [McpManageViewModel] 持有，本类只执行平台动作：启停服务、剪贴板、浏览器、
 * 改端口后的"先停再起"。状态刷新有三路来源：首次创建、`onResume`、`EventBus.MCP_SERVICE`
 * ——服务真实状态与偏好可能不一致（进程被回收），所以 UI 一律以 `McpService.isRun` 为准。
 */
class McpManageActivity : BaseComposeActivity() {

    private val viewModel: McpManageViewModel by viewModels()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        // Compose 首帧前先读到真实状态与偏好，避免闪一下默认端口/空模块
        viewModel.refresh()
    }

    override fun onResume() {
        super.onResume()
        // 通知栏划掉、进程被回收等场景不会走 EventBus，回到页面时兜底对齐
        viewModel.refresh()
    }

    override fun observeLiveBus() {
        observeEvent<String>(EventBus.MCP_SERVICE) {
            viewModel.refresh()
        }
    }

    override fun onDestroy() {
        // 端口重启的延迟任务必须撤销，否则 Activity 销毁后还会再拉起服务
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @Composable
    override fun ComposeContent() {
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        // BaseComposeActivity 的 setLegadoContent 已套了 LegadoTheme，这里不再嵌套一层：
        // 嵌套会让墨水屏的灰阶合成分两次，画面偏灰
        McpManageScreen(state = state, onAction = ::handleAction)
    }

    private fun handleAction(action: McpManageAction) {
        when (action) {
            McpManageAction.Back -> finish()

            is McpManageAction.SetServiceEnabled -> setServiceEnabled(action.enabled)

            is McpManageAction.CopyAddress -> sendToClip(action.address)

            is McpManageAction.OpenAddress -> openUrl(action.address)

            is McpManageAction.EditPort -> viewModel.updatePortDraft(action.text)

            McpManageAction.ConfirmPort -> confirmPort()

            is McpManageAction.SetModuleEnabled ->
                viewModel.setModuleEnabled(action.moduleId, action.enabled)

            is McpManageAction.SetKeepAliveBall -> setKeepAliveBall(action.enabled)

            McpManageAction.ShowPermissionDialog -> viewModel.showPermissionDialog()

            McpManageAction.DismissPermissionDialog -> viewModel.dismissPermissionDialog()

            is McpManageAction.GrantPermission -> requestPermission(action.permission, null)

            McpManageAction.GrantMissingPermissions -> grantMissingPermissions()

            McpManageAction.CopyClientConfig -> copyClientConfig()

            McpManageAction.ShowHelp -> showHelp()
        }
    }

    /**
     * 保活开关：先写偏好并让运行中的服务立即对齐悬浮球，再决定是否弹权限提醒。
     *
     * 缺必需权限时 `viewModel.setKeepAliveBall` 已把弹窗置为可见，这里不再重复提示；
     * 权限齐全时给一句"已开启"，避免用户以为点了没反应。
     */
    private fun setKeepAliveBall(enabled: Boolean) {
        viewModel.setKeepAliveBall(enabled)
        McpService.refreshKeepAliveBall()
        if (enabled && viewModel.uiState.value.missingRequiredPermissionCount == 0) {
            toastOnUi(R.string.mcp_keepalive_enabled)
        }
    }

    /**
     * 按清单顺序补齐权限。
     *
     * 权限框架一次只受理一个请求（`RequestManager` 串行），因此必须等上一个的回调再发下一个；
     * 中途被拒绝也继续申请后面的项，最后统一汇报"是否已全部授予"。
     */
    private fun grantMissingPermissions() {
        grantSequentially(viewModel.missingPermissions())
    }

    private fun grantSequentially(remaining: List<McpKeepAlivePermission>) {
        val next = remaining.firstOrNull()
        if (next == null) {
            viewModel.onPermissionResult()
            McpService.refreshKeepAliveBall()
            if (viewModel.missingPermissions().isEmpty()) {
                toastOnUi(R.string.mcp_keepalive_permission_all_granted)
            }
            return
        }
        requestPermission(next) { grantSequentially(remaining.drop(1)) }
    }

    /**
     * 申请单项权限。悬浮窗/电池优化/通知走系统设置页，`PermissionsCompat` 会在返回后回调，
     * 两种结果都刷新状态而不是回滚开关——用户可能只是想先看清单。
     */
    private fun requestPermission(
        permission: McpKeepAlivePermission,
        onFinished: (() -> Unit)?,
    ) {
        if (!permission.isApplicable()) {
            onFinished?.invoke()
            return
        }
        PermissionsCompat.Builder()
            .addPermissions(permission.manifestPermission)
            .rationale(permission.descRes)
            .onGranted {
                viewModel.onPermissionResult()
                onFinished?.invoke()
            }
            .onDenied {
                viewModel.onPermissionResult()
                onFinished?.invoke()
            }
            .request()
    }

    /**
     * 帮助文档走全局帮助体系（assets/web/help/md/），与其它页面同一份展示与维护路径；
     * Compose 页没有 Fragment 的 `showHelp` 扩展，直接用 TextDialog 的帮助构造器。
     */
    private fun showHelp() {
        val mdText = String(assets.open("web/help/md/mcpHelp.md").readBytes())
        TextDialog(getString(R.string.mcp_manage), mdText, TextDialog.Mode.MD, "mcpHelp")
            .show(supportFragmentManager, "mcpHelp")
    }

    private fun setServiceEnabled(enabled: Boolean) {
        // 服务启动时读这个偏好决定是否允许监听：正式包默认关闭，不先写偏好会启动即被拒
        putPrefBoolean(PreferKey.mcpService, enabled)
        if (enabled) {
            McpService.start(this)
        } else {
            McpService.stop(this)
        }
        // 启停是异步的，此刻 isRun 可能还没变；事件到达后 refresh() 会再对齐一次
        viewModel.refresh()
    }

    private fun confirmPort() {
        val wasRunning = viewModel.uiState.value.running
        when (viewModel.commitPortDraft()) {
            is McpPortCommit.Changed -> if (wasRunning) restartService()
            McpPortCommit.Unchanged, McpPortCommit.Invalid -> Unit
        }
    }

    /**
     * 运行中改端口：`stopService` 触发的 onDestroy 与随后的 start 都排在主线程队列里，
     * 立即 start 会被旧实例的 onDestroy 把 `isRun` 复位成 false，因此延后一小段时间。
     */
    private fun restartService() {
        McpService.stop(this)
        mainHandler.postDelayed({ McpService.start(this) }, SERVICE_RESTART_DELAY_MS)
    }

    private fun copyClientConfig() {
        val address = viewModel.uiState.value.addresses.firstOrNull() ?: return
        val config = """{"mcpServers":{"legado":{"url":"$address"}}}"""
        clipboardManager.setPrimaryClip(ClipData.newPlainText(null, config))
        toastOnUi(R.string.mcp_copy_config_done)
    }

    companion object {
        /** 旧实例 onDestroy 跑完所需的最小延迟，仅影响多一次重连，不做精确时序依赖 */
        private const val SERVICE_RESTART_DELAY_MS = 500L
    }
}
