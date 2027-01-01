package io.legado.app.help.storage

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isVideo
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.utils.ACache
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.externalCache
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.atomic.AtomicLong

// ### 数据层
// 1. StorageCalculator.kt

// - 作用 ：缓存计算器，负责计算各类缓存大小和执行清理操作
// - 主要功能 ：
//   - 计算9种缓存类型的大小（书籍、Epub、临时文件、TTS、ACache、内部缓存、数据库、WebView、日志）
//   - 计算可展开缓存的详情列表（如每本书的缓存、每个TTS引擎的缓存）
//   - 执行缓存清理操作（支持整体清理和单独清理）

data class CacheDetail(
    val id: String,
    val name: String,
    val meta: String,
    val size: Long,
    val formattedSize: String,
    val path: String? = null,
    val openPath: String? = path
)

object StorageCalculator {

    private const val LOG_CACHE_DIR_NAME = "log"
    private const val TTS_CACHE_DIR_NAME = "httpTTS"
    private const val ACACHE_DIR_NAME = "ACache"
    private const val ACACHE_OTHER_ID = "__other__"
    private const val WEBVIEW_DIR_NAME = "app_webview"
    private const val HWS_WEBVIEW_DIR_NAME = "app_hws_webview"

    // 内部缓存（cacheDir 根）扫描时跳过已单列统计的子目录，避免与 TTS/ACache 类重复计数
    private val INTERNAL_EXCLUDED_ROOT_NAMES = setOf(TTS_CACHE_DIR_NAME, ACACHE_DIR_NAME)

    private val runtimeCachePrefixes = listOf(
        "v_" to "书源变量缓存",
        "userInfo_" to "用户信息缓存",
        "loginHeader_" to "登录Header缓存",
        "sourceVariable_" to "书源扩展缓存",
        "infoMap_" to "信息映射缓存"
    )

    // 缓存有效期：30秒内复用计算结果，避免频繁遍历目录
    private const val CACHE_EXPIRE_MS = 30_000L
    
    // 使用 AtomicLong 保证线程安全的缓存时间戳
    private var lastCacheTime = AtomicLong(0L)
    
    // 各类缓存大小的内存缓存，-1 表示未计算
    private var cachedEpubSize = AtomicLong(-1L)
    private var cachedTempSize = AtomicLong(-1L)
    private var cachedInternalSize = AtomicLong(-1L)
    private var cachedTtsSize = AtomicLong(-1L)
    private var cachedACacheSize = AtomicLong(-1L)
    private var cachedDbSize = AtomicLong(-1L)
    private var cachedLogSize = AtomicLong(-1L)
    private var cachedWebViewSize = AtomicLong(-1L)
    
    // 缓存数量统计
    private var cachedTtsCount = -1
    private var cachedACacheCount = -1
    
    // 清理时替换整组引用，清理前开始的后台扫描只能写回旧实例。
    private class BookStats {
        @Volatile var size = -1L
        @Volatile var count = -1
        @Volatile var folders: Map<String, Book>? = null
        @Volatile var foldersAt = 0L
    }

    @Volatile private var bookStats = BookStats()

    /** 只让书籍统计失效，不影响其余八类缓存。 */
    fun invalidateBookCache() {
        bookStats = BookStats()
    }

    internal fun sizesFresh(): Boolean = isCacheValid() && bookStats.size >= 0 && bookStats.count >= 0

    /**
     * 失效所有缓存，在清理缓存后调用
     */
    fun invalidateCache() {
        lastCacheTime.set(0L)
        invalidateBookCache()
        cachedEpubSize.set(-1L)
        cachedTempSize.set(-1L)
        cachedInternalSize.set(-1L)
        cachedTtsSize.set(-1L)
        cachedACacheSize.set(-1L)
        cachedDbSize.set(-1L)
        cachedLogSize.set(-1L)
        cachedWebViewSize.set(-1L)
        cachedTtsCount = -1
        cachedACacheCount = -1
    }
    
    /**
     * 检查缓存是否在有效期内
     */
    private fun isCacheValid(): Boolean {
        val now = System.currentTimeMillis()
        return now - lastCacheTime.get() < CACHE_EXPIRE_MS
    }
    
    /**
     * 更新缓存时间戳
     */
    private fun markCacheTime() {
        lastCacheTime.set(System.currentTimeMillis())
    }

    /**
     * 计算书籍缓存总大小
     * 优先使用内存缓存，避免重复遍历目录
     */
    suspend fun calculateBookCacheSize(): Long = withContext(Dispatchers.IO) {
        val stats = bookStats
        if (isCacheValid() && stats.size >= 0) return@withContext stats.size
        val cacheDir = appCtx.externalFiles.getFile("book_cache")
        val size = calculateDirSizeFast(cacheDir)
        stats.size = size
        markCacheTime()
        size
    }

    /**
     * 计算每本书的缓存详情
     * 使用预构建的Map索引查找书籍，避免O(n)遍历
     */
    suspend fun calculateBookCacheDetails(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val cacheDir = appCtx.externalFiles.getFile("book_cache")
        val details = mutableListOf<CacheDetail>()
        // 使用Map索引，O(1)查找替代O(n)遍历
        val folderMap = getBookFolderMap()
        
        cacheDir.listFiles()?.forEach { bookDir ->
            if (bookDir.isDirectory) {
                val book = folderMap[bookDir.name]
                val size = calculateDirSizeFast(bookDir)
                if (size > 0) {
                    val chapterCount = countCachedChapters(bookDir, book)
                    val name = book?.name ?: bookDir.name
                    val meta = if (book != null) {
                        "${chapterCount}章 · 最后阅读: ${formatLastRead(book)}"
                    } else {
                        "${chapterCount}章"
                    }
                    details.add(CacheDetail(
                        id = book?.bookUrl ?: bookDir.name,
                        name = name,
                        meta = meta,
                        size = size,
                        formattedSize = ConvertUtils.formatFileSize(size),
                        path = bookDir.absolutePath
                    ))
                }
            }
        }
        
        details.sortedByDescending { it.size }
    }

    /**
     * 获取书籍文件夹名到Book对象的映射
     * 使用缓存避免每次都查询数据库全表
     */
    private fun getBookFolderMap(): Map<String, Book> {
        val now = System.currentTimeMillis()
        val stats = bookStats
        stats.folders?.let { if (now - stats.foldersAt < CACHE_EXPIRE_MS) return it }
        // 一次性构建Map索引，后续查找为O(1)
        val map = try {
            appDb.bookDao.all.associateBy { it.getFolderName() }
        } catch (e: Exception) {
            AppLog.put("构建书籍文件夹映射失败\n${e.localizedMessage}", e)
            emptyMap()
        }
        stats.folders = map
        stats.foldersAt = now
        return map
    }

    private fun countCachedChapters(bookDir: File, book: Book? = null): Int {
        if (book != null && (book.isVideo || book.isAudio)) {
            // 音视频书缓存的是一章一个媒体文件，按各自的媒体缓存判定
            val useVideoCache = book.isVideo
            return runCatching {
                //按"确实有缓存的地址"统计：章节表里的地址过期后不该被算成没缓存
                val manifest = CacheManifestHelper.read(book)
                appDb.bookChapterDao.getChapterList(book.bookUrl)
                    .count { CacheManifestHelper.cachedMediaUrl(book, it, manifest) != null }
            }.getOrDefault(0)
        }
        return bookDir.listFiles()?.count { it.isFile && it.extension == "nb" } ?: 0
    }

    private fun formatLastRead(book: Book): String {
        val time = book.durChapterTime
        if (time == 0L) return "未知"
        val now = System.currentTimeMillis()
        val diff = now - time
        return when {
            diff < 60 * 1000 -> "刚刚"
            diff < 60 * 60 * 1000 -> "${diff / (60 * 1000)}分钟前"
            diff < 24 * 60 * 60 * 1000 -> "${diff / (60 * 60 * 1000)}小时前"
            diff < 7 * 24 * 60 * 60 * 1000 -> "${diff / (24 * 60 * 60 * 1000)}天前"
            else -> {
                val sdf = java.text.SimpleDateFormat("MM-dd", java.util.Locale.getDefault())
                sdf.format(java.util.Date(time))
            }
        }
    }

    /**
     * 清理书籍缓存
     * 清理后失效缓存，确保下次计算获取最新值
     */
    fun clearBookCache(bookUrl: String? = null) {
        invalidateCache()
        if (bookUrl == null) {
            BookHelp.clearCache()
        } else {
            val book = appDb.bookDao.getBook(bookUrl)
            if (book != null) {
                BookHelp.clearCache(book)
            } else {
                FileUtils.delete(appCtx.externalFiles.getFile("book_cache", bookUrl).absolutePath)
            }
        }
    }

    suspend fun calculateTtsCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedTtsSize.get() >= 0) {
            return@withContext cachedTtsSize.get()
        }
        val ttsDir = appCtx.cacheDir.getFile(TTS_CACHE_DIR_NAME)
        val size = calculateDirSizeFast(ttsDir)
        cachedTtsSize.set(size)
        markCacheTime()
        size
    }

    suspend fun calculateTtsCacheDetails(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val ttsDir = appCtx.cacheDir.getFile(TTS_CACHE_DIR_NAME)
        val details = mutableListOf<CacheDetail>()
        
        ttsDir.listFiles()?.forEach { engineDir ->
            if (engineDir.isDirectory) {
                val sizeAndLastModified = calculateDirSizeAndLastModified(engineDir)
                if (sizeAndLastModified.first > 0) {
                    details.add(CacheDetail(
                        id = engineDir.name,
                        name = getTtsEngineName(engineDir.name),
                        meta = "最后使用: ${formatLastModified(sizeAndLastModified.second)}",
                        size = sizeAndLastModified.first,
                        formattedSize = ConvertUtils.formatFileSize(sizeAndLastModified.first),
                        path = engineDir.absolutePath
                    ))
                }
            }
        }
        
        details.sortedByDescending { it.size }
    }

    private fun getTtsEngineName(engineId: String): String {
        return when (engineId) {
            "baidu" -> "百度TTS"
            "xunfei" -> "讯飞TTS"
            "azure" -> "Azure TTS"
            "google" -> "Google TTS"
            else -> engineId
        }
    }

    private fun formatLastModified(lastModified: Long): String {
        if (lastModified == 0L) return "未知"
        val now = System.currentTimeMillis()
        val diff = now - lastModified
        return when {
            diff < 60 * 60 * 1000 -> "刚刚"
            diff < 24 * 60 * 60 * 1000 -> "${diff / (60 * 60 * 1000)}小时前"
            diff < 7 * 24 * 60 * 60 * 1000 -> "${diff / (24 * 60 * 60 * 1000)}天前"
            else -> "${diff / (24 * 60 * 60 * 1000)}天前"
        }
    }

    fun clearTtsCache(engineId: String? = null) {
        invalidateCache()
        val ttsDir = appCtx.cacheDir.getFile(TTS_CACHE_DIR_NAME)
        if (engineId == null) {
            FileUtils.delete(ttsDir.absolutePath)
        } else {
            FileUtils.delete(ttsDir.getFile(engineId).absolutePath)
        }
    }

    suspend fun calculateACacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedACacheSize.get() >= 0) {
            return@withContext cachedACacheSize.get()
        }
        val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
        val size = calculateDirSizeFast(aCacheDir)
        cachedACacheSize.set(size)
        markCacheTime()
        size
    }

    /**
     * 计算ACache详情
     * 优化：只遍历一次目录，同时计算所有前缀的统计信息
     */
    suspend fun calculateACacheDetails(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
        if (!aCacheDir.exists()) return@withContext emptyList()
        
        val prefixes = listOf(
            "v_" to "书源变量缓存",
            "userInfo_" to "用户信息缓存",
            "loginHeader_" to "登录Header缓存",
            "sourceVariable_" to "书源扩展缓存",
            "infoMap_" to "信息映射缓存"
        )
        
        // 初始化各前缀的统计累加器
        val prefixStats = mutableMapOf<String, Pair<Long, Int>>()
        prefixes.forEach { (prefix, _) ->
            prefixStats[prefix] = Pair(0L, 0)
        }
        
        // 单次遍历统计所有前缀，避免每个前缀都遍历一次目录
        aCacheDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                for ((prefix, _) in prefixes) {
                    if (file.name.startsWith(prefix)) {
                        val current = prefixStats[prefix]!!
                        prefixStats[prefix] = Pair(current.first + file.length(), current.second + 1)
                        break
                    }
                }
            }
        }
        
        val details = mutableListOf<CacheDetail>()
        prefixes.forEach { (prefix, name) ->
            val (size, count) = prefixStats[prefix] ?: Pair(0L, 0)
            if (count > 0) {
                details.add(CacheDetail(
                    id = prefix,
                    name = name,
                    meta = "${prefix}前缀 · ${count}条",
                    size = size,
                    formattedSize = ConvertUtils.formatFileSize(size)
                ))
            }
        }
        
        details.sortedByDescending { it.size }
    }

    fun clearACache(prefix: String? = null) {
        invalidateCache()
        if (prefix == null) {
            ACache.get().clear()
        } else {
            val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
            aCacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.startsWith(prefix)) {
                    file.delete()
                }
            }
        }
    }

    suspend fun calculateACacheDetailsAccurate(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
        if (!aCacheDir.exists()) return@withContext emptyList()

        val prefixStats = mutableMapOf<String, Pair<Long, Int>>()
        runtimeCachePrefixes.forEach { (prefix, _) ->
            prefixStats[prefix] = Pair(0L, 0)
        }
        var otherSize = 0L
        var otherCount = 0

        aCacheDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                var matched = false
                for ((prefix, _) in runtimeCachePrefixes) {
                    if (file.name.startsWith(prefix)) {
                        val current = prefixStats[prefix] ?: Pair(0L, 0)
                        prefixStats[prefix] = Pair(current.first + file.length(), current.second + 1)
                        matched = true
                        break
                    }
                }
                if (!matched) {
                    otherSize += file.length()
                    otherCount++
                }
            }
        }

        val details = mutableListOf<CacheDetail>()
        runtimeCachePrefixes.forEach { (prefix, name) ->
            val (size, count) = prefixStats[prefix] ?: Pair(0L, 0)
            if (count > 0) {
                details.add(CacheDetail(
                    id = prefix,
                    name = name,
                    meta = "${prefix}前缀 · ${count}项",
                    size = size,
                    formattedSize = ConvertUtils.formatFileSize(size),
                    path = aCacheDir.absolutePath
                ))
            }
        }
        if (otherCount > 0) {
            details.add(CacheDetail(
                id = ACACHE_OTHER_ID,
                name = "其他 ACache 缓存",
                meta = "${otherCount}项",
                size = otherSize,
                formattedSize = ConvertUtils.formatFileSize(otherSize),
                path = aCacheDir.absolutePath
            ))
        }

        details.sortedByDescending { it.size }
    }

    fun clearACacheAccurate(prefix: String? = null) {
        invalidateCache()
        if (prefix == null) {
            ACache.get().clear()
            return
        }
        val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
        aCacheDir.listFiles()?.forEach { file ->
            val shouldDelete = if (prefix == ACACHE_OTHER_ID) {
                file.isFile && runtimeCachePrefixes.none { (knownPrefix, _) ->
                    file.name.startsWith(knownPrefix)
                }
            } else {
                file.isFile && file.name.startsWith(prefix)
            }
            if (shouldDelete) {
                file.delete()
            }
        }
    }

    suspend fun calculateDbCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedDbSize.get() >= 0) {
            return@withContext cachedDbSize.get()
        }
        val size = try {
            appDb.cacheDao.getAllRuntimeSourceCaches().sumOf { cache ->
                cache.key.toByteArray().size + (cache.value?.toByteArray()?.size ?: 0) + Long.SIZE_BYTES
            }.toLong()
        } catch (e: Exception) {
            0L
        }
        cachedDbSize.set(size)
        markCacheTime()
        size
    }

    suspend fun calculateDbCacheDetails(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val details = mutableListOf<CacheDetail>()
        
        try {
            val dbFile = appCtx.getDatabasePath("legado.db")
            if (dbFile.exists()) {
                val walFile = File(dbFile.parent, "legado.db-wal")
                val shmFile = File(dbFile.parent, "legado.db-shm")
                
                val mainSize = dbFile.length()
                val walSize = if (walFile.exists()) walFile.length() else 0L
                val shmSize = if (shmFile.exists()) shmFile.length() else 0L
                
                details.add(CacheDetail(
                    id = "main",
                    name = "主数据库",
                    meta = "legado.db",
                    size = mainSize,
                    formattedSize = ConvertUtils.formatFileSize(mainSize)
                ))
                
                if (walSize > 0) {
                    details.add(CacheDetail(
                        id = "wal",
                        name = "WAL日志",
                        meta = "legado.db-wal",
                        size = walSize,
                        formattedSize = ConvertUtils.formatFileSize(walSize)
                    ))
                }
                
                if (shmSize > 0) {
                    details.add(CacheDetail(
                        id = "shm",
                        name = "共享内存",
                        meta = "legado.db-shm",
                        size = shmSize,
                        formattedSize = ConvertUtils.formatFileSize(shmSize)
                    ))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        details.sortedByDescending { it.size }
    }

    suspend fun clearDbCache() = withContext(Dispatchers.IO) {
        invalidateCache()
        try {
            appDb.cacheDao.deleteAllRuntimeSourceCaches()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun calculateDbCacheDetailsAccurate(): List<CacheDetail> = withContext(Dispatchers.IO) {
        val details = mutableListOf<CacheDetail>()
        try {
            val caches = appDb.cacheDao.getAllRuntimeSourceCaches()
            runtimeCachePrefixes.forEach { (prefix, name) ->
                val matchedCaches = caches.filter { it.key.startsWith(prefix) }
                if (matchedCaches.isNotEmpty()) {
                    val size = matchedCaches.sumOf { cache ->
                        cache.key.toByteArray().size + (cache.value?.toByteArray()?.size ?: 0) + Long.SIZE_BYTES
                    }.toLong()
                    details.add(CacheDetail(
                        id = prefix,
                        name = name,
                        meta = "${matchedCaches.size}项",
                        size = size,
                        formattedSize = ConvertUtils.formatFileSize(size),
                        path = appCtx.getDatabasePath("legado.db").absolutePath
                    ))
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        details.sortedByDescending { it.size }
    }

    suspend fun clearDbCacheByPrefix(prefix: String?) = withContext(Dispatchers.IO) {
        invalidateCache()
        try {
            if (prefix == null) {
                appDb.cacheDao.deleteAllRuntimeSourceCaches()
            } else {
                appDb.cacheDao.deleteRuntimeSourceCachesByPrefix(prefix)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    suspend fun calculateEpubCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedEpubSize.get() >= 0) {
            return@withContext cachedEpubSize.get()
        }
        val epubDir = appCtx.externalFiles.getFile("epub")
        val size = calculateDirSizeFast(epubDir)
        cachedEpubSize.set(size)
        markCacheTime()
        size
    }

    fun clearEpubCache() {
        invalidateCache()
        FileUtils.delete(appCtx.externalFiles.getFile("epub").absolutePath)
    }

    suspend fun calculateTempCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedTempSize.get() >= 0) {
            return@withContext cachedTempSize.get()
        }
        val size = calculateDirSizeFast(appCtx.externalCache, excludedRootNames = setOf(LOG_CACHE_DIR_NAME))
        cachedTempSize.set(size)
        markCacheTime()
        size
    }

    fun clearTempCache() {
        invalidateCache()
        clearDirChildren(appCtx.externalCache, setOf(LOG_CACHE_DIR_NAME))
    }

    /**
     * 计算内部缓存大小（cacheDir 根，跳过已单列统计的 httpTTS/ACache）
     * 覆盖 Cronet 下载残留、导出临时文件、WebView 网络缓存等
     */
    suspend fun calculateInternalCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedInternalSize.get() >= 0) {
            return@withContext cachedInternalSize.get()
        }
        val size = calculateDirSizeFast(appCtx.cacheDir, excludedRootNames = INTERNAL_EXCLUDED_ROOT_NAMES)
        cachedInternalSize.set(size)
        markCacheTime()
        size
    }

    fun clearInternalCache() {
        invalidateCache()
        clearDirChildren(appCtx.cacheDir, INTERNAL_EXCLUDED_ROOT_NAMES)
    }

    /**
     * 删除目录根下的全部条目（跳过 excludedRootNames 命中的根级条目）
     */
    private fun clearDirChildren(dir: File, excludedRootNames: Set<String> = emptySet()) {
        dir.listFiles()?.forEach {
            if (it.name in excludedRootNames) return@forEach
            if (it.isDirectory) {
                FileUtils.delete(it.absolutePath)
            } else {
                it.delete()
            }
        }
    }

    suspend fun calculateLogCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedLogSize.get() >= 0) {
            return@withContext cachedLogSize.get()
        }
        val logDir = appCtx.externalCache.getFile(LOG_CACHE_DIR_NAME)
        val size = calculateDirSizeFast(logDir)
        cachedLogSize.set(size)
        markCacheTime()
        size
    }

    fun clearLogCache() {
        invalidateCache()
        FileUtils.delete(appCtx.externalCache.getFile(LOG_CACHE_DIR_NAME).absolutePath)
    }

    suspend fun calculateWebViewCacheSize(): Long = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedWebViewSize.get() >= 0) {
            return@withContext cachedWebViewSize.get()
        }
        val size = getWebViewCacheDirs().sumOf { calculateDirSizeFast(it) }
        cachedWebViewSize.set(size)
        markCacheTime()
        size
    }

    suspend fun calculateWebViewCacheDetails(): List<CacheDetail> = withContext(Dispatchers.IO) {
        getWebViewCacheDirs().mapNotNull { dir ->
            val size = calculateDirSizeFast(dir)
            if (size <= 0L) return@mapNotNull null
            CacheDetail(
                id = dir.name,
                name = when (dir.name) {
                    WEBVIEW_DIR_NAME -> "WebView 数据"
                    HWS_WEBVIEW_DIR_NAME -> "华为 WebView 数据"
                    else -> dir.name
                },
                meta = dir.absolutePath,
                size = size,
                formattedSize = ConvertUtils.formatFileSize(size),
                path = dir.absolutePath
            )
        }.sortedByDescending { it.size }
    }

    fun clearWebViewCache(dirName: String? = null) {
        invalidateCache()
        if (dirName == null) {
            getWebViewCacheDirs().forEach { FileUtils.delete(it.absolutePath) }
        } else {
            getWebViewCacheDirs()
                .firstOrNull { it.name == dirName }
                ?.let { FileUtils.delete(it.absolutePath) }
        }
    }

    suspend fun countWebViewCacheDirs(): Int = withContext(Dispatchers.IO) {
        getWebViewCacheDirs().count { it.exists() && calculateDirSizeFast(it) > 0L }
    }

    private fun getWebViewCacheDirs(): List<File> {
        return listOf(
            appCtx.getDir("webview", android.content.Context.MODE_PRIVATE),
            appCtx.getDir("hws_webview", android.content.Context.MODE_PRIVATE)
        )
    }

    /**
     * 快速计算目录大小
     * 使用栈实现的迭代遍历，避免walkTopDown()的递归调用开销
     * 性能优于walkTopDown()，尤其对深层目录结构
     */
    private fun calculateDirSizeFast(
        dir: File,
        excludedRootNames: Set<String> = emptySet()
    ): Long {
        if (!dir.exists()) return 0L
        var size = 0L
        try {
            val stack = java.util.ArrayDeque<File>()
            dir.listFiles()?.forEach { file ->
                if (!excludedRootNames.contains(file.name)) {
                    stack.push(file)
                }
            }
            while (stack.isNotEmpty()) {
                val current = stack.pop()
                if (current.isFile) {
                    size += current.length()
                } else if (current.isDirectory) {
                    current.listFiles()?.forEach { file ->
                        if (file.isFile) {
                            size += file.length()
                        } else if (file.isDirectory) {
                            stack.push(file)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return size
    }

    /**
     * 计算目录大小和最后修改时间
     * 单次遍历同时获取两个值，避免遍历两次
     * @return Pair(大小, 最后修改时间)
     */
    private fun calculateDirSizeAndLastModified(dir: File): Pair<Long, Long> {
        if (!dir.exists()) return Pair(0L, 0L)
        var size = 0L
        var lastModified = 0L
        try {
            val stack = java.util.ArrayDeque<File>()
            stack.push(dir)
            while (stack.isNotEmpty()) {
                val current = stack.pop()
                current.listFiles()?.forEach { file ->
                    if (file.isFile) {
                        size += file.length()
                        val fileTime = file.lastModified()
                        if (fileTime > lastModified) {
                            lastModified = fileTime
                        }
                    } else if (file.isDirectory) {
                        stack.push(file)
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return Pair(size, lastModified)
    }

    suspend fun countCachedBooks(): Int = withContext(Dispatchers.IO) {
        val stats = bookStats
        if (isCacheValid() && stats.count >= 0) return@withContext stats.count
        val cacheDir = appCtx.externalFiles.getFile("book_cache")
        val count = cacheDir.listFiles()?.count { it.isDirectory } ?: 0
        stats.count = count
        markCacheTime()
        count
    }

    suspend fun countTtsEngines(): Int = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedTtsCount >= 0) {
            return@withContext cachedTtsCount
        }
        val ttsDir = appCtx.cacheDir.getFile(TTS_CACHE_DIR_NAME)
        val count = ttsDir.listFiles()?.count { it.isDirectory } ?: 0
        cachedTtsCount = count
        markCacheTime()
        count
    }

    suspend fun countACacheItems(): Int = withContext(Dispatchers.IO) {
        if (isCacheValid() && cachedACacheCount >= 0) {
            return@withContext cachedACacheCount
        }
        val aCacheDir = File(appCtx.cacheDir, ACACHE_DIR_NAME)
        val count = if (!aCacheDir.exists()) 0 else aCacheDir.listFiles()?.count { it.isFile } ?: 0
        cachedACacheCount = count
        markCacheTime()
        count
    }

    suspend fun countDbCacheItems(): Int = withContext(Dispatchers.IO) {
        try {
            appDb.cacheDao.getAllRuntimeSourceCaches().size
        } catch (e: Exception) {
            0
        }
    }
}
