package io.legado.app.data.repository

import app.cash.turbine.test
import io.legado.app.constant.BookType
import io.legado.app.domain.model.CacheBookInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 复用的判据是没有再查章节、没有递归扫盘，而不仅是最后显示的数字相同。 */
@OptIn(ExperimentalCoroutinesApi::class)
class CacheCatalogRepositoryTest {
    private val source = FakeSource()
    private val dispatcher = StandardTestDispatcher()
    private val repository = CacheCatalogRepository(source, dispatcher)
    private val type = BookType.text

    @Test
    fun `冷启动先给书名_重进和切回分类复用未过滤的快照`() = runTest(dispatcher) {
        repository.load(type).test {
            val first = awaitItem()
            assertEquals(listOf("a", "b"), first.map { it.book.bookUrl })
            assertTrue(first.none { it.storageCalculated })
            assertEquals(listOf(2, 2), awaitItem().map { it.cachedCount })
            awaitComplete()
        }
        repository.load(BookType.video).toList()
        assertEquals(2, repository.snapshot(type)?.size)
        assertTrue(repository.snapshot(BookType.video)!!.isEmpty())
        repository.load(type).toList()
        assertEquals(listOf("a", "b"), source.scanned.sorted())
        assertEquals(listOf("a", "b"), source.counted.sorted())
    }

    @Test
    fun `磁盘改动只补扫描该书_章节目录变化只重查该书_刷新绕过复用`() = runTest(dispatcher) {
        repository.load(type).toList()
        source.scanned.clear()
        source.counted.clear()
        source.modified["b"] = 2
        source.books = source.books.map { if (it.bookUrl == "a") it.copy(totalChapterNum = 5) else it }
        repository.load(type).toList()
        assertEquals(listOf("b"), source.scanned)
        assertEquals(listOf("a"), source.counted)
        assertEquals(5, repository.snapshot(type)!!.first().totalChapterCount)
        source.scanned.clear()
        source.counted.clear()
        repository.load(type, force = true).toList()
        assertEquals(listOf("a", "b"), source.scanned.sorted())
        assertEquals(listOf("a", "b"), source.counted.sorted())
    }

    @Test
    fun `只剩清单的书不查章节表_清理后不会复活_其余书不重扫`() = runTest(dispatcher) {
        source.orphans = listOf(CacheBookInfo("lost", "遗留", type = type, totalChapterNum = 8, manifestOnly = true))
        repository.load(type).toList()
        assertEquals(3, repository.snapshot(type)?.size)
        assertEquals(listOf("a", "b"), source.counted.sorted())
        source.scanned.clear()
        source.orphans = emptyList()
        repository.invalidate("lost")
        repository.load(type).toList()
        assertEquals(2, repository.snapshot(type)?.size)
        assertTrue(source.scanned.isEmpty())
        repository.invalidate(null)
        assertNull(repository.snapshot(type))
    }

    @Test
    fun `下载刷新只更新目标书且下次进入可复用`() = runTest(dispatcher) {
        repository.load(type).toList()
        source.scanned.clear()
        source.cached = 3
        repository.refreshBook(type, "b")
        repository.load(type).toList()
        assertEquals(listOf("b"), source.scanned)
        assertEquals(listOf(2, 3), repository.snapshot(type)!!.map { it.cachedCount })
    }

    @Test
    fun `清理期间旧批次不能复活已删除行或再发旧列表`() = runTest(dispatcher) {
        source.onMeasure = { repository.invalidate("a") }
        repository.load(type).test {
            assertEquals(2, awaitItem().size)
            awaitComplete()
        }
        assertEquals(listOf("b"), repository.snapshot(type)!!.map { it.book.bookUrl })
        source.onMeasure = {}
        source.scanned.clear()
        repository.load(type).toList()
        assertEquals(listOf("a", "b"), source.scanned.sorted())
    }

    @Test
    fun `短时间只读书不重算_长时间后核对原地修改的文件`() = runTest(dispatcher) {
        var time = 0L
        val repo = CacheCatalogRepository(source, dispatcher) { time }
        repo.load(type).toList()
        source.scanned.clear()
        source.books = source.books.map { it.copy(durChapterTime = 45) }
        repo.load(type).toList()
        assertTrue(source.scanned.isEmpty())
        time += 301_000_000_000L
        source.cached = 1
        source.counted.clear()
        repo.load(type).toList()
        assertTrue(source.counted.isEmpty())
        assertEquals(listOf(1, 1), repo.snapshot(type)!!.map { it.cachedCount })
    }

    @Test
    fun `媒体找回按去卷后的真实章数而非书目总数`() = runTest(dispatcher) {
        source.books = listOf(CacheBookInfo("v", "视频", type = BookType.video, totalChapterNum = 2))
        source.realCount = 1
        repository.load(BookType.video).toList()
        assertEquals(1, source.measuredTotal)
    }

    private class FakeSource : CacheCatalogSource {
        var onMeasure: () -> Unit = {}
        var books = listOf("a", "b").map { CacheBookInfo(it, it, type = BookType.text, totalChapterNum = 4) }
        var orphans = emptyList<CacheBookInfo>()
        val modified = mutableMapOf<String, Long>()
        val counted = mutableListOf<String>()
        val scanned = mutableListOf<String>()
        var cached = 2
        var realCount: Int? = null
        var measuredTotal = 0

        override fun books(type: Int) = books.filter { it.type == type }
        override fun includeManifests(type: Int, books: List<CacheBookInfo>, force: Boolean) = books + orphans
        override suspend fun counts(urls: List<String>): Map<String, Int> {
            counted += urls
            return books.filter { it.bookUrl in urls }.associate { it.bookUrl to (realCount ?: it.totalChapterNum) }
        }
        override fun stamp(book: CacheBookInfo) = CacheStamp(modified[book.bookUrl] ?: 1L)
        override suspend fun measure(book: CacheBookInfo, totalChapterCount: Int): Pair<Int, Long> {
            measuredTotal = totalChapterCount
            scanned += book.bookUrl
            onMeasure()
            return cached to 100L
        }
    }
}
