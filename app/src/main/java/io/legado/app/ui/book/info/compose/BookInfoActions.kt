package io.legado.app.ui.book.info.compose

/**
 * BookInfoScreen 的事件契约：全部回调路由回 BookInfoActivity 的既有方法，
 * 交互行为与原版完全一致。集中成类是为了避免 Screen 参数爆炸
 * （compose/migration-review.md §17 违规 D 的处理方式）。
 */
class BookInfoActions(
    val onCoverClick: () -> Unit,
    val onCoverLongClick: () -> Unit,

    /** 封面加载完成后回调，Activity 用它把模糊底图加载到 bg_book（原版 ivCover.load 的 onLoadFinish） */
    val onCoverLoadFinish: () -> Unit,

    val onNameClick: () -> Unit,
    val onNameLongClick: () -> Unit,
    val onAuthorClick: () -> Unit,
    val onAuthorLongClick: () -> Unit,
    val onOriginClick: () -> Unit,
    val onChangeSourceClick: () -> Unit,
    val onChangeGroupClick: () -> Unit,
    val onSetTagClick: () -> Unit,
    val onOpenTocClick: () -> Unit,
    val onReadRecordClick: () -> Unit,
    val onShelfClick: () -> Unit,
    val onReadClick: () -> Unit,
    val onRefresh: () -> Unit,

    /** 标签条点击；无书源时 Activity 内部为 no-op（原版此时不设置监听，观感一致） */
    val onKindClick: (String) -> Unit,
    val onKindLongClick: (String) -> Boolean,
    val onAuthorOtherWorksRefresh: () -> Unit,
)
