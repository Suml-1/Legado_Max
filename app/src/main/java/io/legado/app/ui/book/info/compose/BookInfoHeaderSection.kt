package io.legado.app.ui.book.info.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.cardview.widget.CardView
import android.widget.FrameLayout
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.dpToPx

// 头部区尺寸，与原布局 activity_book_info.xml 的 RelativeLayout 保持同源
internal val BookInfoHeaderTopMargin: Dp = 8.dp
internal val BookInfoArcTopMargin: Dp = 90.dp
internal val BookInfoArcHeight: Dp = 78.dp
internal val BookInfoArcCurveHeight: Dp = 36.dp
internal val BookInfoHeaderTotalHeight: Dp =
    BookInfoHeaderTopMargin + BookInfoArcTopMargin + BookInfoArcHeight
internal val BookInfoCoverTopMargin: Dp = 3.dp
internal val BookInfoCoverWidth: Dp = 110.dp

/**
 * 头部封面区：透明底（露出模糊封面底图）+ 弧形背景 + 居中封面卡片。
 *
 * 弧形与原 ArcView（directionTop、arcHeight 36dp）同曲线：矩形 + quadTo 上弧；
 * 封面经 AndroidView 复用 CoverImageView（图集/HTML 模板/网络图/竖排文字兜底与
 * 墨水屏滤镜都在该控件内），卡片复用 CardView 保持圆角与阴影一致。
 * 头部不在详情页模板定制范围内（封面尺寸固定），内部使用默认竖屏规格。
 */
@Composable
fun BookInfoHeaderSection(
    book: Book?,
    coverVersion: Int,
    onCoverClick: () -> Unit,
    onCoverLongClick: () -> Unit,
    onCoverLoadFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = BookInfoHeaderTopMargin)
            .height(BookInfoArcTopMargin + BookInfoArcHeight),
    ) {
        val backgroundColor = MaterialTheme.colorScheme.background
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = BookInfoArcTopMargin)
                .fillMaxWidth()
                .height(BookInfoArcHeight)
                .drawBehind {
                    val curve = BookInfoArcCurveHeight.toPx()
                    drawRect(
                        color = backgroundColor,
                        topLeft = Offset(0f, curve),
                        size = Size(size.width, size.height - curve),
                    )
                    val path = Path().apply {
                        moveTo(0f, curve)
                        quadraticBezierTo(size.width / 2f, 0f, size.width, curve)
                    }
                    drawPath(path, backgroundColor)
                },
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                // 原 CardView layout_margin="3dp" 为四边边距
                .padding(BookInfoCoverTopMargin),
        ) {
            BookInfoCoverCard(
                spec = defaultPortraitSpec(),
                book = book,
                coverVersion = coverVersion,
                onCoverClick = onCoverClick,
                onCoverLongClick = onCoverLongClick,
                onCoverLoadFinish = onCoverLoadFinish,
            )
        }
    }
}

@Composable
internal fun BookInfoCoverCard(
    spec: BookInfoLayoutSpec,
    book: Book?,
    coverVersion: Int,
    onCoverClick: () -> Unit,
    onCoverLongClick: () -> Unit,
    onCoverLoadFinish: () -> Unit,
) {
    val context = LocalContext.current
    val hasShadow = AppConfig.bookCoverShadow
    // 原 Activity：卡片底色 = backgroundColor；bookCoverShadow 关闭时无阴影且底色透明
    val cardBackground = if (hasShadow) Color(context.backgroundColor) else Color.Transparent
    val coverWidthPx = with(LocalDensity.current) { spec.coverWidth.roundToPx() }
    var coverView by remember { mutableStateOf<CoverImageView?>(null) }
    AndroidView(
        modifier = Modifier.width(spec.coverWidth),
        factory = { ctx ->
            CardView(ctx).apply {
                radius = 5.dpToPx().toFloat()
                cardElevation = if (hasShadow) 8.dpToPx().toFloat() else 0f
                setCardBackgroundColor(cardBackground.toArgb())
                val cover = CoverImageView(ctx).apply {
                    contentDescription = ctx.getString(R.string.img_cover)
                    // CoverImageView.setLayoutParams 会把 height 换算为 width * 4/3
                    layoutParams = FrameLayout.LayoutParams(
                        coverWidthPx,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    )
                    setOnClickListener { onCoverClick() }
                    setOnLongClickListener {
                        onCoverLongClick()
                        true
                    }
                }
                addView(cover)
                coverView = cover
            }
        },
    )
    LaunchedEffect(book, coverVersion) {
        book?.let {
            coverView?.load(it, false) {
                onCoverLoadFinish()
            }
        }
    }
}
