package io.legado.app.data.entities.rule

import android.view.View
import com.google.android.flexbox.FlexboxLayout

data class FlexChildStyle(
    val layout_flexGrow: Float = 0F,
    val layout_flexShrink: Float = 1F,
    val layout_alignSelf: String = "auto",
    val layout_flexBasisPercent: Float = -1F,
    val layout_wrapBefore: Boolean = false,
    /** 自定义的内部水平对齐属性 **/
    val layout_justifySelf: String = "auto",
    /**
     * 一行放几项（对齐 huajideshutiao/legado 新增的 `cols` 参数）。
     *
     * 优先级高于 [layout_flexBasisPercent]：声明后按 `1/cols` 权重装箱，
     * cols=1 为整行、cols=5 为一行五个。为 null 时回退到百分比与默认档。
     */
    val cols: Int? = null,
    /**
     * 占据的行数（对齐 huajideshutiao/legado 的 `rows` 参数，默认 1）。
     *
     * 大于 1 时该项纵向跨多行，后续项会绕开它占用的格子（二维占格，见 ExploreKindLayout）。
     */
    val rows: Int = 1,
) {

    fun alignSelf(): Int {
        return when (layout_alignSelf) {
            "auto" -> -1
            "flex_start" -> 0
            "flex_end" -> 1
            "center" -> 2
            "baseline" -> 3
            "stretch" -> 4
            else -> -1
        }
    }

    fun apply(view: View) {
        val lp = view.layoutParams as FlexboxLayout.LayoutParams
        lp.flexGrow = layout_flexGrow
        lp.flexShrink = layout_flexShrink
        lp.alignSelf = alignSelf()
        lp.flexBasisPercent = layout_flexBasisPercent
        lp.isWrapBefore = layout_wrapBefore
    }

    companion object {
        val defaultStyle = FlexChildStyle()
    }

}
