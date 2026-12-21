package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.BuildConfig
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.BookCover
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.help.storage.BackupSelectorConfig
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getSharedPreferences
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.outputStream
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import androidx.core.content.edit
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Cache
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME
import io.legado.app.ui.book.read.config.highlight.HighlightRuleStore
import io.legado.app.ui.book.read.websearch.SearchEngineHelper
import io.legado.app.data.repository.CoverGalleryRepository

/**
 * 章节缓存信息
 * 用于记录单个章节的缓存文件信息
 *
 * 唯一一份定义：常规备份 stageBookCache 与「书籍缓存选择」单独导出 ZIP 共用，
 * 请勿在其他包内重复声明（字段名不一致会导致缓存索引解析失败）。
 */
data class ChapterCacheInfo(
    val index: Int,           // 章节序号
    val title: String,        // 章节标题
    val titleMD5: String,     // 标题MD5
    val fileName: String      // 原始文件名
)

/**
 * 书籍缓存索引数据类
 * 用于记录备份中每本书的缓存信息，恢复时用于匹配
 *
 * 唯一一份定义，走 GSON 写入 bookCacheIndex.json，需配合 ProGuard keep 规则。
 */
data class BookCacheIndex(
    val bookUrl: String,
    val bookName: String,
    val author: String,
    val folderName: String,
    val chapters: List<ChapterCacheInfo> = emptyList()  // 章节信息列表
)

/**
 * 备份管理类
 * 
 * 负责应用数据的备份功能，包括：
 * - 书架、书签、书源等数据库数据
 * - 阅读配置、主题配置等SharedPreferences数据
 * - 自定义配置文件（阅读样式、主题、封面规则等）
 * 
 * 备份流程：
 * 1. 将数据库数据导出为JSON文件
 * 2. 将SharedPreferences导出为XML文件
 * 3. 复制自定义配置文件
 * 4. 打包成ZIP文件
 * 5. 保存到本地目录或WebDav云端
 * 
 * 支持的备份内容：
 * - bookshelf.json: 书架书籍列表
 * - bookmark.json: 书签列表
 * - bookGroup.json: 书籍分组
 * - bookSource.json: 书源列表
 * - rssSources.json: 订阅源列表
 * - rssStar.json: 订阅收藏
 * - replaceRule.json: 替换规则
 * - readRecord.json: 阅读记录
 * - searchHistory.json: 搜索历史
 * - sourceSub.json: 订阅源
 * - txtTocRule.json: TXT目录规则
 * - httpTTS.json: TTS配置
 * - keyboardAssists.json: 键盘辅助
 * - dictRule.json: 词典规则
 * - servers.json: 服务器配置（加密存储）
 * - config.xml: 应用配置
 * - videoConfig.xml: 视频播放配置
 */
object Backup {
    private const val runtimeSourceCacheFileName = "runtimeSourceCache.json"
    private const val bookCacheFolderName = "book_cache"
    private const val bookCacheIndexFileName = "bookCacheIndex.json"
    private const val bookCacheBooksFileName = "bookCacheBooks.json"

    /** 备份临时目录路径，用于存放解压/压缩前的文件 */
    val backupPath: String by lazy {
        appCtx.filesDir.getFile("backup").createFolderIfNotExist().absolutePath
    }

    /** 临时ZIP文件路径，备份完成后会删除 */
    val zipFilePath = "${appCtx.externalFiles.absolutePath}${File.separator}tmp_backup.zip"

    private const val TAG = "Backup"
    private const val READ_BG_DIR = "bg"

    /**
     * 备份/恢复共用的工作区锁。
     *
     * 两者都使用 `files/backup` 与 `tmp_backup.zip`，必须互斥；
     * 恢复期间调用 [createSnapshot] 时不要再取锁，避免同一协程重入死锁。
     */
    internal val workMutex = Mutex()

    /** 备份文件名列表，定义所有需要备份的文件 */
    private val backupFileNames by lazy {
        arrayOf(
            "bookshelf.json",
            "bookmark.json",
            "bookGroup.json",
            "bookSource.json",
            "rssSources.json",
            "rssStar.json",
            "sourceSub.json",
            "webSearchEngines.json",
            "replaceRule.json",
            HighlightRuleStore.backupFileName,
            "bookChapter.json",
            "readRecord.json",
            "readRecordDetail.json",
            "readRecordSession.json",
            "searchHistory.json",
            "txtTocRule.json",
            "httpTTS.json",
            "keyboardAssists.json",
            "dictRule.json",
            "servers.json",
            DirectLinkUpload.ruleFileName,
            ReadBookConfig.configFileName,
            ReadBookConfig.shareConfigFileName,
            ThemeConfig.configFileName,
            BookCover.configFileName,
            "config.xml",
            "videoConfig.xml",
            "homepage.json",
            CoverGalleryRepository.backupDirName
        )
    }

    /** 获取所有背景图片文件 */
    fun getBackgroundImageFiles(): List<File> {
        val files = mutableListOf<File>()
        
        // 阅读界面背景图片
        val bgStrList = ReadBookConfig.getAllPicBgStr()
        LogUtils.d(TAG, "阅读背景 getAllPicBgStr 返回: $bgStrList")
        bgStrList.mapNotNull { bg ->
            LogUtils.d(TAG, "处理阅读背景: $bg")
            val file = if (bg.contains(File.separator)) {
                File(bg)
            } else {
                appCtx.externalFiles.getFile(READ_BG_DIR, bg)
            }
            LogUtils.d(TAG, "阅读背景文件路径: ${file.absolutePath}, 存在: ${file.exists()}, 是文件: ${file.isFile}")
            file.takeIf { it.exists() && it.isFile }
        }.let { files.addAll(it) }
        
        // 主题背景图片
        val themeBgPath = appCtx.getPrefString(PreferKey.bgImage)
        LogUtils.d(TAG, "主题白天背景路径: $themeBgPath")
        themeBgPath?.let { path ->
            val file = if (path.startsWith("http")) {
                val name = ThemeConfig.getUrlToFile(path)
                appCtx.externalFiles.getFile(PreferKey.bgImage, name)
            } else if (path.contains(File.separator)) {
                File(path)
            } else {
                appCtx.externalFiles.getFile(PreferKey.bgImage, path)
            }
            LogUtils.d(TAG, "主题白天背景文件: ${file.absolutePath}, 存在: ${file.exists()}, 是文件: ${file.isFile}")
            if (file.exists() && file.isFile) {
                files.add(file)
            }
        }
        
        val themeBgNightPath = appCtx.getPrefString(PreferKey.bgImageN)
        LogUtils.d(TAG, "主题夜间背景路径: $themeBgNightPath")
        themeBgNightPath?.let { path ->
            val file = if (path.startsWith("http")) {
                val name = ThemeConfig.getUrlToFile(path)
                appCtx.externalFiles.getFile(PreferKey.bgImageN, name)
            } else if (path.contains(File.separator)) {
                File(path)
            } else {
                appCtx.externalFiles.getFile(PreferKey.bgImageN, path)
            }
            LogUtils.d(TAG, "主题夜间背景文件: ${file.absolutePath}, 存在: ${file.exists()}, 是文件: ${file.isFile}")
            if (file.exists() && file.isFile) {
                files.add(file)
            }
        }
        
        return files.distinctBy { it.absolutePath }
    }

    private fun getReadBackgroundImageFiles(): List<File> {
        return ReadBookConfig.getAllPicBgStr().mapNotNull { bg ->
            val file = if (bg.contains(File.separator)) {
                File(bg)
            } else {
                appCtx.externalFiles.getFile(READ_BG_DIR, bg)
            }
            file.takeIf { it.exists() && it.isFile }
        }.distinctBy { it.absolutePath }
    }

    private fun resolveThemeBackgroundFile(path: String, prefKey: String): File? {
        val file = when {
            path.startsWith("http") -> {
                val name = ThemeConfig.getUrlToFile(path)
                appCtx.externalFiles.getFile(prefKey, name)
            }
            path.contains(File.separator) -> File(path)
            else -> appCtx.externalFiles.getFile(prefKey, path)
        }
        return file.takeIf { it.exists() && it.isFile }
    }

    private fun getThemeConfigBackgroundFiles(): List<Pair<String, File>> {
        return ThemeConfig.configList.mapNotNull { config ->
            val bgPath = config.backgroundImgPath ?: return@mapNotNull null
            val prefKey = if (config.isNightTheme) PreferKey.bgImageN else PreferKey.bgImage
            resolveThemeBackgroundFile(bgPath, prefKey)?.let { prefKey to it }
        }.distinctBy { "${it.first}:${it.second.absolutePath}" }
    }

    private fun getRuntimeSourceCaches(): List<Cache> {
        return appDb.cacheDao.getRuntimeSourceCaches(System.currentTimeMillis())
    }

    private fun stageRuntimeSourceCaches(rootPath: String) {
        val runtimeCaches = getRuntimeSourceCaches()
        FileUtils.createFileIfNotExist(rootPath + File.separator + runtimeSourceCacheFileName)
            .writeText(GSON.toJson(runtimeCaches))
    }

    fun stageBackgroundImageFiles(rootPath: String) {
        // 阅读界面背景图片：直接复制到暂存根目录
        getReadBackgroundImageFiles().forEach { bgFile ->
            bgFile.copyTo(File(rootPath, bgFile.name), overwrite = true)
        }
        // 防御性清理：删除已有的 bgImage/bgImageN 子目录，
        // 避免因上次备份清理不彻底导致残留的已删除图片被一并打包
        val themePrefKeys = listOf(PreferKey.bgImage, PreferKey.bgImageN)
        themePrefKeys.forEach { prefKey ->
            FileUtils.delete(File(rootPath, prefKey).absolutePath)
        }
        // 当前生效的主题背景图片
        themePrefKeys.forEach { prefKey ->
            appCtx.getPrefString(prefKey)?.let { path ->
                resolveThemeBackgroundFile(path, prefKey)
            }?.let { bgFile ->
                val targetDir = File(rootPath, prefKey).createFolderIfNotExist()
                bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
            }
        }
        // 所有已保存主题配置中的背景图片
        getThemeConfigBackgroundFiles().forEach { (prefKey, bgFile) ->
            val targetDir = File(rootPath, prefKey).createFolderIfNotExist()
            bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
        }
    }

    fun stageHighlightRuleBackgroundFiles(rootPath: String) {
        val targetDir = File(rootPath, HighlightRuleStore.backupBgDirName).createFolderIfNotExist()
        HighlightRuleStore.getUsedBgImageFiles(appCtx).forEach { bgFile ->
            bgFile.copyTo(File(targetDir, bgFile.name), overwrite = true)
        }
    }

    private fun stageCoverGallery(rootPath: String) {
        val groups = appDb.coverGalleryDao.allGroups
        if (groups.isEmpty()) return
        val imagesByGroup = appDb.coverGalleryDao.allImages.groupBy { it.groupId }
        val rootDir = File(rootPath, CoverGalleryRepository.backupDirName).createFolderIfNotExist()
        val usedFolderNames = hashSetOf<String>()
        groups.forEachIndexed { index, group ->
            val folderName = uniqueCoverGalleryFolderName(group.name, index, usedFolderNames)
            val groupDir = File(rootDir, folderName).createFolderIfNotExist()
            imagesByGroup[group.id].orEmpty()
                .sortedWith(compareBy({ it.order }, { it.id }))
                .map { File(it.path) }
                .filter { it.exists() && it.isFile }
                .distinctBy { it.absolutePath }
                .forEach { imageFile ->
                    imageFile.copyTo(File(groupDir, imageFile.name), overwrite = true)
                }
        }
    }

    private fun uniqueCoverGalleryFolderName(
        groupName: String,
        index: Int,
        usedFolderNames: MutableSet<String>
    ): String {
        val fallbackName = "group${index + 1}"
        val baseName = groupName.ifBlank { fallbackName }.normalizeFileName().ifBlank {
            fallbackName
        }
        var folderName = baseName
        var suffix = 2
        while (!usedFolderNames.add(folderName)) {
            folderName = "$baseName ($suffix)"
            suffix++
        }
        return folderName
    }

    /**
     * 收集待打包的文件路径列表。
     *
     * 备份采用 staging-based 架构：所有待备份内容（JSON 数据文件、背景图片、
     * 封面图集等）已通过各 stage*() 方法预先复制到 backupPath 暂存目录。
     * 本函数只需返回 backupPath 下的所有直接子项，由 ZipUtils.zipFile()
     * 递归处理子目录内容。
     *
     * 这确保了只有被 stage*() 明确复制的文件才会进入备份包，
     * 不会意外包含外部目录中未被引用的残留图片文件。
     */
    private fun getBackupPaths(): ArrayList<String> {
        return File(backupPath)
            .listFiles()
            ?.mapTo(arrayListOf()) { it.absolutePath }
            ?: arrayListOf()
    }

    /**
     * 生成备份ZIP文件名
     * 格式：backup{日期}-{设备名}.zip 或 backup{日期}.zip
     * 
     * @return 格式化的备份文件名
     */
    private fun getNowZipFileName(): String {
        val backupTime = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault())
            .format(Date(System.currentTimeMillis()))
        val deviceName = AppConfig.webDavDeviceName?.takeIf { it.isNotBlank() }
        return if (deviceName != null) {
            "backup-${backupTime}-${deviceName}.zip"
        } else {
            "backup-${backupTime}.zip"
        }.normalizeFileName()
    }

    /**
     * 仅保留最新备份时使用的固定名，按设备隔离，避免多设备互相覆盖。
     */
    private fun getLatestZipFileName(): String {
        val deviceName = AppConfig.webDavDeviceName?.takeIf { it.isNotBlank() }
        return if (deviceName != null) {
            "backup-latest-${deviceName}.zip"
        } else {
            "backup-latest.zip"
        }.normalizeFileName()
    }

    /**
     * 本地自动备份是否到期：距上次本地备份成功超过 24 小时。
     */
    private fun shouldLocalBackup(now: Long): Boolean {
        val day = TimeUnit.DAYS.toMillis(1)
        return LocalConfig.lastLocalBackupSuccess + day < now
    }

    /**
     * 云端自动备份是否到期：配置了 WebDAV 且距上次云端成功超过 24 小时。
     * 上传失败时按 1h/6h/24h 退避重试，不因一次失败就静默 24 小时。
     */
    private fun shouldCloudBackup(now: Long): Boolean {
        if (!AppWebDav.isOk) {
            return false
        }
        val day = TimeUnit.DAYS.toMillis(1)
        if (LocalConfig.lastCloudBackupSuccess + day >= now) {
            return false
        }
        val wait = when (LocalConfig.backupRetryCount) {
            0 -> 0L
            1 -> TimeUnit.HOURS.toMillis(1)
            2 -> TimeUnit.HOURS.toMillis(6)
            else -> day
        }
        return LocalConfig.lastBackupAttempt + wait < now
    }

    /**
     * 自动备份入口。
     *
     * [AppConfig.autoBackup] 为总开关；关闭时完全跳过，且不改动时间戳，
     * 避免下次打开时立即触发。[AppConfig.autoBackupLocal] 与
     * [AppConfig.autoBackupCloud] 分别控制本地、云端两路，互不影响：
     * 只开一路时仅执行该路，勾选内容也各自独立（见 [BackupSelectorConfig.Scope]）。
     */
    fun autoBack(context: Context) {
        if (!AppConfig.autoBackup) {
            return
        }
        val now = System.currentTimeMillis()
        val wantLocal = AppConfig.autoBackupLocal && shouldLocalBackup(now)
        val wantCloud = AppConfig.autoBackupCloud && shouldCloudBackup(now)
        if (!wantLocal && !wantCloud) {
            return
        }
        Coroutine.async {
            workMutex.withLock {
                // 二次检查，避免等待锁期间其它备份已更新时间戳
                val nowLocked = System.currentTimeMillis()
                val doLocal = AppConfig.autoBackupLocal && shouldLocalBackup(nowLocked)
                val doCloud = AppConfig.autoBackupCloud && shouldCloudBackup(nowLocked)
                if (doLocal || doCloud) {
                    runAutoBackup(context, doLocal, doCloud)
                }
            }
        }.onError {
            AppLog.put("自动备份失败\n${it.localizedMessage}")
        }
    }

    /**
     * 按本地/云两个子开关的组合执行自动备份。
     *
     * 两路都到期时复用勾选一致性优化：勾选相同只打包一次，本地保存与云端上传共用
     * 同一个包；勾选不同则分别打包。只开一路时仅打包对应那份数据，避免写入
     * 另一路的时间戳（[LocalConfig.lastLocalBackupSuccess] /
     * [LocalConfig.lastCloudBackupSuccess]）而干扰其独立的到期判断。
     */
    private suspend fun runAutoBackup(
        context: Context,
        backupLocal: Boolean,
        backupCloud: Boolean,
        onProgress: ((String) -> Unit)? = null
    ) {
        val localScope = BackupSelectorConfig.Scope.Local
        val webDavScope = BackupSelectorConfig.Scope.WebDav
        when {
            backupLocal && backupCloud && BackupSelectorConfig.isSameSelection() -> {
                // 勾选一致：一次打包，本地保存 + 云端上传共用同一个包
                backup(
                    context = context,
                    path = AppConfig.backupPath,
                    localOnly = false,
                    scope = localScope,
                    copyToLocal = true,
                    onProgress = onProgress
                )
            }

            backupLocal && backupCloud -> {
                // 勾选不同：分别打包，各自只包含自己选中的内容
                backup(
                    context = context,
                    path = AppConfig.backupPath,
                    localOnly = true,
                    scope = localScope,
                    copyToLocal = true,
                    onProgress = onProgress
                )
                backup(
                    context = context,
                    path = null,
                    localOnly = false,
                    scope = webDavScope,
                    copyToLocal = false,
                    onProgress = onProgress
                )
            }

            backupLocal -> {
                backup(
                    context = context,
                    path = AppConfig.backupPath,
                    localOnly = true,
                    scope = localScope,
                    copyToLocal = true,
                    onProgress = onProgress
                )
            }

            backupCloud -> {
                backup(
                    context = context,
                    path = null,
                    localOnly = false,
                    scope = webDavScope,
                    copyToLocal = false,
                    onProgress = onProgress
                )
            }
        }
    }

    /**
     * 带锁的备份方法
     * 使用互斥锁确保同一时间只有一个备份操作在执行
     * 
     * @param context Android Context
     * @param path 备份目标路径，可为null（使用默认路径）
     * @param localOnly 是否仅备份到本地，跳过WebDav上传
     */
    suspend fun backupLocked(
        context: Context,
        path: String?,
        localOnly: Boolean = false,
        onProgress: ((String) -> Unit)? = null
    ) {
        workMutex.withLock {
            withContext(IO) {
                runBackup(context, path, localOnly, onProgress)
            }
        }
    }

    /**
     * 按备份目标执行备份。
     *
     * 本地备份与 WebDAV 云备份各自使用独立的勾选结果（见 [BackupSelectorConfig.Scope]）：
     * - 两者勾选一致、或仅备份本地时只打包一次，本地保存与云端上传共用同一个备份包；
     * - 勾选不同时分别打包，各自只包含自己选中的内容，互不干扰。
     *
     * @param context Android Context
     * @param path 本地备份目标路径，可为null（使用默认路径）
     * @param localOnly 是否仅备份到本地，跳过WebDav上传
     */
    private suspend fun runBackup(
        context: Context,
        path: String?,
        localOnly: Boolean,
        onProgress: ((String) -> Unit)?
    ) {
        val localScope = BackupSelectorConfig.Scope.Local
        val webDavScope = BackupSelectorConfig.Scope.WebDav
        if (localOnly || BackupSelectorConfig.isSameSelection()) {
            backup(
                context = context,
                path = path,
                localOnly = localOnly,
                scope = localScope,
                copyToLocal = true,
                onProgress = onProgress
            )
        } else {
            // 本地：按本地勾选打包，保存到本地备份目录
            backup(
                context = context,
                path = path,
                localOnly = true,
                scope = localScope,
                copyToLocal = true,
                onProgress = onProgress
            )
            // 云端：按云端勾选另打一个包上传，不再覆盖本地备份文件
            backup(
                context = context,
                path = null,
                localOnly = false,
                scope = webDavScope,
                copyToLocal = false,
                onProgress = onProgress
            )
        }
    }

    /**
     * 核心备份逻辑
     * 
     * 执行步骤：
     * 1. 清理旧的临时文件
     * 2. 导出数据库数据到JSON文件
     * 3. 导出SharedPreferences配置
     * 4. 打包成ZIP文件
     * 5. 复制到目标目录
     * 6. 上传到WebDav（如果配置且非仅本地模式）
     * 7. 清理临时文件
     * 
     * @param context Android Context
     * @param path 备份目标路径
     * @param localOnly 是否仅备份到本地，跳过WebDav上传
     * @param scope 本次打包使用哪个备份目标的勾选结果
     * @param copyToLocal 是否把打包结果复制到本地备份目录
     */
    private suspend fun backup(
        context: Context,
        path: String?,
        localOnly: Boolean = false,
        scope: BackupSelectorConfig.Scope = BackupSelectorConfig.Scope.Local,
        copyToLocal: Boolean = true,
        onProgress: ((String) -> Unit)? = null
    ) {
        LogUtils.d(TAG, "开始备份 path:$path")
        val now = System.currentTimeMillis()
        LocalConfig.lastBackup = now
        LocalConfig.lastBackupAttempt = now
        val aes = BackupAES()
        FileUtils.delete(backupPath)

        val selectedFiles = BackupSelectorConfig.getSelectedFileNames(scope)

        // 导出数据库数据到JSON文件
        if (selectedFiles.contains("bookshelf.json")) {
            writeListToJson(appDb.bookDao.all, "bookshelf.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("bookmark.json")) {
            writeListToJson(appDb.bookmarkDao.all, "bookmark.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("bookGroup.json")) {
            writeListToJson(appDb.bookGroupDao.all, "bookGroup.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("bookSource.json")) {
            writeListToJson(appDb.bookSourceDao.all, "bookSource.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("rssSources.json")) {
            writeListToJson(appDb.rssSourceDao.all, "rssSources.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("rssStar.json")) {
            writeListToJson(appDb.rssStarDao.all, "rssStar.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("sourceSub.json")) {
            writeListToJson(appDb.ruleSubDao.all, "sourceSub.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("webSearchEngines.json")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("webSearchEngines.json"))
            val engines = SearchEngineHelper.loadSearchEngines(appCtx)
            FileUtils.createFileIfNotExist(backupPath + File.separator + "webSearchEngines.json")
                .writeText(GSON.toJson(engines))
        }
        if (selectedFiles.contains("replaceRule.json")) {
            writeListToJson(appDb.replaceRuleDao.all, "replaceRule.json", backupPath, onProgress)
        }
        if (selectedFiles.contains(HighlightRuleStore.backupFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(HighlightRuleStore.backupFileName))
            FileUtils.createFileIfNotExist(backupPath + File.separator + HighlightRuleStore.backupFileName)
                .writeText(GSON.toJson(HighlightRuleStore.backupData(appCtx)))
        }
        if (selectedFiles.contains("bookChapter.json")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("bookChapter.json"))
            stageBookChapters(backupPath)
        }
        if (selectedFiles.contains("readRecord.json")) {
            writeListToJson(mergeReadRecordsForLegacyCompat(appDb.readRecordDao.all), "readRecord.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("readRecordDetail.json")) {
            writeListToJson(appDb.readRecordDao.getAllDetailsList(), "readRecordDetail.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("readRecordSession.json")) {
            writeListToJson(appDb.readRecordDao.getAllSessionsList(), "readRecordSession.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("searchHistory.json")) {
            writeListToJson(appDb.searchKeywordDao.all, "searchHistory.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("txtTocRule.json")) {
            writeListToJson(appDb.txtTocRuleDao.all, "txtTocRule.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("httpTTS.json")) {
            writeListToJson(appDb.httpTTSDao.all, "httpTTS.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("keyboardAssists.json")) {
            writeListToJson(appDb.keyboardAssistsDao.all, "keyboardAssists.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("dictRule.json")) {
            writeListToJson(appDb.dictRuleDao.all, "dictRule.json", backupPath, onProgress)
        }
        if (selectedFiles.contains("homepage.json")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("homepage.json"))
            val data = mapOf(
                "modules" to appDb.homepageModuleDao.all,
                "customSets" to appDb.homepageCustomSetDao.all
            )
            FileUtils.createFileIfNotExist(backupPath + File.separator + "homepage.json")
                .writeText(GSON.toJson(data))
        }
        if (selectedFiles.contains(CoverGalleryRepository.backupDirName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(CoverGalleryRepository.backupDirName))
            stageCoverGallery(backupPath)
        }

        // 服务器配置需要加密存储
        if (selectedFiles.contains("servers.json")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("servers.json"))
            GSON.toJson(appDb.serverDao.all).let { json ->
                aes.runCatching {
                    encryptBase64(json)
                }.getOrDefault(json).let {
                    FileUtils.createFileIfNotExist(backupPath + File.separator + "servers.json")
                        .writeText(it)
                }
            }
        }

        currentCoroutineContext().ensureActive()

        // 导出阅读配置
        if (selectedFiles.contains(ReadBookConfig.configFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(ReadBookConfig.configFileName))
            GSON.toJson(ReadBookConfig.getBackupConfigList()).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.configFileName)
                    .writeText(it)
            }
        }
        if (selectedFiles.contains(ReadBookConfig.shareConfigFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(ReadBookConfig.shareConfigFileName))
            GSON.toJson(ReadBookConfig.getBackupShareConfig()).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.shareConfigFileName)
                    .writeText(it)
            }
        }

        // 导出主题配置
        if (selectedFiles.contains(ThemeConfig.configFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(ThemeConfig.configFileName))
            GSON.toJson(ThemeConfig.configList).let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + ThemeConfig.configFileName)
                    .writeText(it)
            }
        }

        // 导出直链上传配置
        if (selectedFiles.contains(DirectLinkUpload.ruleFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(DirectLinkUpload.ruleFileName))
            DirectLinkUpload.getConfig()?.let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + DirectLinkUpload.ruleFileName)
                    .writeText(GSON.toJson(it))
            }
        }

        // 导出封面规则配置
        if (selectedFiles.contains(BookCover.configFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(BookCover.configFileName))
            BookCover.getConfig()?.let {
                FileUtils.createFileIfNotExist(backupPath + File.separator + BookCover.configFileName)
                    .writeText(GSON.toJson(it))
            }
        }

        currentCoroutineContext().ensureActive()

        // 导出SharedPreferences配置（应用主配置）
        if (selectedFiles.contains("config.xml")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("config.xml"))
            appCtx.getSharedPreferences(backupPath, "config")?.let { sp ->
                val edit = sp.edit()
                edit.clear()
                appCtx.defaultSharedPreferences.all.forEach { (key, value) ->
                    if (BackupConfig.keyIsNotIgnore(key)) {
                        when (key) {
                            // WebDav密码需要加密存储
                            PreferKey.webDavPassword -> {
                                edit.putString(key, aes.runCatching {
                                    encryptBase64(value.toString())
                                }.getOrDefault(value.toString()))
                            }

                            else -> when (value) {
                                is Int -> edit.putInt(key, value)
                                is Boolean -> edit.putBoolean(key, value)
                                is Long -> edit.putLong(key, value)
                                is Float -> edit.putFloat(key, value)
                                is String -> edit.putString(key, value)
                            }
                        }
                    }
                }
                edit.commit()
            }
        }

        currentCoroutineContext().ensureActive()

        // 导出视频播放配置
        if (selectedFiles.contains("videoConfig.xml")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("videoConfig.xml"))
            appCtx.getSharedPreferences(backupPath, "videoConfig")?.let { sp ->
                sp.edit(commit = true) {
                    clear()
                    appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                        when (value) {
                            is Int -> putInt(key, value)
                            is Boolean -> putBoolean(key, value)
                            is Long -> putLong(key, value)
                            is Float -> putFloat(key, value)
                            is String -> putString(key, value)
                        }
                    }
                }
            }
        }

        currentCoroutineContext().ensureActive()

        // 打包成ZIP文件
        if (selectedFiles.contains("bg")) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("backgroundImages"))
            stageBackgroundImageFiles(backupPath)
        }
        if (selectedFiles.contains(HighlightRuleStore.backupFileName)) {
            stageHighlightRuleBackgroundFiles(backupPath)
        }
        if (selectedFiles.contains(runtimeSourceCacheFileName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(runtimeSourceCacheFileName))
            stageRuntimeSourceCaches(backupPath)
        }
        if (selectedFiles.contains(bookCacheFolderName)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName(bookCacheFolderName))
            stageBookCache(backupPath)
            // 备份书籍缓存时，同时备份对应书籍的章节目录
            stageBookChapterForCache(backupPath, onProgress)
        }

        currentCoroutineContext().ensureActive()

        // 清单最后写，保证记录的就是实际要打包的内容
        writeManifest(backupPath, scope)

        val zipFileName = getNowZipFileName()
        val paths = getBackupPaths()
        FileUtils.delete(zipFilePath)
        FileUtils.delete(zipFilePath.replace("tmp_", ""))

        // 根据配置决定使用固定文件名还是带日期的文件名
        val backupFileName = if (AppConfig.onlyLatestBackup) {
            getLatestZipFileName()
        } else {
            zipFileName
        }

        onProgress?.invoke(BackupInfoHelper.getDisplayName("zip"))
        if (ZipUtils.zipFiles(paths, zipFilePath)) {
            onProgress?.invoke(BackupInfoHelper.getDisplayName("copyBackup"))
            // 复制到目标目录（云端专用打包不写本地）
            if (copyToLocal) {
                when {
                    path.isNullOrBlank() -> {
                        copyBackup(context.getExternalFilesDir(null)!!, backupFileName)
                    }

                    path.isContentScheme() -> {
                        copyBackup(context, path.toUri(), backupFileName)
                    }

                    else -> {
                        copyBackup(File(path), backupFileName)
                    }
                }
                LocalConfig.lastLocalBackupSuccess = System.currentTimeMillis()
                if (!path.isNullOrBlank() && !path.isContentScheme()) {
                    cleanupLocalBackups(
                        path = path,
                        keep = AppConfig.backupKeepCount,
                        onlyLatest = AppConfig.onlyLatestBackup,
                    )
                }
            }

            // 上传到WebDav云端（仅本地模式时跳过）
            if (!localOnly) {
                try {
                    onProgress?.invoke(BackupInfoHelper.getDisplayName("webDavBackup"))
                    AppWebDav.backUpWebDav(zipFileName)
                    LocalConfig.lastCloudBackupSuccess = System.currentTimeMillis()
                    LocalConfig.backupRetryCount = 0
                } catch (e: Exception) {
                    LocalConfig.backupRetryCount = LocalConfig.backupRetryCount + 1
                    AppLog.put("上传备份至webdav失败\n$e", e)
                }
            }
        }

        // 清理临时文件
        onProgress?.invoke(BackupInfoHelper.getDisplayName("clearBackupCache"))
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)

        currentCoroutineContext().ensureActive()

        // 上传背景图片到WebDav（仅本地模式时跳过，且需本次备份包含背景图片）
        if (!localOnly && selectedFiles.contains("bg")) {
            try {
                onProgress?.invoke(BackupInfoHelper.getDisplayName("webDavBackgroundImages"))
                AppWebDav.upBgs(getBackgroundImageFiles().toTypedArray())
            } catch (e: Exception) {
                AppLog.put("上传背景图片至webdav失败\n${e.localizedMessage}", e)
            }
        }
    }

    /**
     * 将列表数据写入JSON文件
     * 
     * @param list 要写入的数据列表
     * @param fileName 目标文件名
     * @param path 目标目录路径
     */
    private suspend fun writeListToJson(
        list: List<Any>,
        fileName: String,
        path: String,
        onProgress: ((String) -> Unit)? = null
    ) {
        currentCoroutineContext().ensureActive()
        onProgress?.invoke(BackupInfoHelper.getDisplayName(fileName))
        withContext(IO) {
            if (list.isNotEmpty()) {
                LogUtils.d(TAG, "阅读备份 $fileName 列表大小 ${list.size}")
                val file = FileUtils.createFileIfNotExist(path + File.separator + fileName)
                file.outputStream().buffered().use {
                    GSON.writeToOutputStream(it, list)
                }
                LogUtils.d(TAG, "阅读备份 $fileName 写入大小 ${file.length()}")
            } else {
                LogUtils.d(TAG, "阅读备份 $fileName 列表为空")
            }
        }
    }

    

    /**
        * 合并阅读记录以兼容原始项目（Legado）。
        *
        * 核心问题：原始项目 readRecord 主键是 (deviceId, bookName)，
        * 看书时 upReadTime 写入的 deviceId 是空字符串 ""（从未赋值），
        * 显示时用 SUM(readTime) WHERE bookName = ? 汇总所有行。
        *
        * 如果导出的记录 deviceId 非空且与原始项目不同，
        * 恢复后会新增一行 (maxDeviceId, bookName)，
        * 和原始项目自己的 ("", bookName) 共存，
        * SUM 查询把两行都加起来 → 时长翻倍。
        *
        * 解决方案：
        * 1. 按 bookName 合并同书名的多条记录（不同 deviceId/bookAuthor）
        * 2. 将合并后的 deviceId 统一设为 ""，
        *    使恢复时 REPLACE 到 ("", bookName) 主键上，
        *    与原始项目 upReadTime 写入的是同一行。
        *
        * readTime 取 SUM，bookAuthor 取首个非空值，
        * lastRead/durChapterTitle/durChapterIndex 取最近阅读的记录值。
        */
    fun mergeReadRecordsForLegacyCompat(records: List<ReadRecord>): List<ReadRecord> {
        if (records.isEmpty()) return records
        return records
            .groupBy { it.bookName }
            .map { (_, group) ->
                // 合并后 deviceId 统一为空字符串，
                // 因为原始项目 readRecord 主键是 (deviceId, bookName)，
                // 看书时 upReadTime 写入的 deviceId 也是空字符串。
                // 如果导出的 deviceId 非空且与原始项目不同，
                // 恢复时会新增一行，SUM 查询会把两行都加起来导致时长翻倍。
                val base = if (group.size == 1) {
                    group.first()
                } else {
                    group.first { it.lastRead == group.maxOf { r -> r.lastRead } }.copy(
                        readTime = group.sumOf { it.readTime },
                        bookAuthor = group.firstOrNull { it.bookAuthor.isNotBlank() }?.bookAuthor ?: ""
                    )
                }
                base.copy(deviceId = "")
            }
    }
    

    /**
     * 复制备份文件到SAF（Storage Access Framework）目录
     * 用于Android 10+的分区存储
     * 
     * @param context Android Context
     * @param uri 目标目录URI
     * @param fileName 备份文件名
     * @throws Exception 创建文件或写入失败时抛出异常
     */
    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(context: Context, uri: Uri, fileName: String) {
        val treeDoc = DocumentFile.fromTreeUri(context, uri)!!
        treeDoc.findFile(fileName)?.delete()
        val fileDoc = treeDoc.createFile("", fileName)
        if (fileDoc == null) {
            LogUtils.e(
                TAG,
                "copyBackup SAF 创建文件失败: uri=$uri, fileName=$fileName, " +
                    "canWrite=${treeDoc.canWrite()}, " +
                    "isDirectory=${treeDoc.isDirectory}, " +
                    "exists=${treeDoc.exists()}, " +
                    "children=${treeDoc.listFiles().size}"
            )
            throw NoStackTraceException("创建文件失败")
        }
        val outputS = fileDoc.openOutputStream()
        if (outputS == null) {
            LogUtils.e(
                TAG,
                "copyBackup SAF 打开OutputStream失败: uri=$uri, fileName=$fileName, " +
                    "fileExists=${fileDoc.exists()}, fileCanWrite=${fileDoc.canWrite()}"
            )
            throw NoStackTraceException("打开OutputStream失败")
        }
        outputS.use {
            FileInputStream(zipFilePath).use { inputS ->
                inputS.copyTo(outputS)
            }
        }
    }

    /**
     * 复制备份文件到普通文件目录
     * 
     * @param rootFile 目标目录
     * @param fileName 备份文件名
     * @throws Exception 写入失败时抛出异常
     */
    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(rootFile: File, fileName: String) {
        FileInputStream(File(zipFilePath)).use { inputS ->
            val file = FileUtils.createFileIfNotExist(rootFile, fileName)
            FileOutputStream(file).use { outputS ->
                inputS.copyTo(outputS)
            }
        }
    }

    /**
     * 备份书籍缓存到临时目录
     * 
     * 流程：
     * 1. 获取用户选择要备份的书籍列表
     * 2. 为每本书创建索引信息（bookUrl、书名、作者、文件夹名、章节列表）
     * 3. 复制缓存文件到备份目录
     * 4. 保存索引文件
     * 
     * @param rootPath 备份临时目录路径
     */
    internal fun stageBookCache(rootPath: String) {
        val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
        if (selectedBooks.isEmpty()) {
            LogUtils.d(TAG, "没有选中要备份缓存的书籍")
            return
        }
        
        val cacheDir = File(BookHelp.cachePath)
        if (!cacheDir.exists() || !cacheDir.isDirectory) {
            LogUtils.d(TAG, "书籍缓存目录不存在")
            return
        }
        
        val bookCacheIndexList = mutableListOf<BookCacheIndex>()
        val bookCacheBooks = mutableListOf<Book>()
        val targetCacheDir = File(rootPath, bookCacheFolderName).createFolderIfNotExist()
        
        selectedBooks.forEach { book ->
            val folderName = book.getFolderName()
            val bookFolder = File(cacheDir, folderName)
            
            if (!bookFolder.exists() || !bookFolder.isDirectory) {
                LogUtils.d(TAG, "书籍缓存文件夹不存在: ${book.name}")
                return@forEach
            }
            
            // 获取书籍的章节列表
            val chapterList = appDb.bookChapterDao.getChapterList(book.bookUrl)
            val chapterMap = chapterList.associateBy { it.index }
            
            // 收集章节缓存信息
            val chapterCacheInfos = mutableListOf<ChapterCacheInfo>()
            bookFolder.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".nb")) {
                    val chapterInfo = parseChapterFileName(file.name, chapterMap)
                    if (chapterInfo != null) {
                        chapterCacheInfos.add(chapterInfo)
                    }
                }
            }
            
            bookCacheIndexList.add(BookCacheIndex(
                bookUrl = book.bookUrl,
                bookName = book.name,
                author = book.author ?: "",
                folderName = folderName,
                chapters = chapterCacheInfos.sortedBy { it.index }
            ))
            
            val targetBookDir = File(targetCacheDir, folderName).createFolderIfNotExist()
            bookFolder.copyRecursively(targetBookDir, overwrite = true)
            bookCacheBooks.add(book)
            LogUtils.d(TAG, "备份书籍缓存: ${book.name} -> $folderName, 章节数: ${chapterCacheInfos.size}")
        }
        
        if (bookCacheIndexList.isNotEmpty()) {
            val indexFile = File(rootPath, bookCacheIndexFileName)
            indexFile.writeText(GSON.toJson(bookCacheIndexList))
            val booksFile = File(rootPath, bookCacheBooksFileName)
            booksFile.writeText(GSON.toJson(bookCacheBooks))
            LogUtils.d(TAG, "书籍缓存索引已保存，共 ${bookCacheIndexList.size} 本书")
        }
    }
    
    /**
     * 解析章节文件名，获取章节缓存信息
     * 
     * 文件名格式：{章节序号(5位)}-{标题MD5}.nb
     * 例如：00001-abc123def456.nb
     * 
     * @param fileName 文件名
     * @param chapterMap 章节序号 -> 章节对象 的映射
     * @return 章节缓存信息，解析失败返回null
     */
    private fun parseChapterFileName(
        fileName: String,
        chapterMap: Map<Int, BookChapter>
    ): ChapterCacheInfo? {
        if (!fileName.endsWith(".nb")) return null
        
        val nameWithoutExt = fileName.removeSuffix(".nb")
        val parts = nameWithoutExt.split("-")
        if (parts.size != 2) return null
        
        val index = parts[0].toIntOrNull() ?: return null
        val titleMD5 = parts[1]
        
        val chapter = chapterMap[index] ?: return null
        
        return ChapterCacheInfo(
            index = index,
            title = chapter.title,
            titleMD5 = titleMD5,
            fileName = fileName
        )
    }
    
    /**
     * 备份选中书籍的章节目录
     * 与书籍缓存一起备份，确保恢复后能直接阅读
     * 
     * @param rootPath 备份临时目录路径
     */
    internal suspend fun stageBookChapterForCache(
        rootPath: String,
        onProgress: ((String) -> Unit)? = null
    ) {
        val selectedBooks = BookCacheSelectorConfig.getSelectedBooks()
        if (selectedBooks.isEmpty()) {
            return
        }
        
        val allChapters = mutableListOf<BookChapter>()
        selectedBooks.forEach { book ->
            val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
            allChapters.addAll(chapters)
        }
        
        if (allChapters.isNotEmpty()) {
            val fileName = "bookChapterCache.json"
            writeListToJson(allChapters, fileName, rootPath, onProgress)
            LogUtils.d(TAG, "章节目录已备份，共 ${allChapters.size} 章")
        }
    }

    /**
     * 备份章节目录。
     *
     * 只导出「有缓存目录」的书籍：它们才是离线阅读真正需要目录的那批，
     * 体积可控。缓存书范围由「书籍缓存选择」决定。
     */
    private suspend fun stageBookChapters(rootPath: String) {
        // 范围与「书籍缓存选择」保持一致：只导出用户选中、且缓存目录仍存在的书
        val books = BookCacheSelectorConfig.getSelectedBooks()
            .filter { File(BookHelp.cachePath, it.getFolderName()).isDirectory }
        val chapters = books.flatMap { appDb.bookChapterDao.getChapterList(it.bookUrl) }
        if (chapters.isNotEmpty()) {
            writeListToJson(chapters, "bookChapter.json", rootPath)
            LogUtils.d(TAG, "章节目录已备份: ${books.size} 本, ${chapters.size} 章")
        }
    }

    /**
     * 写入备份清单。必须在所有内容都 stage 完成后调用。
     */
    private fun writeManifest(rootPath: String, scope: BackupSelectorConfig.Scope) {
        val root = File(rootPath)
        val entries = root.listFiles()
            ?.sortedBy { it.name }
            ?.filter { it.name != BackupManifest.FILE_NAME }
            ?.map { file ->
                when {
                    file.isDirectory -> BackupManifest.dirEntry(file.name, file)
                    file.name.endsWith(".xml") -> BackupManifest.fileEntry(
                        file.name, BackupManifest.KIND_PREFS, file
                    )

                    file.name.endsWith(".json") -> BackupManifest.fileEntry(
                        file.name, BackupManifest.KIND_DB, file
                    )

                    else -> BackupManifest.fileEntry(
                        file.name, BackupManifest.KIND_CONFIG, file
                    )
                }
            }
            .orEmpty()
        val manifest = BackupManifest(
            format = BackupManifest.FORMAT_V2,
            createdAt = System.currentTimeMillis(),
            appVersionCode = BuildConfig.VERSION_CODE,
            dbVersion = runCatching { appDb.openHelper.readableDatabase.version }.getOrDefault(0),
            deviceName = AppConfig.webDavDeviceName.orEmpty(),
            scope = scope.key,
            policyHint = BackupManifest.POLICY_MERGE,
            encrypted = false,
            entries = entries,
        )
        BackupManifest.write(File(root, BackupManifest.FILE_NAME), manifest)
    }

    /**
     * 恢复前快照：只导数据库与章节目录，不含缓存/图片，体积小、生成快。
     *
     * 快照本身是合法备份包（带 manifest），可直接通过恢复流程回滚。
     */
    suspend fun createSnapshot(onProgress: ((String) -> Unit)? = null): File? {
        // 调用方（Restore）已持有 workMutex，这里不能再取锁（Mutex 不可重入）
        return run {
            val staging = appCtx.filesDir.getFile("pre_restore_stage")
            FileUtils.delete(staging)
            staging.createFolderIfNotExist()
            val stagingPath = staging.absolutePath
            var result: File? = null
            try {
                writeListToJson(appDb.bookDao.all, "bookshelf.json", stagingPath, onProgress)
                writeListToJson(appDb.bookmarkDao.all, "bookmark.json", stagingPath, onProgress)
                writeListToJson(appDb.bookGroupDao.all, "bookGroup.json", stagingPath, onProgress)
                writeListToJson(appDb.bookSourceDao.all, "bookSource.json", stagingPath, onProgress)
                writeListToJson(appDb.rssSourceDao.all, "rssSources.json", stagingPath, onProgress)
                writeListToJson(appDb.rssStarDao.all, "rssStar.json", stagingPath, onProgress)
                writeListToJson(appDb.ruleSubDao.all, "sourceSub.json", stagingPath, onProgress)
                writeListToJson(appDb.replaceRuleDao.all, "replaceRule.json", stagingPath, onProgress)
                writeListToJson(appDb.searchKeywordDao.all, "searchHistory.json", stagingPath, onProgress)
                writeListToJson(appDb.txtTocRuleDao.all, "txtTocRule.json", stagingPath, onProgress)
                writeListToJson(appDb.httpTTSDao.all, "httpTTS.json", stagingPath, onProgress)
                writeListToJson(appDb.keyboardAssistsDao.all, "keyboardAssists.json", stagingPath, onProgress)
                writeListToJson(appDb.dictRuleDao.all, "dictRule.json", stagingPath, onProgress)
                writeListToJson(appDb.readRecordDao.all, "readRecord.json", stagingPath, onProgress)
                writeListToJson(
                    appDb.readRecordDao.getAllDetailsList(),
                    "readRecordDetail.json",
                    stagingPath,
                    onProgress,
                )
                writeListToJson(
                    appDb.readRecordDao.getAllSessionsList(),
                    "readRecordSession.json",
                    stagingPath,
                    onProgress,
                )
                val chapters = appDb.bookDao.all.flatMap {
                    appDb.bookChapterDao.getChapterList(it.bookUrl)
                }
                writeListToJson(chapters, "bookChapter.json", stagingPath, onProgress)
                GSON.toJson(appDb.serverDao.all).let { json ->
                    val text = BackupAES().runCatching { encryptBase64(json) }.getOrDefault(json)
                    File(staging, "servers.json").writeText(text)
                }
                writeManifest(stagingPath, BackupSelectorConfig.Scope.Local)

                val snapshotDir = appCtx.externalFiles.getFile("pre_restore")
                    .createFolderIfNotExist()
                val name = "pre_restore-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                    .format(Date(System.currentTimeMillis()))}.zip"
                val target = File(snapshotDir, name)
                // 打包 staging 的直接子项，保证文件位于包根目录（否则解压后多一层目录）
                val paths = staging.listFiles()?.mapTo(arrayListOf()) { it.absolutePath }
                    ?: arrayListOf()
                if (ZipUtils.zipFiles(paths, target.absolutePath)) {
                    pruneSnapshots(snapshotDir)
                    LogUtils.d(TAG, "恢复前快照已生成: ${target.absolutePath}")
                    result = target
                }
            } finally {
                FileUtils.delete(staging)
            }
            result
        }
    }

    private fun pruneSnapshots(dir: File) {
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("pre_restore-") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(3)
            ?.forEach { FileUtils.delete(it.absolutePath) }
    }

    /**
     * 清理本地旧备份，按设备分组保留最近 [keep] 份。
     *
     * [onlyLatest] 开启时本地只保留固定命名的 `backup-latest-*.zip`，
     * 其余时间戳包全部清掉，避免与「保留最近备份数」叠加成两份。
     */
    private fun cleanupLocalBackups(path: String, keep: Int, onlyLatest: Boolean) {
        val dir = File(path).takeIf { it.isDirectory } ?: return
        val deviceName = AppConfig.webDavDeviceName?.takeIf { it.isNotBlank() }
        if (!onlyLatest && keep <= 0) return
        val max = if (onlyLatest) 0 else keep
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("backup") && it.name.endsWith(".zip") }
            ?.filter { !it.name.startsWith("backup-latest") }
            ?.filter { deviceName == null || it.name.contains(deviceName) }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(max)
            ?.forEach {
                FileUtils.delete(it.absolutePath)
                LogUtils.d(TAG, "已清理本地旧备份: ${it.name}")
            }
    }

    /**
     * 清理备份缓存
     * 删除临时目录和临时ZIP文件
     */
    fun clearCache() {
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)
    }
}
