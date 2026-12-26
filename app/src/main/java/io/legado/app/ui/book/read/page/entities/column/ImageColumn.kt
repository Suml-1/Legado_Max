package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import androidx.annotation.Keep
import com.bumptech.glide.load.resource.gif.GifDrawable
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.emptyTextLine
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 图片列
 */
@Keep
data class ImageColumn(
    override var start: Float,
    override var end: Float,
    var src: String,
    var click: String? = null,
    var isAnimated: Boolean = false
) : BaseColumn {

    companion object {
        private const val TAG = "AppTag.ImageColumn"
        private val animationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 单列异步加载/重试次数上限：耗尽即停，重新排版产生新列时预算重置 */
        private const val MAX_LOAD_ATTEMPTS = 3
    }

    override var textLine: TextLine = emptyTextLine
    @Volatile
    private var animatedDrawable: Drawable? = null
    @Volatile
    private var drawableLoadStarted = false
    private val loadAttempts = AtomicInteger(0)
    private val retryScheduled = AtomicBoolean(false)
    private var attachedViewRef: WeakReference<ContentTextView>? = null
    private val drawableCallback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            textLine.invalidateSelf()
            attachedViewRef?.get()?.postInvalidateOnAnimation()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            val view = attachedViewRef?.get() ?: return
            val delay = (`when` - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            view.postDelayed(what, delay)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            attachedViewRef?.get()?.removeCallbacks(what)
        }
    }

    override fun draw(view: ContentTextView, canvas: Canvas) {
        val book = ReadBook.book ?: return

        val height = textLine.height
        val width = (end - start).toInt().coerceAtLeast(1)

        if (isAnimated) {
            view.registerAnimatedColumn(this)
            ensureAnimatedDrawable(view, width, height.toInt().coerceAtLeast(1))
        }

        val drawable = animatedDrawable
        val bitmap = if (isAnimated && drawable != null) {
            null
        } else {
            ImageProvider.getImage(
                book,
                src,
                width,
                height.toInt()
            )
        }

        //失败占位：立即调度延迟重试并自愈，坏图不再一坏到底。
        //不能依赖"后续帧重绘"触发——静态页被 canvasRecorder 缓存后 draw 不会再执行
        if (ImageProvider.isErrorBitmap(bitmap)) {
            scheduleRetryLoad(view)
        }

        val rectF = if (textLine.isImage) {
            RectF(start, 0f, end, height)
        } else {
            /*以宽度为基准保持图片的原始比例叠加，当div为负数时，允许高度比字符更高*/
            val imageWidth = drawable?.intrinsicWidth ?: bitmap!!.width
            val imageHeight = drawable?.intrinsicHeight ?: bitmap!!.height
            val h = (end - start) / imageWidth * imageHeight
            val div = (height - h) / 2
            RectF(start, div, end, height - div)
        }
        kotlin.runCatching {
            if (isAnimated && drawable != null) {
                drawable.bounds = Rect(
                    rectF.left.toInt(),
                    rectF.top.toInt(),
                    rectF.right.toInt(),
                    rectF.bottom.toInt()
                )
                drawable.draw(canvas)
            } else {
                canvas.drawBitmap(bitmap!!, null, rectF, view.imagePaint)
            }
        }.onFailure { e ->
            appCtx.toastOnUi(e.localizedMessage)
        }
    }

    override fun isTouch(x: Float): Boolean {
        return x > start && x < end + 20.dpToPx()
    }

    fun attachAnimatedView(view: ContentTextView) {
        if (!isAnimated) return
        attachedViewRef = WeakReference(view)
        animatedDrawable?.let { drawable ->
            if (drawable.callback !== drawableCallback) {
                drawable.callback = drawableCallback
            }
            startAnimated(drawable)
        }
    }

    fun detachAnimatedView() {
        if (!isAnimated) return
        attachedViewRef?.clear()
        attachedViewRef = null
        animatedDrawable?.let { drawable ->
            stopAnimated(drawable)
            if (drawable.callback === drawableCallback) {
                drawable.callback = null
            }
        }
    }

    /** AnimatedImageDrawable 仅 API 28+ 存在：类型判断必须放在 SDK 分支之后，否则低版本验证/执行会找不到类 */
    private fun startAnimated(drawable: Drawable) {
        if (drawable is GifDrawable) {
            if (!drawable.isRunning) drawable.start()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            if (!drawable.isRunning) drawable.start()
        }
    }

    private fun stopAnimated(drawable: Drawable) {
        if (drawable is GifDrawable) {
            drawable.stop()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && drawable is AnimatedImageDrawable) {
            drawable.stop()
        }
    }

    private fun ensureAnimatedDrawable(view: ContentTextView, width: Int, height: Int) {
        if (!isAnimated || animatedDrawable != null || drawableLoadStarted) return
        if (loadAttempts.get() >= MAX_LOAD_ATTEMPTS) return
        val book = ReadBook.book ?: return
        drawableLoadStarted = true
        loadAttempts.incrementAndGet()
        val bookSource = ReadBook.bookSource
        animationScope.launch {
            val drawable = ImageProvider.getAnimatedDrawable(
                book = book,
                src = src,
                width = width,
                height = height,
                bookSource = bookSource
            )
            if (drawable == null) {
                //API<28 的动画 WebP / 解码失败：置回未启动让后续帧用掉剩余预算
                drawableLoadStarted = false
                return@launch
            }
            animatedDrawable = drawable
            view.post {
                attachAnimatedView(view)
                textLine.invalidateSelf()
                view.postInvalidateOnAnimation()
            }
        }
    }

    /**
     * 失败占位的延迟重试：等待重试间隔到期后重下，成功则刷新画布。
     * retryScheduled 防止每帧重复调度；切书后不拿新书的源重试旧书的图。
     */
    private fun scheduleRetryLoad(view: ContentTextView) {
        val book = ReadBook.book ?: return
        if (loadAttempts.get() >= MAX_LOAD_ATTEMPTS) return
        if (!retryScheduled.compareAndSet(false, true)) return
        loadAttempts.incrementAndGet()
        val bookSource = ReadBook.bookSource
        val viewRef = WeakReference(view)
        animationScope.launch {
            // 多等 200ms 避开与失败时间戳的边界：间隔不足时 retryLoad 会直接返回 false
            delay(ImageProvider.RETRY_INTERVAL_MS + 200)
            val sameBook = ReadBook.book === book
            val loaded = sameBook && ImageProvider.retryLoad(book, src, bookSource)
            Log.d(TAG, "scheduleRetryLoad loaded=$loaded sameBook=$sameBook attempts=${loadAttempts.get()}")
            retryScheduled.set(false)
            if (loaded) {
                viewRef.get()?.let { v ->
                    v.post {
                        // 静态页可能被页面级 canvasRecorder 缓存，必须连带失效页面缓存（invalidate 含 refresh 页面）
                        textLine.invalidate()
                        v.postInvalidateOnAnimation()
                    }
                }
            } else if (sameBook && loadAttempts.get() < MAX_LOAD_ATTEMPTS) {
                // 静态页被 canvasRecorder 缓存后 draw 不会再执行，失败时用剩余预算主动再调度
                viewRef.get()?.let { scheduleRetryLoad(it) }
            }
        }
    }

}
