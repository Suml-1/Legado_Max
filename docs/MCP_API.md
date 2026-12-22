# MCP 接口手册

> 适用范围：本分支原生 MCP 服务（`web/mcp/`）。工具清单由代码自动核对（`McpToolCatalogTest`），本文与代码不一致时**以代码为准**，`tools/list` 是唯一权威来源。
> 更新时间：2026-12-22 · 共 115 个工具 · 协议版本 `2025-06-18`

## 服务与协议

- 传输：独立 NanoHTTPD，`POST /mcp`（也接受 `/`）；未开启服务时返回 404。不支持 GET/SSE 流式。
- JSON-RPC 方法：`initialize`、`ping`、`tools/list`、`tools/call`、`resources/list`、`resources/templates/list`、`resources/read`、`prompts/list`（空）；支持批量请求；无 `id` 的通知返回 HTTP 202。
- 开关：Debug 包默认开启；Release 包需在「精准管理 → MCP 服务管理」打开开关（`PreferKey.mcpService`）。
- 统一结果信封：`{ok, upstream_endpoint, normalized_data, raw_upstream, warnings, session_id}`，外层再包 `{content:[{type:text,text}], structuredContent, isError}`。序列化文本超过 128K 字符时省略 `structuredContent`（text 已是同一份 JSON，重复内嵌会把响应翻倍、触发客户端输出截断）。
- 资源：`legado://api/mcp`、`legado://schema/book-source`、`legado://schema/bookshelf`、`legado://schema/settings`、`legado://schema/discovery-subscription`。
- 模块开关：任一模块可在管理页关闭；关闭后该模块工具从 `tools/list` 消失，`tools/call` 返回 `MCP tool module is disabled: <id>`。

## 启动方式与请求示例

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"client","version":"0"}}}
{"jsonrpc":"2.0","id":2,"method":"tools/list"}
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"bookshelf_tag_list","arguments":{"group_ids":[-1]}}}
```

更多连接与安全说明见 App 内帮助（MCP 服务管理页右上角 `?`）。

## 通用（2 个工具）

| 工具 | 说明 |
| --- | --- |
| `legado_get_api_summary` | 返回原生 MCP 的工具与资源摘要。 |
| `legado_ping` | 检查原生 Legado MCP 服务是否已启用。 |

## 书源（9 个工具）

| 工具 | 说明 |
| --- | --- |
| `book_search` | 在所有已启用的书源中搜索书籍。默认只返回精简结果字段；只有需要返回行的简介/目录/书源详情时才传 `include_detail=true`。 |
| `book_source_debug` | 调试书源，返回收集到的调试日志。 |
| `book_source_delete` | 按 bookSourceUrl 删除书源（可批量）。 |
| `book_source_explore_kinds_get` | 在应用内运行 `BookSource.exploreKinds()`，返回解析出的发现分类；`render_role` 与发现页使用的渲染角色一致。 |
| `book_source_get` | 按 bookSourceUrl 读取单个书源。超过 32K 字符的字符串字段（典型是 jsLib）不随默认响应内联，改在 `large_fields` 里给出字段名与字符数；再次调用时传 `field=<字段名>` 并用 `offset`/`max_chars` 分页，直到 `next_offset` 为 null，用 `sha256` + `total_chars` 校验完整性。 |
| `book_source_list` | 列出书源，仅含身份字段；默认分页（limit ≤ 300），按 customOrder 稳定排序，`has_more` + `next_offset` 翻页。查询成功但无匹配/翻页越界也返回 ok=true（total=0、has_more=false），不当作错误。 |
| `book_source_save` | 保存（覆盖）单个书源。 |
| `book_source_set_enabled` | 按 bookSourceUrl 启用或停用书源。 |
| `book_source_stats_get` | 返回轻量统计：按启用状态、源类型、分组与能力维度计数。 |

## 发现（4 个工具）

| 工具 | 说明 |
| --- | --- |
| `explore_book_info` | 用指定书源解析书籍详情，不加入书架。 |
| `explore_books` | 抓取一页远程发现数据，不把书籍加入书架。分类可用 `book_source_explore_kinds_get` 返回的 category_index，或直接传 explore_url；界面上的控件不算分类。 |
| `explore_source_list` | 列出发现源，与搜索是否启用无关。 |
| `explore_source_set_enabled` | 只启停发现入口，不改动搜索的启用状态。 |

## 订阅（27 个工具）

| 工具 | 说明 |
| --- | --- |
| `rss_article_content_get` | 返回订阅文章的描述，或按源的内容规则解析正文；不写已读标记、不写缓存。只能由 WebView 打开的页面返回 requires_ui，而不编造正文。 |
| `rss_article_get` | 按精确标识读取一篇已缓存文章或收藏。 |
| `rss_article_list` | 读取某个订阅源/分类下已缓存的文章，不发起网络请求。 |
| `rss_articles_fetch` | 解析一页远程分类/搜索页，不保存文章。下次调用时把 next_page_url 作为 sort_url 传入并递增 page；PAGE 规则可能有意复用同一 URL。 |
| `rss_read_record_delete` | 删除一条精确的阅读记录，不支持批量清空历史。 |
| `rss_read_record_get` | 读取一条订阅阅读记录。 |
| `rss_read_record_list` | 读取订阅浏览历史。 |
| `rss_read_record_save` | 按现有记录模型显式标记文章已读并保存进度。 |
| `rss_rule_subscription_delete` | 删除一条规则订阅；已导入的规则保持不变。 |
| `rss_rule_subscription_get` | 按 URL 读取一条规则订阅。 |
| `rss_rule_subscription_list` | 列出规则订阅（书源=0，RSS 源=1，替换规则=2）。 |
| `rss_rule_subscription_refresh` | 运行现有的规则订阅更新器。除非 force=true，否则遵守更新间隔；silentUpdate 可能覆盖本地规则，未开启时只返回待导入预览、不实际应用。 |
| `rss_rule_subscription_save` | 按 URL 新建或局部更新规则订阅；不抓取/导入其远程内容，也不执行订阅脚本。 |
| `rss_source_categories` | 解析订阅源的原生分类。singleUrl 源打开的是网页，而不是文章列表。 |
| `rss_source_debug` | 运行原生订阅调试器。key 接受 categoryName::URL、文章 URL 或搜索关键词，省略则取第一个分类。source_override 是临时补丁，不会保存。已有调试器运行时直接失败。 |
| `rss_source_delete` | 通过 SourceHelp 删除选中的订阅源，连同其缓存文章与变量；收藏与历史按 App 既有规则保留。 |
| `rss_source_export` | 把选中的订阅源导出为 JSON 对象，不写文件。 |
| `rss_source_get` | 读取完整订阅源，用于编辑或导出。 |
| `rss_source_import` | 校验后原子导入 1..200 个订阅源对象。已存在的标识默认跳过；overwrite=true 覆盖其定义并保留 customOrder。返回被跳过的标识。 |
| `rss_source_list` | 列出订阅源；完整规则需显式请求。 |
| `rss_source_save` | 新建或局部更新单个订阅源。sourceUrl 是不可变标识，省略的字段保持原值；写入后刷新规则缓存。 |
| `rss_source_set_enabled` | 启用或停用选中的订阅源。 |
| `rss_source_stats_get` | 统计订阅源数量与分组。 |
| `rss_star_delete` | 删除一条收藏，保留文章缓存与历史。 |
| `rss_star_get` | 读取一条订阅收藏。 |
| `rss_star_list` | 列出订阅收藏。 |
| `rss_star_save` | 收藏文章或修改其收藏分组；已有收藏的收藏时间保持不变。 |

## 书架（38 个工具）

| 工具 | 说明 |
| --- | --- |
| `bookshelf_book_delete` | 按 book_url 删除书架书籍。 |
| `bookshelf_book_get` | 按稳定的 work_key、按书名+作者，或按当前源的 book_url 读取一本书。 |
| `bookshelf_book_group_update` | 批量新增、移除或替换书籍的自定义书架分组归属。 |
| `bookshelf_book_list` | 列出书架书籍，可按分组与关键词过滤。 |
| `bookshelf_book_sources_get` | 列出某本书已缓存的可用书源候选，通常由搜索/换源流程产生。 |
| `bookshelf_book_upsert` | 用完整的 Book JSON 新建或覆盖一本书。bookUrl 仍然必填，表示当前源实例地址；已存在的书按 bookUrl 或书名+作者匹配。 |
| `bookshelf_bookmark_delete` | 按主键时间删除书签。 |
| `bookshelf_bookmark_get` | 按主键时间读取一条书签。 |
| `bookshelf_bookmark_list` | 列出书签，可全局，也可限定一本书。 |
| `bookshelf_bookmark_upsert` | 新建或更新一条书签。提供 work_key、书名/作者或 book_url 时，未传的 bookName/bookAuthor 会自动补齐。 |
| `bookshelf_cache_clear` | 清除已缓存的章节正文与已下载音频。传 chapter_indexes/ranges/start/end 只清指定章节，传 clear_book=true 清整本书缓存。 |
| `bookshelf_cache_download` | 为指定章节启动离线缓存。音频书下载完整媒体，其它书缓存章节正文；可能发起网络请求。用 chapter_indexes 或 ranges 指定章节，ranges 为左闭右开。 |
| `bookshelf_cache_status_get` | 返回一个章节区间的缓存/本地可用状态。音频书报告完整离线音频，而不是已保存的资源 URL。 |
| `bookshelf_change_source_preview` | 预览某本书已缓存的换源候选，不实际执行换源。 |
| `bookshelf_chapter_content_get` | 读取某一章的已缓存或本地正文，绝不触发网络抓取。 |
| `bookshelf_chapter_list` | 列出某本书的目录。默认只返回分页的精简列表；需要完整章节字段时再传 start/limit/end 与 include_detail=true。只读本地目录/缓存，不抓取远程内容。 |
| `bookshelf_chapter_snippets_get` | 读取选中章节的首尾片段（仅限缓存或本地章节），绝不触发网络抓取。 |
| `bookshelf_current_book_get` | 返回正在阅读的书；没有则返回最近阅读的文本书。 |
| `bookshelf_group_delete` | 按 id 或名称删除自定义书架分组；默认只删除空分组。 |
| `bookshelf_group_get` | 按 group_id 或 group_name 读取一个书架分组。 |
| `bookshelf_group_list` | 列出书架分组，含内置分组 id 与当前书籍数。 |
| `bookshelf_group_upsert` | 新建或更新一个自定义书架分组。内置分组不能通过 MCP 修改。 |
| `bookshelf_read_record_delete` | 按书名删除该书全部阅读记录行。 |
| `bookshelf_read_record_get` | 按书名读取阅读记录汇总与按设备拆分的行。 |
| `bookshelf_read_record_list` | 列出按书名汇总的阅读记录。 |
| `bookshelf_read_record_upsert` | 新建或更新一条阅读记录行；device_id 默认取当前设备。 |
| `bookshelf_replace_rule_delete` | 按 id 删除替换规则。 |
| `bookshelf_replace_rule_draft_apply` | 按 id 启用或停用已有的替换规则草稿记录。属于写操作。 |
| `bookshelf_replace_rule_draft_upsert` | 向草稿分组写入替换规则记录，会落库，不是对话预览缓存。传入 book_url 且未传 scope 时，以书名作为 scope。 |
| `bookshelf_replace_rule_get` | 按 id 读取一条替换规则。 |
| `bookshelf_replace_rule_list` | 列出替换规则，可按书籍 scope、分组、启用状态或文本 scope 过滤。 |
| `bookshelf_replace_rule_rollback` | 按 id 删除替换规则草稿记录。属于写操作，仅在用户明确要求回滚后使用。 |
| `bookshelf_replace_rule_set_enabled` | 按 id 启用或停用替换规则。 |
| `bookshelf_replace_rule_upsert` | 新建或更新替换规则，可限定到某一本书。 |
| `bookshelf_search` | book_search 的别名，保留在书架模块命名空间下。 |
| `bookshelf_stats_get` | 返回轻量的书架书籍数与分组数，不列出具体书籍。 |
| `bookshelf_text_search` | 在单本书的已缓存/本地章节正文中查找字面关键词，返回精简的命中章节列表。 |
| `bookshelf_text_window_get` | 跨相邻章节读取一段已缓存/本地文本窗口，供 AI 作上下文。 |

## 书架-标签（13 个工具）

| 工具 | 说明 |
| --- | --- |
| `bookshelf_book_tags_get` | 一本书的标签：原始 customTag、解析出的自定义标签与命中的智能标签。 |
| `bookshelf_book_tags_update` | 写入一本书的自定义标签。mode=add\|remove\|replace\|clear。新标签会注册进该书所属用户分组的标签配置。 |
| `bookshelf_smart_tag_list` | 列出 15 条内置智能标签规则，含本地化名称/描述、单条规则开关与命中书籍数。 |
| `bookshelf_smart_tag_set_enabled` | 切换智能标签总开关（省略 rule_id）或单条内置规则。 |
| `bookshelf_tag_assign` | 对最多 200 本书批量选中/取消一个标签；已处于目标状态的书籍记为跳过。 |
| `bookshelf_tag_create` | 向一个分组追加标签配置；不改动书籍，因此标签可以在没有匹配书籍时存在。 |
| `bookshelf_tag_delete` | 删除一个分组内的标签，同时清理该分组下书籍的标签与分组配置。 |
| `bookshelf_tag_get` | 一个标签的详情：其配置（可见性/顺序）与匹配该标签的书籍，分页返回。 |
| `bookshelf_tag_list` | 按分组列出书架标签。标签来自分组配置、书籍自定义标签与（可选的）已启用智能标签。 |
| `bookshelf_tag_rename` | 全局重命名标签：所有书籍、所有分组配置与所有隐藏集合一并更新。 |
| `bookshelf_tag_reorder` | 调整一个分组的标签顺序；未列出的标签保持原来的相对顺序。 |
| `bookshelf_tag_stats_get` | 书架标签总览：标签总数、按分组计数、无标签书籍、智能标签开关与孤儿分组配置。 |
| `bookshelf_tag_visibility_set` | 通过维护隐藏集合，在一个分组内显示或隐藏某个标签。 |

## 设置与规则（16 个工具）

| 工具 | 说明 |
| --- | --- |
| `settings_dict_rule_delete` | 按名称删除字典规则。 |
| `settings_dict_rule_get` | 按名称读取一条字典规则。 |
| `settings_dict_rule_list` | 列出字典查词规则。默认返回精简摘要；传 include_detail=true 时返回当前页的完整 URL/显示规则。 |
| `settings_dict_rule_set_enabled` | 按名称启用或停用字典规则。 |
| `settings_dict_rule_upsert` | 新建或更新一条字典规则。 |
| `settings_replace_rule_delete` | 按 id 删除替换净化规则。 |
| `settings_replace_rule_get` | 按 id 读取一条替换净化规则。 |
| `settings_replace_rule_list` | 列出全局替换净化规则。默认返回精简摘要；传 include_detail=true 时返回当前页的完整正则/替换字段。 |
| `settings_replace_rule_set_enabled` | 按 id 启用或停用替换净化规则。 |
| `settings_replace_rule_upsert` | 新建或更新一条替换净化规则。 |
| `settings_rule_stats_get` | 返回 TXT 目录、替换净化与字典规则的轻量计数。 |
| `settings_txt_toc_rule_delete` | 按 id 删除 TXT 目录规则。 |
| `settings_txt_toc_rule_get` | 按 id 读取一条 TXT 目录规则。 |
| `settings_txt_toc_rule_list` | 列出 TXT 本地书籍目录规则。默认返回精简摘要；传 include_detail=true 时返回当前页的完整规则字段。 |
| `settings_txt_toc_rule_set_enabled` | 按 id 启用或停用 TXT 目录规则。 |
| `settings_txt_toc_rule_upsert` | 新建或更新一条 TXT 目录规则。 |

## 开发调试（6 个工具）

| 工具 | 说明 |
| --- | --- |
| `debug_log_clear` | 清空内存中的 App 调试日志窗口。 |
| `debug_log_get` | 按 id 读取一条内存中的 App 调试日志详情。 |
| `debug_log_list` | 以精简摘要列出最近的内存 App 调试日志。 |
| `network_log_clear` | 复现问题前清空内存中的网络请求窗口。 |
| `network_log_get` | 按 id 读取一条运行时网络请求详情。 |
| `network_log_list` | 以精简摘要列出最近的运行时网络请求；本构建不记录响应体。 |

## 语义约定（重要）

- 分页统一 `offset`/`limit`（1..200），返回 `total`/`has_more`/`next_offset`；章节类工具另有 `start`/`end` 的逻辑区间与续读游标。
- 带超时的工具（发现/订阅抓取、调试）用 `timeout_seconds`（1..120，默认 30）。
- 调试类工具（`book_source_debug`/`rss_source_debug`）与 App 内调试页互斥，同一时间只允许一个调试器。
- 读工具不产生副作用：不会标记已读、不加书架、不写回标签配置。
- 标签语义：改名全局生效；删除按分组（`group_id=-1` 对每个分组各执行一次）；新增只进分组配置；写书籍标签会注册进所属用户分组。
- 音视频书籍的章节缓存以完整离线媒体为单位（`*_complete` 标记），与文本书的逐章缓存不同。
