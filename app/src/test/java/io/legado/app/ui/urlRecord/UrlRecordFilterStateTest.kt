package io.legado.app.ui.urlRecord

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlRecordFilterStateTest {
    @Test
    fun `清除搜索标签立即清空输入和查询但保留其他条件`() = runTest {
        val filters = UrlRecordFilterState()
        filters.filterByDomain("example.org")
        filters.setSearchQuery("book")
        filters.state.test {
            assertEquals("book", awaitItem().keyword)
            filters.setSearchQuery("")
            val cleared = awaitItem()
            assertEquals("", cleared.query)
            assertNull(cleared.keyword)
            assertEquals("example.org", cleared.domain)
            assertTrue(cleared.isActive)
        }
    }

    @Test
    fun `全部清除一次重置输入和所有筛选`() = runTest {
        val filters = UrlRecordFilterState()
        filters.filterByStatus(false)
        filters.filterByMethod("GET")
        filters.filterBySourceName("Source")
        filters.filterByDomain("example.org")
        filters.setSearchQuery("first")
        filters.setSearchQuery("last")
        filters.state.test {
            assertEquals("last", awaitItem().query)
            filters.clearAllFilters()
            val cleared = awaitItem()
            assertEquals("", cleared.query)
            assertNull(cleared.keyword)
            assertFalse(cleared.isActive)
            filters.setSearchQuery("  ")
            val blank = awaitItem()
            assertEquals("  ", blank.query)
            assertNull(blank.keyword)
            assertFalse(blank.isActive)
        }
    }
}
