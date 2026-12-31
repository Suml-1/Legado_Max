package io.legado.app.ui.book.info.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.config.DetailPageTemplateConfig
import io.legado.app.ui.book.info.BookInfoViewModel

/**
 * 书籍详情页 Compose 渲染状态。
 *
 * 由 BookInfoActivity 既有的 LiveData 观察逻辑驱动（ViewModel 与数据流保持不变），
 * Screen 只读不写。字段含义与原布局控件一一对应。
 *
 * 迁移降级说明：规范目标态是 ViewModel 持有 StateFlow 由 Compose collect，
 * 此处用 Snapshot-state holder（类 + mutableStateOf）替代——本页数据仍由 Activity
 * 层 LiveData 观察者逐字段写入，改 StateFlow 需要重排数据流接线，超出本次迁移
 * 范围，故保留可写的 holder，行为等价且改动面最小。
 */
class BookInfoUiState {

    /**
     * 详情页模板（布局与排版）。延续"Activity 写 UiState、Screen 只读"的既有模式：
     * 由 Activity 在 [io.legado.app.constant.EventBus.DETAIL_PAGE_TEMPLATE_CHANGED]
     * 事件回调里重读 [DetailPageTemplateConfig.activeTemplate] 写入，Screen 只消费。
     */
    var template by mutableStateOf(DetailPageTemplateConfig.activeTemplate())

    /**
     * 当前书籍。bookData 每次发射的可能是**同一实例**（WebBook.getBookInfo 对列表书
     * 原地填充详情，intro 会从列表快照变成 `<useweb>` 等复杂格式），因此 policy 用
     * [neverEqualPolicy] 强制每次写入都触发读取方失效。
     *
     * 但这仍不够：后续由其他字段带动的重组中，Book 实例引用相同，消费它的
     * Composable 会被强跳过策略跳过（函数体不执行）——简介区等直接以 book 为参数
     * 的组件需要配合 [bookVersion] 打破跳过，见 [io.legado.app.ui.book.info.compose.BookInfoIntroSection]。
     */
    var book by mutableStateOf<Book?>(null, neverEqualPolicy())

    /**
     * 书籍数据版本：每次 bookData 发射自增。用于让以 [book] 为参数的 Composable
     * 在"同一实例原地更新"时也能跳过判等失败（int 按值比较）而重新执行。
     */
    var bookVersion by mutableIntStateOf(0)

    /** 封面重载计数：showCover 每次被调用（含换封面、bookData 重发射）时自增，驱动封面重载 */
    var coverVersion by mutableIntStateOf(0)

    var name by mutableStateOf("")
    var authorText by mutableStateOf("")
    var originText by mutableStateOf("")
    var lastedText by mutableStateOf("")

    /** 目录行文本（原 tv_toc），由 upLoading 驱动 */
    var tocText by mutableStateOf("")

    /** 标签条内容（原 LabelsBar），空列表时整行隐藏 */
    var kinds by mutableStateOf(emptyList<String>())

    var groupText by mutableStateOf("")

    /** 目录行可见性：webFile 书籍隐藏（原 ll_toc） */
    var tocRowVisible by mutableStateOf(true)

    /** 标签行可见性（原 ll_book_tag） */
    var tagRowVisible by mutableStateOf(true)

    /** 标签行文本（原 tv_tag） */
    var tagText by mutableStateOf("")

    /** 阅读时长行可见性（原 ll_read_record，受 enableReadRecord + bookInfoShowReadRecord 双开关） */
    var readRecordRowVisible by mutableStateOf(true)
    var readRecordText by mutableStateOf("")

    /** 底部书架按钮文案；初始值与原布局 XML 默认文案一致 */
    var shelfTextRes by mutableStateOf(R.string.remove_from_bookshelf)

    /** 作者其他作品区可见性（原 ll_author_other_works，默认 gone） */
    var authorOtherWorksVisible by mutableStateOf(false)
    var authorOtherWorksState by mutableStateOf<BookInfoViewModel.AuthorOtherWorksState>(
        BookInfoViewModel.AuthorOtherWorksState.Idle,
    )

    /**
     * HTML 模板数据版本：Activity 侧任何影响 window.bookData 的书籍状态更新
     * （showBook/upLoading/upReadRecord/upKinds/upGroup/upTag/upTvBookshelf）都会自增，
     * HTML 渲染页以此触发 bookData 增量通知。COMPOSE 渲染路径不消费该字段。
     */
    var htmlDataVersion by mutableIntStateOf(0)
}
