package io.legado.app.web.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.repository.BookTagConfig
import io.legado.app.data.repository.BookTagRepository
import io.legado.app.help.book.SmartTag
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BookshelfTagMcpTools] 单元测试：工具清单、参数校验与返回结构。
 *
 * 用 4 参重载注入 mockk DAO 与书籍定位器，避免默认实现触摸 `appDb`/`appCtx`
 * （本仓库测试没有 Robolectric）。
 */
class BookshelfTagMcpToolsTest {

    /** 直通事务：纯 JVM 测试不依赖 Room/appDb */
    private val inlineTransaction: suspend (suspend () -> Unit) -> Unit = { it() }

    private val bookDao = mockk<BookDao>()
    private val bookGroupDao = mockk<BookGroupDao>()

    private val expectedTools = setOf(
        "bookshelf_tag_list",
        "bookshelf_tag_stats_get",
        "bookshelf_tag_get",
        "bookshelf_book_tags_get",
        "bookshelf_smart_tag_list",
        "bookshelf_book_tags_update",
        "bookshelf_tag_assign",
        "bookshelf_tag_create",
        "bookshelf_tag_rename",
        "bookshelf_tag_delete",
        "bookshelf_tag_visibility_set",
        "bookshelf_tag_reorder",
        "bookshelf_smart_tag_set_enabled",
    )

    private fun repository() = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(), inlineTransaction)

    private fun call(
        name: String,
        json: String = "{}",
        repo: BookTagRepository = repository(),
    ): Map<String, Any?>? =
        BookshelfTagMcpTools.call(
            name,
            JsonParser.parseString(json).asJsonObject,
            repo,
            { null },
        )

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

    private val groups = listOf(
        BookGroup(groupId = BookGroup.IdAll, groupName = "all", order = 0),
        BookGroup(groupId = 1L, groupName = "g1", order = 1),
    )

    @Suppress("UNCHECKED_CAST")
    private fun warnings(result: Map<String, Any?>): List<String> = result["warnings"] as List<String>

    @Suppress("UNCHECKED_CAST")
    private fun data(result: Map<String, Any?>): Map<String, Any?> =
        result["normalized_data"] as Map<String, Any?>

    @Test
    fun `tools exposes the 13 tag tools`() {
        val names = BookshelfTagMcpTools.tools().map { it["name"] }.toSet()
        assertEquals(expectedTools, names)
    }

    @Test
    fun `unknown tool returns null`() {
        assertNull(call("bookshelf_tag_unknown"))
    }

    @Test
    fun `unknown argument is rejected`() {
        val result = call("bookshelf_tag_stats_get", """{"foo":1}""")!!
        assertEquals(false, result["ok"])
        assertEquals(listOf("Unknown argument for bookshelf_tag_stats_get"), warnings(result))
        assertEquals("native://bookshelf/tagStats", result["upstream_endpoint"])
    }

    @Test
    fun `group_ids must contain integers`() {
        val result = call("bookshelf_tag_list", """{"group_ids":["abc"]}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("must contain integers"))
    }

    @Test
    fun `too many tags are rejected`() {
        val tags = (1..51).joinToString(",") { "\"t$it\"" }
        val result = call("bookshelf_tag_create", """{"group_id":1,"tags":[$tags]}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("at most 50"))
    }

    @Test
    fun `a single tag longer than 50 chars is rejected`() {
        val longTag = "x".repeat(51)
        val result = call("bookshelf_tag_create", """{"group_id":1,"tags":["$longTag"]}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("at most 50 chars"))
    }

    @Test
    fun `unknown group id is rejected`() {
        every { bookGroupDao.all } returns groups
        val result = call("bookshelf_tag_create", """{"group_id":999,"tags":["A"]}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("does not exist"))
    }

    @Test
    fun `tag stats returns the documented structure`() {
        every { bookGroupDao.all } returns groups
        every { bookDao.allTagInfos } returns listOf(info("u1", "A"), info("u2", null))

        // 关掉智能标签，否则"无标签书籍"会被内置规则（未读/短篇等）判成有标签
        val repository = BookTagRepository(bookDao, bookGroupDao, FakeBookTagConfig(smartTagsEnabled = false), inlineTransaction)
        val result = call("bookshelf_tag_stats_get", repo = repository)!!

        assertEquals(true, result["ok"])
        val payload = data(result)
        assertEquals(2, payload["group_count"])
        assertEquals(1, payload["tagged_book_count"])
        assertEquals(1, payload["untagged_book_count"])
        assertEquals(false, payload["smart_tags_enabled"])
        assertEquals(false, payload["tag_bar_enabled"])
        assertEquals(emptyList<Long>(), payload["orphan_groups"])
        assertEquals(2, (payload["groups"] as List<*>).size)
    }

    @Test
    fun `tag list pages the flattened tag entries`() {
        every { bookGroupDao.all } returns groups
        every { bookDao.allTagInfos } returns listOf(info("u1", "A,B"))

        val result = call("bookshelf_tag_list", """{"offset":0,"limit":1}""")!!

        assertEquals(true, result["ok"])
        val payload = data(result)
        // limit=1：本页只回 1 条，total 仍是去重后的全量 2，next_offset 指向第二条
        assertEquals(1, (payload["tags"] as List<*>).size)
        assertEquals(2, payload["total"])
        assertEquals(1, payload["next_offset"])
    }

    @Test
    fun `book tags get returns the book projection through the injected resolver`() {
        val book = Book(bookUrl = "u1", name = "n", author = "a", customTag = "A")
        every { bookDao.getBook("u1") } returns book

        val result = BookshelfTagMcpTools.call(
            "bookshelf_book_tags_get",
            JsonParser.parseString("""{"book_url":"u1","include_smart":false}""").asJsonObject,
            repository(),
            { resolved: JsonObject -> if (resolved.get("book_url").asString == "u1") book else null },
        )!!

        assertEquals(true, result["ok"])
        val payload = data(result)
        assertEquals("A", payload["custom_tag_raw"])
        assertEquals(listOf("A"), payload["custom_tags"])
        assertEquals(emptyList<Any>(), payload["smart_tags"])
    }

    @Test
    fun `book tags get requires a locator`() {
        val result = call("bookshelf_book_tags_get", """{"include_smart":false}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("book_url, work_key or name+author"))
    }

    @Test
    fun `book tags update validates mode`() {
        val result = call(
            "bookshelf_book_tags_update",
            """{"book_url":"u1","mode":"append","tags":["A"]}""",
        )!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("mode must be one of"))
    }

    @Test
    fun `tag assign requires at least one book url`() {
        val result = call("bookshelf_tag_assign", """{"tag":"A","book_urls":[],"selected":true}""")!!
        assertEquals(false, result["ok"])
        assertTrue(warnings(result).single().contains("book_urls must not be empty"))
    }

    @Test
    fun `smart tag list reports every built-in rule`() {
        every { bookDao.allTagInfos } returns listOf(info("u1", null))

        val result = call("bookshelf_smart_tag_list")!!

        assertEquals(true, result["ok"])
        val payload = data(result)
        assertEquals(true, payload["smart_tags_enabled"])
        assertEquals(SmartTag.rules.size, (payload["smart_tags"] as List<*>).size)
    }

    private class FakeBookTagConfig(
        override var groupTags: Map<Long, List<String>> = emptyMap(),
        override var hiddenTags: Map<Long, Set<String>> = emptyMap(),
        override var smartTagsEnabled: Boolean = true,
    ) : BookTagConfig {
        override val disabledSmartRuleIds: Set<String> = emptySet()
        override val tagBarEnabled: Boolean = false
        override fun smartRules(): List<SmartTag.ResolvedRule> = SmartTag.rules.map {
            SmartTag.ResolvedRule(id = it.id, name = it.id, description = it.id, match = it.match)
        }

        override fun setSmartRuleEnabled(ruleId: String, enabled: Boolean) = Unit
    }
}
