package io.legado.app.ui.main.homepage.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.main.homepage.DiscoveryCategories
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.pageSecondaryTextColor

/** 每个来源单独持有请求状态，切换来源后不沿用上一次请求的分类或重试标记。 */
internal class DiscoveryCategoryRequest {
    var result by mutableStateOf<DiscoveryCategories>(DiscoveryCategories.Loading)
    var attempt by mutableIntStateOf(0)
        private set

    fun retry() {
        if (result != DiscoveryCategories.Empty && result != DiscoveryCategories.Failed) return
        result = DiscoveryCategories.Loading
        attempt++
    }
}

@Composable
internal fun rememberDiscoveryCategories(
    sourceUrl: String,
    onLoad: suspend (String, Boolean) -> DiscoveryCategories,
): DiscoveryCategoryRequest {
    val request = remember(sourceUrl) { DiscoveryCategoryRequest() }
    LaunchedEffect(request, request.attempt) {
        request.result = onLoad(sourceUrl, request.attempt > 0)
    }
    return request
}

/** 仅替换分类选择区，不挡住下方的手动添加入口。 */
@Composable
internal fun DiscoveryCategoryStatus(request: DiscoveryCategoryRequest) {
    val message = when (request.result) {
        DiscoveryCategories.Loading -> R.string.homepage_loading_categories
        DiscoveryCategories.Empty -> R.string.homepage_no_categories
        DiscoveryCategories.Failed -> R.string.homepage_load_failed
        is DiscoveryCategories.Ready -> return
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(AppDimens.screenPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTitleSpacing),
    ) {
        if (request.result == DiscoveryCategories.Loading) CircularProgressIndicator()
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodySmall,
            color = pageSecondaryTextColor(),
        )
        if (request.result != DiscoveryCategories.Loading) {
            TextButton(onClick = request::retry) { Text(stringResource(R.string.retry)) }
        }
    }
}
