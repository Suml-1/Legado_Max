# MCP 服务架构

> 适用范围：`app/src/main/java/io/legado/app/web/mcp/`、`service/McpService.kt`、`ui/mcp/`。
> 状态：已落地（2026-12）。本文记录"现在是怎么做的"；接口明细见 [`docs/MCP_API.md`](../MCP_API.md)，与代码不一致时以代码为准。

## 1. 组成与分层

```
ui/mcp/McpManageActivity            Compose 管理页（精准管理入口），只抛 McpManageAction
ui/mcp/McpManageViewModel           读服务真实状态 + 偏好，写 mcpPort / mcpDisabledToolModules / 保活开关
ui/mcp/McpKeepAlivePermission       保活权限清单（悬浮窗/通知/电池优化/本地网络）的唯一来源
ui/mcp/McpFloatingBallWindow        系统悬浮球（WindowManager 覆盖层），由 McpService 持有
service/McpService                  前台服务，持有 McpHttpServer；NetworkChangedListener 跟随网络
web/mcp/McpHttpServer               NanoHTTPD 壳：每个请求先 McpService.serve() 保活，再转 McpServer
web/mcp/McpServer                   JSON-RPC 2.0 内核：framing/批量/错误码/initialize/tools/resources
web/mcp/McpToolCatalog              模块 → 工具名清单（模块开关与页面展示的唯一归属来源）
web/mcp/<Module>McpTools            各模块工具：tools() 出 schema，call(name,args) 出结果信封
web/mcp/McpModuleSupport 等         纯 JVM 公共件（校验/分页/文本匹配/章节分页），可单测
data/repository/BookTagRepository   标签用例层（MCP 工具与标签管理页共用同一套写语义）
```

要点：

- **协议内核与工具分离**。`McpServer` 只懂协议；模块工具各自持有 schema 与实现，`McpServer` 通过
  `moduleToolProviders` 聚合 `tools()`、通过 `callModuleTool` 链式分发。一个工具不可能"出现在
  tools/list 却调用不到"（同一份清单）。
- **大字段走分片契约，不赌客户端上限**。MCP 客户端对超长工具结果普遍整段截断，所以：
  1. 结果信封的 `text` 与 `structuredContent` 是同一份 JSON 的重复序列化，超过 128K 字符时省略
     `structuredContent`（`MAX_STRUCTURED_CONTENT_CHARS`），响应体积减半；
  2. `book_source_get` 不再透传 `ReturnData`（raw_upstream 里会再带一份完整实体，叠加双序列化
     曾把 jsLib 放大四倍），改为专用实现：超过 `McpSourceFieldWindow.INLINE_FIELD_CHAR_LIMIT`
     (32K) 的字符串字段不内联，只在 `large_fields` 给长度，用 `field` + `offset`/`max_chars`
     分页拉全文，`sha256`/`total_chars`/`next_offset=null` 供完整性校验（窗口复用 `mcpTextWindow`，
     不切 UTF-16 代理对）；`book_source_list` 把「空结果/翻页越界」从 ok=false 改为 ok=true，
     避免 AI 把正常翻页终止当成工具失败而无限重试。
- **模块开关单点生效**。`PreferKey.mcpDisabledToolModules` 只存被禁用的模块 id（空 = 全开）。
  `McpServer.tools()` 按 `McpToolCatalog.moduleOf` 过滤；`tools/call` 在分发前先
  `requireModuleEnabled`。目录里查不到的工具 fail-open 保留，避免目录遗漏把工具"藏没了"。
- **事务可注入**。`BookTagRepository` 的批量写通过构造参数注入事务执行器（默认 `appDb.withTransaction`），
  纯 JVM 测试注入 `{ it() }`——注意 `{ it }` 只会返回代码块而不会执行它（Kotlin 隐式 Unit 收敛），曾因此
  挂过 10 个测试。

## 2. 传输与生命周期

- 端口 `AppConfig.mcpPort`（默认 1124），启动前校验：不得等于有效 `webPort` 或 `webPort + 1`
  （WebSocket 占 +1），越界偏好回退默认值。读写两端（`McpService.getPort()` 与管理页）用同一套规则。
- `McpService` 与 `WebService` 同构：前台通知（`NotificationId.McpService = 110`、`channelIdWeb`）、
  `NetworkChangedListener` 触发地址更新与 `EventBus.MCP_SERVICE`。
- 状态真相：`McpService.isRun` / `hostAddress`。管理页/偏好里残留的 true 不可信（进程被回收），
  页面用 `EventBus` + `onResume` 双路对齐。
- 每个请求到达时 `McpService.serve()` 只做保活（`onStartCommand` 对 `"serve"` 直接 Unit），
  **不会**重启服务器——否则运行中的 socket 会被掐断。
- **后台保活悬浮球**（可选，`PreferKey.mcpKeepAliveBall`）：服务注册
  `ActivityLifecycleCallbacks` 维护 started 计数，计数归零（App 整体退到后台）时在
  WindowManager 上挂一个系统悬浮球，回到前台立即移除；点击悬浮球用 launcher intent 拉回 App。
  保活本身只靠前台服务 + 通知，**不额外持锁**（与 WebService 一致的取舍）。
  `onTaskRemoved` 在开关开启时不 `stopSelf`，划掉任务后服务与悬浮球都继续存在。
- 悬浮球依赖四项权限，清单的唯一来源是 `McpKeepAlivePermission`：悬浮窗（必需，否则球画不出来）、
  通知（必需，前台服务通知与停止入口）、电池优化白名单（建议，避免息屏/长后台被回收）、
  本地网络（Android 17+ 必需，否则只有本机能连）。管理页开关打开即弹权限清单提醒，
  「一键授权」按清单顺序逐个申请（权限框架一次只受理一个请求），缺项也可以稍后逐项补。

## 3. 工具清单与归属

共 115 个工具，模块划分（用户决策：标签是书架子能力，不单列模块）：

| 模块 id | 工具数 | 说明 |
| --- | --- | --- |
| `general` | 2 | ping / 接口摘要 |
| `book_source` | 9 | 书源 CRUD/统计/发现分类解析/调试/跨源搜书（实现在 `McpServer`） |
| `explore` | 4 | 发现源与书单抓取 |
| `rss` | 27 | 订阅源 10 + 订阅内容 17（`rss_source_debug` schema 在源模块、执行在 `McpServer`） |
| `bookshelf` | 51 | 书架 38 + 标签 13 |
| `settings` | 16 | 目录/净化/字典规则 |
| `developer` | 6 | 网络日志（`DebugEventCenter.NETWORK`）与 App 调试日志（`AppLog`） |

归属由 `McpToolCatalogTest` 钉死：每个注册工具必须恰好归属一个模块，目录不允许有"幽灵工具"。

## 4. 与参考分支（NG_main）的有意差异

1. **AI 子系统整体不移植**：无 `McpInternalChannel`/能力分组/执行上下文/AI 记忆/聊天历史工具。
2. **角色卡工具不移植**：本分支无对应实体。
3. **网络日志换数据源**：NG 用 `help/http/NetworkLog`；本分支复用 `DebugEventCenter` 的
   `NETWORK` 分类（`UrlRecordInterceptor` 在 `recordUrl` 开启时产出）。无响应体，请求体仅 ≤1000 字符预览。
4. **混淆策略**：本分支保留 R8 混淆；MCP 结果以 `Map` 组 JSON，实体已被 `-keep **.data.entities.**` 覆盖。
5. **调试日志**：`AppLog.logs` 内存窗口直接暴露。

## 5. 验证方法

- 单测：`McpToolCatalogTest`（归属/幽灵工具/模块覆盖）、`BookTagRepositoryTest`（标签语义）、
  `BookshelfTagMcpToolsTest`（wire 校验）、纯工具件测试（分页/文本匹配）。
- 真机冒烟（root 设备）：`adb root` 后 `am start` 管理页 + `am start-foreground-service` 拉起服务，
  `adb forward tcp:18080 tcp:<port>` 后本机 `curl` 打 initialize/tools/list/抽样工具；模块开关在页面点击后
  立即用 `tools/list` 复核。
- 已知坑：模拟器历史偏好可能残留 `mcpPort`/`mcpService` 脏值；冒烟前先确认实际监听端口
  （`netstat -tlnp | grep <pkg>`）。
