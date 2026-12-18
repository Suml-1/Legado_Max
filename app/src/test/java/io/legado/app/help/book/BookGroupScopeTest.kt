package io.legado.app.help.book

import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.BookGroup
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [BookGroupScope] 单元测试：内置分组与用户分组位掩码的过滤口径。
 *
 * 这套判定原先在标签栏与标签管理页各有一份，两份漂移会让"点了标签后的书单"与
 * "管理页的命中数量"对不上，所以这里按分组 id 逐条钉死。
 */
class BookGroupScopeTest {

    private fun info(url: String, type: Int, group: Long = 0L, customTag: String? = null) =
        BookTagInfo(
            bookUrl = url,
            name = url,
            author = "author",
            customTag = customTag,
            type = type,
            group = group,
            origin = "",
            totalChapterNum = 0,
            durChapterIndex = 0,
            durChapterPos = 0,
            lastCheckCount = 0,
            canUpdate = true,
        )

    private val online = info("online", BookType.text, group = 0L)
    private val inGroup1 = info("g1", BookType.text, group = 1L)
    private val inGroup2 = info("g2", BookType.text, group = 2L)
    private val local = info("local", BookType.text or BookType.local, group = 0L)
    private val localInGroup = info("local-g1", BookType.text or BookType.local, group = 1L)
    private val audio = info("audio", BookType.audio, group = 0L)
    private val video = info("video", BookType.video, group = 0L)
    private val broken = info("broken", BookType.text or BookType.updateError, group = 0L)
    private val books = listOf(online, inGroup1, inGroup2, local, localInGroup, audio, video, broken)

    private val groups = listOf(
        BookGroup(groupId = BookGroup.IdAll, order = 0),
        BookGroup(groupId = 1L, order = 1),
        BookGroup(groupId = 2L, order = 2),
        BookGroup(groupId = BookGroup.IdRoot, order = 3),
    )

    private val mask = BookGroupScope.userGroupMask(groups)

    @Test
    fun `userGroupMask only folds positive ids`() {
        assertEquals(0b11L, mask)
        assertEquals(0L, BookGroupScope.userGroupMask(emptyList()))
        assertEquals(
            0L,
            BookGroupScope.userGroupMask(listOf(BookGroup(groupId = BookGroup.IdAll))),
        )
    }

    @Test
    fun `idAll returns every book`() {
        assertEquals(books, BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdAll, mask))
    }

    @Test
    fun `idLocal keeps local books regardless of group`() {
        assertEquals(
            listOf(local, localInGroup),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdLocal, mask),
        )
    }

    @Test
    fun `idAudio and idVideo filter by type bit`() {
        assertEquals(
            listOf(audio),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdAudio, mask),
        )
        assertEquals(
            listOf(video),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdVideo, mask),
        )
    }

    @Test
    fun `idError filters by updateError bit`() {
        assertEquals(
            listOf(broken),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdError, mask),
        )
    }

    @Test
    fun `idNetNone keeps online books outside every user group`() {
        // 与标签栏/管理页同一口径：音视频书不算"网络未分组"，broken 是文本书仅带更新失败位
        assertEquals(
            listOf(online, broken),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdNetNone, mask),
        )
    }

    @Test
    fun `idLocalNone keeps local books outside every user group`() {
        assertEquals(
            listOf(local),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdLocalNone, mask),
        )
    }

    @Test
    fun `idLocalNone needs the real mask to exclude grouped books`() {
        // 掩码传 0 时"未分组"判定失效，所有本地书都会被算进来——这正是必须传真实掩码的原因
        assertEquals(
            listOf(local, localInGroup),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdLocalNone, 0L),
        )
    }

    @Test
    fun `custom group filters by group bitmask`() {
        assertEquals(
            listOf(inGroup1, localInGroup),
            BookGroupScope.filterTagInfosByGroup(books, 1L, mask),
        )
        assertEquals(
            listOf(inGroup2),
            BookGroupScope.filterTagInfosByGroup(books, 2L, mask),
        )
        assertEquals(
            emptyList<BookTagInfo>(),
            BookGroupScope.filterTagInfosByGroup(books, 4L, mask),
        )
    }

    @Test
    fun `root group is never matched`() {
        assertEquals(
            emptyList<BookTagInfo>(),
            BookGroupScope.filterTagInfosByGroup(books, BookGroup.IdRoot, mask),
        )
    }
}
