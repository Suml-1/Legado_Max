package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * [SourceChangeCacheMigrator] 的配对与改名部分。
 *
 * 重点是"跨书源配对不能串章"：按标题迁移时名字对不上、序号相同但标题完全不同的章节必须不迁；
 * 按序号迁移则只看顺序，标题不同也照搬。
 */
class SourceChangeCacheMigratorTest {

    private val cacheRoot: File = Files.createTempDirectory("cache_migrate").toFile()

    @After
    fun tearDown() {
        cacheRoot.deleteRecursively()
    }

    private fun chapter(
        index: Int,
        title: String,
        bookUrl: String,
        isVolume: Boolean = false,
    ) = BookChapter(
        url = "url-$bookUrl-$index",
        title = title,
        index = index,
        bookUrl = bookUrl,
        isVolume = isVolume,
    )

    /** 按旧书格式把正文落到旧目录，返回迁移器需要的"已缓存章节"（序号按非分卷章节的位置给） */
    private fun cached(
        dir: File,
        chapters: List<BookChapter>,
    ): List<SourceChangeCacheMigrator.CachedChapter> = chapters.mapIndexed { realIndex, chapter ->
        File(dir, chapter.getFileName()).writeText("正文:${chapter.title}")
        SourceChangeCacheMigrator.CachedChapter(chapter, realIndex, chapter.getFileName())
    }

    @Test
    fun `same normalized title is migrated and whole dir is moved`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第一章 风起", "new")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertEquals("正文:第1章 风起", File(newDir, newChapter.getFileName()).readText())
        // 整目录搬走后旧目录不该再留着（否则缓存管理页会多一份孤儿条目）
        assertFalse(oldDir.exists())
    }

    @Test
    fun `identical chapter names count as migrated after dir move`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(chapter(0, "第1章 风起", "new")),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        // 两个书源的序号与标题完全一致时不需要改名，但仍要计为已迁移（否则缓存清单不会刷新）
        assertEquals(1, count)
        assertTrue(File(newDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `chapter num match requires similar title`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(1, "第2章 风起云涌", "old")
        val newChapter = chapter(1, "第2章 风起云涌时", "new")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertTrue(File(newDir, newChapter.getFileName()).isFile)
    }

    @Test
    fun `different title with same chapter num is not migrated`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(1, "第2章 风起云涌", "old")
        val newChapter = chapter(1, "第2章 另一段故事", "new")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(0, count)
        // 一章都配不上时旧缓存原样保留，不做任何破坏性操作
        assertTrue(File(oldDir, oldChapter.getFileName()).isFile)
    }

    @Test
    fun `index mode pairs by order even when titles differ`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldFirst = chapter(0, "第1章 风起", "old")
        val oldSecond = chapter(1, "第2章 云涌", "old")
        val newFirst = chapter(0, "第一章 少年", "new")
        val newSecond = chapter(1, "第二章 出山", "new")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldFirst, oldSecond)),
            listOf(newFirst, newSecond),
            SourceChangeCacheMigrator.MODE_INDEX,
        )

        assertEquals(2, count)
        assertEquals("正文:第1章 风起", File(newDir, newFirst.getFileName()).readText())
        assertEquals("正文:第2章 云涌", File(newDir, newSecond.getFileName()).readText())
    }

    @Test
    fun `index mode ignores volume chapters on both sides`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(3, "第3章 风起", "old")
        // 新书源目录里多出一个分卷节点，不能让它把正文序号整体错开
        val newVolume = chapter(0, "第一卷 少年", "new", isVolume = true)
        val newChapter = chapter(1, "第一章 完全不同", "new")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(oldChapter)),
            listOf(newVolume, newChapter),
            SourceChangeCacheMigrator.MODE_INDEX,
        )

        assertEquals(1, count)
        assertEquals("正文:第3章 风起", File(newDir, newChapter.getFileName()).readText())
    }

    @Test
    fun `existing new cache dir is merged not replaced`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val newChapter = chapter(0, "第1章 风起", "new")
        File(newDir, "keep.txt").writeText("新书源自己的文件")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(chapter(0, "第1章 风起", "old"))),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(1, count)
        assertEquals("新书源自己的文件", File(newDir, "keep.txt").readText())
        assertTrue(File(newDir, newChapter.getFileName()).isFile)
    }

    @Test
    fun `chapter already cached by new source is kept`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new").apply { mkdirs() }
        val newChapter = chapter(0, "第1章 风起", "new")
        File(newDir, newChapter.getFileName()).writeText("新书源的正文")

        val count = SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cached(oldDir, listOf(chapter(0, "第1章 风起", "old"))),
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertEquals(0, count)
        assertEquals("新书源的正文", File(newDir, newChapter.getFileName()).readText())
    }

    @Test
    fun `remove same title marker is migrated together`() {
        val oldDir = File(cacheRoot, "old").apply { mkdirs() }
        val newDir = File(cacheRoot, "new")
        val oldChapter = chapter(0, "第1章 风起", "old")
        val newChapter = chapter(0, "第1章 风起", "new")
        val cachedChapters = cached(oldDir, listOf(oldChapter))
        val oldNr = File(oldDir, oldChapter.getFileName().substringBeforeLast('.') + ".nr")
        oldNr.writeText("1")

        SourceChangeCacheMigrator.migrateFiles(
            oldDir,
            newDir,
            cachedChapters,
            listOf(newChapter),
            SourceChangeCacheMigrator.MODE_TITLE,
        )

        assertTrue(File(newDir, newChapter.getFileName().substringBeforeLast('.') + ".nr").isFile)
    }
}
