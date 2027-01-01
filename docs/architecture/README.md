# docs/architecture 索引

> 本目录存放**长期有效**的模块架构说明、设计方案、技术笔记与测试/验证方法论——回答"这块现在是怎么做的 / 这类事该怎么做"。
> 与之相对：一次性改造方案 / 计划 / 根因分析归 [`docs/archive/`](../archive/)，项目级强制规范归 [`docs/project-rules/`](../project-rules/)。三者不要混。
> **维护约定（与 [docs/project-rules/README.md](../project-rules/README.md) 同理）**：新增文档后必须登记到本索引，不允许文件躺在目录里没人知道；遵循"文档是导航不是契约、以代码为准"。

## 一、模块架构与设计说明

> 想了解某个模块"现在是怎么设计的"，先查这张表。
> ⚠️ 本组多为已落地功能的设计快照（已归档），架构类文档会随代码演进滞后；发现与代码不符时一律**以代码为准**，并顺手修正或标注文档。

| 文件                                                                                   | 讲什么                                                                                                                 | 什么时候读                                                                                               |
| -------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| [Web服务代码架构.md](./Web服务代码架构.md)                                             | 内置 HTTP/WebSocket 服务的代码结构与路由                                                                               | 改 `web/`、`api/` 或 WebSocket 端点前                                                                    |
| [MCP服务架构.md](./MCP服务架构.md)                                                     | 原生 MCP 服务的分层（协议内核/模块工具/管理页）、模块开关、与 NG 参考分支的差异                                        | 改 `web/mcp/`、`service/McpService.kt`、`ui/mcp/` 或调整工具清单时                                       |
| [cookie-management-design.md](./cookie-management-design.md)                           | Cookie 管理设计（存储、作用域、随请求携带）                                                                            | 动网络层 Cookie 逻辑、排查登录态问题时                                                                   |
| [highlight-rule-architecture.md](./highlight-rule-architecture.md)                     | 正文高亮规则架构                                                                                                       | 改高亮匹配 / 段落气泡渲染相关代码时                                                                      |
| [rss-debug-design.md](./rss-debug-design.md)                                           | 订阅源（RSS）调试功能的设计与实现结构                                                                                  | 动 `ui/rss/source/debug/` 或对照书源调试能力时                                                           |
| [TextMenuCustomization.md](./TextMenuCustomization.md)                                 | 阅读页文本选择菜单项自定义功能说明                                                                                     | 改正文选择菜单、菜单 ID 与 `res/menu/` 映射时                                                            |
| [溢出菜单管理.md](./溢出菜单管理.md)                                                   | View 系顶栏溢出菜单的「管理菜单」（隐藏/排序/改名）：三个钩子的分工与 AppCompat 时序依据、持久化约定、试点页与已知边界 | 给新页面接入溢出菜单管理、改 `OverflowMenuManager` / `OverflowMenuConfig`、或要把 Compose 顶栏菜单接入时 |
| [日志体系与选型说明.md](./日志体系与选型说明.md)                                       | 项目内 5 个日志入口（android.util.Log / DebugLog / LogUtils / TimberLog / AppLog）的去向、开关与选型                   | 想知道某行日志会出现在 logcat / 文件 / 日志页哪一处、或新写日志该用哪个时                                |
| [底部弹窗面板清单.md](./底部弹窗面板清单.md)                                           | 全项目从下往上弹出的抽屉 / 面板（Compose ModalBottomSheet、View BottomSheet、`Gravity.BOTTOM` 对话框）的组件与入口清单 | 新增 / 改造底部弹窗、排查弹窗样式与 insets / 灰阶坑时                                                    |
| [Compose触摸分发与ModalBottomSheet手势.md](./Compose触摸分发与ModalBottomSheet手势.md) | AndroidView + Compose 手势共存时的 pointer 分发与 nestedScroll 两条独立路径、一手源码证据                              | 排查 WebView 在底部弹窗内跟手、改 View/Compose 互操作手势时（升级 BOM 后复核）                           |

## 二、测试与验证方法论

> 端到端 / 真机验证的操作手册与选型，配合强制规范 [docs/project-rules/e2e-testing-rules.md](../project-rules/e2e-testing-rules.md) 与 [docs/project-rules/testing.md](../project-rules/testing.md) 使用。

| 文件                                                                       | 讲什么                                                                                              | 什么时候读                                                       |
| -------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------- |
| [Web服务端到端测试方法.md](./Web服务端到端测试方法.md)                     | 内置 Web 服务（传书/备份/书架接口）三层 E2E 验证的操作手册与坑                                      | 改动 Web 服务行为代码后做回归验证（规范见 e2e-testing-rules.md） |
| [adb免点击验证数据驱动功能.md](./adb免点击验证数据驱动功能.md)             | 非 Web 的"数据驱动 + 有内部调试页/logcat 锚点"功能，用 adb 免点击验证（书源/JS 调试页），含现成脚本 | 验证 Rhino JS 引擎、书源解析规则、调试页报错渲染等               |
| [E2E测试概念与自动化框架选型.md](./E2E测试概念与自动化框架选型.md)         | E2E 在测试体系的定位、Espresso/UIA/Maestro/Playwright 选型与接入建议                                | 讨论"要不要 / 用什么框架把 E2E 自动化进 CI"时                    |
| [JVM探针测试方法.md](./JVM探针测试方法.md)                                 | 本地 JVM 一次性"量尺"测试：不装 APK 跑两段候选代码量化差距并断言等价                                | 优化解析/性能、想在真机前快速验证"改动是否等价 / 快了多少"时     |
| [无AndroidSDK时的临时JVM验证环境.md](./无AndroidSDK时的临时JVM验证环境.md) | 隔离安装 JRE/Kotlin、依赖替身、逻辑测试与探针的实测方法、效果和内存边界，不替代 Android 构建或真机  | 缺少完整 Android 工具链、准备临时验证纯 Kotlin 业务时            |

## 三、工程 / 构建技术笔记

| 文件                                                                     | 讲什么                                                                                                        | 什么时候读                                                                                   |
| ------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| [ci-build-parallel-and-r8-notes.md](./ci-build-parallel-and-r8-notes.md) | CI 打包并发控制（Actions Matrix）与 R8 混淆的决策背景笔记                                                     | 调 `.github/workflows/` 并发、排查混淆问题时（实配以 workflow 与 `proguard-rules.pro` 为准） |
| [android-lint-门禁与提速.md](./android-lint-门禁与提速.md)               | Android Lint 门禁机制、范围自适应（`lintResolveScope()`/`-PlintFast`）、排障实录与"为什么慢/怎么真能快"的结论 | lint 跑不过/超慢、调 `app/build.gradle` 的 lint 配置、Windows 下跑 CLI lint 前               |

## 四、文档治理方法论

| 文件                                                             | 讲什么                                                               | 什么时候读                                         |
| ---------------------------------------------------------------- | -------------------------------------------------------------------- | -------------------------------------------------- |
| [AI指令文档维护与有效性验证.md](./AI指令文档维护与有效性验证.md) | CLAUDE.md / AGENTS.md / `docs/project-rules/` 的维护方法与有效性验证 | 想改 AI 指令文件、评估"改了规范到底有没有更有效"时 |
