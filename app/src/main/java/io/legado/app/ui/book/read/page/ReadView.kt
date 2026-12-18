package io.legado.app.ui.book.read.page

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.max
import kotlin.math.min
import io.legado.app.R
import io.legado.app.constant.PageAnim
import io.legado.app.constant.ReadConstants
import io.legado.app.data.entities.BookProgress
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.ContentEditDialog
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.delegate.CoverPageDelegate
import io.legado.app.ui.book.read.page.delegate.HorizontalPageDelegate
import io.legado.app.ui.book.read.page.delegate.NoAnimPageDelegate
import io.legado.app.ui.book.read.page.delegate.PageDelegate
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.delegate.SimulationPageDelegate
import io.legado.app.ui.book.read.page.delegate.SlidePageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.TextPos
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import io.legado.app.utils.activity
import io.legado.app.utils.dpToPx
import io.legado.app.utils.invisible
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.throttle
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs

/**
 * 阅读视图
 */
class ReadView(context: Context, attrs: AttributeSet) :
    FrameLayout(context, attrs),
    DataSource,
    LayoutProgressListener {

    val callBack: CallBack get() = activity as CallBack
    var pageFactory: TextPageFactory = TextPageFactory(this)
    var pageDelegate: PageDelegate? = null
        private set(value) {
            field?.onDestroy()
            field = null
            field = value
            upContent()
        }
    override var isScroll = false
    val prevPage by lazy { PageView(context) }
    val curPage by lazy { PageView(context) }
    val nextPage by lazy { PageView(context) }

    /** 触摸翻页动画速度(毫秒)，从AppConfig读取，用于点击屏幕翻页时的动画时长 */
    val defaultAnimationSpeed: Int get() = AppConfig.touchPageAnimSpeed
    private var pressDown = false
    private var isMove = false

    // 起始点
    var startX: Float = 0f
    var startY: Float = 0f

    // 上一个触碰点
    var lastX: Float = 0f
    var lastY: Float = 0f

    // 触碰点
    var touchX: Float = 0f
    var touchY: Float = 0f

    // 是否停止动画动作
    var isAbortAnim = false

    // 长按相关变量
    private var longPressed = false // 是否已触发长按
    private val longPressTimeout = 600L // 长按超时时间（毫秒）

    /**
     * 长按检测Runnable
     * 在ACTION_DOWN时通过postDelayed延迟执行
     * 如果在超时前移动或抬起，则取消该Runnable
     */
    private val longPressRunnable = Runnable {
        longPressed = true
        onLongPress() // 执行长按逻辑
    }

    var isTextSelected = false // 是否有文本被选中
    private var pressOnTextSelected = false // 按下时是否已有文本被选中
    private val initialTextPos = TextPos(0, 0, 0) // 初始选择位置

    private val slopSquare by lazy { ViewConfiguration.get(context).scaledTouchSlop }
    private var pageSlopSquare: Int = slopSquare // 页面触摸滑动阈值
    var pageSlopSquare2: Int = pageSlopSquare * pageSlopSquare // 阈值的平方
    private var pageTouchClick: Int = 0 // 页面边缘点击阈值

    // 九宫格触摸区域矩形（用于判断点击位置）
    private val tlRect = RectF() // 左上
    private val tcRect = RectF() // 上中
    private val trRect = RectF() // 右上
    private val mlRect = RectF() // 左中
    private val mcRect = RectF() // 中中
    private val mrRect = RectF() // 右中
    private val blRect = RectF() // 左下
    private val bcRect = RectF() // 下中
    private val brRect = RectF() // 右下

    /** 文本边界迭代器，用于智能选择文本（按词边界） */
    private val boundary by lazy { BreakIterator.getWordInstance(Locale.getDefault()) }

    /** 节流更新的进度回调 */
    private val upProgressThrottle = throttle(200) { post { upProgress() } }

    /** 选区放大镜浮层，由 Activity 在布局里放在选择手柄之上 */
    var magnifierOverlay: SelectionMagnifierView? = null

    /** 放大镜是否显示、取景锚点（本视图坐标，取选择端点的选区边界与行中线） */
    private var magnifierVisible = false
    private var magnifierAnchorX = 0f
    private var magnifierAnchorY = 0f

    /** 放大镜绘制参数：圆形气泡、与文字的间隙、放大倍数、锚点在气泡内的偏移占比 */
    private val magnifierRect = RectF()
    private val magnifierPath = Path()
    private val magnifierBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val magnifierBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.dpToPx().toFloat()
    }
    private val magnifierZoom = 1.6f
    private val magnifierAnchorInsideRatio = 0.45f

    /** 气泡直径按屏幕取，保证不同字号下都能看到几个字；与行的间隙按行高取 */
    private val magnifierSizeRatio = 0.45f
    private val magnifierGapRatio = 0.25f
    val autoPager = AutoPager(this) // 自动翻页器
    val isAutoPage get() = autoPager.isRunning // 是否正在自动翻页

    init {
        if (!isInEditMode) {
            upBg()
            setWillNotDraw(false)
            upPageAnim()
            upPageSlopSquare()
        }
        addView(nextPage)
        addView(curPage)
        addView(prevPage)
        prevPage.invisible()
        nextPage.invisible()
        curPage.markAsMainView()
        upPageTouchClick()
    }

    /**
     * 设置九宫格触摸区域
     * 将屏幕分为9个区域，用于判断点击位置执行不同操作
     */
    private fun setRect9x() {
        tlRect.set(0f + pageTouchClick, 0f, width * ReadConstants.TOUCH_AREA_THIRD, height * ReadConstants.TOUCH_AREA_THIRD)
        tcRect.set(width * ReadConstants.TOUCH_AREA_THIRD, 0f, width * ReadConstants.TOUCH_AREA_TWO_THIRDS, height * ReadConstants.TOUCH_AREA_THIRD)
        trRect.set(width * ReadConstants.TOUCH_AREA_RIGHT_OFFSET, 0f, width.toFloat() - pageTouchClick, height * ReadConstants.TOUCH_AREA_THIRD)
        mlRect.set(0f + pageTouchClick, height * ReadConstants.TOUCH_AREA_THIRD, width * ReadConstants.TOUCH_AREA_THIRD, height * ReadConstants.TOUCH_AREA_TWO_THIRDS)
        mcRect.set(width * ReadConstants.TOUCH_AREA_THIRD, height * ReadConstants.TOUCH_AREA_THIRD, width * ReadConstants.TOUCH_AREA_TWO_THIRDS, height * ReadConstants.TOUCH_AREA_TWO_THIRDS)
        mrRect.set(width * ReadConstants.TOUCH_AREA_TWO_THIRDS, height * ReadConstants.TOUCH_AREA_THIRD, width.toFloat() - pageTouchClick, height * ReadConstants.TOUCH_AREA_TWO_THIRDS)
        blRect.set(0f + pageTouchClick, height * ReadConstants.TOUCH_AREA_TWO_THIRDS, width * ReadConstants.TOUCH_AREA_THIRD, height.toFloat())
        bcRect.set(width * ReadConstants.TOUCH_AREA_THIRD, height * ReadConstants.TOUCH_AREA_TWO_THIRDS, width * ReadConstants.TOUCH_AREA_TWO_THIRDS, height.toFloat())
        brRect.set(width * ReadConstants.TOUCH_AREA_TWO_THIRDS, height * ReadConstants.TOUCH_AREA_TWO_THIRDS, width.toFloat() - pageTouchClick, height.toFloat())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setRect9x()
        prevPage.x = -w.toFloat()
        pageDelegate?.setViewSize(w, h)
        // 更新章节排版所需的布局参数，确保视图尺寸变化时章节内容能正确排版
        ChapterProvider.upViewSize(w, h)
        if (w > 0 && h > 0) {
            upBg()
            callBack.upSystemUiVisibility()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        pageDelegate?.onDraw(canvas)
        autoPager.onDraw(canvas)
        // 放大镜是自绘的（气泡里画的是当前正文），内容滚动时跟着重画，保持和页面同一帧
        if (magnifierVisible) magnifierOverlay?.invalidate()
    }

    override fun computeScroll() {
        pageDelegate?.computeScroll()
        autoPager.computeOffset()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true

    /**
     * 触摸事件处理
     *
     * 处理流程：
     * 1. ACTION_DOWN: 记录起始点，延迟执行长按检测
     * 2. ACTION_MOVE: 如果移动距离超过阈值，取消长按检测；如果已选择文本，则更新选择范围
     * 3. ACTION_UP: 如果未移动且未长按，执行单击操作；如果已选择文本，显示操作菜单
     * 4. ACTION_CANCEL: 处理取消事件
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Android 11+ 处理系统手势区域
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = this.rootWindowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.mandatorySystemGestures(),
            )
            val height = activity?.windowManager?.currentWindowMetrics?.bounds?.height()
            if (height != null) {
                if (event.y > height.minus(insets.bottom) &&
                    event.action != MotionEvent.ACTION_UP &&
                    event.action != MotionEvent.ACTION_CANCEL
                ) {
                    return true
                }
            }
        }

        // 在多点触控时，事件不走ACTION_DOWN分支而产生的特殊事件处理
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            pageDelegate?.onTouch(event)
        }
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                callBack.screenOffTimerStart()
                // 如果已有文本被选中，取消选择
                if (isTextSelected) {
                    curPage.cancelSelect()
                    isTextSelected = false
                    pressOnTextSelected = true
                } else {
                    pressOnTextSelected = false
                }
                longPressed = false
                // 延迟执行长按检测（600ms后执行）
                postDelayed(longPressRunnable, longPressTimeout)
                pressDown = true
                isMove = false
                pageDelegate?.onTouch(event)
                pageDelegate?.onDown()
                setStartPoint(event.x, event.y, false)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pressDown) return true
                val absX = abs(startX - event.x)
                val absY = abs(startY - event.y)
                // 判断是否移动（超过触摸阈值）
                if (!isMove) {
                    isMove = absX > slopSquare || absY > slopSquare
                }
                if (isMove) {
                    // 移动时取消长按检测
                    longPressed = false
                    removeCallbacks(longPressRunnable)
                    if (isTextSelected) {
                        // 如果已选择文本，更新选择范围（放大镜在 selectText 内按端点行定位）
                        selectText(event.x, event.y)
                    } else {
                        // 否则执行翻页动画
                        pageDelegate?.onTouch(event)
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                dismissSelectionMagnifier()
                // 松手时取消排队中的跨页翻页，避免手指已经抬起还继续翻
                curPage.cancelSelectAutoPage()
                callBack.screenOffTimerStart()
                removeCallbacks(longPressRunnable)
                if (!pressDown) return true
                pressDown = false
                // 如果没有移动且没有长按，执行单击操作
                if (!pageDelegate!!.isMoved && !isMove) {
                    if (!longPressed && !pressOnTextSelected) {
                        if (!curPage.onClick(startX, startY)) {
                            onSingleTapUp()
                        }
                        return true
                    }
                }
                // 如果已选择文本，显示操作菜单
                if (isTextSelected) {
                    callBack.showTextActionMenu()
                } else if (pageDelegate!!.isMoved) {
                    pageDelegate?.onTouch(event)
                }
                pressOnTextSelected = false
            }

            MotionEvent.ACTION_CANCEL -> {
                dismissSelectionMagnifier()
                curPage.cancelSelectAutoPage()
                removeCallbacks(longPressRunnable)
                if (!pressDown) return true
                pressDown = false
                // 取消时如果已选择文本，显示操作菜单
                if (isTextSelected) {
                    callBack.showTextActionMenu()
                } else if (pageDelegate!!.isMoved) {
                    pageDelegate?.onTouch(event)
                }
                pressOnTextSelected = false
                autoPager.resume()
            }
        }
        return true
    }

    fun cancelSelect(clearSearchResult: Boolean = false) {
        if (isTextSelected) {
            dismissSelectionMagnifier()
            curPage.cancelSelect(clearSearchResult)
            isTextSelected = false
        }
    }

    /**
     * 同步所有页面视图的顶部系统栏占位与刘海屏避让。
     *
     * @param isInMultiWindow 显式指定多窗口状态；为 null 时从宿主 Activity 读取
     */
    fun upStatusBar(isInMultiWindow: Boolean? = null) {
        curPage.upStatusBar(isInMultiWindow)
        prevPage.upStatusBar(isInMultiWindow)
        nextPage.upStatusBar(isInMultiWindow)
    }

    /**
     * 保存开始位置
     */
    fun setStartPoint(x: Float, y: Float, invalidate: Boolean = true) {
        startX = x
        startY = y
        lastX = x
        lastY = y
        touchX = x
        touchY = y

        if (invalidate) {
            invalidate()
        }
    }

    /**
     * 保存当前位置
     */
    fun setTouchPoint(x: Float, y: Float, invalidate: Boolean = true) {
        lastX = touchX
        lastY = touchY
        touchX = x
        touchY = y
        if (invalidate) {
            invalidate()
        }
        pageDelegate?.onScroll()
        val offset = touchY - lastY
        touchY -= offset - offset.toInt()
    }

    /**
     * 长按选择文本
     *
     * 功能说明：
     * 1. 调用PageView的longPress方法获取触摸位置的文本
     * 2. 使用BreakIterator智能选择完整的词/句子（而不是单个字符）
     * 3. 设置选择起始和结束位置
     *
     * 实现细节：
     * - 向上查找段落开始位置
     * - 向下查找段落结束位置
     * - 使用BreakIterator按词边界确定选择范围
     */
    private fun onLongPress() {
        kotlin.runCatching {
            curPage.longPress(startX, startY) { textPos: TextPos ->
                isTextSelected = true
                pressOnTextSelected = true
                initialTextPos.upData(textPos)
                val startPos = textPos.copy()
                val endPos = textPos.copy()
                val page = curPage.relativePage(textPos.relativePagePos)
                val stringBuilder = StringBuilder()
                var cIndex = textPos.columnIndex
                var lineStart = textPos.lineIndex
                var lineEnd = textPos.lineIndex

                // 向上查找段落开始
                for (index in textPos.lineIndex - 1 downTo 0) {
                    val textLine = page.getLine(index)
                    if (textLine.isParagraphEnd) {
                        break
                    } else {
                        stringBuilder.insert(0, textLine.text)
                        lineStart -= 1
                        cIndex += textLine.charSize
                    }
                }

                // 向下查找段落结束
                for (index in textPos.lineIndex until page.lineSize) {
                    val textLine = page.getLine(index)
                    stringBuilder.append(textLine.text)
                    lineEnd += 1
                    if (textLine.isParagraphEnd) {
                        break
                    }
                }

                // 使用BreakIterator按词边界确定选择范围
                var start: Int
                var end: Int
                boundary.setText(stringBuilder.toString())
                start = boundary.first()
                end = boundary.next()
                while (end != BreakIterator.DONE) {
                    if (cIndex in start until end) {
                        break
                    }
                    start = end
                    end = boundary.next()
                }

                // 根据词边界位置计算实际的行和列索引
                kotlin.run {
                    var ci = 0
                    for (index in lineStart..lineEnd) {
                        val textLine = page.getLine(index)
                        for (j in textLine.columns.indices) {
                            if (ci == start) {
                                startPos.lineIndex = index
                                startPos.columnIndex = j
                            } else if (ci == end - 1) {
                                endPos.lineIndex = index
                                endPos.columnIndex = j
                                return@run
                            }
                            val column = textLine.getColumn(j)
                            if (column is TextBaseColumn) {
                                ci += column.charData.length
                            } else {
                                ci++
                            }
                        }
                    }
                }

                // 设置选择起始和结束位置
                curPage.selectStartMoveIndex(startPos)
                curPage.selectEndMoveIndex(endPos)
                // 放大镜按选择端点取景（选区边界 + 所在行中线），不按手指落点
                val anchor = curPage.getSelectEndpointAnchor(startPos, true)
                showSelectionMagnifier(anchor.x, anchor.y)
            }
        }
    }

    /**
     * 显示选区放大镜
     * 在文本选择过程中跟随手指/选择手柄位置显示放大镜，方便用户查看选区位置
     *
     * @param anchorX 取景锚点 x（选择端点的选区边界）
     * @param anchorY 取景锚点 y（选择端点所在行的中线）
     */
    fun showSelectionMagnifier(anchorX: Float, anchorY: Float) {
        magnifierAnchorX = anchorX.coerceIn(0f, width.toFloat())
        magnifierAnchorY = anchorY.coerceIn(0f, height.toFloat())
        val overlay = magnifierOverlay ?: return
        if (!magnifierVisible) {
            magnifierVisible = true
            overlay.visibility = View.VISIBLE
        }
        overlay.invalidate()
    }

    /**
     * 隐藏选区放大镜
     */
    fun dismissSelectionMagnifier() {
        if (!magnifierVisible) return
        magnifierVisible = false
        magnifierOverlay?.visibility = View.GONE
    }

    /**
     * 画选区放大镜（由 [SelectionMagnifierView] 调用）
     *
     * 圆形气泡，整体浮在端点所在行的上方（手指在行上、气泡在行上方，不会挡住），
     * 上方放不下时才放到该行下方。气泡里直接画当前页正文，和屏幕同一帧同一份选中状态。
     */
    fun drawSelectionMagnifier(canvas: Canvas) {
        if (!magnifierVisible || !isTextSelected) return
        val page = curPage
        val lineHeight = page.textPage.lines.firstOrNull()?.height ?: 0f
        if (lineHeight <= 0f) return
        val diameter = min(width * magnifierSizeRatio, height * 0.26f)
        if (diameter <= 0f) return
        val gap = lineHeight * magnifierGapRatio
        val radius = diameter / 2f
        val centerX = (magnifierAnchorX - radius).coerceIn(0f, max(0f, width - diameter)) + radius
        val lineTop = magnifierAnchorY - lineHeight / 2f
        val lineBottom = magnifierAnchorY + lineHeight / 2f
        val topIfAbove = lineTop - gap - diameter
        val above = topIfAbove >= 0f
        val top = if (above) {
            topIfAbove
        } else {
            (lineBottom + gap).coerceIn(0f, max(0f, height - diameter))
        }
        magnifierRect.set(
            centerX - radius,
            top,
            centerX + radius,
            top + diameter,
        )
        magnifierPath.reset()
        magnifierPath.addCircle(centerX, top + radius, radius, Path.Direction.CW)
        // 锚点映射到圆心偏下（气泡在行上方）/偏上（气泡在行下方），文字朝远离手指的方向铺开
        val anchorInsideY = top + radius + if (above) {
            radius * magnifierAnchorInsideRatio
        } else {
            -radius * magnifierAnchorInsideRatio
        }
        canvas.withClip(magnifierPath) {
            magnifierBgPaint.color = ReadBookConfig.bgMeanColor
            drawCircle(centerX, top + radius, radius, magnifierBgPaint)
            withTranslation(centerX, anchorInsideY) {
                scale(magnifierZoom, magnifierZoom)
                translate(-magnifierAnchorX, -magnifierAnchorY)
                page.drawContentText(this)
            }
        }
        magnifierBorderPaint.color = ReadBookConfig.textColor
        magnifierBorderPaint.alpha = 0x40
        canvas.drawPath(magnifierPath, magnifierBorderPaint)
    }

    /**
     * 单击
     */
    private fun onSingleTapUp() {
        when {
            isTextSelected -> Unit
            mcRect.contains(startX, startY) -> if (!isAbortAnim) {
                click(AppConfig.clickActionMC)
            }

            bcRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBC)
            }

            blRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBL)
            }

            brRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBR)
            }

            mlRect.contains(startX, startY) -> {
                click(AppConfig.clickActionML)
            }

            mrRect.contains(startX, startY) -> {
                click(AppConfig.clickActionMR)
            }

            tlRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTL)
            }

            tcRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTC)
            }

            trRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTR)
            }
        }
    }

    /**
     * 点击
     */
    private fun click(action: Int) {
        when (action) {
            0 -> {
                pageDelegate?.dismissSnackBar()
                if (!AppConfig.readAloudFloatingUi &&
                    BaseReadAloudService.isActiveBook(ReadBook.book?.bookUrl)
                ) {
                    callBack.showReadAloudDialog()
                } else {
                    callBack.showActionMenu()
                }
            }

            1 -> pageDelegate?.nextPageByAnim(defaultAnimationSpeed)
            2 -> pageDelegate?.prevPageByAnim(defaultAnimationSpeed)
            3 -> ReadBook.moveToNextChapter(true)
            4 -> ReadBook.moveToPrevChapter(upContent = true, toLast = false)
            5 -> ReadAloud.prevParagraph(context)
            6 -> ReadAloud.nextParagraph(context)
            7 -> callBack.addBookmark()
            8 -> activity?.showDialogFragment(ContentEditDialog())
            9 -> callBack.changeReplaceRuleState()
            10 -> callBack.openChapterList()
            11 -> callBack.openSearchActivity(null)
            12 -> ReadBook.syncProgress(
                { progress -> callBack.sureNewProgress(progress) },
                { context.longToastOnUi(context.getString(R.string.upload_book_success)) },
                { context.longToastOnUi(context.getString(R.string.sync_book_progress_success)) },
            )

            13 -> {
                if (BaseReadAloudService.isPlay()) {
                    ReadAloud.pause(context)
                } else {
                    ReadAloud.resume(context)
                }
            }
        }
    }

    /**
     * 选择文本
     * 根据触摸位置更新文本选择范围，手指顶到内容区上下边缘时会自动翻页继续选择
     *
     * @param x 触摸点X坐标
     * @param y 触摸点Y坐标
     */
    private fun selectText(x: Float, y: Float) {
        var dragStartPoint = false
        curPage.selectText(x, y) { textPos ->
            val compare = initialTextPos.compare(textPos)
            dragStartPoint = compare > 0
            when {
                compare > 0 -> {
                    // 新位置在初始位置之前，更新起始位置
                    curPage.selectStartMoveIndex(textPos)
                    curPage.selectEndMoveIndex(
                        initialTextPos.relativePagePos,
                        initialTextPos.lineIndex,
                        initialTextPos.columnIndex - 1,
                    )
                }

                else -> {
                    // 新位置在初始位置之后，更新结束位置
                    curPage.selectStartMoveIndex(initialTextPos)
                    curPage.selectEndMoveIndex(textPos)
                }
            }
            // 放大镜按端点锚点取景（手指落在行间空隙时端点会吸附到相邻行/列），与高亮位置严格一致
            val anchor = curPage.getSelectEndpointAnchor(textPos, dragStartPoint)
            showSelectionMagnifier(anchor.x, anchor.y)
        }
        curPage.checkSelectAutoPage(x, y, dragStartPoint)
    }

    /**
     * 页窗口位移（跨页选择翻页）后同步选择锚点，避免锚点错位
     */
    fun shiftSelectAnchor(offset: Int) {
        initialTextPos.relativePagePos += offset
    }

    /**
     * 销毁事件
     */
    fun onDestroy() {
        dismissSelectionMagnifier()
        pageDelegate?.onDestroy()
        curPage.cancelSelect()
        invalidateTextPage()
    }

    /**
     * 翻页动画完成后事件
     * @param direction 翻页方向
     */
    fun fillPage(direction: PageDirection): Boolean {
        val moved = when (direction) {
            PageDirection.PREV -> {
                pageFactory.moveToPrev(true)
            }

            PageDirection.NEXT -> {
                pageFactory.moveToNext(true)
            }

            else -> false
        }
        // 跨页选择时页窗口位移（含翻页动画结束后的位移），选区两端跟着平移，锚点仍指向原文字
        if (moved && isTextSelected) {
            curPage.shiftSelectByPageTurn(direction)
        }
        return moved
    }

    /**
     * 更新翻页动画
     */
    fun upPageAnim(upRecorder: Boolean = false) {
        isScroll = ReadBook.pageAnim() == 3
        ChapterProvider.upLayout()
        when (ReadBook.pageAnim()) {
            PageAnim.coverPageAnim -> if (pageDelegate !is CoverPageDelegate) {
                pageDelegate = CoverPageDelegate(this)
            }

            PageAnim.slidePageAnim -> if (pageDelegate !is SlidePageDelegate) {
                pageDelegate = SlidePageDelegate(this)
            }

            PageAnim.simulationPageAnim -> if (pageDelegate !is SimulationPageDelegate) {
                pageDelegate = SimulationPageDelegate(this)
            }

            PageAnim.scrollPageAnim -> if (pageDelegate !is ScrollPageDelegate) {
                pageDelegate = ScrollPageDelegate(this)
            }

            else -> if (pageDelegate !is NoAnimPageDelegate) {
                pageDelegate = NoAnimPageDelegate(this)
            }
        }
        (pageDelegate as? ScrollPageDelegate)?.noAnim = AppConfig.noAnimScrollPage
        if (upRecorder) {
            (pageDelegate as? HorizontalPageDelegate)?.upRecorder()
            autoPager.upRecorder()
        }
        pageDelegate?.setViewSize(width, height)
        if (isScroll) {
            curPage.setAutoPager(autoPager)
        } else {
            curPage.setAutoPager(null)
        }
        curPage.setIsScroll(isScroll)
    }

    /**
     * 更新阅读内容
     * @param relativePosition 相对位置 -1 上一页 0 当前页 1 下一页
     * @param resetPageOffset 滚动阅读是是否重置位置
     */
    override fun upContent(relativePosition: Int, resetPageOffset: Boolean) {
        post {
            curPage.setContentDescription(pageFactory.curPage.text)
        }
        if (isScroll && !isAutoPage) {
            if (relativePosition == 0) {
                curPage.setContent(pageFactory.curPage, resetPageOffset)
            } else {
                curPage.invalidateContentView()
            }
        } else {
            when (relativePosition) {
                -1 -> prevPage.setContent(pageFactory.prevPage)
                1 -> nextPage.setContent(pageFactory.nextPage)
                else -> {
                    curPage.setContent(pageFactory.curPage, resetPageOffset)
                    nextPage.setContent(pageFactory.nextPage)
                    prevPage.setContent(pageFactory.prevPage)
                }
            }
        }
        callBack.screenOffTimerStart()
    }

    private fun upProgress() {
        curPage.setProgress(pageFactory.curPage)
    }

    /**
     * 更新滑动距离
     */
    fun upPageSlopSquare() {
        val pageTouchSlop = AppConfig.pageTouchSlop
        this.pageSlopSquare = if (pageTouchSlop == 0) slopSquare else pageTouchSlop
        pageSlopSquare2 = this.pageSlopSquare * this.pageSlopSquare
    }

    /**
     * 更新边缘点击阈值
     */
    fun upPageTouchClick() {
        this.pageTouchClick = AppConfig.pageTouchClick
        setRect9x()
    }

    /**
     * 更新样式
     */
    fun upStyle() {
        ChapterProvider.upStyle()
        curPage.upStyle()
        prevPage.upStyle()
        nextPage.upStyle()
        if (ReadBookConfig.isNineBgImg) {
            upBg()
        }
    }

    /**
     * 更新背景
     */
    fun upBg() {
        ReadBookConfig.upBg(width, height)
        curPage.upBg()
        prevPage.upBg()
        nextPage.upBg()
    }

    /**
     * 更新背景透明度
     */
    fun upBgAlpha() {
        curPage.upBgAlpha()
        prevPage.upBgAlpha()
        nextPage.upBgAlpha()
    }

    /**
     * 更新时间信息
     */
    fun upTime() {
        curPage.upTime()
        prevPage.upTime()
        nextPage.upTime()
    }

    /**
     * 更新电量信息
     */
    fun upBattery(battery: Int) {
        curPage.upBattery(battery)
        prevPage.upBattery(battery)
        nextPage.upBattery(battery)
    }

    /**
     * 从选择位置开始朗读
     */
    suspend fun aloudStartSelect() {
        val selectStartPos = curPage.selectStartPos
        var pagePos = selectStartPos.relativePagePos
        val line = selectStartPos.lineIndex
        val column = selectStartPos.columnIndex
        while (pagePos > 0) {
            if (!ReadBook.moveToNextPage()) {
                ReadBook.moveToNextChapterAwait(false)
            }
            pagePos--
        }
        val startPos = curPage.textPage.getPosByLineColumn(line, column)
        ReadBook.readAloud(startPos = startPos)
    }

    /**
     * @return 选择的文本
     */
    fun getSelectText(): String = curPage.selectedText

    fun getCurVisiblePage(): TextPage = curPage.getCurVisiblePage()

    fun getReadAloudPos(): Pair<Int, TextLine>? = curPage.getReadAloudPos()

    fun invalidateTextPage() {
        if (!AppConfig.optimizeRender) {
            return
        }
        pageFactory.run {
            prevPage.invalidateAll()
            curPage.invalidateAll()
            nextPage.invalidateAll()
            nextPlusPage.invalidateAll()
        }
    }

    fun onScrollAnimStart() {
        autoPager.pause()
    }

    fun onScrollAnimStop() {
        autoPager.resume()
    }

    fun onPageChange() {
        autoPager.reset()
        submitRenderTask()
    }

    fun submitRenderTask() {
        if (!AppConfig.optimizeRender) {
            return
        }
        curPage.submitRenderTask()
    }

    fun isLongScreenShot(): Boolean = curPage.isLongScreenShot()

    override fun onLayoutPageCompleted(index: Int, page: TextPage) {
        upProgressThrottle.invoke()
    }

    override val currentChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(0) else null
        }

    override val nextChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(1) else null
        }

    override val prevChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(-1) else null
        }

    override fun hasNextChapter(): Boolean = ReadBook.durChapterIndex < ReadBook.simulatedChapterSize - 1

    override fun hasPrevChapter(): Boolean = ReadBook.durChapterIndex > 0

    interface CallBack {
        val isInitFinish: Boolean
        fun showActionMenu()
        fun showReadAloudDialog()
        fun screenOffTimerStart()
        fun showTextActionMenu()
        fun autoPageStop()
        fun openChapterList()
        fun addBookmark()
        fun changeReplaceRuleState()
        fun openSearchActivity(searchWord: String?)
        fun upSystemUiVisibility()
        fun sureNewProgress(progress: BookProgress)
    }
}
