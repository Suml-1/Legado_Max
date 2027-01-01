package io.legado.app.ui.urlRecord

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 输入框保留用户输入原文，只有查询和筛选标签将纯空白视为未搜索。 */
internal data class UrlRecordFilters(
    val query: String = "",
    val domain: String? = null,
    val sourceName: String? = null,
    val method: String? = null,
    val success: Boolean? = null,
) {
    val keyword: String? get() = query.takeIf { it.isNotBlank() }
    val isActive: Boolean get() = keyword != null || domain != null || sourceName != null || method != null || success != null
}

/** 输入、单个标签和清除全部同步修改同一份筛选条件，不等待数据库回传。 */
internal class UrlRecordFilterState {
    private val filters = MutableStateFlow(UrlRecordFilters())
    val state = filters.asStateFlow()

    fun setSearchQuery(query: String) = filters.update { it.copy(query = query) }
    fun filterByDomain(domain: String?) = filters.update { it.copy(domain = domain) }
    fun filterBySourceName(sourceName: String?) = filters.update { it.copy(sourceName = sourceName) }
    fun filterByMethod(method: String?) = filters.update { it.copy(method = method) }
    fun filterByStatus(success: Boolean?) = filters.update { it.copy(success = success) }

    fun clearAllFilters() {
        filters.value = UrlRecordFilters()
    }
}
