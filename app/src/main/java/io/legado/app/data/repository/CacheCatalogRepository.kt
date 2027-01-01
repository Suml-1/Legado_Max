package io.legado.app.data.repository

import io.legado.app.domain.gateway.CacheCatalogGateway
import io.legado.app.domain.model.CacheBookInfo
import io.legado.app.domain.model.CacheBookItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** 轻量文件指纹。目录时间不能反映所有嵌套文件的原地改写，另有定期校准。 */
internal data class CacheStamp(
    val directory: Long,
    val manifest: Long = 0,
    val images: Long = 0,
    val media: Long = 0,
    val completed: Long = 0,
)

/** 所有方法都由 [CacheCatalogRepository] 在 IO 上调度。 */
internal interface CacheCatalogSource {
    fun books(type: Int): List<CacheBookInfo>
    fun includeManifests(type: Int, books: List<CacheBookInfo>, force: Boolean): List<CacheBookInfo>
    suspend fun counts(urls: List<String>): Map<String, Int>
    fun stamp(book: CacheBookInfo): CacheStamp
    suspend fun measure(book: CacheBookInfo, totalChapterCount: Int): Pair<Int, Long>
}

/**
 * 进程内每分类一份未过滤的只读列表。每次重进核对书目和文件指纹，而非递归清点全部文件。
 * 书目版本决定是否查真实章数，磁盘指纹决定是否重算占用；阅读进度变化不影响二者。
 * 只在发布时加锁，清理或更新后的快照不能被在途的旧扫描写回。
 */
internal class CacheCatalogRepository(
    private val source: CacheCatalogSource,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::nanoTime,
) : CacheCatalogGateway {
    private data class Entry(
        val item: CacheBookItem,
        val stamp: CacheStamp? = null,
        val checkedAt: Long = 0,
        val rawCount: Int = 0,
    )

    private class Page(val entries: Map<String, Entry>) {
        val items = entries.values.map { it.item }
    }

    private val pages = mutableMapOf<Int, Page>()

    @Synchronized
    override fun snapshot(type: Int): List<CacheBookItem>? = pages[type]?.items

    override fun load(type: Int, force: Boolean): Flow<List<CacheBookItem>> = flow {
        var page = synchronized(this@CacheCatalogRepository) { pages[type] }
        val previous = page?.entries.orEmpty()
        val books = source.books(type)
        // 冷启动不等清单解析、章节聚合和目录遍历。即使加载中途退出，也有可用的首屏。
        var displayed: List<CacheBookItem>? = null
        suspend fun publish(entries: Map<String, Entry>): Boolean {
            currentCoroutineContext().ensureActive()
            val next = Page(entries)
            synchronized(this@CacheCatalogRepository) {
                if (pages[type] !== page) return false
                pages[type] = next
            }
            page = next
            if (displayed != next.items) {
                displayed = next.items
                emit(next.items)
            }
            return true
        }
        if (page == null && books.isNotEmpty()) {
            if (!publish(books.associate { it.bookUrl to Entry(CacheBookItem(it)) })) return@flow
        }
        val catalog = source.includeManifests(type, books, force)
        val time = now()
        val reusable = if (force) emptyMap() else previous.filterValues { it.stamp != null }
        // 原地覆盖文件可能不改变目录时间。每次只额外核对一小批，过期不触发全库重查、
        // 不撤下上次的数字，也不影响按目录版本复用的章节总数。
        val recheck = reusable.values.asSequence()
            .filter { it.item.storageCalculated && time - it.checkedAt >= RECHECK_NS }
            .take(BATCH_SIZE)
            .mapTo(hashSetOf()) { it.item.book.bookUrl }
        val missing = catalog.filterNot { book ->
            val old = reusable[book.bookUrl]?.item?.book
            book.manifestOnly || (old != null && !old.manifestOnly &&
                old.totalChapterNum == book.totalChapterNum && old.latestChapterTime == book.latestChapterTime)
        }.map { it.bookUrl }
        val counts = if (missing.isEmpty()) emptyMap() else source.counts(missing)
        val queryUrls = missing.toHashSet()
        val entries = catalog.associateTo(linkedMapOf()) { book ->
            currentCoroutineContext().ensureActive()
            val key = book.bookUrl
            val prior = reusable[key]
            val total = when {
                book.manifestOnly -> book.totalChapterNum
                key in queryUrls -> counts[key]?.takeIf { it > 0 } ?: book.totalChapterNum
                else -> prior?.item?.totalChapterCount ?: book.totalChapterNum
            }
            val item = CacheBookItem(book, total)
            val stamp = source.stamp(book)
            val entry = if (prior != null && prior.item.storageCalculated && prior.stamp == stamp &&
                prior.item.book.folderName == book.folderName && prior.item.book.type == book.type
            ) {
                prior.copy(item = item.measured(prior.rawCount, prior.item.storageSizeBytes))
            } else {
                Entry(item, stamp)
            }
            key to entry
        }
        if (!publish(entries.toMap())) return@flow
        // 小批并发限制同时打开的目录数；中途切换分类时，已经完成的批次仍可复用。
        val batches = entries.values.filter { !it.item.storageCalculated || it.item.book.bookUrl in recheck }
            .chunked(BATCH_SIZE)
        var lastPublish = time
        batches.forEachIndexed { index, batch ->
            val results = coroutineScope {
                batch.map { entry -> async { measure(entry) } }.awaitAll()
            }
            results.forEach { entries[it.item.book.bookUrl] = it }
            // 大量无缓存的书会很快算完，避免每四行就复制、重组整张列表。
            val finished = now()
            if (index == 0 || index == batches.lastIndex || finished - lastPublish >= PUBLISH_NS) {
                if (!publish(entries.toMap())) return@flow
                lastPublish = finished
            }
        }
    }.flowOn(io)

    override suspend fun refreshBook(type: Int, bookUrl: String): CacheBookItem? = withContext(io) {
        val old = synchronized(this@CacheCatalogRepository) { pages[type]?.entries?.get(bookUrl) }
            ?: return@withContext null
        val fresh = measure(old.copy(stamp = source.stamp(old.item.book)))
        currentCoroutineContext().ensureActive()
        synchronized(this@CacheCatalogRepository) {
            val page = pages[type] ?: return@synchronized null
            if (page.entries[bookUrl] !== old) return@synchronized null
            pages[type] = Page(page.entries + (bookUrl to fresh))
            fresh.item
        }
    }

    @Synchronized
    override fun invalidateBooks(keys: Set<String>?) {
        if (keys == null) {
            pages.clear()
            return
        }
        pages.entries.forEach { page ->
            val entries = page.value.entries
            val keep = entries.filterNot { (url, entry) -> url in keys || entry.item.book.folderName in keys }
            if (keep.size != entries.size) page.setValue(Page(keep))
        }
    }

    private suspend fun measure(entry: Entry): Entry {
        val (count, size) = source.measure(entry.item.book, entry.item.totalChapterCount)
        return Entry(entry.item.measured(count, size), entry.stamp, now(), count)
    }

    private fun CacheBookItem.measured(count: Int, size: Long) = copy(
        cachedCount = count.coerceAtMost(totalChapterCount.takeIf { it > 0 } ?: count),
        storageSizeBytes = size,
        storageCalculated = true,
    )

    private companion object {
        const val BATCH_SIZE = 4
        const val PUBLISH_NS = 100_000_000L
        const val RECHECK_NS = 5L * 60 * 1_000_000_000
    }
}
