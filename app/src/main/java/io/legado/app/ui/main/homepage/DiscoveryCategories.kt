package io.legado.app.ui.main.homepage

import io.legado.app.data.entities.rule.ExploreKind
import kotlinx.coroutines.CancellationException

/** 首页模块管理「发现」的加载结果。没有分类时仍可手动添加模块。 */
sealed interface DiscoveryCategories {
    data object Loading : DiscoveryCategories
    data object Empty : DiscoveryCategories
    data object Failed : DiscoveryCategories
    data class Ready(val kinds: List<ExploreKind>) : DiscoveryCategories
}

/** 来源不存在返回 null；书源解析器还可能把脚本异常包装成单个 ERROR 条目。 */
internal suspend fun loadDiscoveryCategories(
    onFailure: (Exception) -> Unit = {},
    load: suspend () -> List<ExploreKind>?,
): DiscoveryCategories {
    return try {
        val kinds = load() ?: return DiscoveryCategories.Failed
        when {
            kinds.singleOrNull()?.title?.startsWith("ERROR:") == true -> DiscoveryCategories.Failed
            kinds.none { it.title.isNotBlank() || !it.url.isNullOrBlank() } -> DiscoveryCategories.Empty
            else -> DiscoveryCategories.Ready(kinds)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        DiscoveryCategories.Failed
    }
}
