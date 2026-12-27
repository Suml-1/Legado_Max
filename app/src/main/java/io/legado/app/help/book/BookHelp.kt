package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.RhinoInterruptError
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.CacheBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.ImageFormatDetector
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.createFileIfNotExist
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("unused", "ConstPropertyName")
object BookHelp {
    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private val downloadImages = ConcurrentHashMap<String, Mutex>()

    /** 图片文件 → 进行中下载的完成信号（阅读页与离线缓存共用，避免同一张图下载两次） */
    private val imageDownloads = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** 等同一张图下载落盘的最长时间 */
    private const val IMAGE_DOWNLOAD_WAIT_MS = 15_000L

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    /**
     * 单本书的缓存目录
     */
    fun getCacheDir(book: Book): File = downloadDir.getFile(cacheFolderName, book.getFolderName())

    fun clearCache() {
        // 先停缓存任务，再释放 media3 缓存实例（实例持有目录锁），最后删目录
        CacheBook.close()
        ExoPlayerHelper.releaseAllBookCaches()
        FileUtils.delete(
            FileUtils.getPath(downloadDir, cacheFolderName),
        )
    }

    fun clearCache(book: Book) {
        CacheBook.cacheBookMap[book.bookUrl]?.stop()
        ExoPlayerHelper.releaseBookCaches(book)
        val filePath = FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName())
        FileUtils.delete(filePath)
    }

    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName,
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName,
        )
        // 整个目录要挪走：先释放旧路径的缓存实例，否则新路径会再建一个实例指向同一物理目录
        ExoPlayerHelper.releaseBookMediaCacheOf(File(oldFolderPath))
        FileUtils.move(oldFolderPath, newFolderPath)
    }

    /**
     * 创建目录刷新时的章节缓存迁移器
     */
    fun createChapterCacheMigrator(
        book: Book,
        oldChapters: List<BookChapter>,
    ): ChapterCacheMigrator = ChapterCacheMigrator(
        FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName()),
        oldChapters,
    )

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            appDb.bookDao.all.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    // 有缓存清单说明是"书已从书架删除、只剩缓存"的目录：
                    // 缓存管理页还要靠它列出这书并支持"加入书架/使用缓存"，不能当无效缓存清掉
                    if (!bookFolderNames.contains(bookFile.name) &&
                        !CacheManifestHelper.hasManifest(bookFile)
                    ) {
                        // 删目录前先放掉 media3 缓存实例，否则实例会一直指向已删除的目录
                        ExoPlayerHelper.releaseBookMediaCacheOf(bookFile)
                        FileUtils.delete(bookFile.absolutePath)
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
        }
    }

    // 清除已经看过的漫画数据
    private fun clearComicCache(book: Book) {
        // 只处理漫画
        // 为0的时候，不清除已缓存数据
        if (!book.isImage || AppConfig.imageRetainNum == 0) {
            return
        }
        // 向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - AppConfig.imageRetainNum
        val endIndex = book.durChapterIndex + AppConfig.preDownloadNum
        val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex)
        val imgNames = hashSetOf<String>()
        // 获取需要保留章节的图片信息
        chapterList.forEach {
            val content = getContent(book, it)
            if (content != null) {
                val matcher = AppPattern.imgPattern.matcher(content)
                while (matcher.find()) {
                    val src = matcher.group(1) ?: continue
                    val mSrc = NetworkUtils.getAbsoluteURL(it.url, src)
                    imgNames.add("${MD5Utils.md5Encode16(mSrc)}.${getImageSuffix(mSrc)}")
                }
            }
        }
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            cacheImageFolderName,
        ).listFiles()?.forEach { imgFile ->
            if (!imgNames.contains(imgFile.name)) {
                imgFile.delete()
            }
        }
    }

    suspend fun saveContent(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
    ) {
        try {
            saveText(book, bookChapter, content)
            // saveImages(bookSource, book, bookChapter, content)
            postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
        } catch (e: Throwable) {
            e.printStackTrace()
            AppLog.put("保存正文失败 ${book.name} ${bookChapter.title}", e)
        }
    }

    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String,
    ) {
        if (content.isEmpty()) return
        // 保存文本
        FileUtils.createFileIfNotExist(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        ).writeText(content)
        if (book.isOnLineTxt && AppConfig.tocCountWords) {
            val wordCount = StringUtils.wordCountFormat(content.length)
            bookChapter.wordCount = wordCount
            appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, wordCount)
        }
    }

    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> = flow {
        val matcher = AppPattern.imgPattern.matcher(content)
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
            emit(mSrc)
        }
    }

    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = AppConfig.threadCount,
    ) = coroutineScope {
        flowImages(bookChapter, content).onEachParallel(concurrency) { mSrc ->
            // 预下载单张失败只记日志：一张图的异常不能打断整章的并行预下载；取消异常必须重抛
            try {
                saveImage(bookSource, book, mSrc, bookChapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("${book.name} ${bookChapter.title} 图片预下载失败 $mSrc ${e.localizedMessage}")
            }
        }.collect()
    }

    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null,
    ) {
        val target = getImage(book, src)
        // data: 内联图（如段评气泡标记）的字节已是成品图，走不到解密步骤；但书源可能把
        // imageDecode 当图片加载回调用（清理点击守卫等副作用），这里每次排版都补跑一次规则，
        // 否则点击段评气泡会静默失效（详见 ImageUtils.runDecodeRuleForSideEffect）
        ImageUtils.runDecodeRuleForSideEffect(src, bookSource, book)
        if (target.length() > 0) {
            return
        }
        val mutex = synchronized(this) {
            downloadImages.getOrPut(src) { Mutex() }
        }
        mutex.lock()
        try {
            if (target.length() > 0) {
                return
            }
            // 阅读页（Glide fetcher）与离线缓存可能正在下同一张图：等它落盘，别重复下载
            val downloading = registerImageDownload(target)
            if (downloading != null) {
                withTimeoutOrNull(IMAGE_DOWNLOAD_WAIT_MS) { downloading.await() }
                if (target.length() > 0) {
                    return
                }
            }
            try {
                val analyzeUrl = AnalyzeUrl(
                    src,
                    source = bookSource,
                    coroutineContext = currentCoroutineContext(),
                )
                if (ImageUtils.skipDecode(bookSource, isCover = false) &&
                    !src.startsWith("data:", ignoreCase = true)
                ) {
                    // 无解密规则且非 data: 内联图：流式写盘，几十 MB 的大图不再整份字节进内存。
                    // 不能用 getResponseAwait()：src 带 js 选项时（如 http:15,{js:dpurl()}）解析后的
                    // 实际 URL 可能是 data:，OkHttp 不支持该 scheme；getInputStreamAwait() 内置
                    // data: base64 短路，http 时仍是响应流
                    analyzeUrl.getInputStreamAwait().use { input ->
                        writeImageFile(target, input)
                    }
                    if (book.isImage && target.length() > 0 && !validateImageFile(target)) {
                        // 漫画图片缓存会被阅读页当作有效数据直接解码，坏数据进去就是一张永久坏图
                        target.delete()
                        AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                    }
                } else {
                    val bytes = analyzeUrl.getByteArrayAwait()
                    // 某些图片被加密，需要进一步解密
                    val decoded = runScriptWithContext {
                        ImageUtils.decode(
                            src,
                            bytes,
                            isCover = false,
                            bookSource,
                            book,
                        )
                    }
                    if (decoded != null) {
                        if (checkImage(decoded)) {
                            writeImage(book, src, decoded)
                        } else if (!book.isImage) {
                            // 文本模式沿用旧策略：坏数据也写盘，下次打开直接快速失败，不再重复下载
                            writeImage(book, src, decoded)
                        } else {
                            // 漫画图片缓存会被阅读页当作有效数据直接解码，坏数据进去就是一张永久坏图
                            AppLog.put("${book.name} ${chapter?.title} 图片 $src 下载错误 数据异常")
                        }
                    }
                }
            } finally {
                if (downloading == null) {
                    finishImageDownload(target)
                }
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            if (e is RhinoInterruptError && e.cause is CancellationException) {
                return
            }
            currentCoroutineContext().ensureActive()
            val msg = "${book.name} ${chapter?.title} 图片 $src 下载失败\n${e.localizedMessage}"
            AppLog.put(msg, e)
        } finally {
            downloadImages.remove(src)
            mutex.unlock()
        }
    }

    fun getImage(book: Book, src: String): File = downloadDir.getFile(
        cacheFolderName,
        book.getFolderName(),
        cacheImageFolderName,
        "${MD5Utils.md5Encode16(src)}.${getImageSuffix(src)}",
    )

    /**
     * 原子写入书籍图片缓存。
     *
     * 先写 .tmp 再改名：阅读页、文本模式与离线缓存服务会并发写同一批文件，
     * 直接覆盖会让并发读取方读到半截图片（解码失败、显示重试）。
     * 已有内容时不覆盖，避免把好图换成坏图。
     */
    @Synchronized
    fun writeImageFile(target: File, bytes: ByteArray): Boolean {
        if (target.length() > 0) {
            return false
        }
        target.parentFile?.mkdirs()
        val temp = File("${target.absolutePath}.tmp")
        temp.writeBytes(bytes)
        // 改名失败就放弃：不退回「原地复制」——那会让并发读者读到半截文件
        if (!temp.renameTo(target)) {
            temp.delete()
            return false
        }
        return true
    }

    /**
     * 流式写入：边下边写临时文件再改名，大图不再整份字节进内存。
     * 已有内容时不覆盖，避免把好图换成坏图。
     *
     * 拷贝（即整段网络下载耗时）必须在锁外进行：锁的是 BookHelp 单例，
     * 锁内下载几十 MB 大图会把所有图片的 isImageExist/写盘一起卡住；只在改名阶段做短临界区同步。
     */
    fun writeImageFile(target: File, input: InputStream): Boolean {
        if (target.length() > 0) {
            return false
        }
        target.parentFile?.mkdirs()
        // 临时文件名带线程 id，避免并发写同一目标时共用 .tmp 互相踩
        val temp = File("${target.absolutePath}.${Thread.currentThread().id}.tmp")
        try {
            temp.outputStream().use { output ->
                input.copyTo(output)
            }
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        if (temp.length() == 0L) {
            temp.delete()
            return false
        }
        synchronized(this) {
            if (target.length() > 0) {
                temp.delete()
                return false
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
            return true
        }
    }

    /**
     * 落盘后的图片有效性校验（流式下载无法先校验后写盘）：
     * 能读出尺寸、是 SVG 或动画 WebP（API 28+ 才可播放）即有效
     */
    fun validateImageFile(file: File): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth >= 1 || op.outHeight >= 1) {
            return true
        }
        if (SvgUtils.getSize(file.absolutePath) != null) {
            return true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false
        }
        return runCatching {
            FileInputStream(file).use { input ->
                val header = ByteArray(ImageFormatDetector.HEADER_SIZE)
                input.read(header) >= 12 && ImageFormatDetector.isAnimatedWebp(header)
            }
        }.getOrDefault(false)
    }

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        writeImageFile(getImage(book, src), bytes)
    }

    /**
     * 登记自己为这张图的下载方。
     *
     * @return null 表示由自己下载（结束后必须调用 [finishImageDownload]）；
     *         非 null 表示别人正在下载，应等待该信号后重新检查文件。
     */
    fun registerImageDownload(target: File): CompletableDeferred<Unit>? = imageDownloads.putIfAbsent(target.absolutePath, CompletableDeferred())

    /** 下载结束（成功或失败）时唤醒等待同一图片的请求 */
    fun finishImageDownload(target: File) {
        imageDownloads.remove(target.absolutePath)?.complete(Unit)
    }

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean = getImage(book, src).exists()

    fun getImageSuffix(src: String): String = UrlUtil.getSuffix(src, "jpg")

    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 获取本地书籍文件的ParcelFileDescriptor
     *
     * @param book
     * @return
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun getChapterFiles(book: Book): HashSet<String> {
        val fileNames = hashSetOf<String>()
        if (book.isLocalTxt) {
            return fileNames
        }
        FileUtils.createFolderIfNotExist(
            downloadDir,
            subDirs = arrayOf(cacheFolderName, book.getFolderName()),
        ).list()?.let {
            fileNames.addAll(it)
        }
        return fileNames
    }

    /**
     * 批量获取指定书籍的缓存文件
     * 只扫描指定的文件夹列表，避免扫描整个book_cache目录
     * 用于优化离线缓存界面的加载速度
     * @param folderNames 需要扫描的文件夹名列表
     * @return Map<文件夹名, 文件列表>
     */
    fun getCacheFiles(folderNames: Set<String>): Map<String, HashSet<String>> {
        val result = mutableMapOf<String, HashSet<String>>()
        if (folderNames.isEmpty()) return result

        val cacheDir = File(downloadDir, cacheFolderName)
        if (!cacheDir.exists() || !cacheDir.isDirectory) {
            return result
        }

        folderNames.forEach { folderName ->
            val bookFolder = File(cacheDir, folderName)
            if (bookFolder.exists() && bookFolder.isDirectory) {
                val files = hashSetOf<String>()
                bookFolder.list()?.let { files.addAll(it) }
                result[folderName] = files
            }
        }
        return result
    }

    /**
     * 检测该章节是否下载
     */
    fun hasContent(book: Book, bookChapter: BookChapter): Boolean {
        if (book.isVideo || book.isAudio) {
            // 音视频章节的离线内容是媒体文件：判定要走"缓存时用的那个地址"，
            // 章节表里的地址可能已过期或被新解析结果覆盖，只看它会误判成没缓存
            return CacheManifestHelper.cachedMediaUrl(book, bookChapter) != null
        }
        return if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) {
            true
        } else {
            // 标题/序号被目录刷新改过时，缓存文件名对不上当前章节，交给清单按缓存当时的名字找回
            CacheManifestHelper.cachedTextFileName(book, bookChapter) != null
        }
    }

    /**
     * 检测图片是否下载
     */
    fun hasImageContent(book: Book, bookChapter: BookChapter): Boolean {
        if (!hasContent(book, bookChapter)) {
            return false
        }
        var ret = true
        getContent(book, bookChapter)?.let {
            val matcher = AppPattern.imgPattern.matcher(it)
            while (matcher.find()) {
                val src = matcher.group(1)!!
                val image = getImage(book, src)
                if (!image.exists()) {
                    ret = false
                    continue
                }
                if (!validateImageFile(image)) {
                    ret = false
                    image.delete()
                }
            }
        }
        return ret
    }

    private fun checkImage(bytes: ByteArray): Boolean {
        val op = BitmapFactory.Options()
        op.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            if (SvgUtils.getSize(ByteArrayInputStream(bytes)) != null) return true
            // 动画 WebP 平台解码器读不出尺寸，API 28+ 阅读页支持播放（ImageDecoder）才放行落盘；
            // 低版本解不了，当作坏图不落无效缓存
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            return ImageFormatDetector.isAnimatedWebp(bytes)
        }
        return true
    }

    /**
     * 读取章节内容
     */
    fun getContent(book: Book, bookChapter: BookChapter): String? {
        // 标题/序号变过时按当前名字找不到文件，清单里记着缓存当时的名字
        val file = CacheManifestHelper.cachedTextFile(book, bookChapter) ?: downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        )
        if (file.exists()) {
            val string = file.readText()
            if (string.isEmpty()) {
                return null
            }
            return string
        }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && book.isEpub) {
                saveText(book, bookChapter, string)
            }
            return string
        }
        return null
    }

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        FileUtils.createFileIfNotExist(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName(),
        ).delete()
        // 删掉缓存后清单里的"已缓存"要与实际一致
        CacheManifestHelper.refreshAsync(book)
    }

    /**
     * 设置是否禁用正文的去除重复标题,针对单个章节
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val fileName = bookChapter.getFileName("nr")
        val contentProcessor = ContentProcessor.get(book)
        if (removeSameTitle) {
            val path = FileUtils.getPath(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName,
            )
            contentProcessor.removeSameTitleCache.remove(fileName)
            File(path).delete()
        } else {
            FileUtils.createFileIfNotExist(
                downloadDir,
                cacheFolderName,
                book.getFolderName(),
                fileName,
            )
            contentProcessor.removeSameTitleCache.add(fileName)
        }
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        val path = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName("nr"),
        )
        return !File(path).exists()
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String = name
        .replace(AppPattern.nameRegex, "")
        .trim { it <= ' ' }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String = author
        .replace(AppPattern.authorRegex, "")
        .trim { it <= ' ' }

    /**
     * 根据目录名获取当前章节
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0,
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = ChapterTitleMatcher.chapterNum(oldDurChapterName)
        val oldName = ChapterTitleMatcher.pureName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        val durIndex =
            if (oldChapterListSize == 0) {
                oldDurChapterIndex
            } else {
                oldDurChapterIndex * oldChapterListSize / newChapterSize
            }
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = 0
        var newNum = 0
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val newName = ChapterTitleMatcher.pureName(newChapterList[i].title)
                val temp = ChapterTitleMatcher.similarity(oldName, newName)
                if (temp > nameSim) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim < 0.96 && oldChapterNum > 0) {
            for (i in min..max) {
                val temp = ChapterTitleMatcher.chapterNum(newChapterList[i].title)
                if (temp == oldChapterNum) {
                    newNum = temp
                    newIndex = i
                    break
                } else if (abs(temp - oldChapterNum) < abs(newNum - oldChapterNum)) {
                    newNum = temp
                    newIndex = i
                }
            }
        }
        return if (nameSim > 0.96 || abs(newNum - oldChapterNum) < 1) {
            newIndex
        } else {
            min(max(0, newChapterList.size - 1), oldDurChapterIndex)
        }
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>,
    ): Int = oldBook.run {
        getDurChapter(durChapterIndex, durChapterTitle, newChapterList, totalChapterNum)
    }
}
