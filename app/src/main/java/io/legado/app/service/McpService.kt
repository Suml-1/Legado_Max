package io.legado.app.service

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.ui.mcp.McpFloatingBallWindow
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.sendToClip
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.startService
import io.legado.app.utils.stopService
import io.legado.app.utils.toastOnUi
import io.legado.app.web.mcp.McpHttpServer
import splitties.init.appCtx
import java.io.IOException

/**
 * MCP 服务：结构与 [WebService] 保持一致（前台通知 + 网络变化监听 + EventBus 广播），
 * 但不带 wifi/wake lock，也不注册快捷开关——MCP 只在用户主动打开时短时使用，
 * 常驻锁会让耗电与 Web 服务叠加。
 *
 * 可选的「后台保活悬浮球」是唯一例外：开启后应用退到后台仍保留前台服务，并用系统悬浮球
 * 作为回到 App 的入口。保活实现只用前台服务 + 电池优化白名单，不额外持锁。
 */
class McpService : BaseService() {

    companion object {
        /** 管理页改完开关后，让运行中的服务立即对齐悬浮球的显示状态 */
        private const val ACTION_REFRESH_KEEP_ALIVE_BALL = "refreshKeepAliveBall"

        /**
         * 服务是否在运行。UI 一律以这里为状态真相而不是偏好里的开关值：
         * 进程被回收后偏好可能残留 true，而 isRun 随 Service 生命周期归零，
         * 与服务/通知栏的实际状态一致。
         */
        var isRun = false
        var hostAddress = ""

        fun start(context: Context) {
            context.startService<McpService>()
        }

        fun startForeground(context: Context) {
            val intent = Intent(context, McpService::class.java)
            context.startForegroundServiceCompat(intent)
        }

        fun stop(context: Context) {
            context.stopService<McpService>()
        }

        fun serve() {
            appCtx.startService<McpService> {
                action = "serve"
            }
        }

        /**
         * 保活悬浮球开关变化后调用。服务没在运行时无需处理（下次启动会按偏好重新判断）。
         */
        fun refreshKeepAliveBall() {
            if (!isRun) return
            appCtx.startService<McpService> {
                action = ACTION_REFRESH_KEEP_ALIVE_BALL
            }
        }
    }

    private var mcpHttpServer: McpHttpServer? = null

    /** 系统悬浮球：应用整体退到后台时显示，回到前台即移除 */
    private val keepAliveBall by lazy { McpFloatingBallWindow(this) }

    /**
     * 处于 started 状态的 Activity 数量。新 Activity 的 onStart 早于旧 Activity 的 onStop，
     * 应用内切换页面时计数不会归零；归零只发生在整个 App 退到后台，因此用它判定前后台。
     */
    private var startedActivityCount = 0

    private val activityLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {

        override fun onActivityStarted(activity: Activity) {
            startedActivityCount++
            syncKeepAliveBall()
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
            syncKeepAliveBall()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /**
     * 网络回调和启动流程可能在不同线程先后写通知文案，
     * 用不可变的 String 整体替换而不是 clear/add 一个 MutableList，
     * 否则通知里可能出现只拼了一半的地址列表。
     */
    @Volatile
    private var notificationText = appCtx.getString(R.string.service_starting)

    private val networkChangedListener by lazy {
        NetworkChangedListener(this)
    }

    override fun onCreate() {
        super.onCreate()
        isRun = true
        networkChangedListener.register()
        networkChangedListener.onNetworkChanged = {
            updateHostAddress()
            startForegroundNotification()
            postEvent(EventBus.MCP_SERVICE, hostAddress)
        }
        // 服务可能在 Activity 已处于 started 状态时被拉起（用户在管理页打开开关），
        // 此时生命周期回调不会再补发 onActivityStarted，用全局前后台状态初始化计数，
        // 否则会误判为"在后台"而立刻弹出悬浮球。
        startedActivityCount = if (LifecycleHelp.isAppInForeground()) 1 else 0
        application.registerActivityLifecycleCallbacks(activityLifecycleCallbacks)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.stop -> stopSelf()
            "copyHostAddress" -> sendToClip(hostAddress)
            // McpHttpServer 每次收到请求都会 serve() 把服务拉回前台。
            // 这里绝不能再走 upMcpServer()：服务可能是被这次请求重新拉起来的，
            // 而旧 socket 还绑定着同一端口，重新 bind 会 IOException 把刚恢复的通知又停掉；
            // 即便服务器在跑，upMcpServer() 也会先 stop 再 start，掐断正在处理的这条请求。
            // 只有默认启动分支（用户开关）才负责真正监听端口。
            "serve" -> Unit
            ACTION_REFRESH_KEEP_ALIVE_BALL -> syncKeepAliveBall()
            else -> upMcpServer()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * 划掉最近任务时，保活开启则保留服务：MCP 仍可被局域网客户端访问，悬浮球就是入口。
     * 未开启走基类默认行为（立即 stopSelf），与开关关闭时"用完即走"的语义一致。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (AppConfig.mcpKeepAliveBall) {
            syncKeepAliveBall()
            return
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        application.unregisterActivityLifecycleCallbacks(activityLifecycleCallbacks)
        keepAliveBall.hide()
        networkChangedListener.unRegister()
        isRun = false
        if (mcpHttpServer?.isAlive == true) {
            mcpHttpServer?.stop()
        }
        postEvent(EventBus.MCP_SERVICE, "")
    }

    /**
     * 前后台切换后对齐悬浮球：只有"开关开启 + 服务在跑 + 无前台 Activity"才显示。
     * 缺少悬浮窗权限时 [McpFloatingBallWindow.show] 会静默跳过，权限提醒由管理页负责。
     */
    private fun syncKeepAliveBall() {
        if (AppConfig.mcpKeepAliveBall && isRun && startedActivityCount == 0) {
            keepAliveBall.show()
        } else {
            keepAliveBall.hide()
        }
    }

    private fun upMcpServer() {
        if (mcpHttpServer?.isAlive == true) {
            mcpHttpServer?.stop()
        }
        // 没有本地网络权限时服务只能被本机访问，先申请权限，授权后再启动
        if (!ensureLocalNetworkPermission()) {
            return
        }
        val addressList = NetworkUtils.getLocalIPAddress()
        if (addressList.isEmpty()) {
            // 没有 IPv4 可绑定等价于「网络不可用」，直接复用四语言文案，
            // 不再为这条冷路径新建 key（同一条提示也不要和通知里的措辞分叉）
            toastOnUi(R.string.network_connection_unavailable)
            stopSelf()
            return
        }
        val port = getPort()
        if (isWebServicePort(port)) {
            // 复用管理页的 mcp_port_invalid 文案：同一条端口规则用同一句提示，
            // 免得服务和页面各说一套、还得再补三种语言
            toastOnUi(R.string.mcp_port_invalid)
            stopSelf()
            return
        }
        mcpHttpServer = McpHttpServer(port)
        try {
            mcpHttpServer?.start()
            updateHostAddress()
            isRun = true
            postEvent(EventBus.MCP_SERVICE, hostAddress)
            startForegroundNotification()
            // 服务可能是在 App 已在后台时被系统重建，这里补齐悬浮球
            syncKeepAliveBall()
        } catch (e: IOException) {
            toastOnUi(e.localizedMessage ?: "")
            e.printOnDebug()
            stopSelf()
        }
    }

    /**
     * MCP 端口不能落在 Web 服务占用的区间上：`WebService` 的 `HttpServer` 用 `webPort`、
     * `WebSocketServer` 用 `webPort + 1`。
     *
     * 撞号时后启动的一方 bind 失败，用户只看到「启动失败」看不出原因；
     * 如果 Web 服务没开而 MCP 先占了 1122，之后 Web 服务就再也起不来。
     */
    private fun isWebServicePort(port: Int): Boolean {
        // WebService.getPort() 会把越界的 webPort 回退成 1122，这里必须用同一个「有效端口」判断，
        // 否则偏好里残留脏值时，MCP 会放行真正被 Web 服务占用的 1122/1123。
        val rawWebPort = AppConfig.webPort
        val webPort = if (rawWebPort in 1024..65530) rawWebPort else 1122
        return port == webPort || port == webPort + 1
    }

    private fun updateHostAddress() {
        val addressList = NetworkUtils.getLocalIPAddress()
        val messages = if (addressList.isNotEmpty()) {
            addressList.map { address ->
                getString(
                    R.string.mcp_service_url_format,
                    getString(R.string.http_ip, address.hostAddress, getPort()),
                )
            }
        } else {
            listOf(getString(R.string.network_connection_unavailable))
        }
        hostAddress = messages.first()
        notificationText = messages.joinToString("\n")
    }

    private fun getPort(): Int {
        // 与 WebService.getPort() 同规则：越界值回退默认端口。
        // 若把 0 之类的值传下去，NanoHTTPD 会绑定随机端口，通知和复制出去的地址立刻失效。
        val port = AppConfig.mcpPort
        return if (port in 1024..65530) port else 1124
    }

    /**
     * 确保持有本地网络访问权限。
     *
     * Android 17(API 37) 起本地网络受「本地网络保护」限制：以 SDK 37 为目标平台的应用默认被屏蔽，
     * 表现为本机浏览器能打开 MCP 服务、同网段的其他设备一律连不上。低版本系统无此权限，直接放行。
     *
     * @return 是否已授权；false 表示已发起权限申请，需等回调后再启动服务器
     */
    private fun ensureLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 37) {
            return true
        }
        if (
            ContextCompat.checkSelfPermission(this, Permissions.ACCESS_LOCAL_NETWORK)
            == PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        PermissionsCompat.Builder()
            .addPermissions(Permissions.ACCESS_LOCAL_NETWORK)
            .rationale(R.string.local_network_permission_rationale)
            .onGranted { upMcpServer() }
            .onDenied {
                // 没有权限时其他设备无法访问，直接停掉服务，管理页的开关会同步回关闭状态
                toastOnUi(R.string.local_network_permission_denied)
                stopSelf()
            }
            .request()
        return false
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        val builder = NotificationCompat.Builder(this, AppConst.channelIdWeb)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(R.drawable.ic_web_service_noti)
            .setOngoing(true)
            .setContentTitle(getString(R.string.mcp_service))
            .setContentText(notificationText)
            .setContentIntent(
                servicePendingIntent<McpService>("copyHostAddress"),
            )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.cancel),
            servicePendingIntent<McpService>(IntentAction.stop),
        )
        val notification = builder.build()
        startForeground(NotificationId.McpService, notification)
    }
}
