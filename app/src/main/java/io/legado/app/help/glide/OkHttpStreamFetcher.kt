package io.legado.app.help.glide

import android.graphics.BitmapFactory
import android.os.Build
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.HttpException
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.util.ContentLengthInputStream
import com.script.rhino.runScriptWithContext
import io.legado.app.data.entities.BaseSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.okHttpClientManga
import io.legado.app.help.source.SourceHelp
import io.legado.app.model.ReadManga
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ImageFormatDetector
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.isWifiConnect
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

class OkHttpStreamFetcher(
    private val url: GlideUrl,
    private val options: Options,
) : DataFetcher<InputStream>,
    okhttp3.Callback {
    private var stream: InputStream? = null
    private var responseBody: ResponseBody? = null
    private var callback: DataFetcher.DataCallback<in InputStream>? = null
    private var source: BaseSource? = null
    private val manga = options.get(OkHttpModelLoader.mangaOption) == true
    private val coroutineContext = SupervisorJob()
    private val coroutineScope = CoroutineScope(coroutineContext)
    private lateinit var analyzedUrl: GlideUrl

    /** 漫画图片在书籍缓存目录里的落盘路径，null 表示不参与文件缓存 */
    private val cachePath: String? =
        if (manga) options.get(OkHttpModelLoader.mangaImageCacheOption) else null

    /** 本次数据来自书籍缓存文件（而非网络） */
    private var fromBookCache = false

    /** 本请求是否登记为这张图的下载方（决定失败/完成时谁负责唤醒等待者） */
    private var ownsDownload = false

    /** Glide 已取消本次加载 */
    @Volatile
    private var isCancelled = false

    @Volatile
    private var call: Call? = null

    companion object {
        /**
         * 明确失败过的图片地址：命中即跳过，避免反复请求必然失败的图片。
         *
         * 必须线程安全：Glide 在多个工作线程上并发跑请求，非线程安全的 HashSet 并发写入
         * 可能把桶链写坏，之后的 contains 会一直循环（加载线程被卡死、图片再也加载不出来）。
         */
        private val failUrl: MutableSet<String> =
            Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

        /** 单张图片下载的最长等待时间：等同一文件的下载落盘 */
        private const val WAIT_DOWNLOAD_MS = 10_000L
    }

    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
        this.callback = callback
        // 书籍图片缓存命中就直接读本地：预加载写下的同一份文件，页面显示时不再重复下载
        val cached = readBookCache()
        if (cached != null) {
            deliverBookCache(cached)
            return
        }
        // 同一张图已有别的请求在下载：等它落盘。用异步等待，不占住 Glide 的取数线程
        val other = registerOrAwaitDownload()
        if (other != null) {
            Coroutine.async(coroutineScope, executeContext = IO) {
                withTimeoutOrNull(WAIT_DOWNLOAD_MS) { other.await() }
                readBookCache()?.let {
                    deliverBookCache(it)
                    return@async
                }
                if (isCancelled) return@async
                // 醒来后必须重新登记：owner 可能已被取消，直接下会让所有等待者一起发请求
                val retry = registerOrAwaitDownload()
                if (retry != null) {
                    withTimeoutOrNull(WAIT_DOWNLOAD_MS) { retry.await() }
                    readBookCache()?.let {
                        deliverBookCache(it)
                        return@async
                    }
                }
                if (!isCancelled) {
                    startNetworkRequest()
                }
            }
            return
        }
        startNetworkRequest()
    }

    /** 把书籍缓存文件作为数据源交给 Glide */
    private fun deliverBookCache(input: InputStream) {
        if (isCancelled) {
            runCatching { input.close() }
            return
        }
        fromBookCache = true
        stream = input
        callback?.onDataReady(input)
    }

    /**
     * 登记自己为这张图的下载方；已有别人在下载则返回它的完成信号。
     *
     * 返回 null 表示由本请求负责下载。
     */
    private fun registerOrAwaitDownload(): CompletableDeferred<Unit>? {
        val path = cachePath ?: return null
        val other = BookHelp.registerImageDownload(File(path))
        if (other == null) {
            ownsDownload = true
        }
        return other
    }

    /** 走网络取图（原始的 OkHttp 流程） */
    private fun startNetworkRequest() {
        val callback = callback ?: return
        if (failUrl.contains(url.toStringUrl())) {
            finishDownload()
            callback.onLoadFailed(NoStackTraceException("跳过加载失败的图片"))
            return
        }
        val loadOnlyWifi = options.get(OkHttpModelLoader.loadOnlyWifiOption) ?: false
        if (loadOnlyWifi && !appCtx.isWifiConnect) {
            finishDownload()
            callback.onLoadFailed(NoStackTraceException("只在wifi加载图片"))
            return
        }

        options.get(OkHttpModelLoader.sourceOriginOption)?.let { sourceUrl ->
            source = SourceHelp.getSource(sourceUrl)
        }

        analyzedUrl = AnalyzeUrl(
            url.toString(),
            source = source,
            coroutineContext = coroutineContext,
        ).getGlideUrl()

        val requestBuilder = Request.Builder().url(analyzedUrl.toStringUrl())
        requestBuilder.addHeaders(analyzedUrl.headers)
        val request: Request = requestBuilder.build()
        call = if (manga) {
            okHttpClientManga.newCall(request)
        } else {
            okHttpClient.newCall(request)
        }
        call?.enqueue(this)
    }

    override fun cleanup() {
        isCancelled = true
        kotlin.runCatching {
            stream?.close()
        }
        responseBody?.close()
        coroutineContext.cancel()
        finishDownload()
        callback = null
    }

    override fun cancel() {
        isCancelled = true
        call?.cancel()
        coroutineContext.cancel()
        finishDownload()
    }

    override fun getDataClass(): Class<InputStream> = InputStream::class.java

    override fun getDataSource(): DataSource = if (fromBookCache) DataSource.LOCAL else DataSource.REMOTE

    /** 读书籍图片缓存；没有就不返回，让请求继续走网络 */
    private fun readBookCache(): InputStream? {
        val path = cachePath ?: return null
        val file = File(path)
        if (file.length() <= 0) return null
        return runCatching { file.inputStream() }.onFailure { it.printOnDebug() }.getOrNull()
    }

    /** 下载结束（成功或失败）时唤醒等待同一图片的请求 */
    private fun finishDownload() {
        val path = cachePath ?: return
        if (!ownsDownload) return
        ownsDownload = false
        BookHelp.finishImageDownload(File(path))
    }

    /** 把下载（含解密）后的字节原子写入书籍图片缓存（与文本模式、离线缓存共用同一入口） */
    private fun writeBookCache(bytes: ByteArray) {
        val path = cachePath ?: return
        runCatching {
            BookHelp.writeImageFile(File(path), bytes)
        }.onFailure { it.printOnDebug() }
        finishDownload()
    }

    /**
     * 判断字节是否真的是图片。
     *
     * 不能用 [ImageUtils.isImageBytes]：它把 `<?xml` 开头也当成图片，而 CDN/OSS 的错误页正是这个开头；
     * 错误页一旦落进共享缓存，页面会永久显示坏图。
     */
    private fun isImageBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth > 0 && options.outHeight > 0) return true
        // 动画 WebP：平台 BitmapFactory 读不出尺寸，API 28+（ImageDecoder）才能播放才放行；
        // 低版本解不了，当坏图处理不落无效缓存
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            ImageFormatDetector.isAnimatedWebp(bytes)
        ) return true
        // BitmapFactory 解不出的 svg，按文本头判断
        val head = String(bytes, 0, minOf(bytes.size, 256), Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return head.startsWith("<svg", ignoreCase = true)
    }

    override fun onFailure(call: Call, e: IOException) {
        finishDownload()
        callback?.onLoadFailed(e)
    }

    override fun onResponse(call: Call, response: Response) {
        responseBody = response.body
        if (!response.isSuccessful) {
            if (!manga) {
                failUrl.add(url.toStringUrl())
            }
            finishDownload()
            callback?.onLoadFailed(HttpException(response.message, response.code))
            return
        }
        // 漫画图片要落到书籍缓存文件，必须先整段读出（解密规则本来也要求整段读）
        if (manga && cachePath != null) {
            Coroutine.async(coroutineScope, executeContext = IO) {
                val bytes = runCatching {
                    val raw = responseBody!!.bytes()
                    runScriptWithContext(coroutineContext) {
                        ImageUtils.decode(
                            url.toString(),
                            raw,
                            isCover = false,
                            source,
                            ReadManga.book,
                        )
                    }
                }.onFailure {
                    it.printOnDebug()
                }.getOrNull()
                // 只有确实是图片才落盘：错误页 / 拦截页写进共享缓存会变成永久坏图
                val valid = bytes != null && isImageBytes(bytes)
                if (valid) {
                    writeBookCache(bytes!!)
                } else {
                    finishDownload()
                }
                onStreamReady(if (valid) bytes!!.inputStream() else null)
            }
            return
        }
        if (ImageUtils.skipDecode(source, !manga)) {
            onStreamReady(responseBody!!.byteStream())
            return
        }
        Coroutine.async(coroutineScope, executeContext = IO) {
            // 读流/解密必须保证回调 Glide：协程块里抛出的异常会被 Coroutine 记录后吞掉，
            // 不回调的话 Glide 的请求会永远停在 pending（表现为封面上一直显示占位图，
            // 而同一张图在新发起的请求里是正常的）
            val decodeResult = runCatching {
                runScriptWithContext(coroutineContext) {
                    if (manga) {
                        ImageUtils.decode(
                            url.toString(),
                            responseBody!!.bytes(),
                            isCover = false,
                            source,
                            ReadManga.book,
                        )?.inputStream()
                    } else {
                        ImageUtils.decode(
                            analyzedUrl.toStringUrl(),
                            responseBody!!.byteStream(),
                            isCover = true,
                            source,
                        )
                    }
                }
            }.onFailure {
                it.printOnDebug()
            }.getOrNull()
            onStreamReady(decodeResult)
        }
    }

    private fun onStreamReady(inputStream: InputStream?) {
        if (inputStream == null) {
            if (!manga) {
                failUrl.add(url.toStringUrl())
            }
            callback?.onLoadFailed(NoStackTraceException("封面二次解密失败"))
        } else {
            val contentLength: Long =
                if (inputStream is ByteArrayInputStream) {
                    inputStream.available().toLong()
                } else {
                    responseBody!!.contentLength()
                }
            stream = ContentLengthInputStream.obtain(inputStream, contentLength)
            callback?.onDataReady(stream)
        }
    }
}
