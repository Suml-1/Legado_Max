package io.legado.app.ui.menu

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.menu.MenuItemImpl
import io.legado.app.R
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
@SuppressLint("RestrictedApi")
class OverflowMenuManager(private val activity: AppCompatActivity) {

    /** 受管项：[id] 只在运行期用，[name]（资源 entry name）才是持久化键 */
    private class ManagedItem(val id: Int, val name: String, val defaultTitle: String)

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
    /** 被我们改成自定义名的项：取消改名时要还原默认名，其它项的标题归页面管 */
    private val renamedItems = mutableSetOf<String>()
    /** 被我们藏起来的项：取消隐藏时要主动放出来，因为页面不一定每次打开都重设这一项 */
    private val hiddenItems = mutableSetOf<String>()

    fun onMenuCreated(menu: Menu) {
        this.menu = menu
        managedItems = captureManagedItems(menu)
        val config = currentConfig()
        // CATEGORY_SECONDARY 保证入口永远排在默认分类的溢出项之后，且不参与排序、不可隐藏
        val entry = menu.findItem(R.id.menu_manage_overflow)
            ?: menu.add(Menu.CATEGORY_SECONDARY, R.id.menu_manage_overflow, 0, R.string.manage_menu)
        // 构建时先按当前可见数给个初值，免得项很少的页面一进来就多出三点按钮；打开时再按最终可见数修正
        entry.isVisible = OverflowMenuConfig.shouldShowManageEntry(
            managedItems.count { menu.findItem(it.id)?.isVisible == true },
            config,
        )
        renamedItems.clear()
        hiddenItems.clear()
        applyOrderAndTitles()
    }

    fun onMenuOpened(menu: Menu) {
        // onMenuOpened 也会因其它菜单触发，只处理本页的顶栏菜单
        if (menu !== this.menu) return
        val config = currentConfig()
        var visibleCount = 0
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            if (managed.name in config.hidden) {
                item.isVisible = false
                hiddenItems += managed.name
                continue
            }
            // 页面可能每次打开都重写标题（如漫画页的速度值），改名要以用户为准
            OverflowMenuConfig.normalizeTitle(config.titles[managed.name])?.let { item.title = it }
            if (item.isVisible) visibleCount++
        }
        menu.findItem(R.id.menu_manage_overflow)?.isVisible =
            OverflowMenuConfig.shouldShowManageEntry(visibleCount, config)
    }

    fun showManageDialog() {
        val menu = menu ?: return
        val names = ArrayList<String>(managedItems.size)
        val titles = ArrayList<String>(managedItems.size)
        for (managed in managedItems) {
            // 排序重插后 id 不变，findItem 仍能命中；找不到说明页面自己删掉了这项，跳过
            if (menu.findItem(managed.id) == null) continue
            names += managed.name
            titles += managed.defaultTitle
        }
        if (names.isEmpty()) return
        val dialog = OverflowMenuManageDialog.newInstance(pageKey, names, titles)
        dialog.setOnDismissListener { applyOrderAndTitles() }
        activity.showDialogFragment(dialog)
    }

    private fun currentConfig(): OverflowPageConfig =
        OverflowMenuConfig.getPageConfig(activity, pageKey)

    private fun captureManagedItems(menu: Menu): List<ManagedItem> {
        val result = mutableListOf<ManagedItem>()
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            val impl = item as? MenuItemImpl ?: continue
            // requiresOverflow 即 XML 里 showAsAction="never"；ifRoom 项是否进溢出区取决于空间，不碰
            if (!impl.requiresOverflow() || item.hasSubMenu()) continue
            val name = runCatching { activity.resources.getResourceEntryName(item.itemId) }
                .getOrNull() ?: continue
            result += ManagedItem(item.itemId, name, item.title.toString())
        }
        return result
    }

    /**
     * 把用户的顺序与自定义名写到当前菜单上，并放出已取消隐藏的项。
     * 菜单未打开时调用：构建时一次，管理弹窗关闭后一次。
     */
    private fun applyOrderAndTitles() {
        val menu = menu ?: return
        val config = currentConfig()
        val defaultOrder = managedItems.map { it.name }
        val ordered = OverflowMenuConfig.applyOrder(defaultOrder, config.order) { it }
        if (ordered != defaultOrder) {
            reorder(menu, ordered, config)
        } else {
            applyTitles(menu, config)
        }

        val iterator = hiddenItems.iterator()
        while (iterator.hasNext()) {
            val name = iterator.next()
            if (name in config.hidden) continue
            findByName(name)?.isVisible = true
            iterator.remove()
        }
    }

    private fun reorder(menu: Menu, orderedNames: List<String>, config: OverflowPageConfig) {
        applyTitles(menu, config)
        // 先快照再移除，最后按用户顺序依次加回：后加的项排在同序号的现有项之后，
        // 所以用下标当序号就能得到目标顺序；未受管的项保持原位不动
        val snapshots = LinkedHashMap<String, ItemSnapshot>()
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            snapshots[managed.name] = ItemSnapshot(item)
            menu.removeItem(managed.id)
        }
        orderedNames.forEachIndexed { index, name ->
            snapshots[name]?.addTo(menu, index)
        }
    }

    private fun applyTitles(menu: Menu, config: OverflowPageConfig) {
        for (managed in managedItems) {
            val item = menu.findItem(managed.id) ?: continue
            val title = OverflowMenuConfig.normalizeTitle(config.titles[managed.name])
            if (title != null) {
                item.title = title
                renamedItems += managed.name
            } else if (managed.name in renamedItems) {
                item.title = managed.defaultTitle
                renamedItems -= managed.name
            }
        }
    }

    private fun findByName(name: String): MenuItem? =
        managedItems.firstOrNull { it.name == name }?.let { menu?.findItem(it.id) }
}
