package io.legado.app.ui.widget

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.lib.theme.uiTypeface
import io.legado.app.utils.dpToPx

/**
 * 编辑页字段快速定位条：胶囊按钮列出当前 Tab 的所有规则字段，
 * 点击平滑滚动 RecyclerView 到字段、手动滚动反向高亮。
 *
 * 交互移植自 LegadoT_master 分支的同名控件；配色遵循本仓库
 * RoundedTagBarView 的既有约定（选中=强调色半透明填充+描边，未选中=次要色文字）。
 */
class FieldNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : HorizontalScrollView(context, attrs) {

    private val group = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        val pad = 4.dpToPx()
        setPadding(pad, pad, pad, pad)
    }
    private var selectedIndex = 0
    private var clickScrolling = false
    private var onItemClick: ((Int) -> Unit)? = null

    init {
        isHorizontalScrollBarEnabled = false
        addView(group, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun setLabels(labels: List<String>) {
        group.removeAllViews()
        labels.forEachIndexed { index, label ->
            group.addView(buildPill(label, index))
        }
        selectedIndex = 0
        applyPillStyles()
        scrollTo(0, 0)
    }

    fun attachToRecyclerView(rv: RecyclerView) {
        // 点击→滚列表:近处(两屏内)平滑保手感;远处直接落位——平滑滚动逐像素刷过
        // 中间字段,途经超长 JS 字段(数万像素)一跳要数秒,锚点导航应当瞬时
        onItemClick = { index ->
            (rv.layoutManager as? LinearLayoutManager)?.let { lm ->
                val targetTop = lm.findViewByPosition(index)?.top
                val near = targetTop != null && rv.height > 0 &&
                        kotlin.math.abs(targetTop) <= rv.height * 2
                if (near) {
                    clickScrolling = true
                    val scroller = object : LinearSmoothScroller(context) {
                        override fun getVerticalSnapPreference() = SNAP_TO_START
                        override fun calculateDtToFit(
                            viewStart: Int, viewEnd: Int, boxStart: Int, boxEnd: Int, snapPreference: Int,
                        ): Int = boxStart - viewStart + 4.dpToPx()
                    }
                    scroller.targetPosition = index
                    lm.startSmoothScroll(scroller)
                } else {
                    // 瞬时落位不产生滚动状态流转,IDLE 回调不会来:布局期的 onScrolled(0,0)
                    // 由 clickScrolling 挡住(保住点击高亮),post 在其后复位
                    clickScrolling = true
                    lm.scrollToPositionWithOffset(index, 4.dpToPx())
                    rv.post { clickScrolling = false }
                }
            }
        }
        // 滚列表→反向高亮
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (clickScrolling) return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val first = lm.findFirstVisibleItemPosition()
                if (first != RecyclerView.NO_POSITION) select(first)
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) clickScrolling = false
            }
        })
    }

    fun select(index: Int) {
        if (index == selectedIndex || index !in 0 until group.childCount) return
        selectedIndex = index
        applyPillStyles()
        group.getChildAt(index)?.let {
            smoothScrollTo((it.left - 16.dpToPx()).coerceAtLeast(0), 0)
        }
    }

    private fun buildPill(label: String, index: Int) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        typeface = context.uiTypeface()
        val h = 12.dpToPx()
        val v = 6.dpToPx()
        setPadding(h, v, h, v)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = 6.dpToPx() }
        setOnClickListener {
            // select() 在 index==selectedIndex 时提前返回（不重复应用样式/滚动自身），
            // 但 onItemClick 必须始终单独触发——否则 setLabels 重置为 0 后首次点击第 0 个
            // pill 会因"已选中"提前退出而不回调，导致 RecyclerView 收不到滚动请求。
            select(index)
            onItemClick?.invoke(index)
        }
    }

    private fun applyPillStyles() {
        val accent = context.accentColor
        for (i in 0 until group.childCount) {
            val pill = group.getChildAt(i) as? TextView ?: continue
            val selected = i == selectedIndex
            pill.setTextColor(if (selected) accent else resolveUnselectedTextColor())
            pill.background = if (selected) {
                buildSelectedBackground(accent)
            } else {
                buildUnselectedBackground()
            }
        }
    }

    /** 选中胶囊：强调色 12% 填充 + 40% 描边，参数与 RoundedTagBarView 一致 */
    private fun buildSelectedBackground(accent: Int): GradientDrawable {
        val cornerRadius =
            resources.getDimensionPixelSize(R.dimen.bookshelf_tag_item_corner_radius_selected).toFloat()
        val strokeWidth = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_item_stroke_width)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setCornerRadius(cornerRadius)
            setColor(ColorUtils.setAlphaComponent(accent, 31))
            setStroke(strokeWidth, ColorUtils.setAlphaComponent(accent, 102))
        }
    }

    /** 未选中：无填充，仅保留无边框水波纹作为点击反馈 */
    private fun buildUnselectedBackground(): android.graphics.drawable.Drawable? {
        val typedValue = TypedValue()
        context.theme.resolveAttribute(
            android.R.attr.selectableItemBackgroundBorderless, typedValue, true
        )
        return context.getDrawable(typedValue.resourceId)
    }

    /**
     * 未选中文字颜色，与首页排行榜 Tab 的 pageSecondaryTextColor 逻辑一致：
     * 深色背景（相对亮度 < 0.18）时将次要文字色向主文字色提亮 32%，否则直接使用次要文字色。
     */
    private fun resolveUnselectedTextColor(): Int {
        val background = context.backgroundColor
        val secondary = context.secondaryTextColor
        return if (ColorUtils.calculateLuminance(background) < 0.18) {
            ColorUtils.blendARGB(secondary, context.primaryTextColor, 0.32f)
        } else {
            secondary
        }
    }
}
