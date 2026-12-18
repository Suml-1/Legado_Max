package io.legado.app.ui.video.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * 全屏顶栏的电量图标：白色电池外框 + 按电量比例填充的内部色块。
 * 只负责画图，电量由 [percent] 传入（-1 表示未知，只画外框）。
 */
class VideoBatteryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val body = RectF()
    private val fill = RectF()
    private val nub = RectF()

    var percent: Int = -1
        set(value) {
            field = value.coerceIn(-1, 100)
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val stroke = (h * 0.12f).coerceAtLeast(1f)
        val nubWidth = w * 0.1f
        val bodyTop = h * 0.18f
        val bodyBottom = h * 0.82f

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        body.set(stroke / 2f, bodyTop, w - nubWidth - stroke, bodyBottom)
        val radius = (bodyBottom - bodyTop) * 0.28f
        canvas.drawRoundRect(body, radius, radius, paint)

        // 正极触点
        paint.style = Paint.Style.FILL
        nub.set(w - nubWidth, h * 0.4f, w, h * 0.6f)
        canvas.drawRect(nub, paint)

        if (percent > 0) {
            val innerWidth = body.width() - stroke * 2f
            fill.set(
                body.left + stroke,
                body.top + stroke,
                body.left + stroke + innerWidth * percent / 100f,
                body.bottom - stroke,
            )
            canvas.drawRoundRect(fill, radius * 0.6f, radius * 0.6f, paint)
        }
    }
}
