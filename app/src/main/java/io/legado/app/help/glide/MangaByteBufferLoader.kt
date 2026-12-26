package io.legado.app.help.glide

import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * 漫画页图片地址模型：与普通 [GlideUrl] 区分开，只有漫画页走 ByteBuffer 加载链路。
 */
data class MangaUrl(val url: String)

/**
 * 漫画图片的 ByteBuffer 加载入口（模型为 [MangaUrl] 的请求专用）。
 *
 * 为什么不能直接走 `GlideUrl -> InputStream`：Glide 的 `RecyclableBufferedInputStream`
 * 用 mark/reset 支撑流式解码，缓冲上限只有 5MB；几十 MB 的大图（如无损 WebP）读超过上限后
 * mark 失效，解码链全部以 `InvalidMarkException` 失败，页面只剩「重新加载」。
 * 改成可随机访问的 ByteBuffer 后走 Glide 默认的 ByteBuffer 解码路径（downsampler / ImageDecoder），
 * 大图与动画 WebP 都能正常解码。
 *
 * 下载、解密、书籍图片缓存及并发去重仍复用 [OkHttpStreamFetcher]，这里只负责把取到的流读成 ByteBuffer。
 */
class MangaByteBufferLoader : ModelLoader<MangaUrl, ByteBuffer> {

    override fun buildLoadData(
        model: MangaUrl,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<ByteBuffer> {
        return ModelLoader.LoadData(
            ObjectKey(model),
            MangaByteBufferFetcher(GlideUrl(model.url), options)
        )
    }

    override fun handles(model: MangaUrl): Boolean = true

    class Factory : ModelLoaderFactory<MangaUrl, ByteBuffer> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<MangaUrl, ByteBuffer> {
            return MangaByteBufferLoader()
        }

        override fun teardown() {
            // 无状态，无需释放
        }
    }
}

class MangaByteBufferFetcher(
    url: GlideUrl,
    options: Options,
) : DataFetcher<ByteBuffer> {

    private val delegate = OkHttpStreamFetcher(url, options)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isCancelled = false

    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in ByteBuffer>) {
        delegate.loadData(priority, object : DataFetcher.DataCallback<InputStream> {
            override fun onDataReady(data: InputStream?) {
                if (data == null) {
                    if (!isCancelled) callback.onLoadFailed(IOException("空图片数据"))
                    return
                }
                scope.launch {
                    try {
                        val bytes = data.use { it.readExactOrAll() }
                        if (!isCancelled) callback.onDataReady(ByteBuffer.wrap(bytes))
                    } catch (e: Exception) {
                        // 只捕获 Exception：不把 OOM 等 Error 包装成普通加载失败吞掉
                        if (!isCancelled) callback.onLoadFailed(e)
                    }
                }
            }

            override fun onLoadFailed(e: Exception) {
                if (!isCancelled) callback.onLoadFailed(e)
            }
        })
    }

    /**
     * 尽量一次分配到位读完整个流：避免经 ByteArrayOutputStream 反复扩容多占一份大图内存
     */
    private fun InputStream.readExactOrAll(): ByteArray {
        val expected = available()
        if (expected <= 0) return readBytes()
        val buffer = ByteArray(expected)
        var offset = 0
        while (offset < expected) {
            val read = read(buffer, offset, expected - offset)
            if (read < 0) break
            offset += read
        }
        return if (offset == expected) buffer else buffer.copyOf(offset)
    }

    override fun cleanup() {
        isCancelled = true
        scope.cancel()
        delegate.cleanup()
    }

    override fun cancel() {
        isCancelled = true
        scope.cancel()
        delegate.cancel()
    }

    override fun getDataClass(): Class<ByteBuffer> = ByteBuffer::class.java

    override fun getDataSource(): DataSource = delegate.getDataSource()
}
