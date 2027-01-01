package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssSourceLite
import io.legado.app.utils.cnCompare
import io.legado.app.utils.mergeFilteredOrder
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
/**
 * RSS源数据访问接口
 */
@Dao
interface RssSourceDao {

    @Query("select * from rssSources where sourceUrl = :key")
    fun getByKey(key: String): RssSource?

    @Query("select * from rssSources where sourceUrl in (:sourceUrls)")
    fun getRssSources(vararg sourceUrls: String): List<RssSource>

    @get:Query("SELECT * FROM rssSources order by customOrder")
    val all: List<RssSource>

    @get:Query("SELECT sourceUrl, sourceName, sourceGroup, rulePubDate FROM rssSources ORDER BY customOrder")
    val allLite: List<RssSourceLite>

    @get:Query("select count(sourceUrl) from rssSources")
    val size: Int

    @Query("SELECT * FROM rssSources ORDER BY customOrder, rowid")
    fun flowAll(): Flow<List<RssSource>>

    @Query("SELECT sourceUrl, sourceName, sourceGroup, rulePubDate FROM rssSources ORDER BY customOrder")
    fun flowAllLite(): Flow<List<RssSourceLite>>

    @Query(
        """SELECT * FROM rssSources
        where sourceName like '%' || :key || '%' 
        or sourceUrl like '%' || :key || '%' 
        or sourceGroup like '%' || :key || '%'
        or sourceComment like '%' || :key || '%'
        order by customOrder, rowid"""
    )
    fun flowSearch(key: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where (sourceGroup = :key
        or sourceGroup like :key || ',%' 
        or sourceGroup like  '%,' || :key
        or sourceGroup like  '%,' || :key || ',%')
        order by customOrder, rowid"""
    )
    fun flowGroupSearch(key: String): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources WHERE enabled = 1 ORDER BY customOrder, rowid")
    fun flowEnabled(): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources WHERE enabled = 0 ORDER BY customOrder, rowid")
    fun flowDisabled(): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources WHERE loginUrl IS NOT NULL AND loginUrl != '' ORDER BY customOrder, rowid")
    fun flowLogin(): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources WHERE sourceGroup IS NULL OR sourceGroup = '' OR sourceGroup LIKE '%未分组%' ORDER BY customOrder, rowid")
    fun flowNoGroup(): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where enabled = 1 
        and (sourceName like '%' || :searchKey || '%' 
            or sourceGroup like '%' || :searchKey || '%' 
            or sourceUrl like '%' || :searchKey || '%'
            or sourceComment like '%' || :searchKey || '%') 
        order by customOrder"""
    )
    fun flowEnabled(searchKey: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where enabled = 1 and (sourceGroup = :searchKey
        or sourceGroup like :searchKey || ',%' 
        or sourceGroup like  '%,' || :searchKey
        or sourceGroup like  '%,' || :searchKey || ',%') 
        order by customOrder"""
    )
    fun flowEnabledByGroup(searchKey: String): Flow<List<RssSource>>

    @Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> ''")
    fun flowGroupsUnProcessed(): Flow<List<String>>

    @Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> '' and enabled = 1")
    fun flowEnabledGroupsUnProcessed(): Flow<List<String>>

    @get:Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> ''")
    val allGroupsUnProcessed: List<String>

    @get:Query("select min(customOrder) from rssSources")
    val minOrder: Int

    @get:Query("select max(customOrder) from rssSources")
    val maxOrder: Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg rssSource: RssSource)

    @Update
    fun update(vararg rssSource: RssSource)

    @Delete
    fun delete(vararg rssSource: RssSource)

    @Query("delete from rssSources")
    fun deleteAll()

    @Query("delete from rssSources where sourceUrl = :sourceUrl")
    fun delete(sourceUrl: String)

    @Query("delete from rssSources where sourceGroup like 'legado'")
    fun deleteDefault()

    @get:Query("select * from rssSources where sourceGroup is null or sourceGroup = ''")
    val noGroup: List<RssSource>

    @Query("select * from rssSources where sourceGroup like '%' || :group || '%'")
    fun getByGroup(group: String): List<RssSource>

    @Query("select exists(select 1 from rssSources where sourceUrl = :key)")
    fun has(key: String): Boolean

    @Query("update rssSources set enabled = :enable where sourceUrl = :sourceUrl")
    fun enable(sourceUrl: String, enable: Boolean)

    @Query("SELECT sourceUrl FROM rssSources ORDER BY customOrder, rowid")
    suspend fun sourceUrlsInManualOrder(): List<String>

    @Query(
        """UPDATE rssSources SET customOrder = :customOrder
           WHERE sourceUrl = :sourceUrl AND customOrder != :customOrder"""
    )
    suspend fun updateManualOrder(sourceUrl: String, customOrder: Int)

    /** 合并可见源的拖拽顺序，只更新排序列，避免覆盖保存前发生的其他编辑。 */
    @Transaction
    suspend fun saveManualOrder(orderedSourceUrls: List<String>) {
        val currentUrls = sourceUrlsInManualOrder()
        val reordered = mergeFilteredOrder(currentUrls, orderedSourceUrls) { it }
        if (reordered == currentUrls) return
        reordered.forEachIndexed { index, sourceUrl ->
            updateManualOrder(sourceUrl, index + 1)
        }
    }

    private fun dealGroups(list: List<String>): List<String> {
        val groups = linkedSetOf<String>()
        list.forEach {
            it.splitNotBlank(AppPattern.splitGroupRegex).forEach { group ->
                groups.add(group)
            }
        }
        return groups.sortedWith { o1, o2 ->
            o1.cnCompare(o2)
        }
    }

    fun allGroups(): List<String> = dealGroups(allGroupsUnProcessed)

    fun flowGroups(): Flow<List<String>> {
        return flowGroupsUnProcessed().map { list ->
            dealGroups(list)
        }.flowOn(IO)
    }

    fun flowEnabledGroups(): Flow<List<String>> {
        return flowEnabledGroupsUnProcessed().map { list ->
            dealGroups(list)
        }.flowOn(IO)
    }

}
