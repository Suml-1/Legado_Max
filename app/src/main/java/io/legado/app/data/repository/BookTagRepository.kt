package io.legado.app.data.repository

import android.content.Context
import androidx.room.withTransaction
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.dao.BookTagInfo
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.BookGroupScope
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.book.BookTagManagement
import io.legado.app.help.book.BookTagMatcher
import io.legado.app.help.book.SmartTag
import io.legado.app.help.book.SmartTagConfig
import io.legado.app.help.book.toSmartTagSnapshot
import io.legado.app.help.config.AppConfig
import java.util.Locale

/**
 * 标签配置的读写端口。
 *
 * 标签的"配置"（分组可见标签、隐藏集合、智能标签开关）历史上直接散落在偏好里
 * （[AppConfig.bookshelfGroupTags] / [AppConfig.bookshelfHiddenTags] / [SmartTagConfig]）。
 * 用例层要能在纯 JVM 单测里跑（本仓库没有 Robolectric），所以这里把它们收成一个接口，
 * 由 [AndroidBookTagConfig] 提供真实实现，测试用假实现。
 */
interface BookTagConfig {
    /** key = groupId, value = 标签名列表（顺序即展示顺序） */
    var groupTags: Map<Long, List<String>>

    /** key = groupId, value = 被隐藏的标签名集合 */
    var hiddenTags: Map<Long, Set<String>>

    /** 智能标签总开关 */
    var smartTagsEnabled: Boolean

    /** 被用户关闭的智能规则 id（黑名单，未列出即开启） */
    val disabledSmartRuleIds: Set<String>

    /** 书架二级标签栏是否显示（只读，本次不建写工具） */
    val tagBarEnabled: Boolean

    /** 当前语言下的智能规则（含本地化名称与说明），与总开关/黑名单无关 */
    fun smartRules(): List<SmartTag.ResolvedRule>

    fun setSmartRuleEnabled(ruleId: String, enabled: Boolean)
}

/** [BookTagConfig] 的真实实现：包装偏好与字符串资源。 */
class AndroidBookTagConfig(private val context: Context) : BookTagConfig {

    override var groupTags: Map<Long, List<String>>
        get() = AppConfig.bookshelfGroupTags
        set(value) {
            AppConfig.bookshelfGroupTags = value
        }

    override var hiddenTags: Map<Long, Set<String>>
        get() = AppConfig.bookshelfHiddenTags
        set(value) {
            AppConfig.bookshelfHiddenTags = value
        }

    override var smartTagsEnabled: Boolean
        get() = SmartTagConfig.isEnabled(context)
        set(value) = SmartTagConfig.setEnabled(context, value)

    override val disabledSmartRuleIds: Set<String>
        get() = SmartTagConfig.disabledRuleIds(context)

    override val tagBarEnabled: Boolean
        get() = AppConfig.showBookshelfTagBar

    override fun smartRules(): List<SmartTag.ResolvedRule> = SmartTag.resolve(context)

    override fun setSmartRuleEnabled(ruleId: String, enabled: Boolean) {
        SmartTagConfig.setRuleEnabled(context, ruleId, enabled)
    }
}

/** 一条"分组内标签"的读视图，字段与 MCP `bookshelf_tag_list` 的条目一一对应。 */
data class BookTagEntry(
    val tag: String,
    val groupId: Long,
    val groupName: String,
    val order: Int,
    val visible: Boolean,
    val assignedCount: Int,
    /** custom | smart | both，与 MCP 文档口径一致 */
    val source: String,
)

data class BookTagGroupView(
    val groupId: Long,
    val groupName: String,
    val tags: List<BookTagEntry>,
)

data class BookTagGroupStat(
    val groupId: Long,
    val groupName: String,
    val tagCount: Int,
    val taggedBookCount: Int,
)

data class BookTagStats(
    val tagCount: Int,
    val groupCount: Int,
    val taggedBookCount: Int,
    val untaggedBookCount: Int,
    val groups: List<BookTagGroupStat>,
    val smartTagsEnabled: Boolean,
    val tagBarEnabled: Boolean,
    /** 配置里存在、但分组已删除的 groupId（读工具不写回，只报告） */
    val orphanGroups: List<Long>,
)

data class TagBookHit(
    val bookUrl: String,
    val name: String,
    val author: String,
    /** custom | smart */
    val via: String,
)

data class BookTagDetail(
    val tag: String,
    val groupId: Long,
    val groupName: String,
    val visible: Boolean,
    val order: Int,
    val books: List<TagBookHit>,
)

data class SmartTagRef(val id: String, val name: String)

data class BookTagsView(
    val bookUrl: String,
    val customTagRaw: String?,
    val customTags: List<String>,
    val smartTags: List<SmartTagRef>,
    val allTags: List<String>,
)

data class BookTagUpdateResult(
    val before: List<String>,
    val after: List<String>,
    val changed: Boolean,
)

data class TagAssignResult(
    val tag: String,
    val updated: Int,
    val skipped: Int,
)

data class TagRenameResult(
    val oldTag: String,
    val newTag: String,
    val booksUpdated: Int,
    val groupsUpdated: Int,
)

data class TagDeleteResult(
    val tag: String,
    val groupId: Long,
    val booksUpdated: Int,
    val groupsUpdated: Int,
)

data class SmartTagInfo(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val assignedCount: Int,
)

data class SmartTagState(
    val enabled: Boolean,
    val tags: List<SmartTagInfo>,
)

/**
 * 书架标签读写用例。
 *
 * 语义与 `BookshelfTagManageViewModel` 完全一致（改名全局、删除按分组、新增只进配置、
 * 排序保留未列出项、大小写不敏感去重），标签管理页与 MCP 标签工具都调这里，
 * 避免两套写逻辑漂移。
 *
 * 读方法**不写回偏好**：UI 的 `loadTags()` 会顺手剪掉孤儿分组配置并落盘，
 * 但"读"不该有副作用，所以孤儿分组只出现在 [BookTagStats.orphanGroups] 里。
 *
 * 构造只注入 DAO、[BookTagConfig] 与事务执行器，不碰 `appCtx`，否则纯 JVM 单测跑不起来。
 */
class BookTagRepository(
    private val bookDao: BookDao,
    private val bookGroupDao: BookGroupDao,
    private val config: BookTagConfig,
    /**
     * 事务执行器。默认走真实 Room 事务；单测注入 `{ it() }` 即可，不必依赖 Room/appDb。
     *
     * 批量写必须原子：改名/删除会同时改书籍与配置，中途失败留下"书改了、配置没改"的
     * 半状态，比整体失败更难排查，也是原标签管理页 `appDb.withTransaction` 的既有行为。
     */
    private val transaction: suspend (suspend () -> Unit) -> Unit = { block ->
        appDb.withTransaction { block() }
    },
) {

    companion object {
        /** 单次写入的标签数量上限（MCP wire 限制，由工具层校验） */
        const val MAX_TAGS_PER_CALL = 50

        /** 单个标签的长度上限（MCP wire 限制，由工具层校验） */
        const val MAX_TAG_LENGTH = 50

        /** 单本书标签串长度上限（写入前校验，避免超长字符串进库） */
        const val MAX_TAG_STRING_LENGTH = 4096

        /** 批量勾选的书籍数量上限（MCP wire 限制，由工具层校验） */
        const val MAX_BOOK_URLS = 200

        /** 排序列表长度上限（MCP wire 限制，由工具层校验） */
        const val MAX_ORDERED_TAGS = 200

        const val MODE_ADD = "add"
        const val MODE_REMOVE = "remove"
        const val MODE_REPLACE = "replace"
        const val MODE_CLEAR = "clear"

        val updateModes: Set<String> = setOf(MODE_ADD, MODE_REMOVE, MODE_REPLACE, MODE_CLEAR)
    }

    // ---------------------------------------------------------------- reads

    /**
     * 逐分组列出标签（配置标签 ∪ 书籍实际标签 ∪ 智能标签）。
     *
     * @param groupIds 空 = 当前存在的所有分组；传 `[-1]` 得到跨分组汇总视图
     * @param includeSmart 是否合并启用中的智能标签
     * @param includeHidden 是否保留被隐藏的标签（默认保留，由调用方决定怎么展示）
     */
    suspend fun listGroupTags(
        groupIds: List<Long> = emptyList(),
        includeSmart: Boolean = false,
        includeHidden: Boolean = true,
    ): List<BookTagGroupView> {
        val groups = currentGroups()
        val targets = resolveTargets(groupIds, groups)
        val books = bookDao.allTagInfos
        val mask = BookGroupScope.userGroupMask(groups)
        val rules = if (includeSmart) enabledRules() else emptyList()
        val configured = config.groupTags
        val hidden = config.hiddenTags
        return targets.map { group ->
            val groupBooks = BookGroupScope.filterTagInfosByGroup(books, group.groupId, mask)
            val snapshots = groupBooks.map { it.toSmartTagSnapshot() }
            val parsed = groupBooks.map { BookTagHelper.parseSet(it.customTag) }
            val existing = groupBooks.flatMap { BookTagHelper.parse(it.customTag) }
            val customKeys = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val smartNames = if (rules.isEmpty()) {
                emptyList()
            } else {
                BookTagMatcher.matchingNames(snapshots, rules)
            }
            val smartKeys = smartNames.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val merged = BookTagManagement.mergeTags(configured[group.groupId].orEmpty(), existing)
                .let { BookTagManagement.mergeTags(it, smartNames) }
            val hiddenKeys = hidden[group.groupId].orEmpty()
                .mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val counts = BookTagMatcher.countMatches(merged, parsed, snapshots, rules)
            val entries = merged.mapIndexedNotNull { order, tag ->
                val key = tag.lowercase(Locale.ROOT)
                val visible = key !in hiddenKeys
                if (!visible && !includeHidden) return@mapIndexedNotNull null
                BookTagEntry(
                    tag = tag,
                    groupId = group.groupId,
                    groupName = group.groupName,
                    order = order,
                    visible = visible,
                    assignedCount = counts[tag] ?: 0,
                    source = when {
                        key in customKeys && key in smartKeys -> "both"
                        key in smartKeys -> "smart"
                        else -> "custom"
                    },
                )
            }
            BookTagGroupView(group.groupId, group.groupName, entries)
        }
    }

    /** 标签总览：一次全表遍历，供 `bookshelf_tag_stats_get` 使用。 */
    suspend fun tagStats(): BookTagStats {
        val groups = currentGroups()
        val books = bookDao.allTagInfos
        val mask = BookGroupScope.userGroupMask(groups)
        val rules = enabledRules()
        val configured = config.groupTags
        val hidden = config.hiddenTags
        val taggedFlags = books.map { info ->
            BookTagHelper.parse(info.customTag).isNotEmpty() ||
                rules.any { it.match(info.toSmartTagSnapshot()) }
        }
        val taggedByUrl = books.mapIndexed { index, info -> info.bookUrl to taggedFlags[index] }.toMap()
        val taggedBooks = taggedFlags.count { it }
        val untaggedBooks = taggedFlags.count { !it }
        val allTagKeys = HashSet<String>()
        val groupStats = groups.map { group ->
            val groupBooks = BookGroupScope.filterTagInfosByGroup(books, group.groupId, mask)
            val existing = groupBooks.flatMap { BookTagHelper.parse(it.customTag) }
            val groupSnapshots = groupBooks.map { it.toSmartTagSnapshot() }
            val smartNames = if (rules.isEmpty()) {
                emptyList()
            } else {
                BookTagMatcher.matchingNames(groupSnapshots, rules)
            }
            val merged = BookTagManagement.mergeTags(configured[group.groupId].orEmpty(), existing)
                .let { BookTagManagement.mergeTags(it, smartNames) }
            merged.mapTo(allTagKeys) { it.lowercase(Locale.ROOT) }
            BookTagGroupStat(
                groupId = group.groupId,
                groupName = group.groupName,
                tagCount = merged.size,
                taggedBookCount = groupBooks.count { taggedByUrl[it.bookUrl] == true },
            )
        }
        val validIds = groups.mapTo(HashSet()) { it.groupId }
        val orphans = (configured.keys + hidden.keys)
            .filterNot { it in validIds }
            .distinct()
            .sorted()
        return BookTagStats(
            tagCount = allTagKeys.size,
            groupCount = groups.size,
            taggedBookCount = taggedBooks,
            untaggedBookCount = untaggedBooks,
            groups = groupStats,
            smartTagsEnabled = config.smartTagsEnabled,
            tagBarEnabled = config.tagBarEnabled,
            orphanGroups = orphans,
        )
    }

    /**
     * 单个标签的详情：配置项（可见/顺序）+ 命中书籍。
     *
     * @param groupId 缺省 -1（全部书籍）；书籍范围按 [BookGroupScope] 的口径过滤
     */
    suspend fun tagDetail(tag: String, groupId: Long = BookGroup.IdAll): BookTagDetail {
        val name = requireTag(tag)
        val groups = currentGroups()
        val group = resolveGroup(groupId, groups)
        val books = bookDao.allTagInfos
        val mask = BookGroupScope.userGroupMask(groups)
        val rules = enabledRules()
        val configuredTags = config.groupTags[group.groupId].orEmpty()
        val configuredIndex = configuredTags.indexOfFirst { it.equals(name, ignoreCase = true) }
        val visible = config.hiddenTags[group.groupId].orEmpty()
            .none { it.equals(name, ignoreCase = true) }
        val hits = BookGroupScope.filterTagInfosByGroup(books, group.groupId, mask)
            .mapNotNull { info ->
                val custom = BookTagHelper.has(info.customTag, name)
                val smart = rules.any { it.name.equals(name, true) && it.match(info.toSmartTagSnapshot()) }
                if (!custom && !smart) {
                    null
                } else {
                    TagBookHit(
                        bookUrl = info.bookUrl,
                        name = info.name,
                        author = info.author,
                        via = if (custom) "custom" else "smart",
                    )
                }
            }
        return BookTagDetail(
            // 配置里已有该标签时用配置的写法（保留用户输入的大小写），否则用请求里的写法
            tag = configuredTags.getOrNull(configuredIndex) ?: name,
            groupId = group.groupId,
            groupName = group.groupName,
            visible = visible,
            order = configuredIndex,
            books = hits,
        )
    }

    /** 单本书的标签视图：原始串、解析后的自定义标签、命中的智能标签。 */
    suspend fun bookTags(bookUrl: String, includeSmart: Boolean = true): BookTagsView {
        val book = bookDao.getBook(bookUrl)
            ?: throw IllegalArgumentException("book not found: $bookUrl")
        val custom = BookTagHelper.parse(book.customTag)
        val rules = if (includeSmart) enabledRules() else emptyList()
        val snapshot = book.toSmartTagSnapshot()
        val smart = SmartTag.matchingRules(snapshot, rules)
            .map { SmartTagRef(it.id, it.name) }
        return BookTagsView(
            bookUrl = book.bookUrl,
            customTagRaw = book.customTag,
            customTags = custom,
            smartTags = smart,
            allTags = BookTagMatcher.bookTagNames(book.customTag, snapshot, rules),
        )
    }

    // --------------------------------------------------------------- writes

    /**
     * 写入单本书的自定义标签。
     *
     * @param mode add | remove | replace | clear
     * @param tags 要增删/替换的标签；add/replace 会自动去重（大小写不敏感，保留首次出现的写法）
     */
    suspend fun updateBookTags(
        bookUrl: String,
        mode: String,
        tags: List<String> = emptyList(),
    ): BookTagUpdateResult {
        require(mode in updateModes) {
            "mode must be one of ${updateModes.joinToString()}, got '$mode'"
        }
        val book = bookDao.getBook(bookUrl)
            ?: throw IllegalArgumentException("book not found: $bookUrl")
        val before = BookTagHelper.parse(book.customTag)
        val incoming = BookTagManagement.mergeTags(emptyList(), tags)
        val after = when (mode) {
            MODE_ADD -> BookTagManagement.mergeTags(before, incoming)
            MODE_REMOVE -> before.filterNot { existing ->
                incoming.any { it.equals(existing, ignoreCase = true) }
            }
            MODE_REPLACE -> incoming
            else -> emptyList()
        }
        val raw = BookTagHelper.join(after)
        require(raw == null || raw.length <= MAX_TAG_STRING_LENGTH) {
            "custom tag string is too long, max $MAX_TAG_STRING_LENGTH chars"
        }
        var changed = false
        transaction {
            changed = book.customTag != raw
            if (changed) {
                bookDao.updateCustomTag(book.bookUrl, raw)
            }
            // 与书籍详情页 registerBookTags 对齐：新标签必须进所属用户分组的配置，
            // 否则标签只存在于书里，标签管理页看不到。删除/清空不需要注册。
            if (mode == MODE_ADD || mode == MODE_REPLACE) {
                registerIntoSelfUserGroups(book.group, after)
            }
        }
        return BookTagUpdateResult(before = before, after = after, changed = changed)
    }

    /** 批量勾选/取消标签，返回真实变更与跳过（书籍不存在或无变化）的数量。 */
    suspend fun assignTag(
        tag: String,
        bookUrls: Collection<String>,
        selected: Boolean,
    ): TagAssignResult {
        val name = requireTag(tag)
        // UI 侧可能传入空列表（分组里没有书），此时无事可做；MCP 工具在 wire 层单独拒绝空数组
        if (bookUrls.isEmpty()) return TagAssignResult(name, updated = 0, skipped = 0)
        var outcome = TagAssignResult(name, updated = 0, skipped = 0)
        transaction {
            outcome = applyAssignment(name, bookUrls.associateWith { selected })
        }
        return outcome
    }

    /**
     * 按勾选集合批量写入（标签管理页的"管理书籍"对话框用）。
     *
     * 与 UI 一致：集合内的书加上标签，集合外的书移除标签；已是目标状态的书计入 skipped。
     */
    suspend fun assignSelection(
        tag: String,
        bookUrls: Collection<String>,
        selectedUrls: Set<String>,
    ): TagAssignResult {
        val name = requireTag(tag)
        if (bookUrls.isEmpty()) return TagAssignResult(name, updated = 0, skipped = 0)
        var outcome = TagAssignResult(name, updated = 0, skipped = 0)
        transaction {
            outcome = applyAssignment(name, bookUrls.associateWith { it in selectedUrls })
        }
        return outcome
    }

    /** 新增标签只改分组配置，不写书籍（与"添加标签"对话框一致）。返回该分组最终列表。 */
    suspend fun createTags(groupId: Long, tags: List<String>): List<String> {
        val groups = currentGroups()
        val group = resolveGroup(groupId, groups)
        val incoming = BookTagManagement.mergeTags(emptyList(), tags)
        val map = config.groupTags.toMutableMap()
        val current = map[group.groupId].orEmpty()
        if (incoming.isEmpty()) return current
        val merged = BookTagManagement.mergeTags(current, incoming)
        if (merged != current) {
            map[group.groupId] = merged
            config.groupTags = map
        }
        return merged
    }

    /**
     * **全局**改名：书籍 + 所有分组配置 + 隐藏配置。
     *
     * 只改一个分组会让其他分组留下同名的空标签，观感就是"改名时新建了一个标签、旧标签没删掉"。
     */
    suspend fun renameTag(oldTag: String, newTag: String): TagRenameResult {
        val oldName = requireTag(oldTag)
        val newName = newTag.trim()
        require(newName.isNotEmpty()) { "new_tag must not be blank" }
        if (oldName == newName) {
            return TagRenameResult(oldName, newName, booksUpdated = 0, groupsUpdated = 0)
        }
        var booksUpdated = 0
        val changedGroups = HashSet<Long>()
        // 书籍与配置必须同一事务：中途失败留下"书改了、配置没改"的半状态
        transaction {
            bookDao.allTagInfos.forEach { info ->
                if (!BookTagHelper.has(info.customTag, oldName)) return@forEach
                val parsed = BookTagHelper.parse(info.customTag).toMutableList()
                val index = parsed.indexOfFirst { it.equals(oldName, ignoreCase = true) }
                if (index < 0) return@forEach
                parsed[index] = newName
                val deduped = parsed.distinctBy { it.lowercase(Locale.ROOT) }
                val raw = BookTagHelper.join(deduped)
                if (raw != info.customTag) {
                    bookDao.updateCustomTag(info.bookUrl, raw)
                    booksUpdated++
                }
            }
            val storedGroupTags = config.groupTags
            val renamedGroupTags = BookTagManagement.renameInGroups(storedGroupTags, oldName, newName)
            val storedHidden = config.hiddenTags
            val renamedHidden = BookTagManagement.renameInHiddenGroups(storedHidden, oldName, newName)
            storedGroupTags.forEach { (groupId, tags) ->
                if (renamedGroupTags[groupId] != tags) changedGroups.add(groupId)
            }
            storedHidden.forEach { (groupId, tags) ->
                if (renamedHidden[groupId] != tags) changedGroups.add(groupId)
            }
            if (renamedGroupTags !== storedGroupTags) config.groupTags = renamedGroupTags
            if (renamedHidden !== storedHidden) config.hiddenTags = renamedHidden
        }
        return TagRenameResult(oldName, newName, booksUpdated, changedGroups.size)
    }

    /**
     * 删除标签。
     *
     * 单个分组：只从该分组内书籍、该分组的标签配置与隐藏集合移除，不动其他分组
     * （与标签管理页的删除一致）。
     *
     * `group_id = -1`：会对所有书籍执行一次移除，并清理每个分组的配置——等价于"对每个分组各执行一次"，
     * 但每本书只会被写一次，这是 MCP 侧的便利超集。
     */
    suspend fun deleteTag(tag: String, groupId: Long = BookGroup.IdAll): TagDeleteResult {
        val name = requireTag(tag)
        val groups = currentGroups()
        val books = bookDao.allTagInfos
        val mask = BookGroupScope.userGroupMask(groups)
        if (groupId == BookGroup.IdAll) {
            var booksUpdated = 0
            var groupsUpdated = 0
            transaction {
                booksUpdated = removeTagFromBooks(books, name)
                groupsUpdated = groups.count { group -> removeTagFromConfig(group.groupId, name) }
            }
            return TagDeleteResult(name, groupId, booksUpdated, groupsUpdated)
        }
        val group = resolveGroup(groupId, groups)
        val groupBooks = BookGroupScope.filterTagInfosByGroup(books, group.groupId, mask)
        var booksUpdated = 0
        var groupsUpdated = 0
        transaction {
            booksUpdated = removeTagFromBooks(groupBooks, name)
            groupsUpdated = if (removeTagFromConfig(group.groupId, name)) 1 else 0
        }
        return TagDeleteResult(name, group.groupId, booksUpdated, groupsUpdated)
    }

    /** 维护隐藏集合：visible=false 加入隐藏，visible=true 移除；集合空时删掉该分组的键。 */
    suspend fun setTagVisible(groupId: Long, tag: String, visible: Boolean) {
        val name = requireTag(tag)
        val group = resolveGroup(groupId, currentGroups())
        val map = config.hiddenTags.toMutableMap()
        val tags = map[group.groupId].orEmpty().toMutableSet()
        tags.removeAll { it.equals(name, ignoreCase = true) }
        if (!visible) tags.add(name)
        if (tags.isEmpty()) map.remove(group.groupId) else map[group.groupId] = tags
        config.hiddenTags = map
    }

    /**
     * 重排标签：未列出的标签保留并追加到末尾。
     *
     * @return 该分组最终顺序
     */
    suspend fun reorderTags(groupId: Long, ordered: List<String>): List<String> {
        val group = resolveGroup(groupId, currentGroups())
        val normalized = ordered.map { it.trim() }
        val map = config.groupTags.toMutableMap()
        val current = map[group.groupId].orEmpty()
        val remaining = current.filterNot { tag ->
            normalized.any { it.equals(tag, ignoreCase = true) }
        }
        val finalOrder = normalized.filter { it.isNotEmpty() } + remaining
        if (finalOrder != current) {
            map[group.groupId] = finalOrder
            config.groupTags = map
        }
        return finalOrder
    }

    /** 智能标签状态：总开关 + 15 条规则的本地化信息、开关与命中数量。 */
    suspend fun smartTagState(): SmartTagState {
        val snapshots = bookDao.allTagInfos.map { it.toSmartTagSnapshot() }
        val disabled = config.disabledSmartRuleIds
        return SmartTagState(
            enabled = config.smartTagsEnabled,
            tags = config.smartRules().map { rule ->
                SmartTagInfo(
                    id = rule.id,
                    name = rule.name,
                    description = rule.description,
                    enabled = rule.id !in disabled,
                    assignedCount = snapshots.count { rule.match(it) },
                )
            },
        )
    }

    /** 写智能标签总开关（[ruleId] 为空）或单条规则开关。 */
    suspend fun setSmartTagEnabled(ruleId: String?, enabled: Boolean) {
        if (ruleId == null) {
            config.smartTagsEnabled = enabled
            return
        }
        require(SmartTag.ruleById(ruleId) != null) { "unknown rule_id: $ruleId" }
        config.setSmartRuleEnabled(ruleId, enabled)
    }

    // -------------------------------------------------------------- helpers

    private suspend fun currentGroups(): List<BookGroup> = bookGroupDao.all
        .filter { it.groupId != BookGroup.IdRoot }
        .sortedBy { it.order }

    /** 空列表 = 所有分组；否则逐个校验（内置负数 id 允许不存在于分组表）。 */
    private fun resolveTargets(groupIds: List<Long>, groups: List<BookGroup>): List<BookGroup> {
        if (groupIds.isEmpty()) return groups
        return groupIds.distinct().map { resolveGroup(it, groups) }
    }

    /**
     * 解析单个分组。正数 id 必须真实存在；内置负数 id 允许没有分组行（用空名字占位，名称由调用方决定）。
     */
    private fun resolveGroup(groupId: Long, groups: List<BookGroup>): BookGroup {
        require(groupId != BookGroup.IdRoot) { "group_id ${BookGroup.IdRoot} is not available" }
        groups.firstOrNull { it.groupId == groupId }?.let { return it }
        require(groupId in BookGroupScope.builtInGroupIds) {
            "group_id $groupId does not exist"
        }
        return BookGroup(groupId = groupId)
    }

    private fun enabledRules(): List<SmartTag.ResolvedRule> {
        if (!config.smartTagsEnabled) return emptyList()
        val disabled = config.disabledSmartRuleIds
        return config.smartRules().filter { it.id !in disabled }
    }

    private fun requireTag(tag: String): String {
        val name = tag.trim()
        require(name.isNotEmpty()) { "tag must not be blank" }
        return name
    }

    private suspend fun applyAssignment(
        tag: String,
        wanted: Map<String, Boolean>,
    ): TagAssignResult {
        val infoByUrl = bookDao.allTagInfos.associateBy { it.bookUrl }
        var updated = 0
        var skipped = 0
        wanted.forEach { (bookUrl, selected) ->
            val info = infoByUrl[bookUrl]
            if (info == null) {
                skipped++
                return@forEach
            }
            val write = BookTagManagement.updateTag(info.customTag, tag, selected)
            if (write == null) {
                skipped++
                return@forEach
            }
            bookDao.updateCustomTag(bookUrl, write.customTag)
            updated++
        }
        return TagAssignResult(tag = tag, updated = updated, skipped = skipped)
    }

    private suspend fun removeTagFromBooks(books: List<BookTagInfo>, tag: String): Int {
        var updated = 0
        books.forEach { info ->
            val write = BookTagManagement.updateTag(info.customTag, tag, selected = false)
                ?: return@forEach
            bookDao.updateCustomTag(info.bookUrl, write.customTag)
            updated++
        }
        return updated
    }

    private fun removeTagFromConfig(groupId: Long, tag: String): Boolean {
        var changed = false
        val hiddenMap = config.hiddenTags.toMutableMap()
        val hidden = hiddenMap[groupId].orEmpty()
        if (hidden.any { it.equals(tag, ignoreCase = true) }) {
            val filtered = hidden.filterNot { it.equals(tag, ignoreCase = true) }.toSet()
            if (filtered.isEmpty()) hiddenMap.remove(groupId) else hiddenMap[groupId] = filtered
            config.hiddenTags = hiddenMap
            changed = true
        }
        val tagMap = config.groupTags.toMutableMap()
        val tags = tagMap[groupId].orEmpty()
        if (tags.any { it.equals(tag, ignoreCase = true) }) {
            tagMap[groupId] = tags.filterNot { it.equals(tag, ignoreCase = true) }
            config.groupTags = tagMap
            changed = true
        }
        return changed
    }

    /**
     * 把标签注册进书籍所属的用户分组配置，对齐 `BookInfoViewModel.registerBookTags`。
     * 书籍不在任何用户分组时什么也不做（与详情页一致）。
     */
    private suspend fun registerIntoSelfUserGroups(bookGroupMask: Long, tags: List<String>) {
        if (tags.isEmpty()) return
        val groupIds = bookGroupDao.all
            .map { it.groupId }
            .filter { it > 0 && bookGroupMask and it > 0L }
        if (groupIds.isEmpty()) return
        val map = config.groupTags.toMutableMap()
        var changed = false
        groupIds.forEach { groupId ->
            val current = map[groupId].orEmpty()
            val merged = BookTagManagement.mergeTags(current, tags)
            if (merged != current) {
                map[groupId] = merged
                changed = true
            }
        }
        if (changed) config.groupTags = map
    }
}
