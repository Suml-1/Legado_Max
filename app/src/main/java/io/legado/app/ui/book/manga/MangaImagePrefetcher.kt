package io.legado.app.ui.book.manga

import android.graphics.BitmapFactory
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadManga
import io.legado.app.ui.book.manga.entities.MangaPage
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 漫画图片预取器。
 *
 * 取代 Glide 的 RecyclerViewPreloader：那条路把图写进 Glide 磁盘缓存，
 * 而页面显示读的是书籍图片缓存文件，两边互不命中，预取等于白下。
 * 这里直接走 [ImageProvider.cacheImage]，与阅读页读到的是同一份数据。
 *
 * 只做「往后多下几页」这一件事：真正的显示优先级仍由 RecyclerView 的绑定顺序决定。
 */
class MangaImagePrefetcher(
    private val scope: CoroutineScope,
    private val concurrency: Int = 2,
) {

    private val semaphore = Semaphore(concurrency)
    private var job: Job? = null
    private var lastUrls: List<String> = emptyList()

    /**
     * 预取给定位置区间内的图片，位置顺序即优先级（越靠前越先下）。
     *
     * 已在缓存里的页会跳过；目标集合没变化时不重复发起。
     */
    fun prefetch(items: List<Any>, positions: IntProgression) {
        val book = ReadManga.book ?: return
        if (book.isLocal) return
        val urls = positions.mapNotNull { pos ->
            (items.getOrNull(pos) as? MangaPage)?.mImageUrl
        }
        if (urls.isEmpty()) {
            return
        }
        val missing = urls.filter { BookHelp.getImage(book, it).length() <= 0 }
        if (missing.isEmpty() && urls == lastUrls) {
            return
        }
        lastUrls = urls
        job?.cancel()
        job = scope.launch(IO) {
            seedRatios(book, urls)
            if (missing.isEmpty()) {
                return@launch
            }
            val source = ReadManga.bookSource
            missing.map { url ->
                async { semaphore.withPermit { download(book, url, source) } }
            }.awaitAll()
        }
    }

    /**
     * 已缓存但还没显示过的页面：从文件头读宽高，先把比例记下来。
     *
     * 这样下一页绑定（甚至是下次进入本书）时就能直接占好高度，不会等图片解码后才撑开。
     */
    private fun seedRatios(book: Book, urls: List<String>) {
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        urls.forEach { url ->
            if (MangaRatios.get(url) != null) return@forEach
            val file = BookHelp.getImage(book, url)
            if (file.length() <= 0) return@forEach
            options.outWidth = 0
            options.outHeight = 0
            BitmapFactory.decodeFile(file.absolutePath, options)
            MangaRatios.put(url, book.bookUrl, options.outWidth, options.outHeight)
        }
    }

    /** 停止预取（退出阅读页、切书、改配置时调用） */
    fun clear() {
        job?.cancel()
        job = null
        lastUrls = emptyList()
    }

    private suspend fun download(book: Book, url: String, source: BookSource?) {
        try {
            ImageProvider.cacheImage(book, url, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }
}
