package io.legado.app.data.entities

/**
 * BookSource 轻量 DTO，用于 MCP 书源列表查询。
 * 仅含列表展示与过滤字段；mainJs/jsLib 等大文本列只在 SQL 里算成布尔位，
 * 不随行传输，避免每次列全量书源都把数百 KB 的脚本内容读进内存。
 * 普通 data class，非 @Entity 非 @DatabaseView，不会触发 Room schema 校验。
 */
data class BookSourceListLite(
    val bookSourceUrl: String = "",
    val bookSourceName: String = "",
    val bookSourceGroup: String? = null,
    val bookSourceComment: String? = null,
    val bookSourceType: Int = 0,
    val enabled: Boolean = true,
    val hasMainJs: Boolean = false,
)
