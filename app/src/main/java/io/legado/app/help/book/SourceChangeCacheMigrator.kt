package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.config.AppConfig
import java.io.File
import kotlin.math.abs

/**
 * 整书换源时的章节缓存迁移器
 *
 * 换源会同时换掉 bookUrl：缓存目录名（书名 + bookUrl 的 md5）与章节缓存文件名（序号 + 标题 md5）
 * 都会变，旧书源已缓存的正文在新书源下既读不到、也不算"已缓存"，还会在缓存管理页留成孤儿目录。
 * 这里在换源落库前把旧目录按"同一章"搬到新书源名下：
 * - 新目录不存在时整目录搬过去，正文以外的附属缓存（章节图片）一并带走；
 * - 章节配对方式由用户当场选（见 [MODE_NONE]/[MODE_INDEX]/[MODE_TITLE]），
 *   按标题配时纯名对不上再按章节序号 + 标题相似度兜底，仍匹配不到就不迁——串章比不迁更糟；
 * - 迁移完成后重写新书的缓存清单，缓存管理页的"已缓存"与磁盘保持一致。
 *
 * 只处理在线文本：漫画按图片地址、音视频按媒体地址做缓存 key，换源后地址全变，迁移没有意义。
 * 单章换源不走这里（它只换章节地址，书籍与缓存目录都不变）。
 */
internal object SourceChangeCacheMigrator {

    /** 不迁移：旧缓存原样留在原书源目录 */
    const val MODE_NONE = 0

    /** 按章节顺序一一对应迁移，不看标题；适合同一本书两边目录顺序一致的情况 */
    const val MODE_INDEX = 1

    /** 按去掉"第X章"写法差异后的章节标题配对，标题对不上的不迁移 */
    const val MODE_TITLE = 2

    /** 序号相同也只是"可能是同一章"：纯章节名相似度低于该值就不迁移 */
    private const val MIN_NUM_MATCH_SIMILARITY = 0.5

    /** 与 BookHelp 的图片缓存目录同名；图片文件名是图片地址的 md5，正文一起搬走后仍能对上 */
    private const val IMAGE_FOLDER_NAME = "images"

    private const val NR_SUFFIX = ".nr"

    /**
     * 把 [oldBook] 已缓存的正文迁移到 [newBook]，[newChapters] 是新书源解析出的目录
     *
     * 需在旧章节被删除前调用（章节标题与序号都取自旧章节表）。
     *
     * @return 迁移成功的章节数
     */
    fun migrate(oldBook: Book, newBook: Book, newChapters: List<BookChapter>): Int {
        val mode = AppConfig.changeSourceMigrateMode
        if (mode == MODE_NONE) return 0
        if (!newBook.canMigrateChapterCache()) return 0
        if (newChapters.isEmpty()) return 0
        if (oldBook.bookUrl == newBook.bookUrl) return 0
        val oldDir = BookHelp.getCacheDir(oldBook)
        if (!oldDir.isDirectory) return 0
        val cachedChapters = cachedChapters(oldBook)
        if (cachedChapters.isEmpty()) return 0
        val migrated = runCatching {
            migrateFiles(oldDir, BookHelp.getCacheDir(newBook), cachedChapters, newChapters, mode)
        }.onFailure {
            AppLog.put("换源迁移缓存失败 ${oldBook.name}\n${it.localizedMessage}", it)
        }.getOrDefault(0)
        if (migrated > 0) {
            CacheManifestHelper.refresh(newBook, newChapters)
            val modeName = if (mode == MODE_INDEX) "序号" else "标题"
            AppLog.putReaderDebug("换源: 按${modeName}迁移了${migrated}个章节的缓存到新书源")
        }
        return migrated
    }

    /**
     * 旧书里确实有缓存文件的章节（按章节顺序）
     *
     * 换源前用它判断"有没有东西可迁"，没有就不必弹窗打扰用户。
     */
    fun cachedChapters(oldBook: Book): List<CachedChapter> {
        if (!oldBook.canMigrateChapterCache()) return emptyList()
        val oldDir = BookHelp.getCacheDir(oldBook)
        if (!oldDir.isDirectory) return emptyList()
        val oldFileNames = oldDir.list()?.toHashSet().orEmpty()
        if (oldFileNames.isEmpty()) return emptyList()
        val oldChapters = appDb.bookChapterDao.getChapterList(oldBook.bookUrl)
            .filterNot { it.isVolume }
        if (oldChapters.isEmpty()) return emptyList()
        // 旧目录可能被目录刷新改过文件名，实际落盘的名字以清单兜底（见 cachedTextFileName）
        val manifest = CacheManifestHelper.read(oldBook)
        return oldChapters.mapIndexedNotNull { realIndex, chapter ->
            val fileName =
                CacheManifestHelper.cachedTextFileName(oldBook, chapter, manifest, oldFileNames)
                    ?: return@mapIndexedNotNull null
            CachedChapter(chapter, realIndex, fileName)
        }
    }

    /**
     * 迁移的主体：先按章节内容配对，再搬文件
     *
     * 目录与章节都由调用方给出，方便单独验证"配对 + 改名"这一段。
     *
     * @param cachedChapters 旧书里确实有缓存文件的章节（附带缓存当时的文件名）
     * @return 迁移成功的章节数
     */
    internal fun migrateFiles(
        oldDir: File,
        newDir: File,
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
    ): Int {
        if (cachedChapters.isEmpty()) return 0
        val plan = buildMatchPlan(cachedChapters, newChapters, mode)
        if (plan.isEmpty()) return 0
        // 新书源的缓存目录还不存在时整目录搬过去：一次 rename 连图片等附属缓存一起带走；
        // 已存在则只能逐文件搬，避免覆盖新书源自己缓存的章节
        val movedWholeDir = oldDir.absolutePath != newDir.absolutePath &&
            !newDir.exists() &&
            oldDir.renameTo(newDir)
        if (!movedWholeDir) {
            newDir.mkdirs()
            moveImageFolder(oldDir, newDir)
        }
        var migrated = 0
        plan.forEach { (newChapter, oldFileName) ->
            val targetName = newChapter.getFileName()
            val target = File(newDir, targetName)
            val source = File(if (movedWholeDir) newDir else oldDir, oldFileName)
            if (target.exists()) {
                // 两个书源的序号与标题都一样时目标就是源文件本身：整目录搬过来已经到位，不必改名
                if (target.absolutePath == source.absolutePath) migrated++
                return@forEach
            }
            if (!source.isFile) return@forEach
            if (moveFile(source, target)) {
                migrateNrFile(source, target)
                migrated++
            }
        }
        return migrated
    }

    /**
     * 新章节 -> 旧缓存文件名
     *
     * [MODE_INDEX] 走 [buildIndexPlan]；其余情况按标题配：纯章节名相同的直接配上
     * （同名多章时按序号比例最接近的算），纯名对不上时按章节序号配对，但要求标题相似度
     * 达到阈值，避免"第 12 章"配到另一个源的"第 12 章 换了个标题的别的剧情"。
     */
    private fun buildMatchPlan(
        cachedChapters: List<CachedChapter>,
        newChapters: List<BookChapter>,
        mode: Int,
    ): List<Pair<BookChapter, String>> {
        val realNewChapters = newChapters.filterNot { it.isVolume }
        if (realNewChapters.isEmpty()) return emptyList()
        if (mode == MODE_INDEX) return buildIndexPlan(cachedChapters, realNewChapters)
        val oldSize = cachedChapters.size
        val newSize = realNewChapters.size
        val byPureName = HashMap<String, MutableList<CachedChapter>>(oldSize)
        val byChapterNum = HashMap<Int, MutableList<CachedChapter>>(oldSize)
        cachedChapters.forEach { cached ->
            val pureName = ChapterTitleMatcher.pureName(cached.chapter.title)
            if (pureName.isNotEmpty()) {
                byPureName.getOrPut(pureName) { arrayListOf() }.add(cached)
            }
            val chapterNum = ChapterTitleMatcher.chapterNum(cached.chapter.title)
            if (chapterNum > 0) {
                byChapterNum.getOrPut(chapterNum) { arrayListOf() }.add(cached)
            }
        }
        val plan = ArrayList<Pair<BookChapter, String>>(realNewChapters.size)
        realNewChapters.forEach { newChapter ->
            // 换源后两边的章节总数常常不同（多/少序章），按序号比例估个位置只用于同名多章时挑一个
            val expectIndex = (newChapter.index.toLong() * oldSize / newSize).toInt()
            val pureName = ChapterTitleMatcher.pureName(newChapter.title)
            val sameName = byPureName[pureName]?.pickClosest(expectIndex)
            val sameNum = if (sameName != null) {
                null
            } else {
                val chapterNum = ChapterTitleMatcher.chapterNum(newChapter.title)
                if (chapterNum <= 0) {
                    null
                } else {
                    byChapterNum[chapterNum]
                        ?.filter { ChapterTitleMatcher.similarity(it.chapter.title, newChapter.title) >= MIN_NUM_MATCH_SIMILARITY }
                        ?.pickClosest(expectIndex)
                }
            }
            val matched = sameName ?: sameNum ?: return@forEach
            plan.add(newChapter to matched.fileName)
        }
        return plan
    }

    /**
     * 按序号迁移：第 N 个正文章节对第 N 个正文章节，不看标题
     *
     * 两边章数不同（多/少序章）时靠前的会错位，这是用户选"按序号"时接受的取舍。
     */
    private fun buildIndexPlan(
        cachedChapters: List<CachedChapter>,
        realNewChapters: List<BookChapter>,
    ): List<Pair<BookChapter, String>> {
        val byRealIndex = HashMap<Int, CachedChapter>(cachedChapters.size)
        cachedChapters.forEach { cached ->
            byRealIndex.putIfAbsent(cached.realIndex, cached)
        }
        val plan = ArrayList<Pair<BookChapter, String>>(cachedChapters.size)
        realNewChapters.forEachIndexed { index, newChapter ->
            val cached = byRealIndex[index] ?: return@forEachIndexed
            plan.add(newChapter to cached.fileName)
        }
        return plan
    }

    private fun List<CachedChapter>.pickClosest(expectIndex: Int): CachedChapter? = minByOrNull { abs(it.chapter.index - expectIndex) }

    /**
     * 图片缓存按图片地址 md5 命名，与章节正文的写法无关，跟着正文一起搬即可
     */
    private fun moveImageFolder(oldDir: File, newDir: File) {
        val oldImageDir = File(oldDir, IMAGE_FOLDER_NAME)
        if (!oldImageDir.isDirectory) return
        val newImageDir = File(newDir, IMAGE_FOLDER_NAME)
        newImageDir.mkdirs()
        oldImageDir.listFiles()?.forEach { image ->
            if (!image.isFile) return@forEach
            val target = File(newImageDir, image.name)
            if (!target.exists()) {
                image.renameTo(target)
            }
        }
    }

    private fun moveFile(source: File, target: File): Boolean {
        if (source.renameTo(target)) return true
        // 跨挂载点 rename 会失败，退回复制；正文文件都很小，代价可以接受
        val copied = runCatching { source.copyTo(target, overwrite = false) }.isSuccess
        if (copied) source.delete()
        return copied
    }

    /**
     * 同步迁移"本章不做重复标题处理"的标记文件（.nr），否则新书源下这章的净化规则会回退成默认
     */
    private fun migrateNrFile(source: File, target: File) {
        val oldNrFile = File(source.parentFile, source.name.substringBeforeLast('.') + NR_SUFFIX)
        if (!oldNrFile.isFile) return
        val newNrFile = File(target.parentFile, target.name.substringBeforeLast('.') + NR_SUFFIX)
        if (!newNrFile.exists()) {
            moveFile(oldNrFile, newNrFile)
        }
    }

    /** 旧书某章节已缓存的正文文件：章节用于配对，文件名是缓存当时落盘的名字 */
    internal data class CachedChapter(
        val chapter: BookChapter,
        /** 在"去掉分卷后的章节序列"里的位置，按序号迁移时以它为准 */
        val realIndex: Int,
        val fileName: String,
    )
}

/**
 * 章节缓存能否跨书源迁移
 *
 * 只有在线文本的缓存是按"章节正文"落盘的；漫画缓存按图片地址、音视频按媒体地址做 key，
 * 换源后地址全变，搬过去也对不上，界面上也就不该给出这个开关。
 */
internal fun Book.canMigrateChapterCache(): Boolean = !isLocal && !isImage && !isAudio && !isVideo && !isWebFile
