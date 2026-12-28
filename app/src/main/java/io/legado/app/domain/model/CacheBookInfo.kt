package io.legado.app.domain.model

import androidx.compose.runtime.Immutable
import io.legado.app.constant.BookType

/** 缓存列表的只读书目快照；不保留可变 Book、阅读配置、简介和整本章节清单。 */
@Immutable
data class CacheBookInfo(
    val bookUrl: String,
    val name: String,
    val type: Int,
    val author: String = "",
    val origin: String = "",
    val originName: String = "",
    val coverUrl: String? = null,
    val totalChapterNum: Int = 0,
    val latestChapterTime: Long = 0,
    val durChapterTime: Long = 0,
    val folderName: String = "",
    val manifestOnly: Boolean = false,
)

/** 目录容量未知时仍可展示书名，不能把尚未计算当成没有缓存。 */
@Immutable
data class CacheBookItem(
    val book: CacheBookInfo,
    val totalChapterCount: Int = book.totalChapterNum,
    val cachedCount: Int = 0,
    val storageSizeBytes: Long = 0,
    val storageCalculated: Boolean = false,
) {
    val inBookshelf: Boolean
        get() = !book.manifestOnly && book.type and BookType.notShelf == 0
}
