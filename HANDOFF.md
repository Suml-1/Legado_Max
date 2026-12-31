# 会话交接

> 新会话先读本文件，再开始工作。本文件是本次会话结束时的快照；新改动后同步更新。

## 当前进度

- 分支 `test`，HEAD `9f5bbe82b`，比 `origin/test` 领先 2 条本地提交，未推送。
- **表中第 1–5 项已改代码、补测试和更新日志，尚未提交，待 Android 构建与真机复验。** 第 6–14 项未动。
- 既有两次提交：
  - `40fc2469d` `feat(列表排序): 完善定时任务和订阅源拖拽排序`
  - `9f5bbe82b` `refactor(顶栏): 统一 Compose 更多菜单组件`

## 本轮改动（未提交）

- 1、2：删除前固定所选书籍和日期，单本与批量按同一范围在 Room 事务内删除。按日扣减时保留旧备份中没有日期明细的时长。批删始终确认并展示范围；取消、返回和点外部都丢弃勾选草稿。时间线删除后取消旧翻页再刷新。
- 5：月历从首周周一排到末周周日，星期标题与日期格使用相同列间距。
- 4：URL 输入框、激活标签、角标与查询共用即时筛选状态；单独清除关键词保留其他筛选，清除全部一次重置。
- 3：书源与订阅源的「发现」区分加载中、空、失败和有数据。失败或空结果可重试，仍可手动添加，保留正常的订阅源默认入口。

## 之前已提交的改动

- `40fc2469d`：`RssSourceDao`、`RssSourceOrderRepository`（新增）、`RssSourceOrderGateway`（新增）、`AutoTaskActivity`/`Adapter`/`ViewModel`、`RssSourceActivity`/`Adapter`/`ViewModel`、`RssSourceManualOrderTest`（新增）、`SourceMRssHelp.md`、`updateLog.md`。
- `9f5bbe82b`：新增 `AppTopBarActionMenu.kt`；迁移 `ExploreShowScreen`、`ReadRecordScreen`、`ConfigItemMenu`、`HttpDebugScreen`、`DebugLogScreen`、`BookshelfTagManageScreen`、`ModernExploreContent`、`HomepageScreen`、`ModernRssContent`、`SourceRecycleBinScreen`、`DirectLinkUploadScreen`、`UrlRecordScreen`；调整 `AppDimens` 与 `docs/project-rules/compose/theme-styles.md`；`updateLog.md` 增加顶栏日志。

## 验证结果

- 临时 JRE 17 + Kotlin 2.3.10 独立编译运行：阅读记录仓库 21 个、删除确认 2 个、日历 2 个、URL 筛选 2 个、发现分类 3 个，共 30 个 JUnit 用例通过。日历覆盖公历 400 年的 4,800 个月。另有 2 个临时 ViewModel 探针验证删除范围快照、清除筛选后的 DAO 参数。使用内存 Fake DAO 和 Android 依赖替身，不是真实 Room 或 Android 集成测试。
- `git diff --check`、新增文件行尾检查、Kotlin 语法解析、四套新增字符串的 XML、键名和占位符校验通过。
- 本机无完整 JDK / Android SDK，未运行 Gradle 单测、KSP/Compose 构建、Lint 或真机验证。换到有 JDK 17、Android SDK 37 的环境后先按项目要求准备 Cronet，再跑 `./gradlew :app:testAppMaxDebugUnitTest :app:assembleAppMaxDebug`、`./gradlew :app:lintAppMaxDebug`。

## Compose 修复优先级

先按用户影响排；影响接近时优先改动手小、易验证的。改动量是估计。

| 顺序 | 问题 | 影响 | 改动量 |
|---:|---|---|---|
| 1 | 阅读记录按日筛选后，批量删除会删到其他日期 | 高：误删数据 | 中 |
| 2 | 取消删除后，「不再提示」仍然生效 | 高：下次单删跳过确认 | 小 |
| 3 | 首页模块管理「发现」没有分类时一直转圈 | 中：分不清没数据还是卡住 | 中 |
| 4 | URL 记录清除搜索后，输入框还显示旧关键词 | 中：输入和结果不一致 | 小 |
| 5 | 阅读日历末周错位，部分月份多出一行 | 中：日期和星期对不上 | 小 |
| 6 | `GlassCard` 静态卡片也可点；壁纸卡片样式不统一 | 中：无效点击、壁纸被遮住 | 小到中，先修点击 |
| 7 | 发现／订阅标签不会定位到新选中项，也缺少选中语义 | 中：窄屏和 TalkBack 体验受影响 | 中 |
| 8 | 公共滚动柄在整条右缘响应拖动 | 中：可能抢列表滚动手势，先真机核对 | 中 |
| 9 | 封面加载分叉：阅读记录动图只剩首帧，瀑布流可能重复加载 | 中：展示不一致、额外加载 | 中到大，分批做 |
| 10 | 分段标签栏被跨模块使用，却还放在配置模块里 | 中：公共组件反向依赖业务模块 | 小 |
| 11 | 首页来源管理重复实现筛选、来源行、模块操作行和拖拽列表 | 中：同样的交互要维护两套 | 中，先抽模块操作行 |
| 12 | 底部弹层重复处理系统栏、防抖和墨水屏 | 中：同一类问题容易反复修 | 中 |
| 13 | 首页、发现、订阅各自拼顶栏外壳 | 低到中：样式和系统栏处理容易漂移 | 中 |
| 14 | 空态反复手写，公共组件只支持单行文字 | 低：主要影响一致性和维护 | 小 |

## 下一步清单

1. **先用测试数据复验 1、2**：同书跨两日、同名不同设备、旧总计叠加新记录。按日多选后只删所选日；无筛选显示所有日期。勾选「不再提示」后分别取消、返回、点外部，再单删仍询问；确认后仅单删免提示。时间线翻页时删除不应重新出现旧行。
2. 复验 3–5：发现分类为空、错误、重试成功、快速换源、手动添加；URL 连续输入后分别清除单项和全部；日历核对 2021 年 2 月、2024 年 2 月和 2026 年 12 月。
3. **下一批从第 6 项开始**：先修 `GlassCard` 静态卡片无效点击，再统一壁纸卡片容器色、圆角和零阴影。
4. 逐项处理第 7–14 项；涉及手势、TalkBack、动图/封面的项先真机复验再改。

## 当前工作区说明

- 本轮工作未暂存、未提交、未推送，新增源码和测试不要漏掉；`HANDOFF.md` 原为未跟踪文件，是否提交仍待确认。
- 复查留意：时间线加载异常的统一提示、URL 搜索词跨进程恢复、无标题订阅默认项在分类弹层的显示属于后续核对项。
- 临时验证环境的组成、运行方式、效果和占用见 [无 Android SDK 时的临时 JVM 验证环境](docs/architecture/无AndroidSDK时的临时JVM验证环境.md)；现已清理临时目录。
