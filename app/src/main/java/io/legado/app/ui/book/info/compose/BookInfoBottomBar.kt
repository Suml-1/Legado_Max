package io.legado.app.ui.book.info.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.utils.ColorUtils

/**
 * 底部操作栏（原 1px 分隔线 + fl_action）：书架按钮（weight 1）+ 阅读按钮（weight 1），
 * 按钮高 50dp、字号 15sp，背景 @color/bottomBackground，底部随导航栏 inset 内缩
 * （对应原 applyNavigationBarPadding(withInitialPadding = true)）。
 */
@Composable
fun BookInfoBottomBar(
    state: BookInfoUiState,
    actions: BookInfoActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val barBackground = context.bottomBackground
    Column(modifier = modifier.fillMaxWidth()) {
        // 原布局 1px 分隔线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(LocalDensity.current) { 1.toDp() })
                .background(colorResource(R.color.bg_divider_line)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(barBackground))
                .navigationBarsPadding(),
        ) {
            // tv_shelf：selectableItemBackground 背景（ripple）
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clickable(onClick = actions.onShelfClick),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(state.shelfTextRes),
                    fontSize = 15.sp,
                    color = Color(
                        context.getPrimaryTextColor(ColorUtils.isColorLight(barBackground)),
                    ),
                )
            }
            // tv_read：AccentBgTextView（无圆角、满高）
            BookInfoAccentChip(
                text = stringResource(R.string.reading),
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                textSize = 15.sp,
                cornerRadius = 0.dp,
                onClick = actions.onReadClick,
            )
        }
    }
}
