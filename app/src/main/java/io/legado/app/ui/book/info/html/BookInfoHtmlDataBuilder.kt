package io.legado.app.ui.book.info.html

import android.content.Context
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.webView.WebJsExtensions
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
     * | introType        | String    | 简介格式：text / usehtml / md / useweb |
     * | introHtml        | String    | usehtml 简介去掉标记后的 HTML（可直接 innerHTML）；其它类型为空串 |
     * | introWebHtml     | String    | useweb 简介经 jsLib 包装后的完整 HTML（模板用 iframe srcdoc 渲染）；其它类型为空串 |
     * | kinds            | JSONArray | 分类标签条内容（含本地书文件大小项） |
     * | latestChapter    | String?   | 最新章节标题 |
     * | durChapterTitle  | String?   | 当前阅读章节标题 |
     * | durChapterIndex  | Int       | 当前阅读章节序号 |
     * | totalChapters    | Int?      | 目录章节数（目录未加载时为 null） |
     * | groupName        | String    | 分组名（多分组以 ", " 连接；无分组为空串） |
     * | tags             | JSONArray | 自定义标签（customTag 解析） |
     * | readRecordText   | String    | 阅读时长摘要文案（未开启统计为空串） |
     * | showAuthorWorks  | Boolean   | 是否显示「作者其他作品」区（设置开关 + 非本地书 + 作者非空） |
     * | authorWorks      | JSONArray | 作者其他作品列表（name/author/coverUrl/intro/bookUrl/origin/originName/latestChapterTitle） |
     * | authorWorksState | String    | 作者其他作品加载状态：idle/loading/success/empty/error |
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
     * @param source 当前书源（useweb 简介包装 jsLib 用；无书源可传 null）
     * @param authorWorks 作者其他作品列表（AuthorOtherWorksState.Success 的 books）
     * @param authorWorksState 作者其他作品加载状态名（idle/loading/success/empty/error）
     * @param showAuthorWorks 是否显示作者其他作品区
     */
    suspend fun build(
        context: Context,
        book: Book,
        kinds: List<String>,
        readRecordText: String,
        inBookshelf: Boolean,
        totalChapters: Int?,
        source: BaseSource? = null,
        authorWorks: List<SearchBook> = emptyList(),
        authorWorksState: String = "idle",
        showAuthorWorks: Boolean = false,
    ): JSONObject = withContext(Dispatchers.IO) {
        val introInfo = resolveIntro(book, source)
        JSONObject().apply {
            put("name", book.name)
            put("author", book.getRealAuthor())
            put("originalName", "")
            put("intro", book.getDisplayIntroPlainText())
            put("introType", introInfo.type)
            put("introHtml", introInfo.html)
            put("introWebHtml", introInfo.webHtml)
            put("kinds", JSONArray(kinds))
            put("latestChapter", book.latestChapterTitle ?: "")
            put("durChapterTitle", book.durChapterTitle ?: "")
            put("durChapterIndex", book.durChapterIndex)
            putOpt("totalChapters", totalChapters ?: JSONObject.NULL)
            put("groupName", resolveGroupName(book.group))
            put("tags", JSONArray(BookTagHelper.parse(book.customTag)))
            put("readRecordText", readRecordText)
            put("showAuthorWorks", showAuthorWorks)
            put("authorWorksState", authorWorksState)
            put("authorWorks", buildAuthorWorks(authorWorks))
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

    /** 简介格式解析结果：类型 + 可渲染的 HTML（usehtml）/ 包装后的完整页面（useweb） */
    private data class IntroInfo(val type: String, val html: String, val webHtml: String)

    /**
     * 解析简介格式以兼容 usehtml / md / useweb：
     * - `<usehtml>...</usehtml>`：去掉外层标记得到可直接 innerHTML 的 HTML；
     * - `<useweb>...</useweb>`：原简介内是 HTML/脚本，经 jsLib 包装成完整页面（供模板 iframe 渲染）；
     * - `<md>...</md>`：标记为 md（模板使用纯文本 intro）；
     * - 其余：纯文本。
     */
    private fun resolveIntro(book: Book, source: BaseSource?): IntroInfo {
        val displayIntro = book.getDisplayIntro()?.trim().orEmpty()
        return when {
            displayIntro.startsWith("<usehtml>") -> {
                val last = displayIntro.lastIndexOf('<')
                val html = if (last >= 9) displayIntro.substring(9, last) else ""
                IntroInfo("usehtml", html, "")
            }

            displayIntro.startsWith("<useweb>") -> {
                val last = displayIntro.lastIndexOf('<')
                val raw = if (last >= 8) displayIntro.substring(8, last) else ""
                val wrapped = if (raw.isBlank()) {
                    ""
                } else {
                    runCatching { WebJsExtensions.wrapUseWebHtml(raw, source) }.getOrDefault(raw)
                }
                IntroInfo("useweb", "", wrapped)
            }

            displayIntro.startsWith("<md>") -> IntroInfo("md", "", "")
            else -> IntroInfo("text", "", "")
        }
    }

    /** 作者其他作品转 JSON 数组（供 HTML 模板展示，字段裁剪为展示所需的常用项） */
    private fun buildAuthorWorks(works: List<SearchBook>): JSONArray =
        JSONArray().apply {
            works.forEach { work ->
                put(
                    JSONObject().apply {
                        put("name", work.name)
                        put("author", work.author)
                        put("coverUrl", work.coverUrl ?: "")
                        put("intro", work.intro ?: "")
                        put("bookUrl", work.bookUrl)
                        put("origin", work.origin)
                        put("originName", work.originName)
                        put("latestChapterTitle", work.latestChapterTitle ?: "")
                    },
                )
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
