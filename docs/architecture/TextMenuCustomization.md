# 文本菜单项自定义功能说明

> 适用范围：阅读页文本选择菜单的自定义配置（显示/隐藏、排序、改名、折叠数量、其他应用菜单）。
> 状态：**有效**。实现以代码为准：`app/src/main/java/io/legado/app/ui/book/read/` 下的 `TextMenuConfig.kt`、`TextMenuConfigDialog.kt`、`TextActionMenu.kt`。
> 菜单项 ID 与 `res/menu/content_select_action.xml` 对应。

## 功能概述

允许用户自定义阅读页文本选择菜单：

- **显示/隐藏**：取消勾选即隐藏，再勾选恢复。
- **排序**：长按拖动调整顺序。
- **改名**：点编辑图标修改菜单项显示名称，留空恢复默认名。
- **折叠数量**：折叠模式下直接显示的菜单项数量（`textMenuVisibleCount`，默认 7，范围 3–10），超出部分进「更多」溢出。
- **其他应用菜单**（Android 6.0+ 的 `ACTION_PROCESS_TEXT` 系统菜单）：同样支持隐藏、改名与重置。
- **重置默认**：一键恢复所有默认配置。

## 入口

- 文本菜单里的「菜单配置」项（`menu_text_menu_config`，是否显示本身也受本配置管理）。
- 阅读界面更多设置（`MoreConfigDialog`）中打开 `TextMenuConfigDialog`。

UI 载体：Compose 弹窗 `TextMenuConfigDialog`（`BaseComposeDialogFragment`），含主配置页与「其他应用菜单配置」子页 `ProcessTextConfigContent`。

## 实现原理

1. **配置存储**：`TextMenuConfig`（object）读写 SharedPreferences（`PreferKey`），无独立设置页/Fragment。
2. **菜单过滤**：`TextActionMenu.reloadMenuItems()` 在每次弹出菜单时读取配置——按 `getMenuItemOrder` 重排、过滤 `getHiddenMenuItemIds`、套用 `getCustomMenuTitle`、按 `getTextMenuVisibleCount` 切分直接显示与溢出两段。修改配置后重新打开菜单即生效。
3. **系统文本处理菜单**（Android 6.0+）的隐藏/改名由 `TextMenuConfig` 的 ProcessText 系列方法管理，与本菜单共用配置弹窗。

## 持久化约定（重要）

所有配置均以菜单项的**资源 entry name**（如 `"menu_replace"`）作为稳定标识存储，绝不存 `R.id` 数值——AAPT2 每次构建会重新分配 ID，存数值会导致覆盖安装后配置失效。旧版本以数字 ID 存的配置读取时无法映射，回退默认。其他应用菜单项以 `包名/类名` 作为 key，本身跨版本稳定。

## 主要 API（`TextMenuConfig`）

| 用途                           | 方法                                                                                    |
| ------------------------------ | --------------------------------------------------------------------------------------- |
| 取全部菜单项（已按自定义排序） | `getAllMenuItems(context)`                                                              |
| 取/设隐藏项 ID 集合            | `getHiddenMenuItemIds` / `setHiddenMenuItemIds`                                         |
| 切换单项显示状态               | `toggleMenuItem(context, itemId)`                                                       |
| 取/设自定义标题                | `getCustomMenuTitle` / `setCustomMenuTitle`（留空即恢复默认）                           |
| 取/设折叠模式直接显示数量      | `getTextMenuVisibleCount` / `setTextMenuVisibleCount`                                   |
| 重置为默认配置                 | `resetToDefault(context)`                                                               |
| 其他应用菜单同款方法           | `getHiddenProcessTextItems` / `setCustomProcessTextTitle` / `resetProcessTextConfig` 等 |

## 注意事项

1. 菜单项显示顺序由 `TextMenuConfig.ALL_MENU_ITEMS` 及用户自定义排序决定；配置里未收录的新菜单项自动追加到末尾。
2. 折叠模式下可见项少于直接显示数量时不显示「更多」按钮。
3. 系统文本处理菜单的入口本身（`onInitializeMenu` 注入）不受隐藏配置影响，但其下每个应用菜单项可单独隐藏。
4. 弹窗文案走字符串资源（`more_options`、`text_menu_reset_done` 等），支持多语言。
