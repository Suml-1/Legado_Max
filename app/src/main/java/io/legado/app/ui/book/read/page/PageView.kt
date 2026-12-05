package io.legado.app.ui.book.read.page

import android.content.Context
import android.graphics.Canvas
import android.graphics.PointF
import android.graphics.drawable.LayerDrawable
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import io.legado.app.R
import io.legado.app.constant.AppConst.timeFormat
import io.legado.app.data.entities.Bookmark
import io.legado.app.databinding.ViewBookPageBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.help.config.ReaderInfoValues
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.TextPos
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.widget.BatteryView
import io.legado.app.utils.activity
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.dpToPx
import io.legado.app.utils.gone
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import splitties.views.backgroundColor
import splitties.views.topPadding
import java.util.Date

/**
 * 页面视图
 */
class PageView(context: Context) : FrameLayout(context) {

    private val binding = ViewBookPageBinding.inflate(LayoutInflater.from(context), this, true)
    private val readBookActivity get() = activity as? ReadBookActivity
    private var battery = 100
    private var readerInfoValues = ReaderInfoValues(battery = 100)
    private var readerInfoViews = emptyArray<ReaderInfoView>()
    private var readerInfoColor = 0
    private var isMainView = false
    private var lastWindowInsets: WindowInsetsCompat? = null
    var isScroll = false

    val headerHeight: Int
        get() {
            val h1 = if (binding.vwStatusBar.isGone) 0 else binding.vwStatusBar.height
            val h2 = if (binding.llHeader.isGone) 0 else binding.llHeader.height
            return h1 + h2 + binding.vwRoot.paddingTop
        }
    val imgBgPaddingStart: Int
        get() {
            return binding.vwRoot.paddingStart
        }

    init {
        if (!isInEditMode) {
            binding.vwRoot.setOnApplyWindowInsetsListenerCompat { _, windowInsets ->
                lastWindowInsets = windowInsets
                applyWindowInsets(windowInsets)
                windowInsets
            }
            upStyle()
            binding.vwNavigationBar.applyNavigationBarPadding()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        upBg()
    }

    fun upStyle() = binding.run {
        upTipStyle()
        ReadBookConfig.let {
            val textColor = it.textColor
            val tipColor = with(ReadTipConfig) {
                if (tipColor == 0) textColor else tipColor
            }
            // 电量图标跟随文字颜色，颜色变化后需要重新渲染
            readerInfoColor = tipColor
            val tipDividerColor = with(ReadTipConfig) {
                when (tipDividerColor) {
                    -1 -> ContextCompat.getColor(context, R.color.divider)
                    0 -> textColor
                    else -> tipDividerColor
                }
            }
            tvHeaderLeft.setColor(tipColor)
            tvHeaderMiddle.setColor(tipColor)
            tvHeaderRight.setColor(tipColor)
            tvFooterLeft.setColor(tipColor)
            tvFooterMiddle.setColor(tipColor)
            tvFooterRight.setColor(tipColor)
            vwTopDivider.backgroundColor = tipDividerColor
            vwBottomDivider.backgroundColor = tipDividerColor
            upStatusBar()
            upNavigationBar()
            llHeader.setPadding(
                it.headerPaddingLeft.dpToPx(),
                it.headerPaddingTop.dpToPx(),
                it.headerPaddingRight.dpToPx(),
                it.headerPaddingBottom.dpToPx(),
            )
            llFooter.setPadding(
                it.footerPaddingLeft.dpToPx(),
                it.footerPaddingTop.dpToPx(),
                it.footerPaddingRight.dpToPx(),
                it.footerPaddingBottom.dpToPx(),
            )
            vwTopDivider.gone(llHeader.isGone || !it.showHeaderLine)
            vwBottomDivider.gone(llFooter.isGone || !it.showFooterLine)
        }
        upTime()
        upBattery(battery)
    }

    /**
     * 同步顶部系统栏占位与刘海屏避让。
     *
     * @param isInMultiWindow 显式指定多窗口状态；为 null 时从宿主 Activity 读取
     */
    fun upStatusBar(isInMultiWindow: Boolean? = null) {
        val multiWindow = isInMultiWindow ?: (readBookActivity?.isInMultiWindow == true)
        val dispatchedInsets = lastWindowInsets
        if (dispatchedInsets != null) {
            applyWindowInsets(dispatchedInsets, multiWindow)
        } else {
            binding.vwStatusBar.isGone = ReadBookConfig.hideStatusBar || multiWindow
            if (!ReadBookConfig.isNineBgImg && !AppConfig.paddingDisplayCutouts) {
                binding.vwRoot.setPadding(0, 0, 0, 0)
            }
        }
        if (binding.vwRoot.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(binding.vwRoot)
        }
    }

    fun upNavigationBar() {
        binding.vwNavigationBar.isGone = ReadBookConfig.hideNavigationBar
    }

    /**
     * 在常显的 vwRoot 上统一消费顶部系统栏（含小窗 captionBar）与刘海屏安全区，
     * 避免 vwStatusBar 隐藏后漏收 Insets 以及父子视图 Insets 分发时序竞态。
     */
    private fun applyWindowInsets(
        windowInsets: WindowInsetsCompat,
        isInMultiWindow: Boolean = readBookActivity?.isInMultiWindow == true,
    ) {
        val topSystemBarHeight = resolveTopSystemBarHeight(
            hideStatusBar = ReadBookConfig.hideStatusBar,
            isInMultiWindow = isInMultiWindow,
            statusBarTop = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top,
            statusBarTopIgnoringVisibility =
            windowInsets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars()).top,
            captionBarTop = windowInsets.getInsets(WindowInsetsCompat.Type.captionBar()).top,
        )
        val statusBarGone = topSystemBarHeight <= 0
        val targetTopPadding = topSystemBarHeight.coerceAtLeast(0)
        if (binding.vwStatusBar.paddingTop != targetTopPadding) {
            binding.vwStatusBar.topPadding = targetTopPadding
        }
        if (binding.vwStatusBar.isGone != statusBarGone) {
            binding.vwStatusBar.isGone = statusBarGone
        }
        if (ReadBookConfig.isNineBgImg) {
            return
        }
        if (AppConfig.paddingDisplayCutouts) {
            val cutout = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            binding.vwRoot.setPadding(
                cutout.left,
                resolveCutoutTopPadding(cutout.top, topSystemBarHeight),
                cutout.right,
                cutout.bottom,
            )
        } else {
            binding.vwRoot.setPadding(0, 0, 0, 0)
        }
    }

    /**
     * 更新页眉页脚显示开关、字号与各位置模板
     */
    private fun upTipStyle() = binding.run {
        llHeader.isGone = when (ReadTipConfig.headerMode) {
            1 -> false
            2 -> true
            else -> !ReadBookConfig.hideStatusBar
        }
        llFooter.isGone = when (ReadTipConfig.footerMode) {
            1 -> true
            else -> false
        }
        val headerFontSize = ReadTipConfig.headerFontSize.toFloat()
        val footerFontSize = ReadTipConfig.footerFontSize.toFloat()
        readerInfoViews = with(ReadTipConfig) {
            arrayOf(
                ReaderInfoView(
                    tvHeaderLeft,
                    effectiveTemplate(tipHeaderLeftTemplate, tipHeaderLeft),
                    headerFontSize,
                ),
                ReaderInfoView(
                    tvHeaderMiddle,
                    effectiveTemplate(tipHeaderMiddleTemplate, tipHeaderMiddle),
                    headerFontSize,
                ),
                ReaderInfoView(
                    tvHeaderRight,
                    effectiveTemplate(tipHeaderRightTemplate, tipHeaderRight),
                    headerFontSize,
                ),
                ReaderInfoView(
                    tvFooterLeft,
                    effectiveTemplate(tipFooterLeftTemplate, tipFooterLeft),
                    footerFontSize,
                ),
                ReaderInfoView(
                    tvFooterMiddle,
                    effectiveTemplate(tipFooterMiddleTemplate, tipFooterMiddle),
                    footerFontSize,
                ),
                ReaderInfoView(
                    tvFooterRight,
                    effectiveTemplate(tipFooterRightTemplate, tipFooterRight),
                    footerFontSize,
                ),
            )
        }
        readerInfoViews.forEach { readerInfoView ->
            readerInfoView.view.apply {
                isBattery = false
                typeface = ChapterProvider.typeface
                textSize = readerInfoView.textSize
                // 颜色/字号变化时文本可能没变，清掉缓存保证重新渲染
                clearText()
            }
        }
    }

    /**
     * 渲染各位置的模板内容，模板为空时隐藏（左页脚用 invisible 保持占位对齐）
     */
    private fun renderReaderInfo() {
        readerInfoViews.forEach { readerInfoView ->
            val view = readerInfoView.view
            val template = readerInfoView.template
            if (view === binding.tvFooterLeft) {
                view.isInvisible = template.isEmpty()
            } else {
                view.isGone = template.isEmpty()
            }
            if (template.isNotEmpty()) {
                // 电量图标画在 Span 的 Drawable 里，纯文本比较看不出电量变化（占位字符始终不变），
                // 所以指纹必须直接取自渲染输入（含电量），否则电量更新会被当成"内容没变"跳过、
                // 一直显示首次渲染的旧值；模板本身也要进指纹，{电量图标} 与 {电量图标数字} 的
                // 渲染文本是一样的。
                val renderKey =
                    "$template|$readerInfoValues|${readerInfoView.textSize}|$readerInfoColor"
                if (readerInfoView.lastRenderKey != renderKey) {
                    readerInfoView.lastRenderKey = renderKey
                    // 指纹变了才重设，避免无变化的重复 setText 造成闪烁
                    view.clearText()
                    view.setTextIfNotEqual(
                        ReaderInfoTemplateRenderer.render(
                            template,
                            readerInfoValues,
                            readerInfoView.textSize,
                            readerInfoColor,
                        ),
                    )
                }
            }
        }
    }

    private class ReaderInfoView(
        val view: BatteryView,
        val template: String,
        val textSize: Float,
    ) {
        /** 上次渲染内容的指纹（含电量），用于判断是否需要重设文本 */
        var lastRenderKey: String? = null
    }

    /**
     * 更新背景
     */
    fun upBg() {
        binding.vwRoot.background = LayerDrawable(
            arrayOf(
                ReadBookConfig.bgMeanColor.toDrawable(),
                ReadBookConfig.bg,
            ),
        )
        upBgAlpha()
    }

    /**
     * 更新背景透明度
     */
    fun upBgAlpha() {
        ReadBookConfig.bg?.alpha = (ReadBookConfig.bgAlpha / 100f * 255).toInt()
        binding.vwRoot.invalidate()
    }

    /**
     * 更新时间信息
     */
    fun upTime() {
        readerInfoValues = readerInfoValues.copy(
            time = timeFormat.format(Date(System.currentTimeMillis())),
        )
        renderReaderInfo()
    }

    /**
     * 更新电池信息
     */
    fun upBattery(battery: Int) {
        this.battery = battery.coerceIn(0, 100)
        readerInfoValues = readerInfoValues.copy(battery = this.battery)
        renderReaderInfo()
    }

    /**
     * 设置内容
     */
    fun setContent(textPage: TextPage, resetPageOffset: Boolean = true) {
        if (isMainView && !isScroll) {
            setProgress(textPage)
        } else {
            post {
                setProgress(textPage)
            }
        }
        if (resetPageOffset) {
            resetPageOffset()
        }
        binding.contentTextView.setContent(textPage)
    }

    fun invalidateContentView() {
        binding.contentTextView.invalidate()
    }

    /**
     * 设置无障碍文本
     */
    fun setContentDescription(content: String) {
        binding.contentTextView.contentDescription = content
    }

    /**
     * 重置滚动位置
     */
    fun resetPageOffset() {
        binding.contentTextView.resetPageOffset()
    }

    /**
     * 设置进度
     */
    fun setProgress(textPage: TextPage) = textPage.apply {
        val progress = readProgress
        val totalPages = if (textChapter.isCompleted) {
            pageSize.toString()
        } else {
            val pageSizeInt = pageSize
            if (pageSizeInt <= 0) "-" else "~$pageSizeInt"
        }
        readerInfoValues = readerInfoValues.copy(
            bookName = ReadBook.book?.name.orEmpty(),
            chapterTitle = title,
            page = index.plus(1).toString(),
            totalPages = totalPages,
            readProgress = progress,
            chapter = chapterIndex.plus(1).toString(),
            totalChapters = chapterSize.toString(),
        )
        renderReaderInfo()
    }

    fun setAutoPager(autoPager: AutoPager?) {
        binding.contentTextView.setAutoPager(autoPager)
    }

    fun submitRenderTask() {
        binding.contentTextView.submitRenderTask()
    }

    fun setIsScroll(value: Boolean) {
        isScroll = value
        binding.contentTextView.setIsScroll(value)
    }

    /**
     * 滚动事件
     */
    fun scroll(offset: Int) {
        binding.contentTextView.scroll(offset)
    }

    fun getPageOffset(): Int = binding.contentTextView.pageOffset

    /**
     * 更新是否开启选择功能
     */
    fun upSelectAble(selectAble: Boolean) {
        binding.contentTextView.selectAble = selectAble
    }

    /**
     * 优先处理页面内单击
     * @return true:已处理, false:未处理
     */
    fun onClick(x: Float, y: Float): Boolean = binding.contentTextView.click(x - imgBgPaddingStart, y - headerHeight)

    /**
     * 长按事件
     */
    fun longPress(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) = binding.contentTextView.longPress(x - imgBgPaddingStart, y - headerHeight, select)

    /**
     * 选择文本
     */
    fun selectText(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) = binding.contentTextView.selectText(x - imgBgPaddingStart, y - headerHeight, select)

    fun getCurVisiblePage(): TextPage = binding.contentTextView.getCurVisiblePage()

    fun getReadAloudPos(): Pair<Int, TextLine>? = binding.contentTextView.getReadAloudPos()

    fun markAsMainView() {
        isMainView = true
        binding.contentTextView.isMainView = true
    }

    fun selectStartMove(x: Float, y: Float) {
        binding.contentTextView.selectStartMove(x - imgBgPaddingStart, y - headerHeight)
    }

    fun selectStartMoveIndex(
        relativePagePos: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        binding.contentTextView.selectStartMoveIndex(relativePagePos, lineIndex, charIndex)
    }

    fun selectStartMoveIndex(textPos: TextPos) {
        binding.contentTextView.selectStartMoveIndex(textPos)
    }

    fun selectEndMove(x: Float, y: Float) {
        binding.contentTextView.selectEndMove(x - imgBgPaddingStart, y - headerHeight)
    }

    /**
     * 选择端点拖到内容区上下边缘时排队自动翻页（跨页选择）
     */
    fun checkSelectAutoPage(x: Float, y: Float, dragStartPoint: Boolean) {
        binding.contentTextView.checkSelectAutoPage(
            x - imgBgPaddingStart,
            y - headerHeight,
            dragStartPoint,
        )
    }

    /**
     * 取消排队中的跨页选择翻页
     */
    fun cancelSelectAutoPage() {
        binding.contentTextView.cancelSelectAutoPage()
    }

    /**
     * 选择端点的锚点（本视图坐标）：选区边界 x + 端点所在行的中线 y
     * 放大镜按这个点取景，气泡里看到的选中状态才能和实际选区一致
     */
    fun getSelectEndpointAnchor(textPos: TextPos, startPoint: Boolean): PointF {
        val anchor = binding.contentTextView.getSelectEndpointAnchor(textPos, startPoint)
        anchor.x += imgBgPaddingStart
        anchor.y += headerHeight
        return anchor
    }

    /**
     * 翻页（含翻页动画）导致页窗口位移后，跨页选择的选区两端跟着平移
     */
    fun shiftSelectByPageTurn(direction: PageDirection) {
        binding.contentTextView.shiftSelectByPageTurn(direction)
    }

    /**
     * 把正文内容画到画布上（不含页眉页脚与手柄），供自绘放大镜复用
     */
    fun drawContentText(canvas: Canvas) {
        val content = binding.contentTextView
        canvas.withTranslation(content.left.toFloat(), content.top.toFloat()) {
            content.draw(this)
        }
    }

    fun selectEndMoveIndex(
        relativePagePos: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        binding.contentTextView.selectEndMoveIndex(relativePagePos, lineIndex, charIndex)
    }

    fun selectEndMoveIndex(textPos: TextPos) {
        binding.contentTextView.selectEndMoveIndex(textPos)
    }

    fun getReverseStartCursor(): Boolean = binding.contentTextView.reverseStartCursor

    fun getReverseEndCursor(): Boolean = binding.contentTextView.reverseEndCursor

    fun isLongScreenShot(): Boolean = binding.contentTextView.longScreenshot

    fun resetReverseCursor() {
        binding.contentTextView.resetReverseCursor()
    }

    fun cancelSelect(clearSearchResult: Boolean = false) {
        binding.contentTextView.cancelSelect(clearSearchResult)
    }

    fun createBookmark(): Bookmark? = binding.contentTextView.createBookmark()

    fun relativePage(relativePagePos: Int): TextPage = binding.contentTextView.relativePage(relativePagePos)

    val textPage get() = binding.contentTextView.textPage

    val selectedText: String get() = binding.contentTextView.getSelectedText()

    val selectStartPos get() = binding.contentTextView.selectStart
}

/**
 * 计算阅读页顶部系统栏占位高度，统一处理全屏状态栏、悬浮小窗 captionBar 与恢复全屏过渡期。
 */
internal fun resolveTopSystemBarHeight(
    hideStatusBar: Boolean,
    isInMultiWindow: Boolean,
    statusBarTop: Int,
    statusBarTopIgnoringVisibility: Int,
    captionBarTop: Int,
): Int {
    val caption = captionBarTop.coerceAtLeast(0)
    if (hideStatusBar && !isInMultiWindow) {
        return caption
    }
    val visibleTop = maxOf(statusBarTop.coerceAtLeast(0), caption)
    if (visibleTop > 0) {
        return visibleTop
    }
    if (!isInMultiWindow) {
        return statusBarTopIgnoringVisibility.coerceAtLeast(0)
    }
    return 0
}

/**
 * 扣除顶部系统栏已占位高度后，返回刘海屏仍需补充的顶部内边距。
 */
internal fun resolveCutoutTopPadding(
    cutoutTop: Int,
    topSystemBarHeight: Int,
): Int = (cutoutTop.coerceAtLeast(0) - topSystemBarHeight.coerceAtLeast(0)).coerceAtLeast(0)
