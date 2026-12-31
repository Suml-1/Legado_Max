package io.legado.app.ui.book.info.compose

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.help.config.DetailPageTemplate

/**
 * 详情页横竖屏两套布局的尺寸规格，与 activity_book_info.xml（竖屏）/
 * layout-land/activity_book_info.xml（横屏）保持同源。
 *
 * 竖屏：弧形头部 + 单列滚动（信息行 18sp 图标 / 13sp 文本）。
 * 横屏：左栏（封面 165dp + 信息行 20sp 图标 / 14sp 文本，行内顶对齐）+
 * 竖分隔线 + 右栏（简介独立滚动 + 底部操作栏），无下拉刷新、无弧形、无作者其他作品。
 *
 * 默认字号（竖屏 18/13、横屏 20/14）来自布局基线；模板提供的是竖屏基线参数
 * （[DetailPageTemplate.nameFontSize]/[DetailPageTemplate.infoFontSize]），
 * 横屏按基线比例换算，保证默认模板下横竖屏外观与模板化之前逐像素一致。
 */
internal class BookInfoLayoutSpec(
    val nameTextSize: TextUnit,
    val nameBottomPadding: Dp,
    val kindsBottomPadding: Dp,
    val coverWidth: Dp,
    val coverBottomPadding: Dp,
    val iconSize: TextUnit,
    val iconEndPadding: TextUnit,
    val rowTextSize: TextUnit,
    val rowVerticalPadding: Dp,
    val rowCenterAligned: Boolean,
    val rowTextStartPadding: Dp,
    val chipHorizontalPadding: Dp,
    val isPortrait: Boolean,
)

/** 原竖屏布局基线：书名 18sp、信息行 13sp、信息行图标 18sp（图标字号独立于信息行文本） */
private const val PORTRAIT_NAME_BASELINE = 18f
private const val PORTRAIT_INFO_BASELINE = 13f
private const val PORTRAIT_ICON_BASELINE = 18f

/** 原横屏布局基线：书名 20sp、信息行 14sp、信息行图标 20sp（相对竖屏基线的比例用于换算模板字号） */
private const val LANDSCAPE_NAME_BASELINE = 20f
private const val LANDSCAPE_INFO_BASELINE = 14f
private const val LANDSCAPE_ICON_BASELINE = 20f

/**
 * 与原竖屏布局完全一致的默认规格。头部封面区固定使用（封面尺寸不随模板定制），
 * 头部之外的文字规格一律经 [bookInfoPortraitSpec] / [bookInfoLandscapeSpec] 从模板推导。
 */
internal fun defaultPortraitSpec(): BookInfoLayoutSpec = BookInfoLayoutSpec(
    nameTextSize = 18.sp,
    nameBottomPadding = 6.dp,
    kindsBottomPadding = 6.dp,
    coverWidth = 110.dp,
    coverBottomPadding = 0.dp,
    iconSize = 18.sp,
    iconEndPadding = 2.sp,
    rowTextSize = 13.sp,
    rowVerticalPadding = 3.dp,
    rowCenterAligned = true,
    rowTextStartPadding = 0.dp,
    chipHorizontalPadding = 5.dp,
    isPortrait = true,
)

/**
 * 由模板字号推导竖屏布局规格。
 *
 * 与模板字号一起缩放的还有紧贴文本的间距（书名底距、行内垂直边距、图标及图标尾距），
 * 字号变化时行高/间距按同比例缩放保持观感协调；默认模板下比例为 1，外观不变。
 */
internal fun bookInfoPortraitSpec(template: DetailPageTemplate): BookInfoLayoutSpec {
    val infoScale = template.infoFontSize / PORTRAIT_INFO_BASELINE
    val nameScale = template.nameFontSize / PORTRAIT_NAME_BASELINE
    return BookInfoLayoutSpec(
        nameTextSize = template.nameFontSize.sp,
        nameBottomPadding = 6.dp * nameScale,
        kindsBottomPadding = 6.dp * infoScale,
        coverWidth = 110.dp,
        coverBottomPadding = 0.dp,
        iconSize = (PORTRAIT_ICON_BASELINE * infoScale).sp,
        iconEndPadding = 2.sp * infoScale,
        rowTextSize = template.infoFontSize.sp,
        rowVerticalPadding = 3.dp * infoScale,
        rowCenterAligned = true,
        rowTextStartPadding = 0.dp,
        chipHorizontalPadding = 5.dp,
        isPortrait = true,
    )
}

/** 由模板字号推导横屏布局规格（按横屏/竖屏基线比例换算，默认模板下回到 20/14） */
internal fun bookInfoLandscapeSpec(template: DetailPageTemplate): BookInfoLayoutSpec {
    val nameScale = template.nameFontSize * LANDSCAPE_NAME_BASELINE / PORTRAIT_NAME_BASELINE
    val infoScale = template.infoFontSize * LANDSCAPE_INFO_BASELINE / PORTRAIT_INFO_BASELINE
    // 图标字号独立于信息行文本：按各自基线比例从模板 infoFontSize 换算，
    // 默认档（13）时精确回到原布局的 20sp，不随文本的横屏基线换算放大
    val iconScale = template.infoFontSize * LANDSCAPE_ICON_BASELINE / PORTRAIT_INFO_BASELINE
    return BookInfoLayoutSpec(
        nameTextSize = nameScale.sp,
        nameBottomPadding = 12.dp,
        kindsBottomPadding = 12.dp,
        coverWidth = 165.dp,
        coverBottomPadding = 8.dp,
        iconSize = iconScale.sp,
        iconEndPadding = 0.sp,
        rowTextSize = infoScale.sp,
        rowVerticalPadding = 6.dp,
        rowCenterAligned = false,
        rowTextStartPadding = 8.dp,
        chipHorizontalPadding = 6.dp,
        isPortrait = false,
    )
}
