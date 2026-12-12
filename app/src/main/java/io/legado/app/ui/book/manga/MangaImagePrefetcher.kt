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
import kotlinx.coroutines.isActive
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
 * 用队列而不是「每次滚动取消重来」：滚动按帧回调，反复取消会把已经下到大半的请求全部丢掉。
 */
class MangaImagePrefetcher(
    private val scope: CoroutineScope,
    private val concurrency: Int = 2,
) {

    private val semaphore = Semaphore(concurrency)
    private val pending = LinkedHashSet<String>()
    private val lock = Any()
    private var worker: Job? = null

    /**
     * 预取给定位置区间内的图片，位置顺序即优先级（越靠前越先下）。
     *
     * 已在队列里的页不会重复入队；已落盘的页在出队时跳过。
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
        synchronized(lock) {
            urls.forEach { url ->
                if (pending.size < MAX_PENDING) {
                    pending.add(url)
                }
            }
        }
        restartWorkerIfNeeded()
    }

    /** 停止预取（退出阅读页、切书、改配置时调用） */
    fun clear() {
        worker?.cancel()
        worker = null
        synchronized(lock) { pending.clear() }
    }

    private fun restartWorkerIfNeeded() {
        val current = worker
        if (current != null && current.isActive) {
            return
        }
        worker = scope.launch(IO) { drain() }
    }

    private suspend fun drain() {
        val book = ReadManga.book ?: return
        val source = ReadManga.bookSource
        seedRatios(book)
        while (true) {
            val url = synchronized(lock) { pending.firstOrNull()?.also { pending.remove(it) } }
                ?: return
            if (BookHelp.getImage(book, url).length() > 0) {
                continue
            }
            semaphore.withPermit { download(book, url, source) }
        }
    }

    /**
     * 已缓存但还没显示过的页面：从文件头读宽高，先把比例记下来。
     *
     * 这样下一页绑定（甚至是下次进入本书）时就能直接占好高度，不会等图片解码后才撑开。
     */
    private fun seedRatios(book: Book) {
        val urls = synchronized(lock) { pending.toList() }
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

    private suspend fun download(book: Book, url: String, source: BookSource?) {
        try {
            ImageProvider.cacheImage(book, url, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }

    companion object {
        /** 待预取队列上限，防止一路滑到底把整章都排进来 */
        private const val MAX_PENDING = 24
    }
}
