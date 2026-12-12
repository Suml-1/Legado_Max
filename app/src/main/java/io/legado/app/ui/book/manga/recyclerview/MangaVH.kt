package io.legado.app.ui.book.manga.recyclerview

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.model.BookCover
import io.legado.app.model.ReadManga
import io.legado.app.ui.book.manga.MangaPerf
import io.legado.app.ui.book.manga.MangaRatios
import io.legado.app.utils.printOnDebug
import java.util.Locale

open class MangaVH<VB : ViewBinding>(val binding: VB, private val context: Context) : RecyclerView.ViewHolder(binding.root) {

    protected lateinit var mLoading: ProgressBar
    protected lateinit var mImage: AppCompatImageView
    protected lateinit var mProgress: TextView
    protected lateinit var mFlProgress: FrameLayout
    protected var mRetry: Button? = null

    fun initComponent(
        loading: ProgressBar,
        image: AppCompatImageView,
        progress: TextView,
        button: Button? = null,
        flProgress: FrameLayout,
    ) {
        mLoading = loading
        mImage = image
        mRetry = button
        mProgress = progress
        mFlProgress = flProgress
    }

    @SuppressLint("CheckResult")
    fun loadImageWithRetry(
        imageUrl: String,
        isHorizontal: Boolean,
        transformation: Transformation<Bitmap>?,
    ) {
        MangaPerf.mark("bind", "key=${MangaPerf.key(imageUrl)}")
        mFlProgress.isVisible = true
        mLoading.isVisible = true
        mRetry?.isGone = true
        mProgress.isVisible = true
        ProgressManager.removeListener(imageUrl)
        ProgressManager.addListener(imageUrl) { _, percentage, _, _ ->
            @SuppressLint("SetTextI18n")
            mProgress.text = "$percentage%"
        }
        try {
            mImage.tag = imageUrl
            if (!isHorizontal) {
                // 绑定时就按已知比例把高度占好，图到了不再触发列表跳动
                applyPageHeight(imageUrl)
            }
            // 网络书与本地书走同一入口：网络图的下载/解密与书籍图片缓存读写都在 fetcher 里完成，
            // 这里不再预先下载到文件再加载（那会让预加载写下的缓存完全用不上）。
            loadImageFromUri(imageUrl, isHorizontal, transformation)
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }

    /**
     * 按页面宽高比设置条目高度。
     *
     * 比例来自已解码过的同一张图；没读过时用本书已读页的平均值，
     * 比一律占满一屏高更接近真实，也让 RecyclerView 的预取窗口算得准。
     */
    private fun applyPageHeight(url: String) {
        val ratio = MangaRatios.get(url) ?: MangaRatios.bookRatio(ReadManga.book?.bookUrl)
        val height = (context.resources.displayMetrics.widthPixels * ratio).toInt()
        itemView.updateLayoutParams<ViewGroup.LayoutParams> {
            this.height = height
        }
        itemView.minimumHeight = 0
        MangaPerf.mark(
            "place",
            "key=${MangaPerf.key(url)} h=$height ratio=${String.format(Locale.US, "%.3f", ratio)}",
        )
    }

    // 统一的 Glide 图片加载入口，支持文件路径和网络 URL 两种来源
    @SuppressLint("CheckResult")
    private fun loadImageFromUri(
        uri: String,
        isHorizontal: Boolean,
        transformation: Transformation<Bitmap>?,
    ) {
        if (context is Activity) {
            if (context.isDestroyed || context.isFinishing) {
                return
            }
        }
        val loadAt = MangaPerf.now()
        val key = MangaPerf.key((mImage.tag as? String) ?: uri)
        // 快照当前书：迟到的回调可能已经在另一本书里，比例不能记错账
        val bookUrl = ReadManga.book?.bookUrl
        BookCover.loadManga(
            context,
            uri,
            sourceOrigin = ReadManga.book?.origin,
            transformation = transformation,
        ).addListener(object : RequestListener<Drawable> {
            override fun onLoadFailed(
                e: GlideException?,
                model: Any?,
                target: Target<Drawable>,
                isFirstResource: Boolean,
            ): Boolean {
                MangaPerf.mark(
                    "fail",
                    "key=$key cost=${MangaPerf.now() - loadAt}ms uri=${uri.take(60)}",
                )
                // 解码失败说明缓存文件本身是坏的（错误页/半截文件/未解密）：删掉让它下次重下，
                // 否则「文件存在即有效」会让这一页永远打不开
                ReadManga.book?.let { book ->
                    if (!book.isLocal) {
                        BookHelp.getImage(book, uri).takeIf { it.length() > 0 }?.delete()
                    }
                }
                mFlProgress.isVisible = true
                mLoading.isGone = true
                mRetry?.isVisible = true
                mProgress.isGone = true
                itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = ViewGroup.LayoutParams.MATCH_PARENT
                }
                return false
            }

            override fun onResourceReady(
                resource: Drawable,
                model: Any,
                target: Target<Drawable>?,
                dataSource: DataSource,
                isFirstResource: Boolean,
            ): Boolean {
                MangaPerf.mark(
                    "ready",
                    "key=$key cost=${MangaPerf.now() - loadAt}ms source=$dataSource " +
                        "fromFile=${!uri.startsWith("http")}",
                )
                mFlProgress.isGone = true
                // 解码后的尺寸就是页面真实比例，记下来供后续绑定时占位
                MangaRatios.put(uri, bookUrl, resource.intrinsicWidth, resource.intrinsicHeight)
                if (!isHorizontal) {
                    applyPageHeight(uri)
                    mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                        gravity = Gravity.NO_GRAVITY
                    }
                    mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    itemView.minimumHeight = 0
                    mImage.scaleType = ImageView.ScaleType.FIT_XY
                } else {
                    itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    itemView.minimumHeight = 0
                    mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                        gravity = Gravity.CENTER
                    }
                    mImage.scaleType = ImageView.ScaleType.FIT_CENTER
                }
                return false
            }
        }).into(mImage)
    }
}
