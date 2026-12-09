# MCP 接口手册

> 适用范围：本分支原生 MCP 服务（`web/mcp/`）。工具清单由代码自动核对（`McpToolCatalogTest`），本文与代码不一致时**以代码为准**，`tools/list` 是唯一权威来源。
> 更新时间：2026-12-10 · 共 115 个工具 · 协议版本 `2025-06-18`

## 服务与协议

- 传输：独立 NanoHTTPD，`POST /mcp`（也接受 `/`）；未开启服务时返回 404。不支持 GET/SSE 流式。
- JSON-RPC 方法：`initialize`、`ping`、`tools/list`、`tools/call`、`resources/list`、`resources/templates/list`、`resources/read`、`prompts/list`（空）；支持批量请求；无 `id` 的通知返回 HTTP 202。
- 开关：Debug 包默认开启；Release 包需在「精准管理 → MCP 服务管理」打开开关（`PreferKey.mcpService`）。
- 统一结果信封：`{ok, upstream_endpoint, normalized_data, raw_upstream, warnings, session_id}`，外层再包 `{content:[{type:text,text}], structuredContent, isError}`。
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
| `legado_get_api_summary` | Return the native MCP tool and resource summary. |
| `legado_ping` | Check whether the native Legado MCP service is enabled. |

## 书源（9 个工具）

| 工具 | 说明 |
| --- | --- |
| `book_search` | Search books across enabled Legado book sources. Returns compact result fields by default; pass include_detail=true only when intro/toc/source detail is needed for returned rows. |
| `book_source_debug` | Debug a Legado book source and return collected debug logs. |
| `book_source_delete` | Delete Legado book sources by bookSourceUrl. |
| `book_source_explore_kinds_get` | Run BookSource.exploreKinds() in the app and return the parsed ExploreKind objects with the same render roles used by the Explore UI. |
| `book_source_get` | Get one Legado book source by bookSourceUrl. |
| `book_source_list` | List Legado book sources with basic identity fields only. Default is paged to avoid large tool results. |
| `book_source_save` | Save or overwrite one Legado book source. |
| `book_source_set_enabled` | Enable or disable Legado book sources by bookSourceUrl. |
| `book_source_stats_get` | Return lightweight book source counts grouped by enabled state, source type, group, and capabilities. |

## 发现（4 个工具）

| 工具 | 说明 |
| --- | --- |
| `explore_book_info` | Parse book details with the selected source without adding to the shelf. |
| `explore_books` | Fetch one remote discovery page without adding books to the shelf. Use category_index from book_source_explore_kinds_get or an explicit explore_url. UI controls are not categories. |
| `explore_source_list` | List discovery sources, independently of search enablement. |
| `explore_source_set_enabled` | Enable/disable discovery only; leave search state unchanged. |

## 订阅（27 个工具）

| 工具 | 说明 |
| --- | --- |
| `rss_article_content_get` | Return feed description or parse the source's content rule. No read markers or cache writes. WebView-only pages return requires_ui rather than invented content. |
| `rss_article_get` | Read one cached article or favorite by exact identity. |
| `rss_article_list` | Read locally cached articles in one source/category, without network requests. |
| `rss_articles_fetch` | Parse one remote category/search page without saving articles. Pass next_page_url as sort_url on the next call and increment page. PAGE rules may intentionally reuse the URL. |
| `rss_read_record_delete` | Remove one exact history entry; no bulk history clear. |
| `rss_read_record_get` | Read one subscription history entry. |
| `rss_read_record_list` | Read subscription browsing history. |
| `rss_read_record_save` | Explicitly mark an article read and save progress using the existing record model. |
| `rss_rule_subscription_delete` | Delete one rule subscription; leave previously imported rules intact. |
| `rss_rule_subscription_get` | Get a rule subscription by URL. |
| `rss_rule_subscription_list` | List rule subscriptions (book sources=0, RSS sources=1, replacement rules=2). |
| `rss_rule_subscription_refresh` | Run the existing rule subscription updater. Honors update interval unless force=true. silentUpdate may overwrite local rules; otherwise returns the pending import preview without applying it. |
| `rss_rule_subscription_save` | Create/patch a rule subscription by URL. Does not fetch/import its remote contents or execute subscription scripts. |
| `rss_source_categories` | Resolve native subscription categories. singleUrl sources open a web page, not an article list. |
| `rss_source_debug` | Run the native subscription debugger. key accepts categoryName::URL, article URL or search keyword; omit for first category. source_override is a temporary patch, never saved. Fails if another native debugger is active. |
| `rss_source_delete` | Delete selected sources through SourceHelp, including their cached articles and variables; retain favorites/history as the App does. |
| `rss_source_export` | Export exact selected source definitions as JSON objects; no file writes. |
| `rss_source_get` | Read a complete subscription source for editing/export. |
| `rss_source_import` | Import 1..200 source objects atomically after validation. Existing identities default to skip; overwrite=true replaces their definitions while preserving customOrder. Returns skipped identities. |
| `rss_source_list` | List subscription sources; full rules are opt-in. |
| `rss_source_save` | Create or patch one subscription source. sourceUrl is immutable identity; omitted fields are preserved. Refreshes rule caches. |
| `rss_source_set_enabled` | Enable/disable selected subscription sources. |
| `rss_source_stats_get` | Count subscription sources and groups. |
| `rss_star_delete` | Remove one favorite, preserving article cache/history. |
| `rss_star_get` | Read one subscription favorite. |
| `rss_star_list` | List subscription favorites. |
| `rss_star_save` | Favorite an article or update its favorite group; preserve existing favorite time. |

## 书架（38 个工具）

| 工具 | 说明 |
| --- | --- |
| `bookshelf_book_delete` | Delete bookshelf books by book_url. |
| `bookshelf_book_get` | Get one bookshelf book by stable work_key, by name and author, or by current source-specific book_url. |
| `bookshelf_book_group_update` | Batch add, remove, or replace custom bookshelf group membership for books. |
| `bookshelf_book_list` | List bookshelf books with optional group and keyword filters. |
| `bookshelf_book_sources_get` | List cached enabled source candidates for a book, usually produced by search/change-source flows. |
| `bookshelf_book_upsert` | Create or replace one bookshelf book from a complete Book JSON object. Book.bookUrl is still required as the current source instance address; existing books are detected by bookUrl or by name+author. |
| `bookshelf_bookmark_delete` | Delete bookmarks by primary time. |
| `bookshelf_bookmark_get` | Get one bookmark by primary time. |
| `bookshelf_bookmark_list` | List bookmarks globally or for one book. |
| `bookshelf_bookmark_upsert` | Create or update one bookmark. Supplying work_key, name/author, or book_url fills bookName/bookAuthor when omitted. |
| `bookshelf_cache_clear` | Clear cached chapter content and downloaded audio. Pass chapter_indexes/ranges/start/end to clear selected chapters, or clear_book=true to clear the whole book cache. |
| `bookshelf_cache_download` | Start offline caching for selected chapters. Audio books download complete media; other books cache chapter content. This may perform network requests. Use chapter_indexes or ranges; ranges use start inclusive and end exclusive. |
| `bookshelf_cache_status_get` | Return cached/local availability for a chapter range. Audio books report complete offline audio rather than saved resource URLs. |
| `bookshelf_change_source_preview` | Preview cached source candidates for a book. This does not apply source changes. |
| `bookshelf_chapter_content_get` | Read cached or local chapter content for one chapter. This never triggers network fetching. |
| `bookshelf_chapter_list` | List chapters for one book. Default returns a paged compact list only; pass start/limit/end and include_detail=true only when full chapter fields are needed. This only reads local toc/cache state and never fetches remote content. |
| `bookshelf_chapter_snippets_get` | Read head/tail snippets for selected cached or local chapters. This never triggers network fetching. |
| `bookshelf_current_book_get` | Return the active reading book when available, otherwise the most recently read text book. |
| `bookshelf_group_delete` | Delete custom bookshelf groups by id or name. Default only deletes empty groups. |
| `bookshelf_group_get` | Get one bookshelf group by group_id or group_name. |
| `bookshelf_group_list` | List bookshelf groups, including built-in group ids and current book counts. |
| `bookshelf_group_upsert` | Create or update one custom bookshelf group. Built-in groups cannot be changed through MCP. |
| `bookshelf_read_record_delete` | Delete all read record rows for one book name. |
| `bookshelf_read_record_get` | Get read record aggregate and per-device rows by book name. |
| `bookshelf_read_record_list` | List aggregated read records grouped by book name. |
| `bookshelf_read_record_upsert` | Create or update one read record row. Defaults device_id to current device id. |
| `bookshelf_replace_rule_delete` | Delete replacement rules by id. |
| `bookshelf_replace_rule_draft_apply` | Enable or disable existing replacement rule draft records by id. This is a write operation. |
| `bookshelf_replace_rule_draft_upsert` | Write replacement rule records in draft group. This persists data and is not a chat preview cache. When book_url is supplied and scope is omitted, the book name is used as scope. |
| `bookshelf_replace_rule_get` | Get one replacement rule by id. |
| `bookshelf_replace_rule_list` | List replace rules, optionally filtered by book scope, group, enabled state, or text scope. |
| `bookshelf_replace_rule_rollback` | Delete replacement rule draft records by id. This is a write operation intended for rollback after explicit user request. |
| `bookshelf_replace_rule_set_enabled` | Enable or disable replacement rules by id. |
| `bookshelf_replace_rule_upsert` | Create or update replacement rules, optionally scoped to one book. |
| `bookshelf_search` | Alias of book_search, kept under the bookshelf module namespace. |
| `bookshelf_stats_get` | Return lightweight bookshelf book counts and group counts without listing books. |
| `bookshelf_text_search` | Locate literal keywords inside one book's cached/local chapter text and return a compact chapter hit list. |
| `bookshelf_text_window_get` | Read a cached/local text window across adjacent chapters for AI context. |

## 书架-标签（13 个工具）

| 工具 | 说明 |
| --- | --- |
| `bookshelf_book_tags_get` | Tags of one book: raw customTag, parsed custom tags and matched smart tags. |
| `bookshelf_book_tags_update` | Write a book's custom tags. mode=add\|remove\|replace\|clear. New tags are registered |
| `bookshelf_smart_tag_list` | List the 15 built-in smart tag rules with localized name/description, per-rule switch |
| `bookshelf_smart_tag_set_enabled` | Switch the smart tag master switch (omit rule_id) or a single built-in rule. |
| `bookshelf_tag_assign` | Bulk select/unselect one tag on up to 200 books. Books already in the target state |
| `bookshelf_tag_create` | Append tags to a group's tag configuration. Does not touch books, so a tag can exist |
| `bookshelf_tag_delete` | Delete a tag inside one group (books of that group + that group's configuration and |
| `bookshelf_tag_get` | Detail of one tag: its configuration (visibility/order) and the books that match it, |
| `bookshelf_tag_list` | List bookshelf tags per group. Tags come from group configuration, the books' |
| `bookshelf_tag_rename` | Rename a tag globally: all books, all group configurations and all hidden sets. |
| `bookshelf_tag_reorder` | Reorder a group's tags. Tags that are not listed keep their relative order and are |
| `bookshelf_tag_stats_get` | Bookshelf tag overview: total tags, per-group counts, books without any tag, |
| `bookshelf_tag_visibility_set` | Show or hide a tag in one group by maintaining its hidden set. |

## 设置与规则（16 个工具）

| 工具 | 说明 |
| --- | --- |
| `settings_dict_rule_delete` | Delete dictionary rules by name. |
| `settings_dict_rule_get` | Get one dictionary rule by name. |
| `settings_dict_rule_list` | List dictionary lookup rules. Default returns compact summaries; pass include_detail=true for full URL/show rules on the returned page. |
| `settings_dict_rule_set_enabled` | Enable or disable dictionary rules by name. |
| `settings_dict_rule_upsert` | Create or update one dictionary rule. |
| `settings_replace_rule_delete` | Delete replacement/purify rules by id. |
| `settings_replace_rule_get` | Get one replacement/purify rule by id. |
| `settings_replace_rule_list` | List global replacement/purify rules. Default returns compact summaries; pass include_detail=true for full pattern/replacement fields on the returned page. |
| `settings_replace_rule_set_enabled` | Enable or disable replacement/purify rules by id. |
| `settings_replace_rule_upsert` | Create or update one replacement/purify rule. |
| `settings_rule_stats_get` | Return lightweight counts for TXT TOC, replacement/purify, and dictionary rules. |
| `settings_txt_toc_rule_delete` | Delete TXT table-of-contents rules by id. |
| `settings_txt_toc_rule_get` | Get one TXT table-of-contents rule by id. |
| `settings_txt_toc_rule_list` | List TXT local-book table-of-contents rules. Default returns compact summaries; pass include_detail=true for full rule fields on the returned page. |
| `settings_txt_toc_rule_set_enabled` | Enable or disable TXT table-of-contents rules by id. |
| `settings_txt_toc_rule_upsert` | Create or update one TXT table-of-contents rule. |

## 开发调试（6 个工具）

| 工具 | 说明 |
| --- | --- |
| `debug_log_clear` | Clear the in-memory app debug log window. |
| `debug_log_get` | Get one in-memory app debug log detail by id. |
| `debug_log_list` | List recent in-memory app debug logs as compact summaries. |
| `network_log_clear` | Clear the in-memory network request window before reproducing an issue. |
| `network_log_get` | Get one runtime network request detail by id. |
| `network_log_list` | List recent runtime network requests as compact summaries. Response bodies are not recorded in this build. |

## 语义约定（重要）

- 分页统一 `offset`/`limit`（1..200），返回 `total`/`has_more`/`next_offset`；章节类工具另有 `start`/`end` 的逻辑区间与续读游标。
- 带超时的工具（发现/订阅抓取、调试）用 `timeout_seconds`（1..120，默认 30）。
- 调试类工具（`book_source_debug`/`rss_source_debug`）与 App 内调试页互斥，同一时间只允许一个调试器。
- 读工具不产生副作用：不会标记已读、不加书架、不写回标签配置。
- 标签语义：改名全局生效；删除按分组（`group_id=-1` 对每个分组各执行一次）；新增只进分组配置；写书籍标签会注册进所属用户分组。
- 音视频书籍的章节缓存以完整离线媒体为单位（`*_complete` 标记），与文本书的逐章缓存不同。
