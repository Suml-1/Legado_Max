package io.legado.app.help.glide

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
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.addHeaders
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.okHttpClientManga
import io.legado.app.help.source.SourceHelp
import io.legado.app.model.ReadManga
import io.legado.app.model.analyzeRule.AnalyzeUrl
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

        /**
         * 同一缓存文件的进行中下载。
         *
         * 预加载与页面显示可能同时请求同一张图（绑定瞬间那几页），后到的请求在文件落盘后直接读本地，
         * 否则同一张图会被下载两次——这正是「预加载形同虚设」之外的另一半浪费。
         */
        private val cacheDownloads = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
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
                val ready = readBookCache()
                if (ready != null) {
                    deliverBookCache(ready)
                } else if (!isCancelled) {
                    startNetworkRequest()
                }
            }
            return
        }
        startNetworkRequest()
    }

    /** 把书籍缓存文件作为数据源交给 Glide */
    private fun deliverBookCache(input: InputStream) {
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
        val mine = CompletableDeferred<Unit>()
        val other = cacheDownloads.putIfAbsent(path, mine)
        if (other == null) {
            ownsDownload = true
            return null
        }
        return other
    }

    /** 走网络取图（原始的 OkHttp 流程） */
    private fun startNetworkRequest() {
        val callback = callback ?: return
        if (failUrl.contains(url.toStringUrl())) {
            callback.onLoadFailed(NoStackTraceException("跳过加载失败的图片"))
            return
        }
        val loadOnlyWifi = options.get(OkHttpModelLoader.loadOnlyWifiOption) ?: false
        if (loadOnlyWifi && !appCtx.isWifiConnect) {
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
        cacheDownloads.remove(path)?.complete(Unit)
    }

    /**
     * 把下载（含解密）后的字节写入书籍图片缓存。
     *
     * 先写 .tmp 再改名：图片缓存同时被文本模式与离线缓存服务写入，
     * 直接覆盖会出现「读到写了一半的图片」。
     */
    private fun writeBookCache(bytes: ByteArray) {
        val path = cachePath ?: return
        runCatching {
            val target = File(path)
            if (target.length() > 0) return
            target.parentFile?.mkdirs()
            val temp = File("$path.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }.onFailure { it.printOnDebug() }
        finishDownload()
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
                if (bytes != null) {
                    writeBookCache(bytes)
                } else {
                    finishDownload()
                }
                onStreamReady(bytes?.inputStream())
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
