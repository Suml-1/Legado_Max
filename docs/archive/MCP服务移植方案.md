# MCP 服务移植方案（参考 Legado_NG/main）

> 状态：**待实施**（一次性方案文档；落地后按 CLAUDE.md「计划/方案文档的收尾」`git mv` 到 `docs/archive/`）
> 参考分支：`NG_main`（`Legado_NG` → `joestar817/legado_NG`，本地跟踪 `Legado_NG/main`）
> 目标分支：`main`（本仓库，HEAD `fcb8fc66081`）

---

## 0. 结论先行

1. **不能合并、不能 cherry-pick**。`git merge-base main NG_main` 为空：两分支**无共同祖先**，`app/src/main` 有 1881 个文件不同、27 万行插入。只能「按文件抄写 + 编译驱动适配」。
2. **MCP 主代码约 6900 行**（16 个 `web/mcp` 文件 + `service/McpService.kt`），注册 **116 个工具**。本方案保留 **102 个**，裁剪 14 个（8 个依赖 AI 子系统、6 个依赖角色卡），3 个网络日志工具改为**换数据源实现**；另外本分支书架有**标签/智能标签**能力（NG 没有），按 §2.4 新增 **13 个标签工具**，最终 **115 个工具**。
3. **不新增任何三方依赖**：NanoHTTPD 2.3.1、Gson 2.13.2 两边都有；MCP 本身不需要新库。
4. **不改数据库**：裁剪 AI/角色卡后 DB 仍是 v103，无 Room 迁移、无 schema 变更。
5. 主要适配面只有 6 处（搜索回调签名、章节缓存 API、网络日志数据源、字典规则/分组 DAO 形态、发现分类渲染角色、服务开关 UI 落位），其余核心 API（`BookHelp`/`ReadBook`/`WebBook`/`Rss`/`Debug`/`AppLog`/`SourceHelp`）两边签名一致。
6. **MCP 的设置入口只有一个**：「我的 → 精准管理 → MCP 服务管理」（新页 `McpManageActivity`）。启停、端口、访问地址、运行状态、工具模块开关全部收在这里；不在「我的」首屏设置里加行，也不复用 Web 服务的开关形态（方案早期版本曾计划放「我的」页与「其他设置」，已废弃）。

---

## 1. 差异分析

### 1.1 仓库基线与目录结构

| 维度 | 本分支 `main` | `NG_main` | 影响 |
| --- | --- | --- | --- |
| 共同祖先 | — | — | 无；无法 merge/rebase/cherry-pick |
| 提交数 | 2590 | 493 | 本分支历史更长，NG 是在另一条线上演进 |
| `web/mcp` | **空目录**（未跟踪，疑似早前占位） | 16 个文件，约 380 KB | 直接在该目录落位 |
| AI 子系统 | **完全不存在**（无 `help/ai`、无 `AiChatConversation`/`AiChatMessageNode`/`AgentMemory`/`AiProviderStore`/`AiTtsStoryboardHelper`、无 `PreferKey.aiInternalMcp`） | 完整 | AI 相关工具全部裁剪 |
| 角色卡 | **不存在**（无 `BookCharacter`/`BookCharacterProfile`/`bookCharacterDao`） | 完整 | 6 个角色卡工具裁剪 |
| 书架标签体系 | **本分支独有**：`Book.customTag` + 分组标签配置/隐藏配置（`AppConfig.bookshelfGroupTags`/`bookshelfHiddenTags`）+ 15 条智能标签规则（`SmartTag`/`SmartTagConfig`）+ 书架二级标签栏，UI 有独立管理页 `BookshelfTagManageActivity` | **无**（仅有 `Book.customTag` 原始字段的读写） | 需**新增** 13 个标签工具（§2.4），非移植 |
| `ui/design`（NgTheme/NgColorMath） | 无 | 有 | 服务配置页（`ServiceConfigFragment/Screen`）**不能直接抄** |
| 服务设置入口 | 「我的」页 Compose 面板（`ui/main/my/`）+ 「其他设置」偏好页；「精准管理」是 `PreferenceFragment` + 独立 Activity 的管理页集合 | 独立 `ServiceConfigFragment`（Compose + `NgSettingsItem`） | MCP 不复用这些入口，新增「精准管理 → MCP 服务管理」页（§3.3.1） |
| `model/BookCacheManager`、`help/exoplayer/AudioDownloadCache` | 无（本分支用 `CacheManifestHelper` + `BookHelp.hasContent/cachedMediaUrl`） | 有 | 缓存类工具适配 |
| `help/http/NetworkLog`（内存网络日志） | 无（本分支有 `UrlRecord` 表 + `UrlRecordInterceptor` + `DebugEventCenter(NETWORK)`） | 有 | 网络日志工具换数据源 |
| `docs/MCP_API.md`、`scripts/test_mcp_*.py` | 无 | 1331 行文档 + 3 个测试脚本 | 择要移植 |
| `assets/skills/book_scan/references/mcp_tools.md` | 无 | 有 | 属 NG 的 AI Skill 体系，不做 |

### 1.2 依赖与构建配置

| 项 | 本分支 | `NG_main` | MCP 影响 |
| --- | --- | --- | --- |
| NanoHTTPD | `2.3.1`（`libs.nanohttpd-nanohttpd`） | 同 | 无（MCP 的 HTTP 壳直接复用） |
| Gson | `2.13.2` | 同 | 无 |
| 新增依赖 | — | `quickjs-kt`（JS 引擎）、Hilt、Roborazzi、google-services | **均与 MCP 无关，禁止引入** |
| 混淆 | 保留混淆 + 精确 keep 规则 | `-dontobfuscate` | MCP 只用 `Map` 组 JSON，`GSON.fromJson(..., Book::class)` 已被 `-keep class **.data.entities.**` 覆盖；**仍需 release 包实测** |
| 单元测试依赖 | junit + mockk + coroutines-test + turbine | junit + robolectric | 移植的纯工具测试可直接跑 |
| Flavor | `appLegacy`/`appMax`/`appS` | 单包 | 新代码不涉及包名差异 |

### 1.3 核心模块（MCP 依赖面逐项核对）

| MCP 依赖 | 本分支状态 | 结论 |
| --- | --- | --- |
| `NanoHTTPD`、`Gson`、`BuildConfig` | ✅ | 直接使用 |
| `AppLog.logs/clear()`、`Debug.startDebug/callback/cancelDebug` | ✅ 签名一致 | 直接使用 |
| `BookHelp.getContent/hasContent/delContent/clearCache/getCacheDir` | ✅ | 直接使用 |
| `ReadBook.book/durChapterIndex/chapterSize/simulatedChapterSize` | ✅ | 直接使用 |
| `WebBook.exploreBookAwait/getBookInfoAwait`、`Rss.getArticles/getContent`、`RuleUpdate` | ✅ | 直接使用 |
| `SourceHelp.insertRssSource/deleteRssSources`、`ConcurrentRateLimiter.concurrentRecordMap`、`SharedJsScope`、`sortUrls/removeSortCache` | ✅ | 直接使用 |
| `SearchModel.CallBack` | ⚠️ **签名不同**：本分支多 `onSourceStatesChanged(records)`，`onSearchProgress` 参数为 `(completed,total,resultCount)` | 适配（实现空回调） |
| `BookCacheManager` / `AudioDownloadCache` | ❌ 不存在 | 适配到 `CacheManifestHelper.cachedMediaUrl` / `BookHelp.hasContent` / `BookHelp.delContent` |
| `NetworkLog` | ❌ 不存在 | 改数据源为 `DebugEventCenter.getLogsByCategory(NETWORK)`（500 条环形、含 URL/方法/状态码/耗时/请求头/Cookie/请求体≤1000） |
| `BookGroupDao.maxOrder/idsSum/canAddGroup`、`BookDao.lastReadBook`、`TxtTocRuleDao.maxOrder`、`ReplaceRuleDao.maxOrder` | ⚠️ 存在但为 `val`（NG 侧为函数调用） | 机械改调用写法 |
| `SearchBookDao.getEnabledByNameAuthor` | ❌（有 `getFirstByNameAuthor`） | 新增查询或改用现成方法 |
| `ReadingTimeTotalDao.totalReadTime` | ❌ 无该 DAO | 统计工具省略「总阅读时长」字段 |
| `ExploreKindBehavior`（`renderRole/isOpenableExploreCategory`，约 50 行） | ❌ 不存在 | 新增；`ExploreKind` 结构两边一致（`type: String` + `Type` 常量对象），可原样移植 |
| `help/ai/*`、`AiChat*`、`BookCharacter*` | ❌ | 裁剪 |

### 1.4 构建与启动流程

| 环节 | 本分支 | `NG_main` | 移植做法 |
| --- | --- | --- | --- |
| 服务形态 | `WebService : BaseService`，前台通知 + `NetworkChangedListener` + `EventBus.WEB_SERVICE` | 同构的 `McpService` | 以本分支 `WebService.kt` 为模板改写 `McpService` |
| HTTP 端口 | `webPort` 1122，WebSocket 占 `webPort+1`=1123 | MCP 独立端口 1124（`/mcp`、`/`） | 新增 `mcpPort` 默认 1124；**需校验不与 webPort / webPort+1 冲突** |
| 通知渠道 | `AppConst.channelIdWeb` | 同 | 复用 |
| 通知 ID | `WebService=105`，`AutoTaskService=109` | `McpService=109` | **取 110，避免与本分支 AutoTask 撞号** |
| Manifest | `<service .service.WebService foregroundServiceType="dataSync">` | 额外一条 `McpService` | 追加一条同形态声明 |
| 开关/设置入口 | Web 服务在「我的」页 `MySettingsScreen`（Compose 面板）+ 端口在「其他设置」；「精准管理」是 `PreferenceFragment`（`ui/config/PreciseManageFragment` + `pref_precise_manage.xml`），每个条目跳独立 Activity | `ServiceConfigFragment` 一个页面管 Web + MCP | **MCP 不复用 Web 的入口**：在「精准管理」加 `McpManageActivity` 承载全部 MCP 设置（§3.3.1） |
| 启动方式 | `WebService.start/serve()`，请求到达时 `serve()` 唤醒 | `McpService.start/serve()` 同构 | 原样保留 |

### 1.5 差异点与潜在冲突清单

| 编号 | 差异/冲突 | 等级 | 处理 |
| --- | --- | --- | --- |
| C1 | 无共同祖先，不能 merge | 高 | 逐文件抄写 + 编译修复 |
| C2 | AI 子系统缺失（DB 少 17 个版本的表） | 高 | 裁剪 8 个 AI 工具 + `McpInternalChannel`/`McpInternalToolCatalog`/`McpToolExecutionContext` |
| C3 | 角色卡实体/DAO 缺失 | 高 | 裁剪 6 个角色卡工具 |
| C4 | 服务开关 UI 体系不同（NgTheme 的 `ServiceConfigFragment` vs 本分支「我的」Compose 面板 +「精准管理」PreferenceFragment） | 中 | 不做首页设置行，改为「精准管理」下的独立 `McpManageActivity`（`BaseComposeActivity`） |
| C5 | `SearchModel.CallBack` 接口不同 | 中 | 实现新增回调 |
| C6 | 章节缓存 API 不同（`BookCacheManager` vs `CacheManifestHelper`） | 中 | 按本分支缓存清单改写 |
| C7 | 网络日志子系统不同（`NetworkLog` vs `DebugEventCenter`） | 中 | 换数据源，字段映射按本分支能力裁剪 |
| C8 | 默认端口 1124 与「webPort+1=1123」相邻，用户改端口可能撞 | 低 | 端口校验 + 启动失败提示 |
| C9 | 通知 ID 109 已被 `AutoTaskService` 占用 | 低 | 改 110 |
| C10 | 本分支保留混淆、NG 关闭混淆 | 中 | 不新增 keep 规则，但**必须出 release 包验证**工具 JSON 正常 |
| C11 | 标签/智能标签是本分支独有能力，NG 无对应工具 | 中 | 新增 13 个工具（§2.4），并抽出 `BookTagRepository` 让 UI 与工具共用同一套写语义 |

---

## 2. 功能范围

### 2.1 纳入范围（MCP 协议内核）

- JSON-RPC 2.0：`initialize` / `ping` / `tools/list` / `tools/call` / `resources/list` / `resources/templates/list` / `resources/read` / `prompts/list`，含批量请求与通知（无 `id`）。
- 传输：独立 NanoHTTPD，`POST /mcp` 与 `POST /`，`GET` 返回 405，非 MCP 路径 404。
- 资源：`legado://api/mcp`、`legado://schema/book-source`、`legado://schema/bookshelf`、`legado://schema/settings`、`legado://schema/discovery-subscription`。
- 开关：`BuildConfig.DEBUG` 默认开启，否则读 `PreferKey.mcpService`（与 NG 一致，避免正式包默认暴露写接口）。
- 工具模块开关：`PreferKey.mcpDisabledToolModules`（字符串集合，默认空 = 全部开启）。`tools/list` 过滤掉被禁用模块的工具，`tools/call` 对禁用模块直接返回错误。模块划分由 `McpToolCatalog` 提供（§3.3.1），是 NG `McpInternalToolCatalog` 的裁剪版：去掉 AI 模块与"内部写/需确认"语义；标签工具并入书架模块（用户决策：标签本就是书架子能力，不单列开关层级）。
- 统一返回结构：`{ok, upstream_endpoint, normalized_data, raw_upstream, warnings, session_id}` + `content/structuredContent/isError`。

### 2.2 工具清单与处置（NG 116 → 保留 102 + 新增 13 = 115）

| 模块 | 数量 | 处置 |
| --- | --- | --- |
| 通用（`legado_ping`、`legado_get_api_summary`） | 2 | 保留 |
| 书源（list/stats/get/explore_kinds/save/delete/set_enabled/debug/search） | 9 | 保留（`explore_kinds` 需新增 `renderRole`） |
| 发现（source_list/set_enabled/books/book_info） | 4 | 保留 |
| 订阅源（list/stats/get/save/import/export/delete/set_enabled/categories/debug） | 10 | 保留 |
| 订阅内容与库（article*/star*/read_record*/rule_subscription*） | 17 | 保留 |
| 书架（统计/图书/分组/目录/正文/检索/缓存/书签/阅读记录/换源预览/净化规则） | 38 | 保留（缓存 3 个工具需适配；`book_list`/`stats_get` 增加标签参数，见 §2.4.4） |
| 书架-角色卡 | 6 | **裁剪**（无实体/DAO） |
| 设置规则（txt toc/replace/dict/统计） | 16 | 保留（`maxOrder` 调用形态适配；省略总阅读时长） |
| 网络日志（list/get/clear） | 3 | 保留，**数据源换 `DebugEventCenter(NETWORK)`** |
| 调试日志（list/get/clear） | 3 | 保留 |
| AI（模型缓存/聊天历史×2/听书分镜） | 4 | **裁剪** |
| AI 记忆（status/search/upsert/batch_upsert） | 4 | **裁剪** |
| **书架标签（本分支新增）** | **13** | **新增实现**，见 §2.4 |

### 2.3 明确不做

- 内置 AI 通道（`McpInternalChannel`、`McpInternalToolCatalog`、`McpToolExecutionContext` 及按能力分组的权限模型）——本分支没有 AI 助手，没有消费方。
- 角色卡相关工具与数据。
- NG 的 `-dontobfuscate`、Hilt、Roborazzi、quickjs-kt 等构建体系变更。
- Web 前端（`modules/web`）不做 MCP 对接。

### 2.4 标签模块工具设计（本分支独有，参考分支无对应实现）

#### 2.4.1 数据与语义现状

| 概念 | 存储位置 | 代码入口 |
| --- | --- | --- |
| 书籍标签 | `Book.customTag`：逗号分隔纯文本，解析器把中英文逗号/分号/顿号/竖线/斜杠/空白都当分隔符 | `BookTagHelper.parse/join/parseSet/has`（已有单测） |
| 分组标签配置 | `AppConfig.bookshelfGroupTags`（pref JSON：`{groupId: [tag...]}`，**数组顺序即标签排序**） | `BookTagManagement`（合并/改名/剪枝）、`BookshelfTagManageViewModel` |
| 分组隐藏标签 | `AppConfig.bookshelfHiddenTags`（`{groupId: [tag...]}`，语义为隐藏集合） | 同上 |
| 智能标签 | **不落库**：15 条内置规则按书籍元数据实时判定，命中即视为标签 | `SmartTag`（规则表）、`SmartTagConfig`（总开关 + 禁用规则 id 黑名单）、`BookTagMatcher`（合并/计数/匹配） |
| 标签栏开关 | `AppConfig.showBookshelfTagBar`（默认关） | 显示配置，本次不建工具 |

**工具必须复刻的 7 条语义（否则与 App 行为不一致）**

1. **改名是全局的**：所有书籍 `customTag` + 所有分组的标签配置 + 所有隐藏配置一起改（`executeRenameTag`）；只改一个分组会留下"同名空标签"。
2. **删除是按分组的**：从该分组内书籍移除 + 从该分组配置与隐藏集合移除，**不动其他分组**（`executeDeleteTag`）。MCP 侧允许 `group_id=-1` 表示"对每个分组各执行一次"，这是便利超集，App UI 本身只提供按分组删除。
3. **新增标签只改分组配置**，不写书籍；标签因此能在没有书籍命中时仍保留在列表里。
4. **排序保留未列出的标签并追加到末尾**（`reorderTags`）。
5. 标签**大小写不敏感去重**，保留首次出现的大小写（`BookTagHelper`）。
6. 分组 id 取值：`-1` 全部、`-2` 本地、`-3` 音频、`-4` 网络未分组、`-5` 本地未分组、`-6` 视频、`-11` 更新失败、`>0` 自定义分组；`-100`（根分组）不可用。自定义 id 必须存在于 `book_groups`。
7. 书籍自定义标签写入时，若书属于用户分组，应把标签**注册进这些分组的标签配置**（与书籍详情页 `registerBookTags` 一致），否则标签只存在于书里、管理页看不到。

**读/写边界**：App 的标签管理页在 `loadTags()` 里会顺带剪掉孤儿配置并**写回偏好**；MCP 的读工具**不做写回**（读不应产生副作用），只在 `warnings` 里报告孤儿项数量。

**与 UI 的对齐口径**：语义必须一致（改名全局、按分组删除、排序保留未列出项），但**不要求 API 形状与 UI 一一对应**——工具可以更宽松（如 `group_id=-1` 批量删除、`mode=replace` 整体覆盖），只要结果与在 App 里逐步操作一致即可。

#### 2.4.2 工具清单（13 个，沿用 `bookshelf_*` 前缀）

| 工具 | 类型 | 主要参数 | 行为 / 返回 | 复用实现 |
| --- | --- | --- | --- | --- |
| `bookshelf_tag_list` | 读 | `group_ids`（数组；缺省=所有分组；传 `[-1]` 得到跨分组汇总视图）、`include_smart`(false)、`include_hidden`(true)、`keyword`、`offset/limit` | 逐分组返回 `tags[{tag, group_id, group_name, order, visible, assigned_count, source:custom\|smart\|both}]`、`total`、`next_offset` | `bookDao.allTagInfos` + 分组成员过滤 + `AppConfig.*` + `BookTagMatcher.countMatches` |
| `bookshelf_tag_stats_get` | 读 | 无 | 标签总数、分组数、无标签书籍数、每分组 `{group_id, group_name, tag_count, tagged_book_count}`、`smart_tags_enabled`、`tag_bar_enabled`、`orphan_groups` | 同上（一次全表遍历） |
| `bookshelf_tag_get` | 读 | `tag`、`group_id`(缺省 `-1`)、`offset/limit` | 配置项（visible/order）+ 命中书籍分页 `[{book_url, name, author, via:custom\|smart}]` | `BookTagHelper` + `BookTagMatcher.matches` |
| `bookshelf_book_tags_get` | 读 | `book_url`（或 `work_key`/`name`+`author`，复用 `resolveBook`）、`include_smart`(true) | `{custom_tag_raw, custom_tags[], smart_tags[{id,name}], all_tags[]}` | `BookTagHelper.parse` + `BookTagMatcher.bookTagNames` |
| `bookshelf_smart_tag_list` | 读 | 无 | 15 条 `{id, name, description, enabled, assigned_count}` + `smart_tags_enabled` | `SmartTag.resolve(context)` + `SmartTagConfig` |
| `bookshelf_book_tags_update` | 写 | `book_url`、`mode`=add\|remove\|replace\|clear、`tags[]` | 写入 `customTag` 并把新标签注册进书籍所属用户分组配置；返回 `{before[], after[]}` | `BookTagManagement.updateTag`/`BookTagHelper.join` + `bookDao.updateCustomTag` + 分组配置合并 |
| `bookshelf_tag_assign` | 写 | `tag`、`book_urls[]`(≤200)、`selected` | 批量勾选/取消（事务内），返回 `{updated, skipped, tag}` | 同 `saveAssignment` |
| `bookshelf_tag_create` | 写 | `group_id`、`tags[]`(≤50) | 追加进分组标签配置（去重保序），返回该分组最终列表 | `addTags` |
| `bookshelf_tag_rename` | 写 | `old_tag`、`new_tag` | **全局**改名：书籍 + 所有分组配置 + 隐藏配置；返回受影响书籍数与分组数 | `executeRenameTag` |
| `bookshelf_tag_delete` | 写 | `tag`、`group_id`（缺省 `-1` = 全部分组） | 该分组内移除书籍标签 + 配置 + 隐藏；`-1` 时对每个分组各执行一次；返回 `{books_updated, tag, group_id}` | `executeDeleteTag` |
| `bookshelf_tag_visibility_set` | 写 | `group_id`、`tag`、`visible` | 维护隐藏集合 | `setTagVisible` |
| `bookshelf_tag_reorder` | 写 | `group_id`、`ordered_tags[]` | 重排，未列出的追加末尾 | `reorderTags` |
| `bookshelf_smart_tag_set_enabled` | 写 | `enabled`、`rule_id`（省略=总开关） | 写总开关或单规则开关 | `SmartTagConfig.setEnabled/setRuleEnabled` |

**参数与体积约束**（防滥用，与既有工具口径一致）
- 单次 `tags` ≤ 50 个，单个标签 ≤ 50 字符，单本书标签串 ≤ 4096 字符。
- `book_urls` ≤ 200；`ordered_tags` ≤ 200。
- 所有写工具成功后 `postEvent(EventBus.BOOKSHELF_REFRESH, "")`，让书架/标签栏跟随刷新（与 ViewModel 一致）。
- 读工具用 `bookDao.allTagInfos` 一次性投影后在内存过滤（书架规模可控）；**不用** `customTag LIKE` 做匹配——会误命中子串且大小写不可控。

#### 2.4.3 与参考分支工具的边界

- `bookshelf_book_get` / `bookshelf_book_list` 返回的 `custom_tag` 是**原文只读**，保留不改；结构化标签信息请走 `bookshelf_book_tags_get`。
- `bookshelf_book_upsert` 接受完整 Book JSON（含 `customTag`），但它整本覆盖且**不维护分组标签配置**；文档中明确"标签操作请用标签工具"，避免两条写入路径语义不一致。
- 智能标签是**虚拟标签**：只能读取与开关，不能"打"到书上，也不会写进 `customTag`。
- 标签栏显示开关（`showBookshelfTagBar`）属于显示偏好，本次不建工具（如需再加 `bookshelf_tag_bar_set_enabled`）。

#### 2.4.4 对移植工具的扩展（不新增工具，只加参数）

书架页支持"按标签筛选"和"标签统计"，参考分支的对应工具没有这个能力，移植时需要把参数补上：

| 工具 | 扩展 | 语义 |
| --- | --- | --- |
| `bookshelf_book_list` | +`tag`、+`include_smart`(true) | `tag` 缺省=不按标签过滤；传具体标签=只返回命中该标签的书籍（`customTag` 命中，或启用中的智能规则命中，与标签栏口径一致）；传空字符串 `""`=只返回**无任何标签**的书籍。可与 `group_id`/`keyword` 叠加 |
| `bookshelf_stats_get` | +`include_tag_stats`(false) | 返回 `{tag_count, tagged_book_count, untagged_book_count, smart_tags_enabled, tag_bar_enabled}`；默认关闭以免拖慢常用统计 |

两处都复用 §2.4.2 的同一套判定（`BookTagMatcher.matches` + 分组成员过滤），不另写一份规则。

---

## 3. 实施方案

### 3.1 代码落位

```
app/src/main/java/io/legado/app/web/mcp/
  McpServer.kt                     # 协议内核 + 书源/调试/网络日志工具（裁剪 AI 段）
  McpHttpServer.kt                 # NanoHTTPD 壳（68 行）
  McpModuleSupport.kt              # 参数校验/分页/超时公共件（~130 行）
  McpTextQuery.kt                  # 纯字面量匹配（无 Android 依赖）
  McpTextSanitizer.kt
  McpChapterPaging.kt
  BookshelfMcpTools.kt             # 44 → 38 个工具
  BookshelfTagMcpTools.kt          # 新增，13 个标签工具（本分支独有）
  SettingsMcpTools.kt              # 16 个工具
  RssSourceMcpTools.kt             # 10 个工具
  RssContentMcpTools.kt            # 17 个工具
  ExploreMcpTools.kt               # 4 个工具
  McpToolCatalog.kt                # 新增，模块→工具名清单（模块开关 + 管理页展示）
app/src/main/java/io/legado/app/service/McpService.kt
app/src/main/java/io/legado/app/ui/mcp/McpManageActivity.kt          # 新增，MCP 服务管理页（入口：精准管理）
app/src/main/java/io/legado/app/ui/mcp/McpManageScreen.kt
app/src/main/java/io/legado/app/ui/mcp/McpManageViewModel.kt
app/src/main/java/io/legado/app/ui/mcp/McpManageUiState.kt
app/src/main/java/io/legado/app/help/source/ExploreKindBehavior.kt   # 新增 ~50 行
app/src/main/java/io/legado/app/data/repository/BookTagRepository.kt # 新增，标签读写用例（构造注入 DAO）
app/src/test/java/io/legado/app/web/mcp/  # 纯 JVM 测试（见 §3.5）
app/src/test/java/io/legado/app/data/repository/BookTagRepositoryTest.kt
app/src/test/java/io/legado/app/web/mcp/BookshelfTagMcpToolsTest.kt
docs/MCP_API.md                    # 裁剪 AI 章节后的接口手册
scripts/test_mcp_api.py            # 可选，作为 e2e 冒烟脚本
```

### 3.2 适配清单（逐条）

| # | 文件 | 适配内容 |
| --- | --- | --- |
| A1 | `McpServer.kt` | 删除 import/实现：`AiProviderStore`、`AiChatMessageSnapshot`、`AiChatConversation`、`AiChatMessageNode`、`AiTtsStoryboardHelper`、`BookCharacterProfile`、`PreferKey.aiInternalMcp`、`isInternalEnabled()`、`listInternalTools`/`callInternalTool`；删除 `getReadAloudStoryboardDebug`、`listCachedAiModels`、`listAiChatConversations`、`getAiChatConversation` 及 4 个 `AiChat*` 扩展函数（约 -330 行） |
| A2 | `McpServer.runBookSearch` | `SearchModel.CallBack` 补 `onSourceStatesChanged(records){}`，`onSearchProgress` 改本分支签名 |
| A3 | `McpServer` 网络日志段 | `NetworkLog.Entry` 全部替换为 `DebugEvent`：`id=timestamp`、`url/method/status/duration/headers/cookies/requestBody` 从 `DebugEvent` 字段读取；无响应体时 `body` 置空并在 `warnings` 说明（本分支只记 ≤1000 字符请求体）；`isEnabled` 语义改为「`AppConfig.recordUrl` 开启时才可能有数据」 |
| A4 | `McpServer.getBookSourceExploreKinds` | 用新增的 `ExploreKind.renderRole()`（`ExploreKindBehavior.kt`） |
| A5 | `BookshelfMcpTools` | 删除 6 个角色卡工具及其 schema/分支（约 -400 行）；`resolveBook` 去掉 `BookCharacterProfile.workKey` 兜底，改用 `书名+作者` 匹配 |
| A6 | `BookshelfMcpTools` 缓存 3 工具 | `AudioDownloadCache.getCachedChapter*` → `CacheManifestHelper.cachedMediaUrl/cachedTextFileName`；`BookCacheManager.clearChapter` → `BookHelp.delContent` + `CacheManifestHelper.refreshAsync`；`BookCacheManager.clear` → `BookHelp.clearCache(book)` + `CacheBook.cancel`（若不存在则只做前者）；`downloadCache` 保留 `CacheBook.start(appCtx, book, start, end)` |
| A7 | `SettingsMcpTools` | `replaceRuleDao.maxOrder()`/`txtTocRuleDao.maxOrder()` → 属性访问；（如实现统计）省略 `reading_time_total` |
| A8 | `BookshelfMcpTools` 统计 | 去掉 `readingTimeTotalDao.totalReadTime`；分组统计用 `bookGroupDao.all`；`maxOrder/idsSum/canAddGroup` 改属性访问 |
| A9 | `BookshelfMcpTools` 换源预览 | `searchBookDao.getEnabledByNameAuthor` 缺失 → 新增 Room 查询或改用 `getFirstByNameAuthor` 组合 |
| A10 | `McpService.kt` | 按本分支 `WebService.kt` 模板重写：去掉 wifi lock 相关逻辑（如需保留可加）、`NotificationId.McpService=110`、`AppConst.channelIdWeb`、`NetworkUtils.getLocalIPAddress()`、`postEvent(EventBus.MCP_SERVICE, hostAddress)`；`getPort()` 读 `AppConfig.mcpPort` |
| A11 | 新增 `data/repository/BookTagRepository.kt` + `help/book/BookGroupScope.kt` | 标签用例原样迁出：`listGroupTags`、`bookTags`、`updateBookTags`、`assignTag`、`createTags`、`renameTag`、`deleteTag`、`setTagVisible`、`reorderTags`、`smartTagState`、`setSmartTagEnabled`；构造注入 `BookDao`/`BookGroupDao`，方法为 `suspend`。当前**分组过滤有两份重复实现**（`BookshelfTagBarData.filterBookshelfTagInfosByGroup` 与 `BookshelfTagManageViewModel.booksInGroup`），统一收敛到 `help/book/` 的纯函数 `filterTagInfosByGroup(books, groupId, userGroupMask)`，三处调用共用，避免出现第三份。**配置读写通过 `BookTagConfig` 接口注入**（默认实现包装 `AppConfig` 的 `bookshelfGroupTags`/`bookshelfHiddenTags` 与 `SmartTagConfig`），因为本仓库测试只有纯 JVM（junit + mockk，无 Robolectric），不能触摸 `appCtx` |
| A12 | 新增 `web/mcp/BookshelfTagMcpTools.kt` | 13 个工具的 schema + 参数校验（复用 `McpModuleSupport`）+ 结果映射；调用 `BookTagRepository`；写操作后 `postEvent(EventBus.BOOKSHELF_REFRESH, "")`；不直接 import DAO |
| A13 | `BookshelfMcpTools.resolveBook` 复用 | 标签工具需要同一套"按 book_url / work_key / name+author 定位书籍"的逻辑；把该函数从 `BookshelfMcpTools` 私有提升为 `internal`，供标签工具调用，避免第二份实现 |
| A14 | `BookshelfMcpTools` 的 `bookshelf_book_list` / `bookshelf_stats_get` | 按 §2.4.4 增加 `tag`/`include_smart` 与 `include_tag_stats`，复用同一套标签判定，不新增工具 |

### 3.3 对现有代码的改动（影响面）

| 文件 | 改动 | 风险 |
| --- | --- | --- |
| `constant/PreferKey.kt` | +`mcpService`、`mcpPort` | 无 |
| `constant/EventBus.kt` | +`MCP_SERVICE` | 无 |
| `constant/NotificationId.kt` | +`McpService = 110` | 无（避开 105/109） |
| `help/config/AppConfig.kt` | +`mcpPort`（默认 1124，含 1024..65530 校验） | 无 |
| `AndroidManifest.xml` | +`<service .service.McpService foregroundServiceType="dataSync"/>`；+`McpManageActivity` 声明 | 无 |
| `res/xml/pref_precise_manage.xml` | +`mcpManage` 条目（`@drawable/ic_cfg_web`、`@string/mcp_manage`，summary 运行时填充） | 低 |
| `ui/config/PreciseManageFragment.kt` | 新增 `mcpManage` 分支跳 `McpManageActivity`；`onResume` 刷新条目的 summary（运行中显示地址，否则显示说明） | 低 |
| `ui/mcp/McpManageActivity.kt` + `McpManageScreen.kt` + `McpManageUiState.kt` | 新页（`BaseComposeActivity` + `LegadoTheme`），信息架构见 §3.3.1 | 中 |
| `ui/mcp/McpManageViewModel.kt` | 状态来源 `McpService.isRun/hostAddress` + `EventBus.MCP_SERVICE`；动作：启停、改端口（运行中自动重启）、模块开关、复制地址/配置片段 | 中 |
| `web/mcp/McpToolCatalog.kt` | 新增：模块 id/标题/工具名集合（裁剪自 NG `McpInternalToolCatalog`，去 AI 与确认语义，加"标签"模块），供 `tools/list` 过滤与管理页展示 | 低 |
| `res/values*/strings.xml` ×4 | `mcp_service`、`mcp_manage`、`mcp_manage_desc`、`mcp_service_desc`、`mcp_service_url_format`、`mcp_port_title`、`mcp_port_summary`、模块名、页面提示文案 | 低（必做：项目要求四语言同步，见 `localization-sync` 技能） |
| `ui/main/bookshelf/BookshelfTagManageViewModel.kt` | `addTags/setTagVisible/saveAssignment/executeDeleteTag/executeRenameTag/reorderTags` 改调 `BookTagRepository`，UiState 更新与 `postEvent` 保留 | 中（行为必须等价，靠单测 + 设备对比） |
| `ui/main/bookshelf/BookshelfTagBarData.kt` | `filterBookshelfTagInfosByGroup` 改为调用 `help/book` 的共用纯函数 | 低（纯搬迁） |
| `app/proguard-rules.pro` | **预期不加规则**（实体已被 keep、JSON 由 Map 组成） | 低，但需 release 实测 |

#### 3.3.1 MCP 服务管理页信息架构（入口：我的 → 精准管理 → MCP 服务管理）

整页单列、可滚动，Compose 实现（`BaseComposeActivity` + `LegadoTheme`，沿用 `StorageManageActivity` 的骨架）：

| 区块 | 内容 | 交互 / 说明 |
| --- | --- | --- |
| 服务 | 开关、状态（运行中 / 已停止）、访问地址 `http://ip:1124/mcp`（多网卡时列全部） | 开关直接 `McpService.start/stop`；点地址复制；「打开」按钮交给外部浏览器；状态由 `EventBus.MCP_SERVICE` + `onResume` 双保险刷新（进程被回收后偏好可能残留 true，UI 一律以 `McpService.isRun` 为准） |
| 端口 | 当前端口、编辑入口 | 校验 `1024..65530` 且 ≠ `webPort`、≠ `webPort+1`；运行中改端口 = 先停再起，失败要回滚显示 |
| 工具模块 | 模块列表（通用 / 书源 / 发现 / 订阅 / 书架（含标签） / 设置与规则 / 开发者），每行「名称 + 工具数 + 开关」，**点击行展开该模块的工具名清单**，顶部「已启用 N/M 个工具」；顶栏右上角帮助图标打开 `mcpHelp.md` | 关闭 = 该模块的工具不出现在 `tools/list`，`tools/call` 返回明确错误；默认全开。数据来自 `McpToolCatalog` |
| 客户端配置 | 「复制 MCP 配置」按钮，输出 `{"mcpServers":{"legado":{"url":"http://ip:1124/mcp"}}}` | 免手抄地址；多网卡时让用户先选地址再复制 |
| 说明 | 仅用于开发调试；开启后局域网内任何设备可访问；关闭后不监听端口、无前台服务 | 静态文案，四语言 |

数据与依赖：不引入 ViewModel 之外的新层——`McpManageViewModel` 读 `McpService` 伴生状态与偏好，写操作调 `McpService`/`AppConfig`；模块开关读写 `PreferKey.mcpDisabledToolModules`，`McpToolCatalog` 是唯一工具归属来源（`tools()` 与页面共用同一份清单，避免"页面显示数与实际注册数不一致"）。

### 3.4 分期与优先级

**P0 内核可跑（先证明链路通）**
1. `McpServer` 裁剪版（仅 `legado_ping` / `legado_get_api_summary` / `initialize` / `ping` / `tools/list` / 批量与通知）+ `McpHttpServer` + `McpModuleSupport`。
2. `McpService` + `PreferKey/EventBus/NotificationId/AppConfig` + Manifest。
3. **入口与页面**：`pref_precise_manage.xml` 加「MCP 服务管理」条目、`PreciseManageFragment` 跳转、`McpManageActivity`（服务开关 / 端口 / 地址复制与打开 / 运行状态）。
4. 验收：从「我的 → 精准管理 → MCP 服务管理」进入页面可启停服务、改端口后自动重启；`curl` 走通 `initialize → tools/list`；通知栏显示 `http://ip:1124/mcp`。

**P1 只读主体（对 AI 客户端最有价值的一半）**
5. `SettingsMcpTools`（规则查询/统计）→ `BookshelfMcpTools` 只读段（统计/图书/分组/目录/正文/检索/书签/阅读记录/换源预览）→ 书源只读（list/stats/get/explore_kinds）→ 订阅只读 → **标签只读**（`bookshelf_tag_list`、`bookshelf_tag_stats_get`、`bookshelf_tag_get`、`bookshelf_book_tags_get`、`bookshelf_smart_tag_list`），同时给 `bookshelf_book_list`/`bookshelf_stats_get` 补上标签参数（§2.4.4）。
6. **工具模块清单与开关**：新增 `McpToolCatalog`；`tools/list` 按 `PreferKey.mcpDisabledToolModules` 过滤、`tools/call` 拒绝禁用模块；管理页的「工具模块」区块接通开关与「已启用 N/M」。
7. 验收：每个只读工具返回结构正确、分页 `next_offset` 正确、超时可控；关掉某个模块后 `tools/list` 少掉对应工具且调用报明确错误，重新打开即恢复。

**P2 写操作与调试**
8. 写工具：书源 save/delete/set_enabled、订阅 save/import/delete/set_enabled、书架 book/group/bookmark/read_record upsert/delete、净化规则写、缓存 download/clear。
9. **标签写工具**（8 个）：先抽 `BookTagRepository` + `help/book` 分组过滤纯函数，让标签管理页改调 Repository（此时 UI 行为应保持不变，作为独立可回滚步骤）：再实现 `bookshelf_book_tags_update`、`bookshelf_tag_assign`、`bookshelf_tag_create`、`bookshelf_tag_rename`、`bookshelf_tag_delete`、`bookshelf_tag_visibility_set`、`bookshelf_tag_reorder`、`bookshelf_smart_tag_set_enabled`。
10. 调试工具：`book_source_debug`、`rss_source_debug`（复用 `Debug.callback` 单例互斥）、`debug_log_*`。
11. 网络日志三工具（`DebugEventCenter` 数据源）。
12. 验收：写操作可回读验证；并发调试互斥提示正确；`recordUrl` 关闭时网络日志返回空并给出提示。
13. 标签验收（与 App 肉眼对照）：新增标签只进分组配置、不改书籍；`bookshelf_book_tags_update` 后书籍详情页标签一致且管理页出现该标签；改名在所有分组与所有书籍上同时生效；删除只影响指定分组；隐藏/排序结果与标签管理页一致；智能标签总开关与单规则开关与设置界面同步；`bookshelf_book_list` 按标签筛选结果与书架标签栏点击后的书籍清单一致，`tag=""` 只返回无标签书籍。

**P3 文档与回归**
14. `docs/MCP_API.md` 裁剪 AI 章节并补标签章节；`docs/architecture/MCP服务架构.md` 写长期设计并在 `docs/architecture/README.md` 登记。
15. 单测、lint、release 包验证、e2e 脚本。

### 3.5 单元测试（纯 JVM）

从 NG 直接移植且无 Android 依赖的 6 个：
`McpChapterPagingTest`、`McpTextQueryTest`、`McpTextSanitizerTest`、`McpModuleSupportTest`、`RssSourceMcpToolsTest`、`RssContentMcpToolsTest`。
裁剪：`AgentMemory*Test`、`McpInternalToolCatalogTest`、`McpInternalRoutingTest`、`McpToolExecutionContextTest`（依赖已裁剪的能力分组模型）。
新增：
- `ExploreKindBehaviorTest`（`renderRole` 判定）。
- `McpToolCatalogTest`（`web/mcp`）：每个注册的工具都归属于且只归属一个模块（防页面"工具数与实际注册数不一致"）、禁用模块后 `tools/list` 过滤结果正确、`tools/call` 对禁用模块返回明确错误。
- `BookGroupScopeTest`（内置分组 `-1/-2/-3/-4/-5/-6/-11` 与用户分组位掩码的过滤结果）。
- `BookTagRepositoryTest`（mockk DAO + 假 `BookTagConfig`）：改名全局生效、删除只影响指定分组、排序保留未列出标签并追加、`mode=replace/clear` 归一化、写书籍标签时注册进用户分组配置。
- `BookshelfTagMcpToolsTest`：参数校验（未知参数、`group_id` 非法、标签体积上限）与返回结构；`bookshelf_book_list` 的 `tag` 过滤、`tag=""`（无标签）与分组/关键词叠加。

既有 `BookTagHelperTest`、`BookTagManagementTest`、`SmartTagTest` 保持不变，作为标签行为回归基线（重构 Repository 后必须仍全绿）。

---

## 4. 验证方案

| 层次 | 命令/手段 | 通过标准 |
| --- | --- | --- |
| 编译 | `./gradlew assembleDebug` | 通过（先用 `app:downloadCronet` 备好 Cronet） |
| 单测 | `./gradlew test` | MCP 6 个 + 模块目录 1 个 + 标签 4 个 + 既有标签 3 个测试全绿 |
| 静态 | `./gradlew lint` | 无新增 error（lint 约 12~25 分钟） |
| 混淆 | `./gradlew assembleRelease` + 安装 | 工具 JSON 字段完整、`GSON.fromJson(Book)` 正常（防 R8 静默破坏） |
| 设备 e2e | 模拟器 + `scripts/test_mcp_api.py`（改 base url）；`adb shell am startservice` 后 `curl` | `initialize`/`tools/list`/只读工具抽样/写工具抽样 全通过 |
| 管理页 | 手动走「我的 → 精准管理 → MCP 服务管理」 | 开关与服务真实状态一致；改端口后自动重启并显示新地址；模块开关与 `tools/list` 数量一致；复制配置片段可用 |
| 回归 | 关闭 MCP 开关后抓包/日志确认无端口监听 | 与未移植前行为一致 |

设备侧注意：模拟器 IP 每次可能变化，脚本 base url 需按 `adb shell ip route` 现取；MCP 端口需与 Web 服务端口错开。

---

## 5. 风险与回滚

| 风险 | 触发条件 | 缓解 |
| --- | --- | --- |
| 端口冲突 | `webPort+1 == mcpPort` 或用户自定义 | 启动前校验，冲突则提示并拒绝启动 |
| 大文件写操作误用 | 客户端调用 `book_source_save`/`rss_source_import` | 保留 NG 的体积上限（2 MB）与 `require` 校验；写工具只在 `mcpService` 开启时可用 |
| 调试工具互斥 | 与 App 内调试页同时用 | 保留 `Debug.callback == null` 断言与 `debugRunLock` |
| R8 破坏 JSON | release 包 | 出 release 包实测；必要时给 `web/mcp` 的 DTO 加 keep |
| 标签读工具产生副作用 | 直接复用 UI 的 `loadTags()` | 读工具只读、不写回；孤儿配置只计入 `warnings` |
| 标签写语义漂移 | 工具与 UI 各维护一份逻辑 | 统一走 `BookTagRepository`，UI 改调它；`BookTagRepositoryTest` 覆盖改名/删除/排序 |
| 绕过标签工具直接写 `customTag` | 客户端用 `bookshelf_book_upsert` | 文档明示 upsert 不维护分组配置；标签操作指引用标签工具 |
| 裁剪遗漏导致引用不存在符号 | 编译期 | 以编译错误为准逐条修；不做“猜” |
| 管理页与真实状态不一致 | 进程被回收后偏好残留 `mcpService=true` | 页面状态一律以 `McpService.isRun/hostAddress` 为准，配 `EventBus.MCP_SERVICE` + `onResume` 刷新（Web 服务已踩过同一个坑） |
| 回滚 | 任意阶段 | 全部为新增文件 + 少量常量/UI 改动；`git revert` 单次提交即可，DB 无变更 |

---

## 6. 最终目标（验收清单）

1. **功能完整**：**115 个**工具（移植 102 + 标签 13）可按 `tools/list` 顺序列出并调用；`resources/*` 5 个资源可读；批量请求、通知、`initialize` 能力协商符合 MCP 2025-06-18。
2. **与现有分支兼容**：
   - 不引入任何新依赖；不修改 Room 版本与 schema（仍为 v103）；
   - Web 服务（1122/1123）与 MCP（1124）互不干扰，可同时运行；
   - MCP 的全部设置（启停、端口、访问地址、工具模块开关）集中在「我的 → 精准管理 → MCP 服务管理」，不新增首页设置行，不引入 `ui/design` 主题；
   - 标签工具与 App 标签语义一致（改名全局、删除按分组、新增只进配置），且标签管理页行为不因抽出 `BookTagRepository` 而改变；
   - 关闭 MCP 时对现有功能零影响（无监听端口、无前台服务、无事件）。
3. **构建与运行正常**：`assembleDebug`、`assembleRelease`、`test`、`lint` 通过；真机（模拟器）上 `initialize → tools/list → 抽样调用` 全通；通知栏地址可复制、服务可停止。
4. **文档收尾**：`docs/MCP_API.md` 为可用接口手册；本方案文档在落地后移入 `docs/archive/`；长期设计说明登记到 `docs/architecture/README.md`。

---

## 7. 实施约定（并行开发）

### 7.1 波次与文件所有权

同一波次内的角色**只能改自己名下的文件**；需要动别人的文件时停下来，在产出说明里提出，由 lead 裁决。

| 波次 | 角色 | 负责文件（唯一所有者） | 产出 | 完成标准 |
| --- | --- | --- | --- | --- |
| 1 | kernel | `web/mcp/McpHttpServer.kt`、`McpModuleSupport.kt`、`McpTextQuery.kt`、`McpTextSanitizer.kt`、`McpChapterPaging.kt`、`McpServer.kt`、`McpToolCatalog.kt` | 可编译的 JSON-RPC 内核：`initialize`/`ping`/`tools/list`/`tools/call`/`resources/*`、批量与通知、2 个通用工具 | 协议行为与 NG 一致；单文件不引用未约定的符号 |
| 1 | service | `service/McpService.kt`；`constant/PreferKey.kt`、`EventBus.kt`、`NotificationId.kt`（仅追加）；`help/config/AppConfig.kt`（仅追加 `mcpPort`）；`AndroidManifest.xml`（仅追加 2 条声明） | 前台服务、端口与启停、通知栏地址复制 | 与本分支 `WebService` 行为同构；端口冲突能拒绝启动 |
| 1 | ui | `ui/mcp/*.kt`；`ui/config/PreciseManageFragment.kt`（仅追加分支）；`res/xml/pref_precise_manage.xml`；`res/values*/strings.xml` ×4（**全部 MCP 文案由本角色唯一维护**） | 精准管理入口 + MCP 服务管理页 | 页面可启停、改端口、显示地址、模块开关与工具数 |
| 2 | goose-bookshelf | `BookshelfMcpTools.kt`（去掉角色卡）、`BookshelfTagMcpTools.kt` | 38 + 13 个工具 | 工具 schema 与 NG 一致；写操作可回读 |
| 2 | goose-tags | `data/repository/BookTagRepository.kt`、`help/book/BookGroupScope.kt`、`BookshelfTagManageViewModel.kt`、`BookshelfTagBarData.kt` | 标签用例层 + UI 改调 | 既有标签测试全绿、UI 行为不变 |
| 2 | goose-other | `SettingsMcpTools.kt`、`RssSourceMcpTools.kt`、`RssContentMcpTools.kt`、`ExploreMcpTools.kt`、`help/source/ExploreKindBehavior.kt` | 16 + 10 + 17 + 4 个工具 | 与 NG 行为一致，`renderRole` 判定正确 |
| 3 | verify | 测试文件、`docs/MCP_API.md`、`docs/architecture/MCP服务架构.md` | 单测、文档、验收记录 | 见 §3.5 / §4 |

### 7.2 接口契约（不得擅自改名或改签名）

```kotlin
// web/mcp/McpServer.kt
object McpServer {
    fun isEnabled(): Boolean
    fun isModuleEnabled(moduleId: String): Boolean
    fun serve(method: NanoHTTPD.Method, uri: String, postData: String?): NanoHTTPD.Response
    fun handleJsonRpc(postData: String?): JsonElement?
    internal fun tools(): List<Map<String, Any>>
    fun toolCount(): Int
}

// web/mcp/McpToolCatalog.kt
data class McpToolModule(val id: String, @StringRes val titleRes: Int, val toolNames: Set<String>)
object McpToolCatalog {
    val modules: List<McpToolModule>          // general/book_source/explore/rss/bookshelf/settings/developer（标签并入 bookshelf）
    val allToolNames: Set<String>
    fun moduleOf(toolName: String): McpToolModule?
    fun enabledModules(disabledIds: Set<String>): List<McpToolModule>
}

// service/McpService.kt
class McpService : BaseService() {
    companion object {
        var isRun: Boolean; var hostAddress: String
        fun start(context: Context); fun stop(context: Context); fun serve()
    }
    override fun startForegroundNotification()
}

// constant/PreferKey.kt
const val mcpService = "mcpService"
const val mcpPort = "mcpPort"
const val mcpDisabledToolModules = "mcpDisabledToolModules"

// constant/EventBus.kt
const val MCP_SERVICE = "mcpService"

// constant/NotificationId.kt
const val McpService = 110

// help/config/AppConfig.kt
var mcpPort: Int        // 默认 1124，写入前校验 1024..65530

// ui/mcp/McpManageActivity.kt
class McpManageActivity : BaseComposeActivity()   // override fun ComposeContent()
```

**文案 key（ui 角色唯一维护，其他角色只引用不新增）**
`mcp_manage`、`mcp_manage_desc`、`mcp_service`、`mcp_service_desc`、`mcp_service_url_format`、`mcp_port_title`、`mcp_port_summary`、`mcp_status_running`、`mcp_status_stopped`、`mcp_tool_modules`、`mcp_enabled_tool_count`、`mcp_copy_config`、`mcp_copy_config_done`、`mcp_client_config_title`、`mcp_local_network_note`、`mcp_module_general`、`mcp_module_book_source`、`mcp_module_explore`、`mcp_module_rss`、`mcp_module_bookshelf`、`mcp_module_tags`、`mcp_module_settings`、`mcp_module_developer`。

### 7.3 全局约束

- **不新增三方依赖**、不改 Room 版本 / schema、不删除既有文件、不改 `modules/`。
- 不运行 Gradle / lint / 单测：**统一由 lead 在波次收尾时编译**，避免并发构建互相阻塞。
- 不执行 `git commit` / `git push`：由 lead 在整波编译通过后提交，避免 index 竞争。
- 参考实现一律从 `git show NG_main:<path>` 读取，不凭记忆重写。
- 新代码注释写「为什么」（约束、坑），日志 TAG 用 `AppTag.类名`。
- 所有用户可见文案必须四语言同步（values / values-zh / values-zh-rTW / values-zh-rHK），英文为基准。
- 遇到契约冲突、缺失符号或需要改别人文件时：停止该处改动，写入产出说明的「阻塞」小节。

### 7.4 进展汇总与阻塞处理

每波收尾由 lead 输出：本波完成项、编译结果、未解决错误、阻塞点（含原因与建议）、下一波任务分配。编译错误按文件所有权原路退回，不在未授权文件里"顺手修"。

