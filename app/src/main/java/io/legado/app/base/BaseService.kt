package io.legado.app.base

import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.annotation.CallSuper
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.utils.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.CoroutineContext
import android.provider.Settings
import androidx.annotation.RequiresApi

abstract class BaseService : LifecycleService() {

    private val simpleName = this::class.simpleName.toString()
    private var isForeground = false

    fun <T> execute(
        scope: CoroutineScope = lifecycleScope,
        context: CoroutineContext = Dispatchers.IO,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        executeContext: CoroutineContext = Dispatchers.Main,
        semaphore: Semaphore? = null,
        block: suspend CoroutineScope.() -> T
    ) = Coroutine.async(scope, context, start, executeContext, semaphore, block)

    @CallSuper
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogUtils.d(simpleName) {
            "onStartCommand $intent ${intent?.toUri(0)}"
        }
        enterForeground()
        return super.onStartCommand(intent, flags, startId)
    }

    @CallSuper
    override fun onCreate() {
        super.onCreate()
        LifecycleHelp.onServiceCreate(this)
        enterForeground()
        checkPermission()
    }

    @CallSuper
    override fun onTaskRemoved(rootIntent: Intent?) {
        LogUtils.d(simpleName, "onTaskRemoved")
        super.onTaskRemoved(rootIntent)
        stopSelf()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    @CallSuper
    override fun onDestroy() {
        super.onDestroy()
        LifecycleHelp.onServiceDestroy(this)
    }

    @CallSuper
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        LogUtils.d(simpleName, "onTimeout startId:$startId fgsType:$fgsType")
        stopSelf()
    }

    /**
     * 开启前台服务并发送通知
     */
    open fun startForegroundNotification() {

    }

    /**
     * 进入前台并投递常驻通知。已在前台时不再重复投递。
     */
    private fun enterForeground() {
        if (!isForeground) {
            startForegroundNotification()
            isForeground = true
        }
    }

    /**
     * 通知权限在服务进入前台之后才被授予时补投一次通知。
     *
     * targetSdk 33+ 没有 POST_NOTIFICATIONS 时 [startForeground] 不抛异常，只是把这次投递的通知
     * 静默丢掉，而且不会因为后续授权自动补发；[onCreate] 里那次投递就白发了，
     * 用户授权后画面上依旧什么都没有（服务本身在前台跑着，用户只会以为"通知被吞了"）。
     */
    private fun repostForegroundNotification() {
        if (!lifecycleScope.isActive) return
        // 补投走的是用户授权回调（主线程）：Android 15+ 的 dataSync 配额耗尽会让 startForeground
        // 抛 ForegroundServiceStartNotAllowedException，不能让它从主线程把整个进程带崩
        runCatching { startForegroundNotification() }
            .onFailure { LogUtils.e(simpleName, "补投前台通知失败: $it") }
        isForeground = true
    }

    /**
     * 检测通知权限和后台权限
     */
    private fun checkPermission() {
        requestPermissionCompat {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.POST_NOTIFICATIONS)
                .rationale(R.string.notification_permission_rationale)
                .onGranted { repostForegroundNotification() }
                .request()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissionCompat {
                PermissionsCompat.Builder()
                    .addPermissions(Permissions.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .rationale(R.string.ignore_battery_permission_rationale)
                    .request()
            }
        }
    }

    /**
     * 服务可能由后台拉起（网络回调、定时任务、开机恢复），此时系统会拒绝它启动 PermissionActivity
     * （Android 14+ 的后台启动限制）。这种场景只丢一次权限提示，不能让它把服务自己带崩。
     */
    private inline fun requestPermissionCompat(request: () -> Unit) {
        runCatching(request).onFailure {
            LogUtils.e(simpleName, "请求权限失败: $it")
        }
    }
    /**
     * 检测悬浮窗权限
     */
    fun checkFloatPermission() {
        PermissionsCompat.Builder()
            .addPermissions(Permissions.SYSTEM_ALERT_WINDOW)
            .rationale(R.string.float_permission_rationale)
            .request()
    }
}
