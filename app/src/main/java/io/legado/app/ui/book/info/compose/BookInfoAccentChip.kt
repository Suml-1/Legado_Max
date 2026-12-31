package io.legado.app.ui.book.info.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.lib.theme.accentColor
import io.legado.app.utils.ColorUtils

/**
 * View 体系 TextView 默认 includeFontPadding = true，Compose 默认 false；
 * 需要与 TextView 字号行高对齐的文本统一挂这个样式
 */
internal val BookInfoViewTextStyle = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = true),
)

/**
 * AccentBgTextView 的 Compose 对应物：强调色圆角底 + 按压变深（darken）。
 *
 * 原控件的按压反馈就是背景色变化（Selector pressed bg），没有 ripple，
 * 因此 indication = null 避免双重反馈；颜色切换走 150ms 微交互档。
 *
 * @param text 按钮文案
 * @param textSize 字号；信息行小按钮 13sp、底部阅读按钮 15sp、标签条 12sp
 * @param cornerRadius 圆角；底部阅读按钮与原版一样为 0
 * @param horizontalPadding 水平内边距；信息行按钮 5dp、标签条 3dp
 * @param onClick 点击回调，null 表示不可点
 */
@Composable
internal fun BookInfoAccentChip(
    text: String,
    modifier: Modifier = Modifier,
    textSize: TextUnit = 13.sp,
    cornerRadius: Dp = 2.dp,
    horizontalPadding: Dp = 5.dp,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val accent = context.accentColor
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val background by animateColorAsState(
        targetValue = if (pressed) Color(ColorUtils.darkenColor(accent)) else Color(accent),
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "accentChipBackground",
    )
    Box(
        modifier = modifier
            .background(background, RoundedCornerShape(cornerRadius))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = onClick != null,
            ) {
                onClick?.invoke()
            }
            .padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = textSize,
            color = if (ColorUtils.isColorLight(accent)) Color.Black else Color.White,
            style = BookInfoViewTextStyle,
        )
    }
}
