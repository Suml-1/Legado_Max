package io.legado.app.data.repository

import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.dao.BookDao
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.CacheCatalogGateway
import io.legado.app.domain.model.CacheBookInfo
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CacheBookManifest
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.isMedia
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** 页面工厂共享同一份快照，不持有 Activity、下载回调或 ViewModel。 */
internal val cacheCatalog: CacheCatalogGateway by lazy {
    CacheCatalogRepository(RoomCacheCatalogSource(appDb.bookDao, appDb.bookChapterDao))
}

/** Room 书目与缓存目录的交集之外，还需保留已经离架、只有缓存清单的书。 */
internal class RoomCacheCatalogSource(
    private val bookDao: BookDao,
    private val chapterDao: BookChapterDao,
) : CacheCatalogSource {
    override fun books(type: Int) = bookDao.getByTypeOnLine(type)
        .sortedByDescending { it.durChapterTime }
        .map { it.toInfo(it.getFolderName()) }

    override fun includeManifests(
        type: Int,
        books: List<CacheBookInfo>,
        force: Boolean,
    ): List<CacheBookInfo> {
        val catalog = books.associateByTo(linkedMapOf()) { it.bookUrl }
        // 以实际目录名为准。书改过名后不能只找按当前书名拼出来的目录。
        for (dir in CacheManifestHelper.listCacheDirs()) {
            val manifest = CacheManifestHelper.read(File(dir, CacheManifestHelper.MANIFEST_FILE_NAME), force)
                ?: continue
            val key = manifest.bookUrl
            val existing = catalog[key]
            if (existing != null) {
                if (existing.folderName != dir.name) catalog[key] = existing.copy(folderName = dir.name)
            } else if (manifest.type and type != 0) {
                catalog[key] = CacheManifestHelper.toBook(manifest).toInfo(dir.name).copy(
                    totalChapterNum = manifest.chapters.size.takeIf { it > 0 } ?: manifest.totalChapterNum,
                    manifestOnly = true,
                    latestChapterTime = manifest.updatedAt,
                    durChapterTime = manifest.updatedAt,
                )
            }
        }
        return catalog.values.sortedByDescending { it.durChapterTime }
    }

    override suspend fun counts(urls: List<String>): Map<String, Int> = buildMap {
        // 兼容 SQLite 的绑定参数上限，缺失的分组由书籍目录总数兜底，不再逐本补查。
        for (batch in urls.chunked(900)) {
            chapterDao.getChapterCounts(batch).forEach { put(it.bookUrl, it.count) }
        }
    }

    override fun stamp(book: CacheBookInfo): CacheStamp {
        val dir = File(BookHelp.cachePath, book.folderName)
        val modified = dir.lastModified()
        if (modified == 0L) return CacheStamp(0)
        val media = when {
            book.type and BookType.video != 0 -> "video_media"
            book.type and BookType.audio != 0 -> "audio_media"
            else -> null
        }
        return CacheStamp(
            directory = modified,
            manifest = File(dir, CacheManifestHelper.MANIFEST_FILE_NAME).lastModified(),
            images = File(dir, "images").lastModified(),
            media = media?.let { File(dir, it).lastModified() } ?: 0,
            completed = media?.let { File(dir, "${it}_complete").lastModified() } ?: 0,
        )
    }

    override suspend fun measure(book: CacheBookInfo, totalChapterCount: Int): Pair<Int, Long> {
        val dir = File(BookHelp.cachePath, book.folderName)
        if (!dir.exists()) return 0 to 0L
        var size = 0L
        var chapters = 0
        val context = currentCoroutineContext()
        dir.walkTopDown().forEach { file ->
            context.ensureActive()
            if (file.isFile) {
                size += file.length()
                if (file.extension == "nb") chapters++
            }
        }
        if (book.type and (BookType.audio or BookType.video) != 0) {
            val manifest = CacheManifestHelper.read(File(dir, CacheManifestHelper.MANIFEST_FILE_NAME))
            val target = bookDao.getBook(book.bookUrl) ?: manifest?.let(CacheManifestHelper::toBook)
            if (target != null && target.isMedia) {
                chapters = countMedia(target, manifest)
                if (chapters == 0 && totalChapterCount == 1 &&
                    CacheManifestHelper.recoverLegacyMediaUrl(target) != null
                ) {
                    chapters = countMedia(target, manifest)
                }
            }
        }
        return chapters to size
    }

    private suspend fun countMedia(book: Book, manifest: CacheBookManifest?): Int {
        val context = currentCoroutineContext()
        if (manifest != null && manifest.chapters.any { it.cached }) {
            return manifest.chapters.count { recorded ->
                context.ensureActive()
                recorded.cached && CacheManifestHelper.cachedMediaUrl(
                    book, CacheManifestHelper.toChapter(recorded, book.bookUrl), manifest,
                ) != null
            }
        }
        // 无缓存标记的旧清单优先核对当前目录；书已离架时只能按清单核对。
        val chapters = chapterDao.getChapterList(book.bookUrl).ifEmpty {
            manifest?.let { CacheManifestHelper.toChapters(it) }.orEmpty()
        }
        return chapters.count {
            context.ensureActive()
            !it.isVolume && CacheManifestHelper.cachedMediaUrl(book, it, manifest) != null
        }
    }

    private fun Book.toInfo(folder: String) = CacheBookInfo(
        bookUrl = bookUrl,
        name = name,
        type = type,
        author = author,
        origin = origin,
        originName = originName,
        coverUrl = coverUrl,
        totalChapterNum = totalChapterNum,
        latestChapterTime = latestChapterTime,
        durChapterTime = durChapterTime,
        folderName = folder,
    )
}
