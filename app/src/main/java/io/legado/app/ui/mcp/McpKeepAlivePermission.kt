package io.legado.app.ui.mcp

import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.lib.permission.Permissions
import splitties.init.appCtx
import splitties.systemservices.powerManager

/**
 * MCP 后台保活悬浮球依赖的权限清单。
 *
 * 清单在这里单点维护：管理页的权限状态列表、开启开关时的提醒弹窗、逐个授权流程
 * 都读这一份枚举，避免"弹窗说 4 项、页面只显示 3 项"这类各写一套造成的漂移。
 *
 * 每项同时给出：
 * - [manifestPermission] 用于 `PermissionsCompat` 申请；
 * - [isApplicable] 按系统版本裁剪（低版本系统没有对应权限，页面显示"不适用"会更让人困惑，
 *   因此直接从清单里隐藏）；
 * - [isGranted] 现查真实状态，不缓存偏好——权限随时可能在系统设置里被改回去。
 */
enum class McpKeepAlivePermission(
    /** 稳定标识，只用于跨层传递与日志，不落盘 */
    val id: String,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
    /** 系统权限名，交给 `PermissionsCompat` 发起申请 */
    val manifestPermission: String,
    /** 缺少该项时保活会失效（而非仅体验变差），页面与弹窗据此区分"必需/建议" */
    val required: Boolean,
) {

    /** 悬浮球本身；缺它连入口都画不出来 */
    OVERLAY(
        "overlay",
        R.string.mcp_perm_overlay_title,
        R.string.mcp_perm_overlay_desc,
        Permissions.SYSTEM_ALERT_WINDOW,
        required = true,
    ),

    /** 前台服务常驻通知；Android 13 起没有它通知不可见，服务也失去了唯一的手动停止入口 */
    NOTIFICATION(
        "notification",
        R.string.mcp_perm_notification_title,
        R.string.mcp_perm_notification_desc,
        Permissions.POST_NOTIFICATIONS,
        required = true,
    ),

    /** 电池优化白名单；不授予也能短期存活，但息屏/长时间后台会被系统回收 */
    BATTERY(
        "battery",
        R.string.mcp_perm_battery_title,
        R.string.mcp_perm_battery_desc,
        Permissions.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        required = false,
    ),

    /** Android 17(API 37) 起访问局域网需要该运行时权限，否则仅本机能连 MCP */
    LOCAL_NETWORK(
        "localNetwork",
        R.string.mcp_perm_local_network_title,
        R.string.mcp_perm_local_network_desc,
        Permissions.ACCESS_LOCAL_NETWORK,
        required = true,
    ),
    ;

    /** 当前系统上是否存在这项权限（低版本没有的项不进页面清单） */
    fun isApplicable(): Boolean = when (this) {
        OVERLAY, BATTERY -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
        NOTIFICATION -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        LOCAL_NETWORK -> Build.VERSION.SDK_INT >= 37
    }

    /** 现查真实授予状态；不适用时一律视为已满足 */
    fun isGranted(): Boolean = when (this) {
        OVERLAY -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(appCtx)
        } else {
            true
        }

        NOTIFICATION -> NotificationManagerCompat.from(appCtx).areNotificationsEnabled()

        BATTERY -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            powerManager.isIgnoringBatteryOptimizations(appCtx.packageName)
        } else {
            true
        }

        LOCAL_NETWORK -> ContextCompat.checkSelfPermission(appCtx, manifestPermission) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {

        /** 当前系统上需要关心的权限（顺序即弹窗与页面展示顺序） */
        fun applicable(): List<McpKeepAlivePermission> = entries.filter { it.isApplicable() }

        /** 缺少后保活会失效的权限；为空即可直接开启 */
        fun missingRequired(): List<McpKeepAlivePermission> = applicable().filter { it.required && !it.isGranted() }
    }
}
