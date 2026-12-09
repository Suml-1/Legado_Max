package io.legado.app.ui.main.bookshelf

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.repository.AndroidBookTagConfig
import io.legado.app.data.repository.BookTagRepository
import io.legado.app.help.book.BookGroupScope
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.BookTagManagement
import io.legado.app.help.book.SmartTag
import io.legado.app.help.book.SmartTagConfig
import io.legado.app.help.book.toSmartTagSnapshot
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书架标签管理 ViewModel。
 *
 * 使用裸 [viewModelScope.launch] 而非 [io.legado.app.help.coroutine.Coroutine]，
 * 因为本 ViewModel 不继承 [io.legado.app.base.BaseViewModel]，且变更操作需同步更新 UiState。
 */
class BookshelfTagManageViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private var focusGroupId: Long = BookGroup.IdAll

    /**
     * 写用例统一走 [BookTagRepository]，与 MCP 标签工具共用一套语义。
     *
     * 用 lazy 是为了不再新增构造参数（Activity 侧不需要改），同时保证仓库里不出现 `appCtx`。
     */
    private val repository: BookTagRepository by lazy {
        BookTagRepository(
            bookDao = appDb.bookDao,
            bookGroupDao = appDb.bookGroupDao,
            config = AndroidBookTagConfig(getApplication()),
        )
    }

    private val _uiState = MutableStateFlow(BookshelfTagManageUiState())
    val uiState: StateFlow<BookshelfTagManageUiState> = _uiState.asStateFlow()

    fun setFocusGroupId(groupId: Long) {
        focusGroupId = groupId
        loadTags()
    }

    /**
     * 加载所有分组及其标签数据。
     */
    fun loadTags() {
        _uiState.value = _uiState.value.copy(loading = true)
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) {
                val books = appDb.bookDao.allTagInfos
                val groups = appDb.bookGroupDao.all
                    .filter { it.groupId != BookGroup.IdRoot }
                    .sortedBy { it.order }
                val userGroupMask = BookGroupScope.userGroupMask(groups)
                // 分组删除后可能在配置里留下孤儿标签项：这里统一丢弃并写回，
                // 否则它们只在书籍详情页的可选标签里出现，管理页却无法删除
                val validGroupIds = groups.mapTo(HashSet()) { it.groupId }
                val storedTagMap = AppConfig.bookshelfGroupTags
                val configuredMap =
                    BookTagManagement.pruneUnknownGroups(storedTagMap, validGroupIds).toMutableMap()
                var configuredChanged = configuredMap.size != storedTagMap.size
                val storedHiddenMap = AppConfig.bookshelfHiddenTags
                val hiddenMap = BookTagManagement.pruneUnknownGroups(storedHiddenMap, validGroupIds)
                var hiddenChanged = hiddenMap.size != storedHiddenMap.size
                val result = groups.mapNotNull { group ->
                    val groupBooks = BookGroupScope.filterTagInfosByGroup(
                        books,
                        group.groupId,
                        userGroupMask,
                    )
                    val existingTags = groupBooks
                        .flatMap { BookTagHelper.parse(it.customTag) }
                    val configuredTags = configuredMap[group.groupId].orEmpty()
                    val tags = BookTagManagement.mergeTags(configuredTags, existingTags)
                    if (configuredTags != tags) {
                        configuredMap[group.groupId] = tags
                        configuredChanged = true
                    }
                    val hiddenTags = hiddenMap[group.groupId].orEmpty()
                    BookshelfTagGroupUi(
                        groupId = group.groupId,
                        groupName = group.groupName,
                        books = groupBooks,
                        tags = tags.map { tag ->
                            BookshelfTagItemUi(
                                name = tag,
                                assignedCount = groupBooks.count {
                                    BookTagHelper.has(it.customTag, tag)
                                },
                                visible = hiddenTags.none {
                                    it.equals(tag, ignoreCase = true)
                                },
                            )
                        },
                    )
                }
                if (configuredChanged) {
                    AppConfig.bookshelfGroupTags = configuredMap
                }
                if (hiddenChanged) {
                    AppConfig.bookshelfHiddenTags = hiddenMap
                }
                // 智能标签：规则名/说明取决于语言，规则开关取自偏好；命中数量按全库书籍统计
                val context = getApplication<Application>()
                val resolvedRules = SmartTag.resolve(context)
                val snapshots = books.map { it.toSmartTagSnapshot() }
                val disabledRules = SmartTagConfig.disabledRuleIds(context)
                val smartItems = resolvedRules.map { rule ->
                    SmartTagItemUi(
                        id = rule.id,
                        name = rule.name,
                        description = rule.description,
                        assignedCount = snapshots.count { rule.match(it) },
                        enabled = rule.id !in disabledRules,
                    )
                }
                Triple(result, smartItems, SmartTagConfig.isEnabled(context))
            }
            _uiState.value = _uiState.value.copy(
                groups = data.first,
                smartTags = data.second,
                smartTagsEnabled = data.third,
                focusGroupId = focusGroupId,
                loading = false,
            )
        }
    }

    /**
     * 打开智能标签管理对话框。
     */
    fun showSmartTagDialog() {
        _uiState.value = _uiState.value.copy(dialog = BookshelfTagDialogState.SmartTags)
    }

    /**
     * 开关智能标签总开关。
     */
    fun setSmartTagsEnabled(enabled: Boolean) {
        SmartTagConfig.setEnabled(getApplication<Application>(), enabled)
        _uiState.value = _uiState.value.copy(smartTagsEnabled = enabled)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    /**
     * 开关某个智能标签（子标签）。
     */
    fun setSmartTagEnabled(ruleId: String, enabled: Boolean) {
        SmartTagConfig.setRuleEnabled(getApplication<Application>(), ruleId, enabled)
        _uiState.value = _uiState.value.copy(
            smartTags = _uiState.value.smartTags.map {
                if (it.id == ruleId) it.copy(enabled = enabled) else it
            },
        )
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

    /**
     * 打开添加标签对话框，让用户输入或选择标签。
     */
    fun showAddTagDialog(groupId: Long, groupName: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.AddTags(groupId, groupName),
        )
    }

    fun addTags(groupId: Long, tags: List<String>) {
        // 与仓库内部一致：去重后为空直接返回，避免空写触发一次多余的书架刷新
        if (BookTagManagement.mergeTags(emptyList(), tags).isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.createTags(groupId, tags)
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    fun setTagVisible(groupId: Long, tag: String, visible: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.setTagVisible(groupId, tag, visible)
            }
            val groups = _uiState.value.groups.map { group ->
                if (group.groupId != groupId) {
                    group
                } else {
                    group.copy(
                        tags = group.tags.map { item ->
                            if (item.name.equals(tag, ignoreCase = true)) item.copy(visible = visible) else item
                        },
                    )
                }
            }
            _uiState.value = _uiState.value.copy(groups = groups)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }

    fun startManageBooks(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.ManageBooks(
                BookTagAssignmentUi(
                    groupId = group.groupId,
                    groupName = group.groupName,
                    tag = tag,
                    books = group.books,
                    initiallySelectedUrls = group.books.asSequence()
                        .filter { BookTagHelper.has(it.customTag, tag) }
                        .mapTo(linkedSetOf()) { it.bookUrl },
                ),
            ),
        )
    }

    fun confirmDeleteTag(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.DeleteConfirm(
                groupId = group.groupId,
                groupName = group.groupName,
                tag = tag,
                books = group.books,
            ),
        )
    }

    fun confirmRenameTag(tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.RenameTag(oldTag = tag),
        )
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(dialog = null)
    }

    fun saveAssignment(assignment: BookTagAssignmentUi, selectedUrls: Set<String>) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.assignSelection(
                    tag = assignment.tag,
                    bookUrls = assignment.books.map { it.bookUrl },
                    selectedUrls = selectedUrls,
                )
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    fun executeDeleteTag(groupId: Long, groupName: String, tag: String, books: List<BookTagInfo>) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.deleteTag(tag, groupId)
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    /**
     * 执行标签重命名。
     *
     * 标签以文本形式存在每本书的 customTag 中，所以改名必须**全局**生效：覆盖所有带旧标签的
     * 书籍（不限当前分组）以及所有分组的标签配置（含隐藏列表）。只改当前分组会让其他分组
     * 留下同名的空标签，观感就像"改名时新建了一个标签、旧标签没删掉"。
     */
    fun executeRenameTag(oldTag: String, newTag: String) {
        dismissDialog()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.renameTag(oldTag, newTag)
            }
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
            loadTags()
        }
    }

    /**
     * 保存标签排序结果到配置。
     */
    fun reorderTags(groupId: Long, newOrder: List<String>) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.reorderTags(groupId, newOrder)
            }
            // 乐观更新 UI 状态（顺序口径与仓库一致：未列出的标签追加在末尾）
            val groups = _uiState.value.groups.map { group ->
                if (group.groupId != groupId) {
                    group
                } else {
                    group.copy(
                        tags = newOrder.mapNotNull { tag ->
                            group.tags.firstOrNull { it.name.equals(tag, ignoreCase = true) }
                        } + group.tags.filterNot { item ->
                            newOrder.any { it.equals(item.name, ignoreCase = true) }
                        },
                    )
                }
            }
            _uiState.value = _uiState.value.copy(groups = groups)
            postEvent(EventBus.BOOKSHELF_REFRESH, "")
        }
    }
}
