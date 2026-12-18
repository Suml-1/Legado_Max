package io.legado.app.help.book

import io.legado.app.constant.BookType
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.BookGroup

/**
 * 书架分组 → 书籍集合的纯函数实现。
 *
 * 这套判定原本在 `BookshelfTagBarData` 与 `BookshelfTagManageViewModel` 各有一份完全相同的实现；
 * 两份一旦漂移，标签栏点击后的书单和管理页里的命中数量就会对不上。统一收敛到这里后，
 * 标签栏、标签管理页与 MCP 标签工具共用同一个口径。
 *
 * 没有 Android 依赖（只用 [BookType] 位掩码），可直接在纯 JVM 单测里覆盖。
 */
object BookGroupScope {

    /** 内置分组 id：不需要存在于 `book_groups` 也能被识别，且允许被标签工具引用。 */
    val builtInGroupIds: Set<Long> = setOf(
        BookGroup.IdAll,
        BookGroup.IdLocal,
        BookGroup.IdAudio,
        BookGroup.IdNetNone,
        BookGroup.IdLocalNone,
        BookGroup.IdVideo,
        BookGroup.IdError,
    )

    /**
     * 用户分组位掩码：所有正 groupId 的按位并集。
     *
     * 只有「网络未分组 / 本地未分组」需要它——位掩码判定等价于"书籍的 group 与任何用户分组都不相交"，
     * 一次折叠比每次遍历分组表便宜。
     */
    fun userGroupMask(groups: List<BookGroup>): Long = groups
        .fold(0L) { acc, group -> if (group.groupId > 0) acc or group.groupId else acc }

    /**
     * 按分组筛选书籍标签信息。
     *
     * 负数 id 是内置分组（全部/本地/音频/视频/更新失败/两类未分组），按 [BookType] 与位掩码判定；
     * 正数 id 是用户分组，按 `group` 位掩码判定；其余（含根分组 -100）返回空列表。
     *
     * @param userGroupMask 见 [userGroupMask]，仅 -4/-5 会用到；其他分组传 0 即可
     */
    fun filterTagInfosByGroup(
        books: List<BookTagInfo>,
        groupId: Long,
        userGroupMask: Long,
    ): List<BookTagInfo> = when (groupId) {
        BookGroup.IdAll -> books
        BookGroup.IdLocal -> books.filter { it.type and BookType.local > 0 }
        BookGroup.IdAudio -> books.filter { it.type and BookType.audio > 0 }
        BookGroup.IdVideo -> books.filter { it.type and BookType.video > 0 }
        BookGroup.IdError -> books.filter { it.type and BookType.updateError > 0 }
        BookGroup.IdNetNone -> books.filter {
            it.type and BookType.audio == 0 &&
                it.type and BookType.video == 0 &&
                it.type and BookType.local == 0 &&
                (it.group and userGroupMask) == 0L
        }
        BookGroup.IdLocalNone -> books.filter {
            it.type and BookType.audio == 0 &&
                it.type and BookType.video == 0 &&
                it.type and BookType.local > 0 &&
                (it.group and userGroupMask) == 0L
        }
        else -> if (groupId > 0) {
            books.filter { it.group and groupId > 0 }
        } else {
            emptyList()
        }
    }
}
