package io.legado.app.ui.main.homepage

import io.legado.app.data.entities.rule.ExploreKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class DiscoveryCategoriesTest {
    @Test
    fun `无分类和纯空白结果结束加载但保留有网址的默认订阅项`() = runTest {
        assertEquals(DiscoveryCategories.Empty, loadDiscoveryCategories { emptyList() })
        assertEquals(DiscoveryCategories.Empty, loadDiscoveryCategories { listOf(ExploreKind(" ")) })
        val fallback = listOf(ExploreKind("", "https://example.org"))
        assertEquals(DiscoveryCategories.Ready(fallback), loadDiscoveryCategories { fallback })
    }

    @Test
    fun `缺少来源或解析错误不是空分类且重试可恢复`() = runTest {
        assertEquals(DiscoveryCategories.Failed, loadDiscoveryCategories { null })
        val error = ExploreKind("ERROR:script failed", "stack trace")
        assertEquals(DiscoveryCategories.Failed, loadDiscoveryCategories { listOf(error) })
        val failure = IllegalStateException("source unavailable")
        var logged: Exception? = null
        var calls = 0
        val kinds = listOf(ExploreKind("New", "new"))
        suspend fun request() = loadDiscoveryCategories(onFailure = { logged = it }) {
            if (calls++ == 0) throw failure
            kinds
        }
        assertEquals(DiscoveryCategories.Failed, request())
        assertSame(failure, logged)
        assertEquals(DiscoveryCategories.Ready(kinds), request())
    }

    @Test
    fun `切换来源时传播取消而不是显示失败`() = runTest {
        val cancellation = CancellationException("switched source")
        try {
            loadDiscoveryCategories { throw cancellation }
            fail("Cancellation must propagate")
        } catch (e: CancellationException) {
            assertSame(cancellation, e)
        }
    }
}
