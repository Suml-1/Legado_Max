package io.legado.app.ui.book.info.compose

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 详情页横竖屏两套布局的尺寸规格，与 activity_book_info.xml（竖屏）/
 * layout-land/activity_book_info.xml（横屏）保持同源。
 *
 * 竖屏：弧形头部 + 单列滚动（信息行 18sp 图标 / 13sp 文本）。
 * 横屏：左栏（封面 165dp + 信息行 20sp 图标 / 14sp 文本，行内顶对齐）+
 * 竖分隔线 + 右栏（简介独立滚动 + 底部操作栏），无下拉刷新、无弧形、无作者其他作品。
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

internal val BookInfoPortraitSpec = BookInfoLayoutSpec(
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

internal val BookInfoLandscapeSpec = BookInfoLayoutSpec(
    nameTextSize = 20.sp,
    nameBottomPadding = 12.dp,
    kindsBottomPadding = 12.dp,
    coverWidth = 165.dp,
    coverBottomPadding = 8.dp,
    iconSize = 20.sp,
    iconEndPadding = 0.sp,
    rowTextSize = 14.sp,
    rowVerticalPadding = 6.dp,
    rowCenterAligned = false,
    rowTextStartPadding = 8.dp,
    chipHorizontalPadding = 6.dp,
    isPortrait = false,
)
