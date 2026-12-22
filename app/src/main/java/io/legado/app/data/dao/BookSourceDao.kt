package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourceExploreLite
import io.legado.app.data.entities.BookSourceListLite
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.help.config.SourceConfig
import io.legado.app.utils.cnCompare
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

@Dao
interface BookSourceDao {

    @Query("select * from book_sources order by customOrder asc")
    fun getAllSources(): List<BookSource>

    @Query("select * from book_sources_part order by customOrder asc")
    fun flowAll(): Flow<List<BookSourcePart>>

    @Query(
        """select bp.*
        from book_sources b join book_sources_part bp on b.bookSourceUrl = bp.bookSourceUrl
        where b.bookSourceName like '%' || :searchKey || '%'
        or b.bookSourceGroup like '%' || :searchKey || '%'
        or b.bookSourceUrl like '%' || :searchKey || '%'
        or b.bookSourceComment like '%' || :searchKey || '%'
        order by b.customOrder asc""",
    )
    fun flowSearch(searchKey: String): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources
        where bookSourceName like '%' || :searchKey || '%'
        or bookSourceGroup like '%' || :searchKey || '%'
        or bookSourceUrl like '%' || :searchKey || '%'
        or bookSourceComment like '%' || :searchKey || '%'
        order by customOrder asc""",
    )
    fun search(searchKey: String): List<BookSource>

    @Query(
        """select bp.*
        from book_sources b join book_sources_part bp on b.bookSourceUrl = bp.bookSourceUrl
        where b.enabled = 1
        and (b.bookSourceName like '%' || :searchKey || '%'
        or b.bookSourceGroup like '%' || :searchKey || '%'
        or b.bookSourceUrl like '%' || :searchKey || '%'
        or b.bookSourceComment like '%' || :searchKey || '%')
        order by b.customOrder asc""",
    )
    fun flowSearchEnabled(searchKey: String): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources_part
        where bookSourceGroup = :searchKey
        or bookSourceGroup like :searchKey || ',%'
        or bookSourceGroup like  '%,' || :searchKey
        or bookSourceGroup like  '%,' || :searchKey || ',%'
        order by customOrder asc""",
    )
    fun flowGroupSearch(searchKey: String): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources
        where bookSourceGroup = :searchKey
        or bookSourceGroup like :searchKey || ',%'
        or bookSourceGroup like  '%,' || :searchKey
        or bookSourceGroup like  '%,' || :searchKey || ',%'
        order by customOrder asc""",
    )
    fun groupSearch(searchKey: String): List<BookSource>

    @Query("select * from book_sources_part where enabled = 1 order by customOrder asc")
    fun flowEnabled(): Flow<List<BookSourcePart>>

    @Query("select * from book_sources_part where enabled = 0 order by customOrder asc")
    fun flowDisabled(): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources_part
        where enabledExplore = 1 and hasExploreUrl = 1 order by customOrder asc""",
    )
    fun flowExplore(): Flow<List<BookSourcePart>>

    @Query("select * from book_sources_part where hasLoginUrl = 1 order by customOrder asc")
    fun flowLogin(): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources_part
        where bookSourceGroup is null or bookSourceGroup = '' or bookSourceGroup like '%未分组%'
        order by customOrder asc""",
    )
    fun flowNoGroup(): Flow<List<BookSourcePart>>

    @Query("select * from book_sources_part where enabledExplore = 1 order by customOrder asc")
    fun flowEnabledExplore(): Flow<List<BookSourcePart>>

    @Query("select * from book_sources_part where enabledExplore = 0 order by customOrder asc")
    fun flowDisabledExplore(): Flow<List<BookSourcePart>>

    /**
     * 书架中没有任何书籍来自该书源。
     * 条件依赖 books 表，Room 会同时观察 books 与 book_sources_part 视图，
     * 书架增删书籍后该查询会自动失效重发。
     */
    @Query(
        """select * from book_sources_part
        where not exists (
            select 1 from books where books.origin = book_sources_part.bookSourceUrl
        )
        order by customOrder asc""",
    )
    fun flowNotInBookshelf(): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources_part
        where enabledExplore = 1
        and hasExploreUrl = 1
        and (bookSourceGroup like '%' || :key || '%'
            or bookSourceName like '%' || :key || '%')
        order by customOrder asc""",
    )
    fun flowExplore(key: String): Flow<List<BookSourcePart>>

    @Query(
        """select * from book_sources_part
        where enabledExplore = 1
        and hasExploreUrl = 1
        and (bookSourceGroup = :key
            or bookSourceGroup like :key || ',%'
            or bookSourceGroup like  '%,' || :key
            or bookSourceGroup like  '%,' || :key || ',%')
        order by customOrder asc""",
    )
    fun flowGroupExplore(key: String): Flow<List<BookSourcePart>>

    @Query("select distinct bookSourceGroup from book_sources where trim(bookSourceGroup) <> ''")
    fun flowGroupsUnProcessed(): Flow<List<String>>

    @Query(
        """select distinct bookSourceGroup from book_sources
        where enabled = 1 and trim(bookSourceGroup) <> ''""",
    )
    fun flowEnabledGroupsUnProcessed(): Flow<List<String>>

    @Query(
        """select distinct bookSourceGroup from book_sources
        where enabledExplore = 1
        and trim(exploreUrl) <> ''
        and trim(bookSourceGroup) <> ''
        order by customOrder""",
    )
    fun flowExploreGroupsUnProcessed(): Flow<List<String>>

    @Query(
        """select * from book_sources
        where bookSourceGroup like '%' || :group || '%' order by customOrder asc""",
    )
    fun getByGroup(group: String): List<BookSource>

    @Query(
        """select * from book_sources
        where enabled = 1
        and (bookSourceGroup = :group
            or bookSourceGroup like :group || ',%'
            or bookSourceGroup like  '%,' || :group
            or bookSourceGroup like  '%,' || :group || ',%')
        order by customOrder asc""",
    )
    fun getEnabledByGroup(group: String): List<BookSource>

    @Query(
        """select * from book_sources_part
        where enabled = 1
        and (bookSourceGroup = :group
            or bookSourceGroup like :group || ',%'
            or bookSourceGroup like  '%,' || :group
            or bookSourceGroup like  '%,' || :group || ',%')
        order by customOrder asc""",
    )
    fun getEnabledPartByGroup(group: String): List<BookSourcePart>

    @Query(
        """select * from book_sources_part
        where bookSourceGroup = :group
            or bookSourceGroup like :group || ',%'
            or bookSourceGroup like  '%,' || :group
            or bookSourceGroup like  '%,' || :group || ',%'
        order by customOrder asc""",
    )
    fun getPartByGroup(group: String): List<BookSourcePart>

    @Query(
        """select * from book_sources
        where bookUrlPattern != 'NONE' and bookSourceType = :type order by customOrder asc""",
    )
    fun getEnabledByType(type: Int): List<BookSource>

    @Query("select * from book_sources where enabled = 1 and bookSourceUrl = :baseUrl")
    fun getBookSourceAddBook(baseUrl: String): BookSource?

    @get:Query(
        """select bp.*
        from book_sources b join book_sources_part bp on b.bookSourceUrl = bp.bookSourceUrl
        where b.enabled = 1
        and trim(b.bookUrlPattern) <> ''
        and trim(b.bookUrlPattern) <> 'NONE'
        order by b.customOrder""",
    )
    val hasBookUrlPattern: List<BookSourcePart>

    @get:Query("select * from book_sources where bookSourceGroup is null or bookSourceGroup = ''")
    val noGroup: List<BookSource>

    @get:Query("select * from book_sources order by customOrder asc")
    val all: List<BookSource>

    @get:Query(
        """select bookSourceUrl, bookSourceName, bookSourceGroup, bookSourceComment, bookSourceType, enabled,
        (mainJs is not null and trim(mainJs) <> '') hasMainJs
        from book_sources order by customOrder asc""",
    )
    val allListLite: List<BookSourceListLite>

    @get:Query("select * from book_sources_part order by customOrder asc")
    val allPart: List<BookSourcePart>

    @get:Query("select * from book_sources where enabled = 1 order by customOrder")
    val allEnabled: List<BookSource>

    @get:Query("select * from book_sources_part where enabled = 1 order by customOrder asc")
    val allEnabledPart: List<BookSourcePart>

    @get:Query("select * from book_sources where enabled = 0 order by customOrder")
    val allDisabled: List<BookSource>

    @get:Query(
        """select * from book_sources
        where bookSourceGroup is null or bookSourceGroup = '' or bookSourceGroup like '%未分组%'""",
    )
    val allNoGroup: List<BookSource>

    @get:Query("select * from book_sources where enabledExplore = 1 order by customOrder")
    val allEnabledExplore: List<BookSource>

    @get:Query("select * from book_sources where enabledExplore = 0 order by customOrder")
    val allDisabledExplore: List<BookSource>

    /**
     * [flowNotInBookshelf] 的非 Flow 版本，供导出等一次性查询使用。
     */
    @get:Query(
        """select * from book_sources
        where not exists (
            select 1 from books where books.origin = book_sources.bookSourceUrl
        )
        order by customOrder asc""",
    )
    val allNotInBookshelf: List<BookSource>

    @get:Query("select * from book_sources where loginUrl is not null and loginUrl != ''")
    val allLogin: List<BookSource>

    @get:Query(
        """select bp.*
        from book_sources b join book_sources_part bp on b.bookSourceUrl = bp.bookSourceUrl
        where b.enabled = 1 and b.bookSourceType = 0 order by b.customOrder""",
    )
    val allTextEnabledPart: List<BookSourcePart>

    @get:Query(
        """select distinct bookSourceGroup from book_sources
        where trim(bookSourceGroup) <> ''""",
    )
    val allGroupsUnProcessed: List<String>

    @get:Query(
        """select distinct bookSourceGroup from book_sources
        where enabled = 1 and trim(bookSourceGroup) <> ''""",
    )
    val allEnabledGroupsUnProcessed: List<String>

    @Query("select * from book_sources where bookSourceUrl = :key")
    fun getBookSource(key: String): BookSource?

    /**
     * 只判断是否有主脚本（JS 单文件书源），避免把几十上百 KB 的 mainJs 读进内存。
     * 书源不存在时返回 null。
     */
    @Query(
        "select case when (mainJs is not null and trim(mainJs) <> '') then 1 else 0 end " +
            "from book_sources where bookSourceUrl = :key",
    )
    fun hasMainJs(key: String): Int?

    @Query("select * from book_sources_part where bookSourceUrl = :key")
    fun getBookSourcePart(key: String): BookSourcePart?

    @Query("select count(*) from book_sources")
    fun allCount(): Int

    @Query("SELECT EXISTS(select 1 from book_sources where bookSourceUrl = :key)")
    fun has(key: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg bookSource: BookSource)

    @Update
    fun update(vararg bookSource: BookSource)

    @Delete
    fun delete(vararg bookSource: BookSource)

    @Query("delete from book_sources")
    fun deleteAll()

    @Query("delete from book_sources where bookSourceUrl = :key")
    fun delete(key: String)

    @Transaction
    fun delete(bookSources: List<BookSourcePart>) {
        for (bs in bookSources) {
            delete(bs.bookSourceUrl)
        }
    }

    @get:Query("select min(customOrder) from book_sources")
    val minOrder: Int

    @get:Query("select max(customOrder) from book_sources")
    val maxOrder: Int

    @get:Query(
        """select exists (select 1
        from book_sources group by customOrder having count(customOrder) > 1)""",
    )
    val hasDuplicateOrder: Boolean

    @Query("update book_sources set enabled = :enable where bookSourceUrl = :bookSourceUrl")
    fun enable(bookSourceUrl: String, enable: Boolean)

    @Transaction
    fun enable(enable: Boolean, bookSources: List<BookSourcePart>) {
        for (bs in bookSources) {
            enable(bs.bookSourceUrl, enable)
        }
    }

    @Query("update book_sources set enabledExplore = :enable where bookSourceUrl = :bookSourceUrl")
    fun enableExplore(bookSourceUrl: String, enable: Boolean)

    @Transaction
    fun enableExplore(enable: Boolean, bookSources: List<BookSourcePart>) {
        for (bs in bookSources) {
            enableExplore(bs.bookSourceUrl, enable)
        }
    }

    @Query(
        """update book_sources
        set customOrder = :customOrder where bookSourceUrl = :bookSourceUrl""",
    )
    fun upOrder(bookSourceUrl: String, customOrder: Int)

    @Transaction
    fun upOrder(bookSources: List<BookSourcePart>) {
        for (bs in bookSources) {
            upOrder(bs.bookSourceUrl, bs.customOrder)
        }
    }

    fun upOrder(bookSource: BookSourcePart) {
        upOrder(bookSource.bookSourceUrl, bookSource.customOrder)
    }

    @Query(
        """update book_sources
        set bookSourceGroup = :bookSourceGroup where bookSourceUrl = :bookSourceUrl""",
    )
    fun upGroup(bookSourceUrl: String, bookSourceGroup: String)

    @Transaction
    fun upGroup(bookSources: List<BookSourcePart>) {
        for (bs in bookSources) {
            bs.bookSourceGroup?.let { upGroup(bs.bookSourceUrl, it) }
        }
    }

    private fun dealGroups(list: List<String>): List<String> {
        val groups = linkedSetOf<String>()
        list.forEach {
            it.splitNotBlank(AppPattern.splitGroupRegex).forEach { group ->
                groups.add(group)
            }
        }
        val savedOrder = SourceConfig.getBookSourceGroupOrder()
        if (savedOrder.isEmpty()) {
            return groups.sortedWith { o1, o2 ->
                o1.cnCompare(o2)
            }
        }
        val orderMap = savedOrder.withIndex().associate { it.value to it.index }
        val orderedGroups = groups.sortedWith { o1, o2 ->
            val order1 = orderMap[o1] ?: Int.MAX_VALUE
            val order2 = orderMap[o2] ?: Int.MAX_VALUE
            order1.compareTo(order2)
        }
        return orderedGroups
    }

    fun allGroups(): List<String> = dealGroups(allGroupsUnProcessed)

    fun allEnabledGroups(): List<String> = dealGroups(allEnabledGroupsUnProcessed)

    fun flowGroups(): Flow<List<String>> = flowGroupsUnProcessed().map { list ->
        dealGroups(list)
    }.flowOn(IO)

    fun flowExploreGroups(): Flow<List<String>> = flowExploreGroupsUnProcessed().map { list ->
        dealGroups(list)
    }.flowOn(IO)

    fun flowEnabledGroups(): Flow<List<String>> = flowEnabledGroupsUnProcessed().map { list ->
        dealGroups(list)
    }.flowOn(IO)

    @Query("select * from book_sources where enabled = 1 and homepageModules is not null and homepageModules != '' order by customOrder asc")
    fun flowHomepageSources(): Flow<List<BookSource>>

    @Query("select * from book_sources where enabled = 1 and exploreUrl is not null and exploreUrl != '' order by customOrder asc")
    fun flowExploreSources(): Flow<List<BookSource>>

    @Query("SELECT bookSourceUrl, bookSourceName, bookSourceGroup, exploreUrl, homepageModules FROM book_sources WHERE enabled = 1 AND exploreUrl IS NOT NULL AND exploreUrl != '' ORDER BY customOrder ASC")
    fun flowExploreSourcesLite(): Flow<List<BookSourceExploreLite>>
}
