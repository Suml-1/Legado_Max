package io.legado.app.ui.widget.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.ui.theme.AppAnimationSpecs
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.pageCardContainerColor

/**
 * 全局统一搜索框：填充式背景、搜索图标、单行输入和清除按钮。
 *
 * 页面级搜索通过 [visible] + [animateVisibility] 统一使用标准 300ms 展开/收起；
 * 弹窗或面板中的常驻搜索框保持默认值即可。外部间距由调用方传入 [modifier]，
 * 这样同一套视觉可以适配整页、横向工具栏和弹窗内容。
 *
 * @param modifier 外部布局修饰符，通常负责外边距或 Row 中的权重。
 * @param query 当前搜索文本。
 * @param onQueryChange 用户输入变化回调。
 * @param hint 搜索框占位提示，调用方应传入已资源化文案。
 * @param visible 搜索框是否显示。
 * @param animateVisibility 是否启用统一的展开/收起动效。
 * @param showClearButton 是否在有内容时显示清除按钮。
 * @param onClear 清除回调；传 null 时不渲染清除按钮。
 * @param onSearch 键盘回车（ImeAction.Search）提交回调；传 null 时回车不做额外动作。
 */
@Composable
fun AppSearchBar(
    modifier: Modifier = Modifier,
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    visible: Boolean = true,
    animateVisibility: Boolean = false,
    showClearButton: Boolean = true,
    onClear: (() -> Unit)? = { onQueryChange("") },
    onSearch: (() -> Unit)? = null,
) {
    val searchBarContent: @Composable () -> Unit = {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(AppDimens.searchBarHeight)
                .clip(composeActionShape())
                .background(pageCardContainerColor()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = AppDimens.searchBarContentHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    modifier = Modifier.size(AppDimens.searchBarIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(AppDimens.searchBarContentSpacing))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                    )
                }
                if (showClearButton && query.isNotEmpty() && onClear != null) {
                    Spacer(modifier = Modifier.width(AppDimens.searchBarContentSpacing))
                    IconButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = stringResource(R.string.clear),
                            modifier = Modifier.size(AppDimens.searchBarIconSize),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (animateVisibility) {
        AnimatedVisibility(
            visible = visible,
            enter = searchBarEnterTransition(),
            exit = searchBarExitTransition(),
        ) {
            searchBarContent()
        }
    } else if (visible) {
        searchBarContent()
    }
}

private fun searchBarEnterTransition(): EnterTransition {
    val spec = tween<IntSize>(
        durationMillis = AppAnimationSpecs.StandardDurationMillis,
        easing = AppAnimationSpecs.StandardEasing,
    )
    val fadeSpec = tween<Float>(
        durationMillis = AppAnimationSpecs.StandardDurationMillis,
        easing = FastOutSlowInEasing,
    )
    return expandVertically(animationSpec = spec) + fadeIn(animationSpec = fadeSpec)
}

private fun searchBarExitTransition(): ExitTransition {
    val spec = tween<IntSize>(
        durationMillis = AppAnimationSpecs.StandardDurationMillis,
        easing = AppAnimationSpecs.StandardEasing,
    )
    val fadeSpec = tween<Float>(
        durationMillis = AppAnimationSpecs.StandardDurationMillis,
        easing = FastOutSlowInEasing,
    )
    return shrinkVertically(animationSpec = spec) + fadeOut(animationSpec = fadeSpec)
}

@Preview(showBackground = true)
@Composable
private fun AppSearchBarPreview() {
    MaterialTheme {
        AppSearchBar(
            query = "",
            onQueryChange = {},
            hint = "搜索",
            modifier = Modifier.padding(AppDimens.searchBarHorizontalPadding),
        )
    }
}
