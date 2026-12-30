package io.legado.app.ui.book.info.html

import android.content.Context
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.ImageLoader
import io.legado.app.model.BookCover
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 书籍详情页 HTML 模板的注入数据（window.bookData）构建器。
 *
 * 全部耗时操作（分组名/封面本地路径解析）在 IO 线程完成，构建结果为
 * [JSONObject]，由 [BookInfoHtmlRenderer] 序列化后注入 WebView：
 *
 * - 占位符：模板中的 `{{key}}` 按本 JSON 的同名 key 纯文本替换；
 * - JS 数据：完整 JSON 注入 `window.bookData`，数据更新经
 *   `window.onBookDataChanged(newBookData)` 增量通知（模板可监听可忽略）。
 *
 * 字段清单见 [build] 的 KDoc。
 */
object BookInfoHtmlDataBuilder {

    /**
     * 构建注入 JSON。字段与语义：
     *
     * | key              | 类型       | 说明 |
     * |------------------|-----------|------|
     * | name             | String    | 书名 |
     * | author           | String    | 作者（getRealAuthor，与信息行展示一致） |
     * | originalName     | String    | 原名（Book 实体无该字段，恒为空串占位） |
     * | intro            | String    | 简介纯文本（getDisplayIntroPlainText） |
     * | introHtml        | String    | 原始简介（可能带 usehtml/md/useweb 标记），模板自行决定是否插入 |
     * | kinds            | JSONArray | 分类标签条内容（含本地书文件大小项） |
     * | latestChapter    | String?   | 最新章节标题 |
     * | durChapterTitle  | String?   | 当前阅读章节标题 |
     * | durChapterIndex  | Int       | 当前阅读章节序号 |
     * | totalChapters    | Int?      | 目录章节数（目录未加载时为 null） |
     * | groupName        | String    | 分组名（多分组以 ", " 连接；无分组为空串） |
     * | tags             | JSONArray | 自定义标签（customTag 解析） |
     * | readRecordText   | String    | 阅读时长摘要文案（未开启统计为空串） |
     * | inBookshelf      | Boolean   | 是否在书架 |
     * | isLocal          | Boolean   | 是否本地书 |
     * | isAudio          | Boolean   | 是否听书 |
     * | isVideo          | Boolean   | 是否视频 |
     * | isImage          | Boolean   | 是否图片/漫画 |
     * | bookUrl          | String    | 书籍地址 |
     * | tocUrl           | String    | 目录地址 |
     * | sourceName       | String    | 书源名（originName） |
     * | coverUrl         | String    | 远程封面地址（可为空） |
     * | coverPath        | String    | 封面本地文件绝对路径（无缓存时经 Glide 解码落 cacheDir 后回传，失败为空串） |
     * | variable         | String?   | 书籍变量（原始 JSON 串） |
     * | customVariable   | String    | 自定义变量（getVariable("custom")） |
     * | isNight          | Boolean   | 主题夜暗模式 |
     *
     * @param kinds 分类标签条内容（复用 Compose 侧 upKinds 的结果，含本地书大小）
     * @param readRecordText 阅读时长摘要文案（复用 upReadRecord 的结果）
     * @param inBookshelf 当前是否在书架（viewModel.inBookshelf）
     * @param totalChapters 目录章节数（chapterListData.size，未加载传 null）
     */
    suspend fun build(
        context: Context,
        book: Book,
        kinds: List<String>,
        readRecordText: String,
        inBookshelf: Boolean,
        totalChapters: Int?,
    ): JSONObject = withContext(Dispatchers.IO) {
        JSONObject().apply {
            put("name", book.name)
            put("author", book.getRealAuthor())
            put("originalName", "")
            put("intro", book.getDisplayIntroPlainText())
            put("introHtml", book.getDisplayIntro().orEmpty())
            put("kinds", JSONArray(kinds))
            put("latestChapter", book.latestChapterTitle ?: "")
            put("durChapterTitle", book.durChapterTitle ?: "")
            put("durChapterIndex", book.durChapterIndex)
            putOpt("totalChapters", totalChapters ?: JSONObject.NULL)
            put("groupName", resolveGroupName(book.group))
            put("tags", JSONArray(BookTagHelper.parse(book.customTag)))
            put("readRecordText", readRecordText)
            put("inBookshelf", inBookshelf)
            put("isLocal", book.isLocal)
            put("isAudio", book.isAudio)
            put("isVideo", book.isVideo)
            put("isImage", book.isImage)
            put("bookUrl", book.bookUrl)
            put("tocUrl", book.tocUrl)
            put("sourceName", book.originName)
            put("coverUrl", book.coverUrl ?: "")
            put("coverPath", resolveCoverPath(context, book))
            put("variable", book.variable ?: "")
            put("customVariable", book.getCustomVariable())
            put("isNight", AppConfig.isNightTheme)
        }
    }

    /** 分组名解析：group 为位掩码（多分组），getGroupNames 按 & 命中返回全部名 */
    private fun resolveGroupName(group: Long): String {
        if (group <= 0) return ""
        return runCatching { appDb.bookGroupDao.getGroupNames(group) }
            .getOrDefault(emptyList())
            .joinToString(", ")
    }

    /**
     * 封面本地文件绝对路径解析（HTML 里 img 用 file:// 引用，避免模板每次联网拉封面）。
     *
     * 优先级：封面图集/本地书等已是本地文件路径的直接返回；否则按展示封面地址
     * （含封面规则搜索结果）经 Glide 解码为 Bitmap 落 `cacheDir/bookInfoHtmlCovers/`
     * 下（按 bookUrl 哈希命名，同一本书复用），供 WebView file:// 加载。
     * 解码/落盘失败返回空串——模板应把空 coverPath 与 coverUrl 兜底处理。
     */
    private suspend fun resolveCoverPath(context: Context, book: Book): String =
        withContext(Dispatchers.IO) {
            val displayCover = runCatching { BookCover.getDisplayCover(book) }
                .getOrNull()
                ?: return@withContext ""
            if (displayCover.startsWith("/") && File(displayCover).exists()) {
                return@withContext displayCover
            }
            runCatching {
                val dir = File(context.cacheDir, "bookInfoHtmlCovers").apply { mkdirs() }
                // 缓存键包含展示封面地址：换封面后地址变化会生成新文件，不会永远命中旧图
                val file = File(
                    dir,
                    "${MD5Utils.md5Encode16("${book.bookUrl}|$displayCover")}.png",
                )
                if (file.exists() && file.length() > 0L) {
                    return@runCatching file.absolutePath
                }
                val bitmap = ImageLoader.loadBitmap(context, displayCover)
                    .submit()
                    .get()
                    ?: return@runCatching ""
                // 先写临时文件再 rename，避免并发构建时读到半截 PNG
                val tmp = File(dir, "${file.name}.tmp")
                tmp.outputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                }
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
                file.absolutePath
            }.getOrDefault("")
        }
}
