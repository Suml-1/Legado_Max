package io.legado.app.data.repository

import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.SmartTag
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BookTagRepository] 单元测试：纯 JVM（mockk DAO + 假 [BookTagConfig]，无 Robolectric）。
 *
 * 这里钉死的是"与标签管理页一致"的语义：改名全局、删除按分组、排序保留未列出项、
 * `mode=replace/clear` 的归一化、写书籍标签要注册进所属用户分组配置。
 */
class BookTagRepositoryTest {

    private val bookDao = mockk<BookDao>()
    private val bookGroupDao = mockk<BookGroupDao>()

    /** 直通事务：纯 JVM 测试不能依赖 Room/appDb；必须显式调用 it()，否则块体不会执行 */
    private val inlineTransaction: suspend (suspend () -> Unit) -> Unit = { it() }

    private fun info(url: String, customTag: String?, group: Long = 0L) = BookTagInfo(
        bookUrl = url,
        name = "name-$url",
        author = "author",
        customTag = customTag,
        type = BookType.text,
        group = group,
        origin = "",
        totalChapterNum = 10,
        durChapterIndex = 0,
        durChapterPos = 0,
        lastCheckCount = 0,
        canUpdate = true,
    )

    private fun book(url: String, customTag: String?, group: Long = 0L) = Book(
        bookUrl = url,
        name = "name-$url",
        author = "author",
        customTag = customTag,
        group = group,
    )

    private fun groups(vararg ids: Long) = ids.mapIndexed { index, id ->
        BookGroup(groupId = id, groupName = "g$id", order = index)
    }

    @Test
    fun `renameTag updates every book and every group configuration`() = runTest {
        every { bookDao.allTagInfos } returns listOf(
            info("u1", "玄幻,都市", group = 1L),
            info("u2", "玄幻", group = 2L),
            info("u3", "都市"),
        )
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        val config = FakeBookTagConfig(
            groupTags = mapOf(1L to listOf("玄幻", "都市"), 2L to listOf("玄幻")),
            hiddenTags = mapOf(2L to setOf("玄幻")),
        )
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val result = repository.renameTag("玄幻", "仙侠")

        assertEquals(2, result.booksUpdated)
        // group 1 的配置、group 2 的配置与隐藏集合都受影响，去重后是 2 个分组
        assertEquals(2, result.groupsUpdated)
        verify(exactly = 1) { bookDao.updateCustomTag("u1", "仙侠,都市") }
        verify(exactly = 1) { bookDao.updateCustomTag("u2", "仙侠") }
        verify(exactly = 0) { bookDao.updateCustomTag("u3", any()) }
        assertEquals(listOf("仙侠", "都市"), config.groupTags[1L])
        assertEquals(listOf("仙侠"), config.groupTags[2L])
        assertEquals(setOf("仙侠"), config.hiddenTags[2L])
    }

    @Test
    fun `renameTag is case insensitive and keeps a single copy`() = runTest {
        every { bookDao.allTagInfos } returns listOf(info("u1", "Tag,other"))
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        val repository = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(), inlineTransaction)

        val result = repository.renameTag("tag", "TAG")

        // 改名后与已有标签同名，去重只留一个（保留首次出现的写法）
        assertEquals(1, result.booksUpdated)
        verify { bookDao.updateCustomTag("u1", "TAG,other") }
    }

    @Test
    fun `deleteTag only touches the requested group`() = runTest {
        every { bookGroupDao.all } returns groups(BookGroup.IdAll, 1L, 2L)
        every { bookDao.allTagInfos } returns listOf(
            info("u1", "A,B", group = 1L),
            info("u2", "A", group = 2L),
        )
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        val config = FakeBookTagConfig(
            groupTags = mapOf(1L to listOf("A", "B"), 2L to listOf("A")),
            hiddenTags = mapOf(2L to setOf("A")),
        )
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val result = repository.deleteTag("A", 1L)

        assertEquals(1, result.booksUpdated)
        verify(exactly = 1) { bookDao.updateCustomTag("u1", "B") }
        verify(exactly = 0) { bookDao.updateCustomTag("u2", any()) }
        assertEquals(listOf("B"), config.groupTags[1L])
        assertEquals(listOf("A"), config.groupTags[2L])
        // 其他分组的隐藏集合不能被动到
        assertEquals(setOf("A"), config.hiddenTags[2L])
    }

    @Test
    fun `deleteTag with group minus one clears every group`() = runTest {
        every { bookGroupDao.all } returns groups(BookGroup.IdAll, 1L, 2L)
        every { bookDao.allTagInfos } returns listOf(
            info("u1", "A,B", group = 1L),
            info("u2", "A", group = 2L),
        )
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        val config = FakeBookTagConfig(
            groupTags = mapOf(1L to listOf("A", "B"), 2L to listOf("A")),
        )
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val result = repository.deleteTag("A", BookGroup.IdAll)

        assertEquals(2, result.booksUpdated)
        verify { bookDao.updateCustomTag("u1", "B") }
        verify { bookDao.updateCustomTag("u2", null) }
        assertTrue(config.groupTags[1L].orEmpty().none { it == "A" })
        assertTrue(config.groupTags[2L].orEmpty().isEmpty())
    }

    @Test
    fun `reorderTags keeps unlisted tags at the end`() = runTest {
        every { bookGroupDao.all } returns groups(1L)
        val config = FakeBookTagConfig(groupTags = mapOf(1L to listOf("a", "b", "c")))
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val finalOrder = repository.reorderTags(1L, listOf("c", "a"))

        assertEquals(listOf("c", "a", "b"), finalOrder)
        assertEquals(listOf("c", "a", "b"), config.groupTags[1L])
    }

    @Test
    fun `updateBookTags replace normalizes and registers into user groups`() = runTest {
        every { bookDao.getBook("u1") } returns book("u1", "旧", group = 1L)
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        every { bookGroupDao.all } returns groups(1L, 2L)
        val config = FakeBookTagConfig()
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val result = repository.updateBookTags("u1", BookTagRepository.MODE_REPLACE, listOf(" 新 ", "新"))

        assertEquals(listOf("旧"), result.before)
        assertEquals(listOf("新"), result.after)
        verify { bookDao.updateCustomTag("u1", "新") }
        // 书籍只属于 group 1，所以只注册进 group 1
        assertEquals(listOf("新"), config.groupTags[1L])
        assertNull(config.groupTags[2L])
    }

    @Test
    fun `updateBookTags clear removes the custom tag`() = runTest {
        every { bookDao.getBook("u1") } returns book("u1", "A,B", group = 1L)
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        every { bookGroupDao.all } returns groups(1L)
        val repository = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(), inlineTransaction)

        val result = repository.updateBookTags("u1", BookTagRepository.MODE_CLEAR)

        assertEquals(emptyList<String>(), result.after)
        assertTrue(result.changed)
        verify { bookDao.updateCustomTag("u1", null) }
    }

    @Test
    fun `updateBookTags add merges into the existing tags`() = runTest {
        every { bookDao.getBook("u1") } returns book("u1", "A", group = 0L)
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        every { bookGroupDao.all } returns groups(1L)
        val config = FakeBookTagConfig()
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        val result = repository.updateBookTags("u1", BookTagRepository.MODE_ADD, listOf("B"))

        assertEquals(listOf("A", "B"), result.after)
        verify { bookDao.updateCustomTag("u1", "A,B") }
        // 书籍不在任何用户分组时不写分组配置
        assertTrue(config.groupTags.isEmpty())
    }

    @Test
    fun `assignTag reports updated and skipped`() = runTest {
        every { bookDao.allTagInfos } returns listOf(info("u1", "A"), info("u2", null))
        every { bookDao.updateCustomTag(any(), any()) } just Runs
        val repository = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(), inlineTransaction)

        val result = repository.assignTag("A", listOf("u1", "u2", "missing"), selected = true)

        assertEquals(1, result.updated)   // u2 真的写入了
        assertEquals(2, result.skipped)   // u1 已有标签、missing 不存在
        verify { bookDao.updateCustomTag("u2", "A") }
        verify(exactly = 0) { bookDao.updateCustomTag("u1", any()) }
    }

    @Test
    fun `reads do not prune orphan group configuration`() = runTest {
        every { bookGroupDao.all } returns groups(BookGroup.IdAll, 1L)
        every { bookDao.allTagInfos } returns listOf(info("u1", "A"))
        val config = FakeBookTagConfig(groupTags = mapOf(999L to listOf("孤儿")))
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        repository.listGroupTags()

        // 读工具不得写回：孤儿分组只在 stats 里报告
        assertEquals(mapOf(999L to listOf("孤儿")), config.groupTags)
        assertEquals(listOf(999L), repository.tagStats().orphanGroups)
    }

    @Test
    fun `setTagVisible maintains the hidden set`() = runTest {
        every { bookGroupDao.all } returns groups(1L)
        val config = FakeBookTagConfig()
        val repository = BookTagRepository(bookDao, bookGroupDao, config, inlineTransaction)

        repository.setTagVisible(1L, "A", false)
        assertEquals(setOf("A"), config.hiddenTags[1L])

        repository.setTagVisible(1L, "a", true)
        assertNull(config.hiddenTags[1L])
    }

    @Test
    fun `invalid group id is rejected`() = runTest {
        every { bookGroupDao.all } returns groups(1L)
        val repository = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(), inlineTransaction)

        val error = runCatching { repository.createTags(999L, listOf("A")) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("does not exist"))
    }

    /** 只做内存读写的 [BookTagConfig]，行为对齐 AppConfig 的"空值不落盘"。 */
    private class FakeBookTagConfig(
        override var groupTags: Map<Long, List<String>> = emptyMap(),
        override var hiddenTags: Map<Long, Set<String>> = emptyMap(),
        override var smartTagsEnabled: Boolean = true,
        private var disabledRules: Set<String> = emptySet(),
        override val tagBarEnabled: Boolean = false,
    ) : BookTagConfig {

        override val disabledSmartRuleIds: Set<String>
            get() = disabledRules

        override fun smartRules(): List<SmartTag.ResolvedRule> = SmartTag.rules.map {
            SmartTag.ResolvedRule(id = it.id, name = it.id, description = it.id, match = it.match)
        }

        override fun setSmartRuleEnabled(ruleId: String, enabled: Boolean) {
            disabledRules = if (enabled) disabledRules - ruleId else disabledRules + ruleId
        }
    }
}
