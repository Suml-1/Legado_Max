package io.legado.app.ui.book.info

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.Theme
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.databinding.ActivityBookInfoBinding
import io.legado.app.domain.model.BookShelfState
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.addType
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.help.book.removeType
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.EInkRender
import io.legado.app.model.BookCover
import io.legado.app.model.SourceCallBack
import io.legado.app.model.login.isLoginUiV2
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.ui.book.changecover.ChangeCoverDialog
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.group.GroupSelectDialog
import io.legado.app.ui.book.info.compose.BookInfoActions
import io.legado.app.ui.book.info.compose.BookInfoScreen
import io.legado.app.ui.book.info.compose.BookInfoUiState
import io.legado.app.ui.book.info.html.BookInfoHtmlDataBuilder
import io.legado.app.ui.book.info.html.BookInfoHtmlPageHandler
import io.legado.app.ui.book.info.html.BookInfoHtmlRenderer
import io.legado.app.ui.book.info.edit.BookInfoEditActivity
import io.legado.app.ui.book.manga.ReadMangaActivity
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadBookActivity.Companion.RESULT_DELETED
import io.legado.app.ui.book.readRecord.BookReadRecordActivity
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.book.search.SearchAdapter
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.ui.widget.components.BookBottomSheet
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.dialog.VariableDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.ui.widget.refreshTopBarContentColor
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.GSON
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.dpToPx
import io.legado.app.utils.formatReadDuration
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.observeEvent
import io.legado.app.utils.openFileUri
import io.legado.app.utils.postEvent
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * 书籍详情页。
 *
 * 页面主体已迁移到 Compose（ui/book/info/compose/BookInfoScreen），本 Activity 保留：
 * intent 契约、ViewModel、菜单处理、全部 Dialog、ActivityResult 路由与数据观察逻辑；
 * 观察者把渲染数据写入 [BookInfoUiState] 由 Compose 消费，交互事件经
 * [BookInfoActions] 路由回 Activity 既有方法。
 * 布局仅保留 bg_book 模糊底图、遮罩、View 版 TitleBar 与一个 ComposeView。
 */
class BookInfoActivity :
    VMBaseActivity<ActivityBookInfoBinding, BookInfoViewModel>(toolBarTheme = Theme.Dark, showOpenMenuIcon = false),
    GroupSelectDialog.CallBack,
    ChangeBookSourceDialog.CallBack,
    ChangeCoverDialog.CallBack,
    VariableDialog.Callback,
    BookTagSelectDialog.Callback,
    SearchAdapter.CallBack {

    companion object {
        /**
         * 详情页堆叠深度上限：内部跳转（作者其他作品、底部弹窗查看详情）超过该层数时，
         * 淘汰最底层（最旧）实例再入栈，形成滑动窗口，避免深度浏览时任务栈无限增长
         */
        private const val MAX_STACK_DEPTH = 3

        /** 预览模板 id 的 intent extra：携带时详情页固定以该模板渲染（不改变激活配置） */
        const val EXTRA_PREVIEW_TEMPLATE_ID = "previewTemplateId"

        /** 存活实例注册表（弱引用，按创建顺序排列），用于统计当前堆叠深度 */
        private val liveInstances = ArrayList<WeakReference<BookInfoActivity>>()

        private fun register(instance: BookInfoActivity) {
            liveInstances.removeAll { it.get() == null || it.get() === instance }
            liveInstances.add(WeakReference(instance))
        }

        private fun unregister(instance: BookInfoActivity) {
            liveInstances.removeAll { it.get() == null || it.get() === instance }
        }

        /** 当前有效实例（排除已销毁、正在退出、正在重建的），同时顺带清理失效引用 */
        private fun aliveInstances(): List<BookInfoActivity> {
            liveInstances.removeAll { it.get() == null || it.get()!!.isDestroyed }
            return liveInstances.mapNotNull { ref ->
                ref.get()?.takeUnless { it.isFinishing || it.isChangingConfigurations }
            }
        }

        /**
         * 详情页内部跳转到另一本书的详情页。
         * 堆叠深度达到 [MAX_STACK_DEPTH] 时先 finish 最底层（最旧）实例再入栈新实例，
         * 栈内最多保留最近浏览的 [MAX_STACK_DEPTH] 本书。
         */
        fun jumpToBookInfo(context: Context, configIntent: Intent.() -> Unit) {
            val instances = aliveInstances()
            if (instances.size >= MAX_STACK_DEPTH) {
                instances.firstOrNull()?.finish()
            }
            context.startActivity<BookInfoActivity>(configIntent)
        }
    }

    private val tocActivityResult = registerForActivityResult(TocActivityResult()) {
        it?.let {
            viewModel.getBook(false)?.let { book ->
                lifecycleScope.launch {
                    withContext(IO) {
                        val durChapterIndex = it[0] as Int
                        val durChapterPos = it[1] as Int
                        val durVolumeIndex = it[3] as Int
                        val chapterInVolumeIndex = it[4] as Int
                        book.durChapterIndex = durChapterIndex
                        book.durChapterPos = durChapterPos
                        chapterChanged = it[2] as Boolean
                        book.durVolumeIndex = durVolumeIndex
                        book.chapterInVolumeIndex = chapterInVolumeIndex
                        appDb.bookDao.update(book)
                    }
                    startReadActivity(book)
                }
            }
        } ?: let {
            if (!viewModel.inBookshelf) {
                viewModel.delBook(clearSearchBooks = false) // 进目录会保存book，此时退出目录触发的book删除，保留搜索记录以便再次进入
            }
        }
    }
    private val localBookTreeSelect = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { treeUri ->
            AppConfig.defaultBookTreeUri = treeUri.toString()
        }
    }
    private val readBookResult = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.upBook(intent)
        when (it.resultCode) {
            RESULT_OK -> {
                viewModel.inBookshelf = true
                upTvBookshelf()
            }

            RESULT_DELETED -> {
                setResult(RESULT_OK)
                finish()
            }
        }
    }
    private val infoEditResult = registerForActivityResult(
        StartActivityContract(BookInfoEditActivity::class.java),
    ) {
        if (it.resultCode == RESULT_OK) {
            viewModel.upEditBook()
        }
    }
    private val editSourceResult = registerForActivityResult(
        StartActivityContract(BookSourceEditActivity::class.java),
    ) {
        if (it.resultCode == RESULT_CANCELED) {
            return@registerForActivityResult
        }
        book?.let { book ->
            // 书源 URL 可能已变更（含迁移关联书籍），重新从数据库加载书籍以获取最新 origin，
            // 否则用内存缓存的旧 origin 查源会查不到（旧 URL 的源已被删除），导致详情页显示“没有源”
            val freshBook = appDb.bookDao.getBook(book.bookUrl) ?: book
            viewModel.bookSource =
                appDb.bookSourceDao.getBookSource(freshBook.origin)?.also { source ->
                    viewModel.hasCustomBtn = source.customButton
                }
            viewModel.refreshBook(freshBook)
        }
    }
    private var chapterChanged = false
    private val waitDialog by lazy { WaitDialog(this) }
    private var editMenuItem: MenuItem? = null
    private var menuCustomBtn: MenuItem? = null
    private val uiState = BookInfoUiState()

    /** 简介渲染管线（usehtml/md/useweb），经 Compose AndroidView 复用 */
    private val introRenderer by lazy {
        BookIntroRenderer(
            activity = this,
            getBookSource = { viewModel.bookSource },
            getBookUrl = { viewModel.getBook(false)?.bookUrl },
            onImageClick = { name, click ->
                viewModel.onButtonClick(this, name, click)
            },
            snackbarAnchor = binding.root,
        )
    }

    private val authorOtherWorksAdapter by lazy {
        SearchAdapter(this, this).apply { showOriginCount = false }
    }

    /** Compose 侧交互事件集（Screen 与 HTML 模板 JS 桥共用同一份路由） */
    private val screenActions by lazy { createActions() }

    /** HTML 模板渲染回退只提示一次的标记 */
    private var htmlFallbackToasted = false

    /**
     * HTML 模板渲染引擎（独立 WebView，不经简介区的 WebViewPool）。
     * 渲染失败回退默认 COMPOSE 模板（仅内存态，不改动激活配置）并提示一次。
     */
    private val htmlRenderer by lazy {
        BookInfoHtmlRenderer(
            activity = this,
            handler = htmlPageHandler,
            sourceProvider = { viewModel.bookSource },
            onRenderError = { fallbackToComposeTemplate() },
        )
    }

    /** HTML 模板 JS 桥（AppBookInfo）的宿主能力实现，全部路由到既有交互逻辑 */
    private val htmlPageHandler = object : BookInfoHtmlPageHandler {
        /**
         * 桥回调经主线程 Handler 投递，可能在 Activity 销毁后才执行；
         * 统一在此丢弃，避免对已销毁页面弹窗/toast 抛异常。
         */
        private fun active(): Boolean = !isFinishing && !isDestroyed

        override fun startRead() {
            if (active()) screenActions.onReadClick()
        }

        override fun toggleShelf() {
            if (active()) screenActions.onShelfClick()
        }

        override fun changeSource() {
            if (active()) screenActions.onChangeSourceClick()
        }

        override fun openSourceEdit() {
            if (active()) screenActions.onOriginClick()
        }

        override fun openToc() {
            if (active()) screenActions.onOpenTocClick()
        }

        override fun changeGroup() {
            if (active()) screenActions.onChangeGroupClick()
        }

        override fun setTag() {
            if (active()) screenActions.onSetTagClick()
        }

        override fun openReadRecord() {
            if (active()) screenActions.onReadRecordClick()
        }

        override fun searchName() {
            if (active()) screenActions.onNameClick()
        }

        override fun searchAuthor() {
            if (active()) screenActions.onAuthorClick()
        }

        override fun changeCover() {
            if (active()) screenActions.onCoverClick()
        }

        override fun showCover() {
            if (active()) screenActions.onCoverLongClick()
        }

        override fun refresh() {
            if (active()) screenActions.onRefresh()
        }

        override fun searchAuthorWorks() {
            if (active()) viewModel.searchAuthorOtherWorks()
        }

        override fun openAuthorWork(index: Int) {
            if (!active()) return
            val state = viewModel.authorOtherWorksData.value
            val books = (state as? BookInfoViewModel.AuthorOtherWorksState.Success)?.books ?: return
            val work = books.getOrNull(index) ?: return
            BookInfoActivity.jumpToBookInfo(this@BookInfoActivity) {
                putExtra("name", work.name)
                putExtra("author", work.author)
                putExtra("bookUrl", work.bookUrl)
                putExtra("origin", work.origin)
                putExtra("fromAuthorOtherWorks", true)
            }
        }

        override fun longPressAuthorWork(index: Int) {
            if (!active()) return
            val state = viewModel.authorOtherWorksData.value
            val books = (state as? BookInfoViewModel.AuthorOtherWorksState.Success)?.books ?: return
            val work = books.getOrNull(index) ?: return
            // 与搜索列表长按行为一致：弹出书籍详细信息底部弹窗
            onBookLongClick(work)
        }

        override fun onButtonClick(name: String, click: String) {
            if (active()) viewModel.onButtonClick(this@BookInfoActivity, name, click)
        }

        override fun toast(msg: String) {
            if (active()) toastOnUi(msg)
        }

        override fun openMenu() {
            if (!active()) return
            // 弹出与顶部溢出菜单一致的菜单（模板内自绘 ⋯ 按钮时可调用）
            binding.titleBar.toolbar.showOverflowMenu()
        }
    }

    /** 构建 HTML 模板的注入数据（window.bookData），耗时操作在 IO 完成 */
    private val buildHtmlBookData: suspend () -> JSONObject = {
        val book = viewModel.getBook(false)
        if (book == null) {
            JSONObject()
        } else {
            val worksState = viewModel.authorOtherWorksData.value
            val authorWorks = (worksState as? BookInfoViewModel.AuthorOtherWorksState.Success)
                ?.books.orEmpty()
            val worksStateName = when (worksState) {
                is BookInfoViewModel.AuthorOtherWorksState.Success -> "success"
                is BookInfoViewModel.AuthorOtherWorksState.Loading -> "loading"
                is BookInfoViewModel.AuthorOtherWorksState.Empty -> "empty"
                is BookInfoViewModel.AuthorOtherWorksState.Error -> "error"
                else -> "idle"
            }
            BookInfoHtmlDataBuilder.build(
                context = this,
                book = book,
                kinds = uiState.kinds,
                readRecordText = uiState.readRecordText,
                inBookshelf = viewModel.inBookshelf,
                totalChapters = viewModel.chapterListData.value?.size,
                source = viewModel.bookSource,
                authorWorks = authorWorks,
                authorWorksState = worksStateName,
                showAuthorWorks = AppConfig.bookInfoShowAuthorOtherWorks &&
                    !book.isLocal &&
                    book.getRealAuthor().isNotBlank(),
            )
        }
    }

    /**
     * HTML 模板渲染失败：仅内存态回退默认 COMPOSE 模板并提示一次（不改动激活配置）。
     * WebView 释放由 Compose 侧 AndroidView 的 onRelease 在离开组合时触发。
     */
    private fun fallbackToComposeTemplate() {
        DetailPageTemplateConfig.getTemplateById(DetailPageTemplateConfig.BUILTIN_DEFAULT_ID)
            ?.let { uiState.template = it }
        if (!htmlFallbackToasted) {
            htmlFallbackToasted = true
            toastOnUi(R.string.detail_page_html_render_failed)
        }
    }

    /** HTML 模板的 window.bookData 依赖的 UiState 变更时通知渲染页增量刷新 */
    private fun bumpHtmlData() {
        uiState.htmlDataVersion++
    }

    /** 书籍底部弹窗状态 */
    private var showBookSheet by mutableStateOf(false)
    private var selectedBook by mutableStateOf<SearchBook?>(null)
    private var selectedBookShelfState by mutableStateOf(BookShelfState.NOT_IN_SHELF)
    private var bookSheetComposeView: ComposeView? = null
    private val book get() = viewModel.getBook(false)
    private var readRecordJob: Job? = null

    /** 非空表示处于模板预览模式：固定使用该模板渲染，且忽略激活模板变更事件 */
    private var previewTemplateId: String? = null

    override val binding by viewBinding(ActivityBookInfoBinding::inflate)
    override val viewModel by viewModels<BookInfoViewModel>()

    private val readRecordRepository by lazy { ReadRecordRepository(appDb.readRecordDao) }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        register(this)
        binding.titleBar.setBackgroundResource(R.color.transparent)
        // 顶栏被改成透明（露出封面底图）后必须重算前景色：applyTopBarConfig 是按"不透明底"
        // 算的内容色，不重算会让标题停在旧配色上，与随后重算的图标不同色、也可能与底图撞色
        binding.titleBar.refreshTopBarContentColor()
        // 初始文案对齐旧版：目录行默认"目录：加载中"（原 onCreate 的 tvToc 赋值）、
        // 作者行默认"作者"（原 XML tv_author 的默认 text）；其余行旧版无运行时默认文案。
        // Compose 侧无法直接 getString，由 Activity 在首次组合前填入
        uiState.tocText = getString(R.string.toc_s, getString(R.string.loading))
        uiState.authorText = getString(R.string.author)
        // 模板预览模式：固定以 intent 指定的模板渲染（不改变激活配置，事件也不会覆盖）
        previewTemplateId = intent.getStringExtra(EXTRA_PREVIEW_TEMPLATE_ID)?.takeIf { it.isNotBlank() }
        previewTemplateId?.let { previewId ->
            DetailPageTemplateConfig.getTemplateById(previewId)?.let { uiState.template = it }
        }
        setupComposeContent()
        viewModel.bookData.observe(this) { showBook(it) }
        viewModel.chapterListData.observe(this) { upLoading(false, it) }
        viewModel.authorOtherWorksData.observe(this) { showAuthorOtherWorks(it) }
        viewModel.waitDialogData.observe(this) { upWaitDialogStatus(it) }
        viewModel.initData(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.initData(intent)
    }

    /**
     * Compose 内容装配：LegadoTheme 内部已带墨水屏灰阶层，
     * 交互事件全部经 BookInfoActions 路由回本 Activity 既有方法
     */
    private fun setupComposeContent() {
        binding.bookInfoCompose.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindow,
        )
        binding.bookInfoCompose.setContent {
            LegadoTheme {
                BookInfoScreen(
                    state = uiState,
                    worksAdapter = authorOtherWorksAdapter,
                    introRenderer = introRenderer,
                    htmlRenderer = htmlRenderer,
                    buildBookData = buildHtmlBookData,
                    // actions 捕获的 viewModel / binding / adapter 均为 Activity 生命周期内
                    // 稳定引用（screenActions 单例），书籍等运行时状态都在回调内实时读取
                    actions = screenActions,
                )
            }
        }
    }

    @Suppress("LongMethod")
    private fun createActions() = BookInfoActions(
        onCoverClick = {
            viewModel.getBook()?.let {
                showDialogFragment(
                    ChangeCoverDialog(it.name, it.author),
                )
            }
        },
        onCoverLongClick = {
            viewModel.getBook()?.let { book ->
                BookCover.getDisplayCover(book)?.let { path ->
                    showDialogFragment(PhotoDialog(path, isBook = true))
                }
            }
        },
        onCoverLoadFinish = {
            viewModel.getBook(false)?.let { book ->
                BookCover.loadBlur(this, BookCover.getDisplayCover(book), false, book.origin)
                    .into(binding.bgBook)
            }
        },
        onNameClick = { searchByNameOrAuthor(long = false, byAuthor = false) },
        onNameLongClick = { searchByNameOrAuthor(long = true, byAuthor = false) },
        onAuthorClick = { searchByNameOrAuthor(long = false, byAuthor = true) },
        onAuthorLongClick = { searchByNameOrAuthor(long = true, byAuthor = true) },
        onOriginClick = {
            viewModel.getBook()?.let { book ->
                if (book.isLocal) return@let
                if (!appDb.bookSourceDao.has(book.origin)) {
                    toastOnUi(R.string.error_no_source)
                    return@let
                }
                editSourceResult.launch {
                    putExtra("sourceUrl", book.origin)
                }
            }
        },
        onChangeSourceClick = {
            viewModel.getBook()?.let { book ->
                showDialogFragment(ChangeBookSourceDialog(book.name, book.author))
            }
        },
        onChangeGroupClick = {
            viewModel.getBook()?.let {
                showDialogFragment(
                    GroupSelectDialog(it.group),
                )
            }
        },
        onSetTagClick = {
            viewModel.getBook()?.let {
                showDialogFragment(
                    BookTagSelectDialog(it.customTag),
                )
            }
        },
        onOpenTocClick = {
            viewModel.getBook()?.let { book ->
                AppLog.putReaderDebug("[TOC] 点击查看目录: bookUrl=${book.bookUrl}, inBookshelf=${viewModel.inBookshelf}, chapterListData.size=${viewModel.chapterListData.value?.size}")
                if (!viewModel.inBookshelf) {
                    viewModel.saveBook(book) {
                        // 点击目录会保存book
                        viewModel.saveChapterList {
                            openChapterList()
                        }
                    }
                } else {
                    openChapterList()
                }
            }
        },
        onReadRecordClick = {
            openBookReadRecord()
        },
        onShelfClick = {
            viewModel.getBook()?.let { book ->
                if (viewModel.inBookshelf) {
                    deleteBook()
                } else {
                    if (book.isWebFile) {
                        showWebFileDownloadAlert()
                    } else {
                        viewModel.addToBookshelf(success = {
                            upTvBookshelf()
                        })
                    }
                }
            }
        },
        onReadClick = {
            viewModel.getBook()?.let { book ->
                if (book.isWebFile) {
                    showWebFileDownloadAlert {
                        readBook(it)
                    }
                } else {
                    readBook(book)
                }
            }
        },
        onRefresh = {
            refreshBook()
        },
        onKindClick = { kind ->
            kindClick(kind)
        },
        onKindLongClick = { kind ->
            kindLongClick(kind)
        },
        onAuthorOtherWorksRefresh = {
            viewModel.searchAuthorOtherWorks()
        },
    )

    /** 书名/作者点击与长按：SourceCallBack 后跳搜索页（原 tvName/tvAuthor 监听） */
    private fun searchByNameOrAuthor(long: Boolean, byAuthor: Boolean) {
        viewModel.getBook(false)?.let { book ->
            val clickType = when {
                byAuthor && long -> SourceCallBack.LONG_CLICK_AUTHOR
                byAuthor -> SourceCallBack.CLICK_AUTHOR
                long -> SourceCallBack.LONG_CLICK_BOOK_NAME
                else -> SourceCallBack.CLICK_BOOK_NAME
            }
            val keyword = if (byAuthor) book.author else book.name
            SourceCallBack.callBackBtn(
                this@BookInfoActivity,
                clickType,
                viewModel.bookSource,
                book,
                null,
                result = keyword,
            ) {
                SearchActivity.start(this@BookInfoActivity, keyword)
            }
        }
    }

    /** 标签条点击（原 upKinds 内的 CLICK_BOOK_LABEL 回调；无书源时为 no-op） */
    private fun kindClick(kind: String) {
        val book = viewModel.getBook(false) ?: return
        val source = viewModel.bookSource ?: return
        SourceCallBack.callBackBtn(
            this,
            SourceCallBack.CLICK_BOOK_LABEL,
            source,
            book,
            null,
            result = kind,
        ) {
            SearchActivity.start(this, source, kind)
        }
    }

    /** 标签条长按（原 upKinds 内的 LONG_CLICK_BOOK_LABEL 回调） */
    private fun kindLongClick(kind: String): Boolean {
        val book = viewModel.getBook(false) ?: return true
        val source = viewModel.bookSource ?: return true
        SourceCallBack.callBackBtn(
            this,
            SourceCallBack.LONG_CLICK_BOOK_LABEL,
            source,
            book,
            null,
            result = kind,
        )
        return true
    }

    // 详情页溢出菜单很长，纳入「管理菜单」试点
    override val overflowMenuManaged = true

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.book_info, menu)
        editMenuItem = menu.findItem(R.id.menu_edit)
        menuCustomBtn = menu.findItem(R.id.menu_custom_btn).also {
            it.isVisible = viewModel.hasCustomBtn
        }
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.findItem(R.id.menu_can_update)?.isChecked =
            viewModel.bookData.value?.canUpdate ?: true
        menu.findItem(R.id.menu_split_long_chapter)?.isChecked =
            viewModel.bookData.value?.getSplitLongChapter() ?: true
        menu.findItem(R.id.menu_login)?.isVisible =
            viewModel.bookSource?.let { !it.loginUrl.isNullOrBlank() || it.isLoginUiV2() } ?: false
        menu.findItem(R.id.menu_set_source_variable)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_set_book_variable)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_can_update)?.isVisible =
            viewModel.bookSource != null
        menu.findItem(R.id.menu_split_long_chapter)?.isVisible =
            viewModel.bookData.value?.isLocalTxt ?: false
        menu.findItem(R.id.menu_upload)?.isVisible =
            viewModel.bookData.value?.isLocal ?: false
        menu.findItem(R.id.menu_delete_alert)?.isChecked =
            LocalConfig.bookInfoDeleteAlert
        menu.findItem(R.id.menu_show_read_record)?.isChecked =
            AppConfig.bookInfoShowReadRecord
        menu.findItem(R.id.menu_show_author_other_works)?.isChecked =
            AppConfig.bookInfoShowAuthorOtherWorks
        menu.findItem(R.id.menu_show_book_tag)?.isChecked =
            AppConfig.bookInfoShowBookTag
        return super.onMenuOpened(featureId, menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_custom_btn -> {
                viewModel.bookSource?.customButton?.let {
                    viewModel.getBook()?.let { book ->
                        SourceCallBack.callBackBtn(
                            this,
                            SourceCallBack.CLICK_CUSTOM_BUTTON,
                            viewModel.bookSource,
                            book,
                            null,
                        )
                    }
                }
            }

            R.id.menu_edit -> {
                viewModel.getBook()?.let {
                    infoEditResult.launch {
                        putExtra("bookUrl", it.bookUrl)
                    }
                }
            }

            R.id.menu_share_it -> {
                viewModel.getBook()?.let {
                    val bookJson = GSON.toJson(it)
                    val shareStr = "${it.bookUrl}#$bookJson"
                    SourceCallBack.callBackBtn(
                        this,
                        SourceCallBack.CLICK_SHARE_BOOK,
                        viewModel.bookSource,
                        it,
                        null,
                        result = shareStr,
                    ) {
                        val intent = Intent(Intent.ACTION_SEND)
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        intent.putExtra(Intent.EXTRA_TEXT, shareStr)
                        intent.type = "text/plain"
                        startActivity(Intent.createChooser(intent, it.name))
                    }
                }
            }

            R.id.menu_refresh -> {
                refreshBook()
            }

            R.id.menu_login -> viewModel.bookSource?.let {
                startActivity<SourceLoginActivity> {
                    putExtra("type", "bookSource")
                    putExtra("key", it.bookSourceUrl)
                    putExtra("bookUrl", book?.bookUrl)
                }
            }

            R.id.menu_top -> viewModel.topBook()
            R.id.menu_set_source_variable -> setSourceVariable()
            R.id.menu_set_book_variable -> setBookVariable()
            R.id.menu_copy_book_url -> viewModel.getBook()?.let {
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_COPY_BOOK_URL,
                    viewModel.bookSource,
                    it,
                    null,
                    result = it.bookUrl,
                ) {
                    sendToClip(it.bookUrl)
                }
            }

            R.id.menu_copy_toc_url -> viewModel.getBook()?.let {
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_COPY_TOC_URL,
                    viewModel.bookSource,
                    it,
                    null,
                    result = it.tocUrl,
                ) {
                    sendToClip(it.tocUrl)
                }
            }

            // 是否禁止更新
            R.id.menu_can_update -> {
                viewModel.getBook()?.let {
                    it.canUpdate = !it.canUpdate
                    if (viewModel.inBookshelf) {
                        if (!it.canUpdate) {
                            it.removeType(BookType.updateError)
                            toastOnUi("已禁止更新，书架刷新时将不再检查此书的新章节")
                        }
                        viewModel.saveBook(it)
                    }
                }
            }

            R.id.menu_clear_cache -> viewModel.getBook()?.let { book ->
                alert(R.string.clear_cache) {
                    setMessage(getString(R.string.sure_clear_cache, book.name))
                    noButton()
                    yesButton {
                        SourceCallBack.callBackBtn(this@BookInfoActivity, SourceCallBack.CLICK_CLEAR_CACHE, viewModel.bookSource, book, null) {
                            viewModel.clearCache(book)
                        }
                    }
                }
            }
            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_split_long_chapter -> {
                upLoading(true)
                viewModel.getBook()?.let {
                    it.setSplitLongChapter(!item.isChecked)
                    viewModel.loadBookInfo(it, false)
                }
                item.isChecked = !item.isChecked
                if (!item.isChecked) longToastOnUi(R.string.need_more_time_load_content)
            }

            R.id.menu_delete_alert -> LocalConfig.bookInfoDeleteAlert = !item.isChecked
            R.id.menu_show_read_record -> {
                AppConfig.bookInfoShowReadRecord = !item.isChecked
                viewModel.getBook()?.let { upReadRecord(it) }
            }
            R.id.menu_show_author_other_works -> {
                AppConfig.bookInfoShowAuthorOtherWorks = !item.isChecked
                viewModel.getBook()?.let { upAuthorOtherWorksVisibility(it) }
            }
            R.id.menu_show_book_tag -> {
                AppConfig.bookInfoShowBookTag = !item.isChecked
                viewModel.getBook()?.let { upTag(it) }
            }
            R.id.menu_upload -> {
                viewModel.getBook()?.let { book ->
                    book.getRemoteUrl()?.let {
                        alert(R.string.draw, R.string.sure_upload) {
                            okButton {
                                upLoadBook(book)
                            }
                            cancelButton()
                        }
                    } ?: upLoadBook(book)
                }
            }
        }
        return super.onCompatOptionsItemSelected(item)
    }

    override fun observeLiveBus() {
        viewModel.actionLive.observe(this) {
            when (it) {
                "selectBooksDir" -> localBookTreeSelect.launch {
                    title = getString(R.string.select_book_folder)
                }
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_INFO) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshBook()
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) {
            // 书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshToc()
            }
        }

        // 详情页模板变更（管理页切换/编辑/删除激活模板）：重读激活模板写入 UiState，
        // Compose 侧按模板的 section 显隐排序与字号重组；堆叠的多层详情页实例都会收到
        // 模板变更：重读激活模板写入 UiState；切回 COMPOSE 时 BookInfoHtmlPage 离开组合，
        // 由 AndroidView 的 onRelease 释放 WebView（保证 Compose 与 WebView 不并存）
        observeEvent<String>(EventBus.DETAIL_PAGE_TEMPLATE_CHANGED) {
            // 预览页固定展示预览模板，不被激活模板变更覆盖
            if (previewTemplateId == null) {
                uiState.template = DetailPageTemplateConfig.activeTemplate()
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val introTextView = introRenderer.currentIntroTextView
        if (introTextView != null && ev.action == MotionEvent.ACTION_DOWN) {
            currentFocus?.let {
                if (it === introTextView && introTextView.hasSelection()) {
                    it.clearFocus()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun refreshBook() {
        upLoading(true)
        viewModel.getBook()?.let {
            viewModel.refreshBook(it)
        }
    }

    private fun refreshToc() {
        upLoading(true)
        viewModel.getBook()?.let {
            viewModel.loadChapter(it, true, isFromBookInfo = true)
        }
    }

    private fun upLoadBook(
        book: Book,
        bookWebDav: RemoteBookWebDav? = AppWebDav.defaultBookWebDav,
    ) {
        lifecycleScope.launch {
            waitDialog.setText("上传中.....")
            waitDialog.show()
            try {
                bookWebDav
                    ?.upload(book)
                    ?: throw NoStackTraceException("未配置webDav")
                // 更新书籍最后更新时间,使之比远程书籍的时间新
                book.lastCheckTime = System.currentTimeMillis()
                viewModel.saveBook(book)
            } catch (e: Exception) {
                toastOnUi(e.localizedMessage)
            } finally {
                waitDialog.dismiss()
            }
        }
    }

    private fun showBook(book: Book) {
        AppLog.putReaderDebug(
            "[TOC] showBook回调: name=${book.name}, " +
                "intro.len=${book.intro?.length ?: -1}, intro.prefix='${book.intro?.take(16) ?: "null"}', " +
                "coverUrl='${book.coverUrl?.take(40) ?: "null"}', " +
                "latestChapterTitle='${book.latestChapterTitle}', " +
                "totalChapterNum=${book.totalChapterNum}",
        )
        showCover(book)
        uiState.apply {
            this.book = book
            introText = book.getDisplayIntro()
            name = book.name
            authorText = getString(R.string.author_show, book.getRealAuthor())
            originText = getString(R.string.origin_show, book.originName)
            lastedText = getString(R.string.lasted_show, book.latestChapterTitle)
            tocRowVisible = !book.isWebFile
            if (book.isWebFile) {
                lastedText = getString(R.string.lasted_show, "下载中...")
            }
        }
        upReadRecord(book)
        menuCustomBtn?.isVisible = viewModel.hasCustomBtn
        upTvBookshelf()
        upKinds(book)
        upGroup(book.group)
        viewModel.prepareAuthorOtherWorks(book)
        upAuthorOtherWorksVisibility(book)
        bumpHtmlData()
    }

    private fun upAuthorOtherWorksVisibility(book: Book) {
        uiState.authorOtherWorksVisible = AppConfig.bookInfoShowAuthorOtherWorks &&
            !book.isLocal &&
            book.getRealAuthor().isNotBlank()
        bumpHtmlData()
    }

    private fun showCover(book: Book) {
        // 墨水屏渲染：整屏封面底图照常加载（此前在墨水屏下直接不加载，详情页看起来是空的），
        // 由 ImageView 的 colorFilter 转灰阶；封面控件的重载由 Compose 侧 coverVersion 驱动
        binding.bgBook.colorFilter = EInkRender.androidFilterOrNull()
        uiState.coverVersion++
    }

    private fun upLoading(isLoading: Boolean, chapterList: List<BookChapter>? = null) {
        when {
            isLoading -> {
                uiState.tocText = getString(R.string.toc_s, getString(R.string.loading))
            }

            chapterList.isNullOrEmpty() -> {
                uiState.tocText = getString(
                    R.string.toc_s,
                    getString(R.string.error_load_toc),
                )
                uiState.lastedText = getString(
                    R.string.lasted_show,
                    book?.latestChapterTitle.orEmpty(),
                )
            }

            else -> {
                val chapters = chapterList.orEmpty()
                book?.let {
                    // durChapterTitle / latestChapterTitle 都可能为空（例如尚未打开过的 JS 源书籍），
                    // 这里用目录首末章兜底，避免 String.format 把 null 打成字面量 "null"
                    val currentTitle = it.durChapterTitle?.takeIf(String::isNotBlank)
                        ?: chapters.firstOrNull()?.title.orEmpty()
                    val latestTitle = it.latestChapterTitle?.takeIf(String::isNotBlank)
                        ?: chapters.lastOrNull()?.title.orEmpty()
                    uiState.tocText = getString(R.string.toc_s, currentTitle)
                    uiState.lastedText = getString(R.string.lasted_show, latestTitle)
                }
            }
        }
        bumpHtmlData()
    }

    private fun upTvBookshelf() {
        uiState.shelfTextRes = if (viewModel.inBookshelf) {
            R.string.remove_from_bookshelf
        } else {
            R.string.add_to_bookshelf
        }
        editMenuItem?.isVisible = viewModel.inBookshelf
        // 书架状态变化（如加入书架）时同步刷新标签行的可见性
        viewModel.getBook(false)?.let { upTag(it) }
        bumpHtmlData()
    }

    private fun upGroup(groupId: Long) {
        viewModel.loadGroup(groupId) {
            uiState.groupText = if (it.isNullOrEmpty()) {
                if (book?.isLocal == true) {
                    getString(R.string.group_s, getString(R.string.local_no_group))
                } else {
                    getString(R.string.group_s, getString(R.string.no_group))
                }
            } else {
                getString(R.string.group_s, it)
            }
            bumpHtmlData()
        }
    }

    private fun upTag(book: Book) {
        // 标签属于书架管理功能，未加入书架的书籍不显示标签行与设置入口
        if (!AppConfig.bookInfoShowBookTag || !viewModel.inBookshelf) {
            uiState.tagRowVisible = false
            bumpHtmlData()
            return
        }
        uiState.tagRowVisible = true
        val tags = BookTagHelper.parse(book.customTag)
        val text = if (tags.isEmpty()) {
            getString(R.string.bookshelf_tag_none)
        } else {
            tags.joinToString(", ")
        }
        uiState.tagText = getString(R.string.book_tag_s, text)
        bumpHtmlData()
    }

    private fun openBookReadRecord() {
        viewModel.getBook(false)?.let { book ->
            startActivity<BookReadRecordActivity> {
                putExtra(BookReadRecordActivity.EXTRA_BOOK_NAME, book.name)
                putExtra(BookReadRecordActivity.EXTRA_BOOK_AUTHOR, book.author)
            }
        }
    }

    private fun upReadRecord(book: Book) {
        if (!AppConfig.enableReadRecord || !AppConfig.bookInfoShowReadRecord) {
            uiState.readRecordRowVisible = false
            return
        }
        uiState.readRecordRowVisible = true
        readRecordJob?.cancel()
        readRecordJob = lifecycleScope.launch {
            readRecordRepository.getBookReadTime(book.name, book.author)
                .collect { totalReadTime ->
                    val summary = if (totalReadTime <= 0L) {
                        getString(R.string.no_read_record)
                    } else {
                        val totalStr = formatReadDuration(this@BookInfoActivity, totalReadTime)
                        getString(R.string.book_read_time_label, totalStr)
                    }
                    uiState.readRecordText = summary
                    bumpHtmlData()
                }
        }
    }

    private fun upKinds(book: Book) {
        lifecycleScope.launch {
            var kinds = book.getKindList()
            if (book.isLocal) {
                withContext(IO) {
                    val size = FileDoc.fromFile(book.bookUrl).size
                    if (size > 0) {
                        kinds = kinds.toMutableList()
                        kinds.add(ConvertUtils.formatFileSize(size))
                    }
                }
            }
            uiState.kinds = kinds
            bumpHtmlData()
        }
    }

    private fun setSourceVariable() {
        lifecycleScope.launch {
            val source = viewModel.bookSource
            if (source == null) {
                toastOnUi("书源不存在")
                return@launch
            }
            val comment =
                source.getDisplayVariableComment("源变量可在js中通过source.getVariable()获取")
            val variable = withContext(IO) { source.getVariable() }
            showDialogFragment(
                VariableDialog(
                    getString(R.string.set_source_variable),
                    source.getKey(),
                    variable,
                    comment,
                ),
            )
        }
    }

    private fun setBookVariable() {
        lifecycleScope.launch {
            val source = viewModel.bookSource
            if (source == null) {
                toastOnUi("书源不存在")
                return@launch
            }
            val book = viewModel.getBook() ?: return@launch
            val variable = withContext(IO) { book.getCustomVariable() }
            val comment = source.getDisplayVariableComment(
                """书籍变量可在js中通过book.getVariable("custom")获取""",
            )
            showDialogFragment(
                VariableDialog(
                    getString(R.string.set_book_variable),
                    book.bookUrl,
                    variable,
                    comment,
                ),
            )
        }
    }

    override fun setVariable(key: String, variable: String?) {
        when (key) {
            viewModel.bookSource?.getKey() -> viewModel.bookSource?.setVariable(variable)
            viewModel.bookData.value?.bookUrl -> viewModel.bookData.value?.let {
                it.putCustomVariable(variable)
                if (viewModel.inBookshelf) {
                    viewModel.saveBook(it)
                }
            }
        }
    }

    @SuppressLint("InflateParams")
    private fun deleteBook() {
        viewModel.getBook()?.let { book ->
            if (LocalConfig.bookInfoDeleteAlert) {
                alert(
                    titleResource = R.string.draw,
                    messageResource = R.string.sure_del,
                ) {
                    var checkBox: CheckBox? = null
                    if (book.isLocal) {
                        checkBox = CheckBox(this@BookInfoActivity).apply {
                            setText(R.string.delete_book_file)
                            isChecked = LocalConfig.deleteBookOriginal
                        }
                        val view = LinearLayout(this@BookInfoActivity).apply {
                            setPadding(16.dpToPx(), 0, 16.dpToPx(), 0)
                            addView(checkBox)
                        }
                        customView { view }
                    }
                    yesButton {
                        if (checkBox != null) {
                            LocalConfig.deleteBookOriginal = checkBox.isChecked
                        }
                        SourceCallBack.callBackBook(SourceCallBack.DEL_BOOK_SHELF, viewModel.bookSource, book) // 确认后删除书架
                        viewModel.delBook(LocalConfig.deleteBookOriginal) {
                            setResult(RESULT_OK)
                            finish()
                        }
                    }
                    noButton()
                }
            } else {
                SourceCallBack.callBackBook(SourceCallBack.DEL_BOOK_SHELF, viewModel.bookSource, book) // 点按钮直接删除书架
                viewModel.delBook(LocalConfig.deleteBookOriginal) {
                    setResult(RESULT_OK)
                    finish()
                }
            }
        }
    }

    private fun openChapterList() {
        viewModel.getBook()?.let {
            tocActivityResult.launch(it.bookUrl)
        }
    }

    private fun showWebFileDownloadAlert(
        onClick: ((Book) -> Unit)? = null,
    ) {
        val webFiles = viewModel.webFiles
        if (webFiles.isEmpty()) {
            toastOnUi("Unexpected webFileData")
            return
        }
        selector(
            R.string.download_and_import_file,
            webFiles,
        ) { _, webFile, _ ->
            if (webFile.isSupported) {
                /* import */
                viewModel.importOrDownloadWebFile<Book>(webFile) {
                    onClick?.invoke(it)
                }
            } else if (webFile.isSupportDecompress) {
                /* 解压筛选后再选择导入项 */
                viewModel.importOrDownloadWebFile<Uri>(webFile) { uri ->
                    viewModel.getArchiveFilesName(uri) { fileNames ->
                        if (fileNames.size == 1) {
                            viewModel.importArchiveBook(uri, fileNames[0]) {
                                onClick?.invoke(it)
                            }
                        } else {
                            showDecompressFileImportAlert(uri, fileNames, onClick)
                        }
                    }
                }
            } else {
                alert(
                    title = getString(R.string.draw),
                    message = getString(R.string.file_not_supported, webFile.name),
                ) {
                    neutralButton(R.string.open_fun) {
                        /* download only */
                        viewModel.importOrDownloadWebFile<Uri>(webFile) {
                            openFileUri(it, "*/*")
                        }
                    }
                    noButton()
                }
            }
        }
    }

    private fun showDecompressFileImportAlert(
        archiveFileUri: Uri,
        fileNames: List<String>,
        success: ((Book) -> Unit)? = null,
    ) {
        if (fileNames.isEmpty()) {
            toastOnUi(R.string.unsupport_archivefile_entry)
            return
        }
        selector(
            R.string.import_select_book,
            fileNames,
        ) { _, name, _ ->
            viewModel.importArchiveBook(archiveFileUri, name) {
                success?.invoke(it)
            }
        }
    }

    private fun readBook(book: Book) {
        if (!viewModel.inBookshelf) {
            book.addType(BookType.notShelf)
            viewModel.saveBook(book) {
                viewModel.saveChapterList {
                    startReadActivity(book)
                }
            }
        } else {
            viewModel.saveBook(book) {
                startReadActivity(book)
            }
        }
    }

    private fun startReadActivity(book: Book) {
        when {
            book.isAudio -> readBookResult.launch(
                Intent(this, AudioPlayActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf),
            )
            book.isVideo -> readBookResult.launch(
                Intent(this, VideoPlayerActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf),
            )

            else -> readBookResult.launch(
                Intent(
                    this,
                    if (!book.isLocal && book.isImage && AppConfig.showMangaUi) {
                        ReadMangaActivity::class.java
                    } else {
                        ReadBookActivity::class.java
                    },
                )
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf)
                    .putExtra("chapterChanged", chapterChanged),
            )
        }
    }

    override val oldBook: Book?
        get() = viewModel.bookData.value

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        viewModel.changeTo(source, book, toc)
    }

    override fun coverChangeTo(coverUrl: String) {
        viewModel.bookData.value?.let { book ->
            book.customCoverUrl = coverUrl
            showCover(book)
            bumpHtmlData()
            if (viewModel.inBookshelf) {
                viewModel.saveBook(book)
            }
        }
    }

    override fun upGroup(requestCode: Int, groupId: Long) {
        upGroup(groupId)
        viewModel.getBook()?.let { book ->
            book.group = groupId
            if (viewModel.inBookshelf) {
                // 改分组会同时改变原分组与新分组的标签命中数量，写库完成后必须刷新书架标签栏
                viewModel.saveBook(book) {
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }
            } else if (groupId > 0) {
                viewModel.addToBookshelf({
                    upTvBookshelf()
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }, groupId)
            }
        }
    }

    override fun setTags(tags: List<String>) {
        viewModel.getBook()?.let { book ->
            book.customTag = BookTagHelper.join(tags)
            upTag(book)
            if (viewModel.inBookshelf) {
                // 新增标签同步注册进所属分组的标签配置，与管理标签"添加标签"行为一致
                viewModel.registerBookTags(book, tags)
                // 刷新事件必须在写库完成后发出，否则书架可能读到旧的 customTag
                viewModel.saveBook(book) {
                    postEvent(EventBus.BOOKSHELF_REFRESH, "")
                }
            }
        }
    }

    private fun upWaitDialogStatus(isShow: Boolean) {
        val showText = "Loading....."
        if (isShow) {
            waitDialog.run {
                setText(showText)
                show()
            }
        } else {
            waitDialog.dismiss()
        }
    }

    private fun showAuthorOtherWorks(state: BookInfoViewModel.AuthorOtherWorksState) {
        uiState.authorOtherWorksState = state
        bumpHtmlData()
    }

    override fun onStart() {
        super.onStart()
        introRenderer.start()
        htmlRenderer.onHostResume()
    }

    override fun onStop() {
        super.onStop()
        introRenderer.stop()
        htmlRenderer.onHostPause()
    }

    override fun onDestroy() {
        unregister(this)
        readRecordJob?.cancel()
        introRenderer.destroyWeb()
        htmlRenderer.destroy()
        // 清理动态添加的 ComposeView，避免 Activity 销毁后 ComposeView 仍被
        // AccessibilityInteractionController.mTempArrayList 持有导致内存泄漏
        bookSheetComposeView?.let { view ->
            try {
                (view.parent as? ViewGroup)?.removeView(view)
            } catch (_: Exception) {
            }
        }
        bookSheetComposeView = null
        super.onDestroy()
        introRenderer.clear()
    }

    // SearchAdapter.CallBack 实现
    override fun getBookShelfState(book: SearchBook): BookShelfState = viewModel.getBookShelfState(book)

    override fun showBookInfo(name: String, author: String, bookUrl: String, origin: String) {
        jumpToBookInfo(this) {
            putExtra("name", name)
            putExtra("author", author)
            putExtra("bookUrl", bookUrl)
            putExtra("origin", origin)
            putExtra("fromAuthorOtherWorks", true)
        }
    }

    override fun onBookLongClick(book: SearchBook) {
        selectedBook = book
        selectedBookShelfState = viewModel.getBookShelfState(book)
        showBookSheet = true
        updateBookSheetView()
    }

    /**
     * 更新书籍底部弹窗的显示状态
     * 与首页、发现页、搜索页的长按弹窗行为完全一致
     */
    private fun updateBookSheetView() {
        val contentView = binding.root
        if (showBookSheet) {
            if (bookSheetComposeView == null) {
                bookSheetComposeView = ComposeView(this).also { composeView ->
                    composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                    composeView.setContent {
                        LegadoTheme {
                            BookBottomSheet(
                                show = showBookSheet,
                                book = selectedBook,
                                shelfState = selectedBookShelfState,
                                onDismiss = {
                                    showBookSheet = false
                                    updateBookSheetView()
                                },
                                onAddToShelf = { book ->
                                    viewModel.addAuthorOtherWorkToBookshelf(book)
                                },
                                onShowInfo = { book ->
                                    jumpToBookInfo(this@BookInfoActivity) {
                                        putExtra("name", book.name)
                                        putExtra("author", book.author)
                                        putExtra("bookUrl", book.bookUrl)
                                        putExtra("fromAuthorOtherWorks", true)
                                    }
                                },
                            )
                        }
                    }
                    val params = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    contentView.addView(composeView, params)
                }
            }
        } else {
            bookSheetComposeView?.let {
                contentView.removeView(it)
                bookSheetComposeView = null
            }
        }
    }
}
