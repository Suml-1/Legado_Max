package io.legado.app.ui.menu

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuItemImpl
import io.legado.app.R
import io.legado.app.help.config.OverflowItemInfo
import io.legado.app.help.config.OverflowMenuConfig
import io.legado.app.help.config.OverflowPageConfig
import io.legado.app.ui.widget.components.dialog.OverflowMenuManageDialog
import io.legado.app.utils.showDialogFragment

/**
 * 顶栏溢出菜单管理的页面侧协调者：由 BaseActivity 在菜单构建、打开、点击三个时机调用。
 * 只有把 [BaseActivity.overflowMenuManaged] 置为 true 的页面才会创建并使用它。
 *
 * 钩子分工（AppCompat 1.7.1 Toolbar 路径已核实）：
 * - 每次打开溢出菜单前依次回调 onPrepareOptionsMenu → onMenuOpened，然后才构建弹窗适配器，
 *   所以在 onMenuOpened 里改可见性/标题一定生效；页面自己的显隐逻辑都在 super 调用之前做完，
 *   BaseActivity 的 onMenuOpened 又在 super 里，因此隐藏/改名一定晚于页面逻辑。
 * - MenuItem 的顺序在加入菜单时就固定（没有 setOrder），排序只能在菜单未打开时
 *   "整体移除再按新顺序加回"，所以在菜单构建时和弹窗关闭后各做一次。
 * - 带子菜单的项无法重建，不纳入管理。
 */
// RestrictedApi：判断一项是否"只进溢出区"要用 MenuItemImpl.requiresOverflow()，它是 appcompat 的受限 API，
// 但没有替代方案（MenuExtensions 着色时同样依赖它）；只读这一个方法，不碰其它内部状态
@SuppressLint("RestrictedApi")
class OverflowMenuManager(
    private val activity: AppCompatActivity,
    /** 页面声明永远不出现的项（见 BaseActivity.overflowMenuUnmanagedItemIds），采集时直接跳过 */
    private val unmanagedItemIds: Set<Int> = emptySet(),
) {

    /** 受管项：[id] 只在运行期用，[info] 里的 name 才是持久化键 */
    private class ManagedItem(val id: Int, val info: OverflowItemInfo)

    /** 重插菜单项前的属性快照；MenuItem 被移除后对象仍可读，但为了顺序清晰先拍快照再移除 */
    private class ItemSnapshot(item: MenuItem) {
        val groupId = item.groupId
        val itemId = item.itemId
        val title: CharSequence = item.title ?: ""
        val titleCondensed: CharSequence? = item.titleCondensed
        val icon = item.icon
        val isCheckable = item.isCheckable
        val isChecked = item.isChecked
        val isVisible = item.isVisible
        val isEnabled = item.isEnabled
        val intent: Intent? = item.intent
        // contentDescription / tooltipText 是 API 26 才有的属性
        val contentDescription = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            item.contentDescription
        } else {
            null
        }
        val tooltipText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            item.tooltipText
        } else {
            null
        }

        fun addTo(menu: Menu, order: Int): MenuItem {
            val added = menu.add(groupId, itemId, order, title)
            titleCondensed?.let { added.titleCondensed = it }
            icon?.let { added.icon = it }
            added.isCheckable = isCheckable
            added.isChecked = isChecked
            added.isVisible = isVisible
            added.isEnabled = isEnabled
            intent?.let { added.intent = it }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                contentDescription?.let { added.contentDescription = it }
                tooltipText?.let { added.tooltipText = it }
            }
            return added
        }
    }

    private val pageKey: String get() = activity.javaClass.simpleName

    private var menu: Menu? = null
    private var managedItems: List<ManagedItem> = emptyList()
    /** XML 里的默认顺序：目标顺序永远以它为基准套用户配置，这样"恢复默认"也能算回原序 */
    private var defaultOrder: List<String> = emptyList()
    /** 当前菜单里受管项的实际顺序；与目标顺序不一致时才重插 */
    private var appliedOrder: List<String> = emptyList()
    /** 被我们改成自定义名的项：取消改名时要还原默认名，其它项的标题归页面管 */
    private val renamedItems = mutableSetOf<String>()
    /** 被我们藏起来的项 → 藏之前的可见性。取消隐藏时要还原成页面自己的决定，而不是一律放出 */
    private val hiddenItems = mutableMapOf<String, Boolean>()

    fun onMenuCreated(menu: Menu) {
        this.menu = menu
        managedItems = captureManagedItems(menu)
        appliedOrder = managedItems.map { it.info.name }
        defaultOrder = appliedOrder
        val config = currentConfig()
        // order 参数用 CATEGORY_SECONDARY（groupId 传 0）：它决定排序权重，保证入口永远排在默认分类的溢出项之后，
        // 且不参与排序、不可隐藏
        val entry = menu.findItem(R.id.menu_manage_overflow)
            ?: menu.add(0, R.id.menu_manage_overflow, Menu.CATEGORY_SECONDARY, R.string.manage_menu)
        // 构建时先按当前可见数给个初值，免得项很少的页面一进来就多出三点按钮；打开时再按最终可见数修正
        entry.isVisible = OverflowMenuConfig.shouldShowManageEntry(
            managedItems.count { menu.findItem(it.id)?.isVisible == true },
            config,
        )
        renamedItems.clear()
        hiddenItems.clear()
        syncUserConfigToMenu()
    }

    fun onMenuOpened(menu: Menu) {
        // onMenuOpened 也会因其它菜单触发，只处理本页的顶栏菜单
        if (menu !== this.menu) return
        val config = currentConfig()
        var visibleCount = 0
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            if (managed.info.name in config.hidden) {
                // 页面逻辑刚跑过。先按规则更新"页面自己的可见性"记录，再藏
                hiddenItems[managed.info.name] = OverflowMenuConfig.resolvePriorVisibility(
                    hiddenItems[managed.info.name],
                    item.isVisible,
                )
                item.isVisible = false
                continue
            }
            // 页面可能每次打开都重写标题（如漫画页的速度值），改名要以用户为准
            customTitleOf(config, managed)?.let { item.title = it }
            if (item.isVisible) visibleCount++
        }
        menu.findItem(R.id.menu_manage_overflow)?.isVisible =
            OverflowMenuConfig.shouldShowManageEntry(visibleCount, config)
    }

    fun showManageDialog() {
        val menu = menu ?: return
        val infos = ArrayList<OverflowItemInfo>(managedItems.size)
        for (managed in managedItems) {
            // 排序重插后 id 不变，findItem 仍能命中；找不到说明页面自己删掉了这项，跳过
            if (menu.findItem(managed.id) == null) continue
            infos += managed.info
        }
        if (infos.isEmpty()) return
        val dialog = OverflowMenuManageDialog.newInstance(pageKey, infos)
        dialog.setOnDismissListener { syncUserConfigToMenu() }
        activity.showDialogFragment(dialog)
    }

    private fun currentConfig(): OverflowPageConfig =
        OverflowMenuConfig.getPageConfig(activity, pageKey)

    private fun customTitleOf(config: OverflowPageConfig, managed: ManagedItem): String? =
        OverflowMenuConfig.normalizeTitle(config.titles[managed.info.name])

    private fun captureManagedItems(menu: Menu): List<ManagedItem> {
        val result = mutableListOf<ManagedItem>()
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            val impl = item as? MenuItemImpl ?: continue
            // requiresOverflow 即 XML 里 showAsAction="never"；ifRoom 项是否进溢出区取决于空间，不碰
            if (!impl.requiresOverflow() || item.hasSubMenu()) continue
            if (item.itemId in unmanagedItemIds) continue
            val name = runCatching { activity.resources.getResourceEntryName(item.itemId) }
                .getOrNull() ?: continue
            result += ManagedItem(item.itemId, OverflowItemInfo(name, item.title.toString()))
        }
        return result
    }

    /**
     * 把用户的顺序与自定义名写到当前菜单上，并放出已取消隐藏的项。
     * 菜单未打开时调用：构建时一次，管理弹窗关闭后一次。
     */
    private fun syncUserConfigToMenu() {
        val menu = menu ?: return
        val config = currentConfig()
        applyTitles(menu, config)
        val target = OverflowMenuConfig.resolveTargetOrder(defaultOrder, config)
        val presentNames = managedItems.mapNotNull { managed ->
            menu.findItem(managed.id)?.let { managed.info.name }
        }.toSet()
        val plan = OverflowMenuConfig.resolveReorderPlan(target, appliedOrder, presentNames)
        if (plan != null) {
            reorder(menu, plan)
            appliedOrder = target
        }

        val iterator = hiddenItems.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key in config.hidden) continue
            findByName(entry.key)?.isVisible = entry.value
            iterator.remove()
        }
    }

    private fun reorder(menu: Menu, orderedNames: List<String>) {
        // 先快照再移除，最后按用户顺序依次加回：后加的项排在同序号的现有项之后，
        // 所以用下标当序号就能得到目标顺序；未受管的项保持原位不动
        val snapshots = LinkedHashMap<String, ItemSnapshot>()
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            snapshots[managed.info.name] = ItemSnapshot(item)
            menu.removeItem(managed.id)
        }
        orderedNames.forEachIndexed { index, name ->
            snapshots[name]?.addTo(menu, index)
        }
    }

    private fun applyTitles(menu: Menu, config: OverflowPageConfig) {
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            val title = customTitleOf(config, managed)
            if (title != null) {
                item.title = title
                renamedItems += managed.info.name
            } else if (managed.info.name in renamedItems) {
                item.title = managed.info.defaultTitle
                renamedItems -= managed.info.name
            }
        }
    }

    private fun findByName(name: String): MenuItem? =
        managedItems.firstOrNull { it.info.name == name }?.let { menu?.findItem(it.id) }
}
