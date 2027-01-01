package io.legado.app.help.config

import android.content.Context
import android.os.Parcelable
import androidx.compose.runtime.Immutable
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.parcelize.Parcelize

/**
 * 一个受管菜单项的身份信息：[name] 是稳定标识（资源 entry name，持久化键），[defaultTitle] 是未改名时的名称。
 * 页面侧协调者从菜单里采集它，管理弹窗按它渲染列表；两边共用同一个类型，避免各写一份同形类。
 * 实现 Parcelable 是为了跨 DialogFragment 参数传递。
 */
@Immutable
@Parcelize
data class OverflowItemInfo(val name: String, val defaultTitle: String) : Parcelable

/**
 * 顶栏溢出菜单的按页配置：哪些项隐藏、显示顺序、自定义名称。
 *
 * 持久化约定（与划词菜单的 TextMenuConfig 一致）：
 * 页面键用 Activity 类名，菜单项键用资源的 entry name（如 "menu_add_bookmark"），
 * 绝不能存 R.id 数值——AAPT2 每次构建都会重新分配 ID，覆盖安装后旧配置会整体失效。
 */
data class OverflowPageConfig(
    val hidden: Set<String> = emptySet(),
    val order: List<String> = emptyList(),
    val titles: Map<String, String> = emptyMap(),
) {
    val isDefault: Boolean get() = hidden.isEmpty() && order.isEmpty() && titles.isEmpty()
}

/** 返回改名后的副本；[newTitle] 为空白表示恢复默认名 */
fun OverflowPageConfig.withTitle(name: String, newTitle: String?): OverflowPageConfig {
    val next = titles.toMutableMap()
    val normalized = OverflowMenuConfig.normalizeTitle(newTitle)
    if (normalized == null) next.remove(name) else next[name] = normalized
    return copy(titles = next)
}

/** 返回切换显隐后的副本 */
fun OverflowPageConfig.withHidden(name: String, isHidden: Boolean): OverflowPageConfig {
    val next = hidden.toMutableSet()
    if (isHidden) next += name else next -= name
    return copy(hidden = next)
}

/**
 * 顶栏溢出菜单配置的读写入口与纯逻辑：排序、标题归一化、「管理菜单」显隐规则、JSON 序列化。
 * 所有页面存同一个 JSON（Map<页面键, OverflowPageConfig>），读写都走这里的函数。
 */
object OverflowMenuConfig {

    /** 可见受管溢出项达到这个数才显示「管理菜单」；用户改过配置的页面不受此限制 */
    const val MIN_OVERFLOW_ITEMS_FOR_MANAGE_ENTRY = 6

    // ==================== 纯函数 ====================

    /**
     * 按用户保存的顺序重排。存储里已不存在的名字丢弃，没出现在存储里的新项按原顺序追加到末尾，
     * 这样后续版本新增菜单项时不会被旧配置挤丢。
     */
    fun <T> applyOrder(items: List<T>, order: List<String>, nameOf: (T) -> String): List<T> {
        if (order.isEmpty()) return items
        val byName = items.associateBy(nameOf)
        // distinct：手改的存储里同一名字出现两次时，不能让同一个项在菜单里出现两遍
        val ordered = order.distinct().mapNotNull { byName[it] }
        val remaining = items.filter { nameOf(it) !in order }
        return ordered + remaining
    }

    /**
     * 目标顺序决策：永远以 [defaultOrder]（菜单构建时采集的 XML 顺序）为基准套用户配置。
     * 签名刻意不接收菜单当前的实际顺序——"恢复默认"时配置为空，目标顺序即回到默认序，
     * 调用方拿它和实际顺序一比即知要不要重插；若拿当前顺序当基准，
     * 用户清空配置后已打乱的顺序会原样保持，恢复默认就失效了。
     */
    fun resolveTargetOrder(defaultOrder: List<String>, config: OverflowPageConfig): List<String> =
        applyOrder(defaultOrder, config.order) { it }

    /**
     * 重插决策：目标顺序与已应用顺序一致时返回 null（不动菜单，即使有项已被页面删除）；
     * 否则返回需要按顺序重新加入菜单的名字列表，页面已删除的项自动跳过，
     * 保证重插用的 order 下标连续。
     */
    fun resolveReorderPlan(
        targetOrder: List<String>,
        appliedOrder: List<String>,
        presentNames: Set<String>,
    ): List<String>? =
        if (targetOrder == appliedOrder) {
            null
        } else {
            targetOrder.filter { it in presentNames }
        }

    /** 去首尾空白；纯空白视为"未改名" */
    fun normalizeTitle(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

    /** 弹窗与菜单统一用这个取显示标题：自定义名优先，否则默认名 */
    fun displayTitle(name: String, config: OverflowPageConfig, defaultTitle: String): String =
        normalizeTitle(config.titles[name]) ?: defaultTitle

    /**
     * 是否显示「管理菜单」入口。
     * 可见项达到阈值才显示；但只要用户改过该页配置就一直显示，否则把项藏到阈值以下后就再也进不来。
     */
    fun shouldShowManageEntry(visibleOverflowCount: Int, config: OverflowPageConfig): Boolean =
        visibleOverflowCount >= MIN_OVERFLOW_ITEMS_FOR_MANAGE_ENTRY || !config.isDefault

    /**
     * 用户隐藏某项时，要记下"页面自己决定的可见性"，取消隐藏时才能还原。
     * 每次打开菜单都会重新采集，而第二次起这一项已经被我们藏成不可见了，不能直接记当前值：
     * - [previous] 为 null 是第一次藏，此刻的可见性就是页面的决定；
     * - 此后若它又可见了，说明页面这次重新设成了可见，更新为可见；
     * - 否则保持原记录，不把我们自己的"不可见"当成页面的决定。
     */
    fun resolvePriorVisibility(previous: Boolean?, currentlyVisible: Boolean): Boolean = when {
        previous == null -> currentlyVisible
        currentlyVisible -> true
        else -> previous
    }

    fun serialize(configs: Map<String, OverflowPageConfig>): String = GSON.toJson(configs)

    /**
     * 解析持久化的 JSON。任何坏数据都回退为空配置，不能让一个损坏的偏好把菜单打开流程带崩。
     * GSON 反序列化 Kotlin 类不走构造函数，缺的字段是 null 而不是默认值，所以要经过 [RawPageConfig] 兜一遍。
     */
    fun parse(json: String?): Map<String, OverflowPageConfig> {
        if (json.isNullOrBlank()) return emptyMap()
        val raw = GSON.fromJsonObject<Map<String, RawPageConfig?>>(json).getOrNull()
            ?: return emptyMap()
        return raw.mapValues { (_, page) ->
            val p = page ?: return@mapValues OverflowPageConfig()
            OverflowPageConfig(
                hidden = p.hidden ?: emptySet(),
                order = p.order ?: emptyList(),
                titles = p.titles ?: emptyMap(),
            )
        }
    }

    fun resetPage(
        configs: Map<String, OverflowPageConfig>,
        pageKey: String,
    ): Map<String, OverflowPageConfig> = configs.toMutableMap().apply { remove(pageKey) }

    private data class RawPageConfig(
        val hidden: Set<String>? = null,
        val order: List<String>? = null,
        val titles: Map<String, String>? = null,
    )

    // ==================== 偏好读写 ====================

    fun getPageConfig(context: Context, pageKey: String): OverflowPageConfig =
        readAll(context)[pageKey] ?: OverflowPageConfig()

    /** 就地更新某一页；更新后等于默认值时直接删键，避免存一堆空配置 */
    fun updatePageConfig(
        context: Context,
        pageKey: String,
        transform: (OverflowPageConfig) -> OverflowPageConfig,
    ) {
        val configs = readAll(context).toMutableMap()
        val updated = transform(configs[pageKey] ?: OverflowPageConfig())
        if (updated.isDefault) configs.remove(pageKey) else configs[pageKey] = updated
        context.putPrefString(PreferKey.overflowMenuConfig, serialize(configs))
    }

    fun resetPageConfig(context: Context, pageKey: String) {
        val configs = resetPage(readAll(context), pageKey)
        context.putPrefString(
            PreferKey.overflowMenuConfig,
            if (configs.isEmpty()) "" else serialize(configs),
        )
    }

    private fun readAll(context: Context): Map<String, OverflowPageConfig> =
        parse(context.getPrefString(PreferKey.overflowMenuConfig))
}
