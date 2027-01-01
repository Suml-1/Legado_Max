package io.legado.app.domain.gateway

import io.legado.app.domain.model.CacheBookItem
import kotlinx.coroutines.flow.Flow

/** 缓存管理的书目与占用，按书籍类型隔离；不保存搜索词、选中状态或页面引用。 */
interface CacheCatalogGateway {
    /** 只读内存，null 表示尚未加载，空列表表示上次查询确实为空。 */
    fun snapshot(type: Int): List<CacheBookItem>?

    /** 先发书目，后台补齐变化项；手动刷新时跳过历史统计。 */
    fun load(type: Int, force: Boolean = false): Flow<List<CacheBookItem>>

    /** 下载进度只更新对应行；分类已切换或书已移除时允许返回 null。 */
    suspend fun refreshBook(type: Int, bookUrl: String): CacheBookItem?

    /** 清理后作废所有分类里受影响的书。统计明细的标识也可能是目录名。 */
    fun invalidate(bookUrl: String?) = invalidateBooks(bookUrl?.let { setOf(it) })

    /** 批量删除一次更新快照，null 表示全部书籍。 */
    fun invalidateBooks(keys: Set<String>?)
}
