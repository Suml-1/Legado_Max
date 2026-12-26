package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.collection.LruCache
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.constant.AppLog.putDebug
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.config.AppConfig
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.MobiFile
import io.legado.app.model.localBook.PdfFile
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageFormatDetector
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.toastOnUi
import io.legado.app.model.ParagraphBubbleRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

object ImageProvider {

    private const val TAG = "AppTag.ImageProvider"

    private val errorBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.image_loading_error)
    }

    /** 解码失败占位的重试间隔：间隔内重复绘制直接用占位图，避免每帧重下载/重解码 */
    const val RETRY_INTERVAL_MS = 10_000L

    /** 失败占位产生的时间（elapsedRealtime），用于可重试坏图的限频 */
    private val failedAtTime = ConcurrentHashMap<String, Long>()

    private const val KIND_NONE = 0
    private const val KIND_GIF = 1
    private const val KIND_ANIMATED_WEBP = 2

    private val animatedFileCache = ConcurrentHashMap<String, Int>()

    fun isErrorBitmap(bitmap: Bitmap?): Boolean = bitmap != null && bitmap === errorBitmap

    /**
     * 缓存bitmap LruCache实现
     * filePath bitmap
     */
    private const val M = 1024 * 1024
    val cacheSize: Int
        get() {
            if (AppConfig.bitmapCacheSize !in 1..1024) {
                AppConfig.bitmapCacheSize = 50
            }
            return AppConfig.bitmapCacheSize * M
        }

    val bitmapLruCache = BitmapLruCache()

    class BitmapLruCache : LruCache<String, Bitmap>(cacheSize) {

        private var removeCount = 0

        val count get() = putCount() + createCount() - evictionCount() - removeCount

        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            if (!evicted) {
                synchronized(this) {
                    removeCount++
                }
            }
            //错误图片不能释放,占位用,防止一直重复获取图片
            if (oldValue != errorBitmap) {
                oldValue.recycle()
                //putDebug("ImageProvider: trigger bitmap recycle. URI: $filePath")
                //putDebug("ImageProvider : cacheUsage ${size()}bytes / ${maxSize()}bytes")
            }
        }

    }

    /**
     * 存储位图到缓存
     * @param key 键
     * @param bitmap 位图
     */
    fun put(key: String, bitmap: Bitmap) {
        ensureLruCacheSize(bitmap)
        bitmapLruCache.put(key, bitmap)
    }

    /**
     * 从缓存获取位图
     * @param key 键
     * @return 位图
     */
    fun get(key: String): Bitmap? {
        return bitmapLruCache[key]
    }

    /**
     * 从缓存移除位图
     * @param key 键
     * @return 被移除的位图
     */
    fun remove(key: String): Bitmap? {
        return bitmapLruCache.remove(key)
    }

    /**
     * 获取未回收的位图
     * @param key 键
     * @return 位图
     */
    private fun getNotRecycled(key: String): Bitmap? {
        val bitmap = bitmapLruCache[key] ?: return null
        if (bitmap.isRecycled) {
            bitmapLruCache.remove(key)
            return null
        }
        return bitmap
    }

    /**
     * 确保LRU缓存大小
     * @param bitmap 位图
     */
    private fun ensureLruCacheSize(bitmap: Bitmap) {
        val lruMaxSize = bitmapLruCache.maxSize()
        val lruSize = bitmapLruCache.size()
        val byteCount = bitmap.byteCount
        val size = if (byteCount > lruMaxSize) {
            min(256 * M, (byteCount * 1.3).toInt())
        } else if (lruSize + byteCount > lruMaxSize && bitmapLruCache.count < 5) {
            min(256 * M, (lruSize + byteCount * 1.3).toInt())
        } else {
            lruMaxSize
        }
        if (size > lruMaxSize) {
            bitmapLruCache.resize(size)
        }
    }

    /**
     *缓存网络图片和epub图片
     */
    suspend fun cacheImage(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): File {
        return withContext(IO) {
            val vFile = BookHelp.getImage(book, src)
            if (!BookHelp.isImageExist(book, src)) {
                val inputStream = when {
                    book.isEpub -> EpubFile.getImage(book, src)
                    book.isPdf -> PdfFile.getImage(book, src)
                    book.isMobi -> MobiFile.getImage(book, src)
                    else -> {
                        BookHelp.saveImage(bookSource, book, src)
                        null
                    }
                }
                inputStream?.use { input ->
                    val newFile = FileUtils.createFileIfNotExist(vFile.absolutePath)
                    FileOutputStream(newFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            return@withContext vFile
        }
    }

    /**
     *获取图片宽度高度信息
     */
    suspend fun getImageSize(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Size {
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            return ParagraphBubbleRenderer.getSize(src)
        }
        val file = cacheImage(book, src, bookSource)
        val op = BitmapFactory.Options()
        // inJustDecodeBounds如果设置为true,仅仅返回图片实际的宽和高,宽和高是赋值给opts.outWidth,opts.outHeight;
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            //svg size
            val size = SvgUtils.getSize(file.absolutePath)
            if (size != null) return size
            // 动画 WebP（API 28+ 可播放）平台解码器读不出尺寸：解析 VP8X 画布尺寸拿排版比例，
            // 否则会被按错误图标的尺寸排成方块
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageFormatDetector.getWebpCanvasSize(readHeader(file))?.let { (width, height) ->
                    return Size(width, height)
                }
            }
            putDebug("ImageProvider: $src Unsupported image type")
            //file.delete() 重复下载
            return Size(errorBitmap.width, errorBitmap.height)
        }
        return Size(op.outWidth, op.outHeight)
    }

    private fun readHeader(file: File): ByteArray = kotlin.runCatching {
        FileInputStream(file).use { input ->
            val header = ByteArray(ImageFormatDetector.HEADER_SIZE)
            input.read(header)
            header
        }
    }.getOrDefault(ByteArray(0))

    /**
     * 是否动图（GIF 或动画 WebP），结果按文件路径缓存
     */
    fun isAnimatedFile(file: File): Boolean = imageKind(file) != KIND_NONE

    private fun imageKind(file: File): Int {
        val path = file.absolutePath
        animatedFileCache[path]?.let { return it }
        if (!file.exists() || file.length() < 12) return KIND_NONE
        val kind = kotlin.runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(ImageFormatDetector.HEADER_SIZE)
                val read = input.read(header)
                when {
                    read < 6 -> KIND_NONE
                    ImageFormatDetector.isGif(header) -> KIND_GIF
                    ImageFormatDetector.isAnimatedWebp(header) -> KIND_ANIMATED_WEBP
                    else -> KIND_NONE
                }
            }
        }.getOrDefault(KIND_NONE)
        // 只缓存正向结果：文件缺失/读失败/非动图不能固化——文件可能稍后下载好或被替换
        if (kind != KIND_NONE) {
            animatedFileCache[path] = kind
        }
        return kind
    }

    /**
     * 是否动图（GIF 或动画 WebP）。下载失败等异常按非动图处理，不打断排版
     */
    suspend fun isAnimated(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Boolean {
        return kotlin.runCatching {
            isAnimatedFile(cacheImage(book, src, bookSource))
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrDefault(false)
    }

    /**
     * 获取动图 Drawable：GIF 走 Glide；动画 WebP 走 ImageDecoder（API 28+，
     * 平台 BitmapFactory 读不出动画 WebP，低版本返回 null 退回静态解码/占位）
     */
    suspend fun getAnimatedDrawable(
        book: Book,
        src: String,
        width: Int,
        height: Int,
        bookSource: BookSource?
    ): Drawable? = withContext(IO) {
        val vFile = cacheImage(book, src, bookSource)
        when (imageKind(vFile)) {
            KIND_GIF -> kotlin.runCatching {
                Glide.with(appCtx)
                    .asGif()
                    .load(vFile)
                    .submit(width.coerceAtLeast(1), height.coerceAtLeast(1))
                    .get()
            }.getOrNull()

            KIND_ANIMATED_WEBP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    kotlin.runCatching {
                        val targetW = width.coerceAtLeast(1)
                        val targetH = height.coerceAtLeast(1)
                        ImageDecoder.decodeDrawable(
                            ImageDecoder.createSource(vFile),
                            ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
                                // 按目标显示尺寸降采样，避免整屏大动图按原图全帧解码爆内存
                                val srcW = info.size.width
                                val srcH = info.size.height
                                if (srcW > targetW || srcH > targetH) {
                                    val scale = minOf(
                                        targetW.toFloat() / srcW,
                                        targetH.toFloat() / srcH
                                    )
                                    decoder.setTargetSize(
                                        (srcW * scale).toInt().coerceAtLeast(1),
                                        (srcH * scale).toInt().coerceAtLeast(1)
                                    )
                                }
                            }
                        )
                    }.onFailure {
                        putDebug("ImageProvider: animated webp decode error ${it.localizedMessage}")
                    }.getOrNull()
                } else {
                    null
                }
            }

            else -> null
        }
    }

    /**
     *获取bitmap 使用LruCache缓存
     */
    fun getImage(
        book: Book,
        src: String,
        width: Int,
        height: Int? = null
    ): Bitmap {
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            val cacheKey = ParagraphBubbleRenderer.cacheKey(src, width, height)
            getNotRecycled(cacheKey)?.let { return it }
            return kotlin.runCatching {
                ParagraphBubbleRenderer.render(src, width, height)
                    ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            }.onSuccess {
                put(cacheKey, it)
            }.onFailure {
                //错误图片占位,防止重复获取
                put(cacheKey, errorBitmap)
            }.getOrDefault(errorBitmap)
        }
        //src为空白时 可能被净化替换掉了 或者规则失效
        if (book.getUseReplaceRule() && src.isBlank()) {
            book.setUseReplaceRule(false)
            appCtx.toastOnUi(R.string.error_image_url_empty)
        }
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) {
            //文件缺失（下载中或曾下载失败）：记失败时间供限频重试，占位防每帧重走下载。
            //用 putIfAbsent：重复绘制不能刷新失败时间，否则重试窗口永远差一点永远不触发
            failedAtTime.putIfAbsent(vFile.absolutePath, SystemClock.elapsedRealtime())
            return errorBitmap
        }
        //epub文件提供图片链接是相对链接，同时阅读多个epub文件，缓存命中错误
        //bitmapLruCache的key同一改成缓存文件的路径
        val cacheBitmap = getNotRecycled(vFile.absolutePath)
        if (cacheBitmap != null) return cacheBitmap
        return kotlin.runCatching {
            val bitmap = BitmapUtils.decodeBitmap(vFile.absolutePath, width, height)
                ?: SvgUtils.createBitmap(vFile.absolutePath, width, height)
                ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            put(vFile.absolutePath, bitmap)
            failedAtTime.remove(vFile.absolutePath)
            bitmap
        }.onFailure {
            //错误图片占位,防止重复获取；记失败时间供限频重试，不再一坏到底（同样不随重绘刷新）
            failedAtTime.putIfAbsent(vFile.absolutePath, SystemClock.elapsedRealtime())
            put(vFile.absolutePath, errorBitmap)
        }.getOrDefault(errorBitmap)
    }

    /**
     * 清掉失败占位并重新下载，成功（落盘且校验通过）返回 true。
     * 限频：距上次尝试不足 [RETRY_INTERVAL_MS] 时直接返回 false。
     */
    suspend fun retryLoad(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Boolean = withContext(IO) {
        val path = BookHelp.getImage(book, src).absolutePath
        val failedAt = failedAtTime[path] ?: return@withContext false
        if (SystemClock.elapsedRealtime() - failedAt < RETRY_INTERVAL_MS) {
            return@withContext false
        }
        failedAtTime[path] = SystemClock.elapsedRealtime()
        //只清失败占位；正常 bitmap 被其它页引用着，动它会导致连环 recycle
        val current = bitmapLruCache.get(path)
        if (current == null || current === errorBitmap) {
            bitmapLruCache.remove(path)
        }
        val existing = File(path)
        if (existing.length() > 0 && !BookHelp.validateImageFile(existing)) {
            // 坏数据（错误页/半截文件）留在盘上会让 cacheImage 以为已缓存而不重新下载，先删掉
            existing.delete()
            animatedFileCache.remove(path)
        }
        val file = kotlin.runCatching {
            cacheImage(book, src, bookSource)
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrNull()
        val ok = file != null && file.exists() && BookHelp.validateImageFile(file)
        if (ok) {
            // 文件可能刚被替换成动图，清掉旧的类型缓存
            animatedFileCache.remove(path)
            failedAtTime.remove(path)
        }
        Log.d(TAG, "retryLoad $ok: ${src.take(80)} file=${file?.length() ?: -1}")
        ok
    }

    /**
     * 清除缓存
     */
    fun clear() {
        bitmapLruCache.evictAll()
        failedAtTime.clear()
        animatedFileCache.clear()
    }

}
