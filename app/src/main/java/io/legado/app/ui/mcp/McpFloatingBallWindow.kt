package io.legado.app.ui.mcp

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefInt
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MCP 后台保活悬浮球（系统级悬浮窗）。
 *
 * 由 [io.legado.app.service.McpService] 持有：应用整体退到后台时显示，回到前台时移除。
 * 与调试日志悬浮球不同，它必须挂在 WindowManager 上——应用在后台时 DecorView 已经不显示，
 * 挂在 Activity 上的球既看不见也点不到，起不到"后台入口"的作用。
 *
 * 交互：点击回到 App；拖动改变位置，松手吸附到最近的左右边缘并记住坐标
 * （`PreferKey.mcpKeepAliveBallPosX/Y`）。缺少悬浮窗权限时 [show] 静默失败，
 * 权限提醒由管理页负责，避免服务侧反复弹提示。
 */
class McpFloatingBallWindow(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var ballView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val ballSizePx = dp(56)
    private val edgeMarginPx = dp(8)

    fun isShowing(): Boolean = ballView?.parent != null

    fun show() {
        if (isShowing()) return
        if (!canDrawOverlays()) return
        val params = WindowManager.LayoutParams(
            ballSizePx,
            ballSizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX()
            y = savedY()
        }
        val view = createBallView()
        view.setOnTouchListener(DragTouchListener())
        layoutParams = params
        ballView = view
        try {
            windowManager.addView(view, params)
        } catch (e: Exception) {
            // 悬浮窗被系统拒绝（权限刚被回收）时不要留下半挂状态
            ballView = null
            layoutParams = null
        }
    }

    fun hide() {
        val view = ballView ?: return
        savePosition()
        ballView = null
        layoutParams = null
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun createBallView(): TextView = TextView(context).apply {
        text = BALL_TEXT
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(themeAccentColor())
            setStroke(dp(2), 0x66FFFFFF)
        }
        elevation = dp(6).toFloat()
        contentDescription = context.getString(R.string.mcp_keepalive_ball_accessibility)
    }

    /** 跟随应用主题的主色；解析失败时退回 `R.color.primary`，避免球变成透明 */
    private fun themeAccentColor(): Int {
        val typedValue = TypedValue()
        val resolved = context.theme.resolveAttribute(
            android.R.attr.colorPrimary,
            typedValue,
            true,
        )
        if (resolved && typedValue.type >= TypedValue.TYPE_FIRST_COLOR_INT &&
            typedValue.type <= TypedValue.TYPE_LAST_COLOR_INT
        ) {
            return typedValue.data
        }
        return ContextCompat.getColor(context, R.color.primary)
    }

    private fun canDrawOverlays(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        Settings.canDrawOverlays(context)
    } else {
        true
    }

    @Suppress("DEPRECATION")
    private fun overlayWindowType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun savedX(): Int {
        val screenWidth = screenWidth()
        val maxX = (screenWidth - ballSizePx).coerceAtLeast(0)
        val saved = context.getPrefInt(PreferKey.mcpKeepAliveBallPosX, -1)
        return if (saved in 0..maxX) saved else maxX - edgeMarginPx
    }

    private fun savedY(): Int {
        val maxY = (screenHeight() - ballSizePx).coerceAtLeast(0)
        val saved = context.getPrefInt(PreferKey.mcpKeepAliveBallPosY, -1)
        return if (saved in 0..maxY) saved else maxY / 2
    }

    private fun savePosition() {
        val params = layoutParams ?: return
        context.putPrefInt(PreferKey.mcpKeepAliveBallPosX, params.x)
        context.putPrefInt(PreferKey.mcpKeepAliveBallPosY, params.y)
    }

    /** 松手后贴到最近的左右边缘，避免球停在屏幕中间挡住正文 */
    private fun snapToEdge(params: WindowManager.LayoutParams) {
        val maxX = (screenWidth() - ballSizePx).coerceAtLeast(0)
        params.x = if (params.x <= maxX / 2) 0 else maxX
        params.y = params.y.coerceIn(0, (screenHeight() - ballSizePx).coerceAtLeast(0))
    }

    private fun openApp() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
        )
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun screenWidth(): Int = context.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = context.resources.displayMetrics.heightPixels

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private inner class DragTouchListener : View.OnTouchListener {

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var originX = 0
        private var originY = 0
        private var isClick = true

        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val params = layoutParams ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    originX = params.x
                    originY = params.y
                    isClick = true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        isClick = false
                    }
                    params.x = (originX + dx).roundToInt()
                        .coerceIn(0, (screenWidth() - ballSizePx).coerceAtLeast(0))
                    params.y = (originY + dy).roundToInt()
                        .coerceIn(0, (screenHeight() - ballSizePx).coerceAtLeast(0))
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                }

                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        openApp()
                    } else {
                        snapToEdge(params)
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (_: Exception) {
                        }
                        savePosition()
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    snapToEdge(params)
                    try {
                        windowManager.updateViewLayout(view, params)
                    } catch (_: Exception) {
                    }
                    savePosition()
                }
            }
            return true
        }
    }

    private companion object {
        /** 协议缩写，不做本地化 */
        const val BALL_TEXT = "MCP"
    }
}
