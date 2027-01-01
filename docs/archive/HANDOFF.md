# 缓存管理页性能优化 · 交接

> 临时交接文档，任务收尾时按 CLAUDE.md「计划/方案文档的收尾」处理（删除或归档，不进 docs/ 根目录长期区）。
> 创建：2026-12-28 · 基线提交：`66e843f4c`（当前分支 test，工作区未提交）

## 1. 需求与方案

用户反馈「缓存管理界面每次打开都转圈很久」，确认根因是每次进入都全量重算且页面级 ViewModel 缓存随退出失效。
用户已确认的方案：**快照优先展示 + 后台增量更新 + 精准失效**。

行为目标：

- 首次打开先显示书名，后台补章节数与占用；
- 进程内重进/切分类复用未过滤快照，只核对书目版本与文件指纹；
- 单本变化只重算那一本；手动刷新强制全量校准；
- 统计 Tab 首次点开才计算；清理成功才失效；
- 不改任何用户可见功能（搜索、下载、媒体判定、清理、上传行为保持）。

## 2. 已改文件

**新增（主实现）**

| 文件 | 职责 |
|---|---|
| `app/src/main/java/io/legado/app/domain/model/CacheBookInfo.kt` | 轻量只读书目快照 + `CacheBookItem`（原 `CacheManageModels.kt` 中的定义已删） |
| `app/src/main/java/io/legado/app/domain/gateway/CacheCatalogGateway.kt` | 快照读取/加载/单书刷新/失效契约 |
| `app/src/main/java/io/legado/app/data/repository/CacheCatalogRepository.kt` | 进程内分类型快照、两阶段发布、增量指纹复用、批量并发测量 |
| `app/src/main/java/io/legado/app/data/repository/RoomCacheCatalogSource.kt` | Room 书目/章节查询 + 真实目录指纹与清点（含媒体） |

**修改**

| 文件 | 改动 |
|---|---|
| `ui/book/storage/CacheManageViewModel.kt` | 删约 311 行全量加载逻辑，接 `cacheCatalog`；`refreshItem` 合并节流事件并兜底轮询；搜索/章节弹窗/删除/上传改用 `toActionBook()` 取完整实体 |
| `ui/book/storage/CacheManageScreen.kt` | 统计 Tab 按需加载；删除「非 Clearing 就作废」的错误副作用；刷新按钮 → `cacheViewModel.refresh()`；清理成功回调 `onBooksCleared`；统计首屏未完成时不渲染列表 |
| `ui/book/storage/StorageManageViewModel.kt` | 去掉 `init` 全量计算；`loadCacheInfo(force, bookRevision)`；旧任务未结束时取消并 `join()` 后强刷；清理路径合并为 `clear()`，仅书籍清理通知书单 |
| `ui/book/storage/StorageDataProvider.kt` | 接口加 `invalidateSizes()` / `sizesFresh()` |
| `help/storage/StorageCalculator.kt` | 书籍统计独立 `BookStats` 实例 + `invalidateBookCache()`；`isCacheValid` 改 private；`getBookFolderMap` 空安全 |
| `data/dao/BookChapterDao.kt` | `getChapterCounts(urls)` 按当前分类书目集合查询，删全量聚合与 `getChapterCountWithoutVolume` |
| `help/book/CacheManifestHelper.kt` | `read(file, force)` 支持跳过时间戳记忆 |
| `ui/book/storage/CacheManageModels.kt` / `components/CacheManageBookCard.kt` | 适配领域层 `CacheBookItem` |
| `assets/web/help/md/updateLog.md` | 2026/12/28 perf 条目 |
| `assets/web/help/md/bookCacheHelp.md` | 新增「查看缓存占用」说明（help-doc-sync 门禁要求） |

**测试**

- `app/src/test/java/io/legado/app/data/repository/CacheCatalogRepositoryTest.kt`（新增 6 例）
- `app/src/test/java/io/legado/app/ui/book/storage/CacheManageViewModelTest.kt`（+2 例行为测试）
- `app/src/test/java/io/legado/app/ui/book/storage/StorageManageViewModelTest.kt`（+3 例）

## 3. 验证结果（已实测）

环境：本机无 Android SDK / Gradle 分发，`java` 不在 PATH，`./gradlew` 直接失败。已用**项目外隔离 JVM 工具链**（`/tmp/legado-kotlin-WU4BFD0b/`，Zulu JDK 17 + Kotlin 2.3.10 编译器 + JUnit 4.13.2 + Turbine 1.2.0 + coroutines-test 1.10.2，依赖均校验 sha1）编译仓库真实 Kotlin 源码并跑测试，平台类用最小替身（`/tmp/.../Stub*.kt`，不入库）。

- `bash /tmp/legado-kotlin-WU4BFD0b/check.sh` → **OK (25 tests)**，含：
  - 冷启动先给书名、重进/切分类复用、未过滤快照；
  - 磁盘改动只补扫单本、章数变化只重查单本、force 绕过复用；
  - 只剩清单的书不查章节表、清理后不复活；
  - **清理期间旧批次不能复活已删行**（修过的竞态，回归测试锁定）；
  - 5 分钟 TTL 只校准目录、不全量重查章数；阅读进度变化不触发任何重算；
  - 媒体找回按去卷后真实章数（1 卷 + 1 真章场景）；
  - 统计页强刷/新版请求不被在途旧任务吞掉（修过，回归锁定）；
  - 真实目录清点：`.nb` 计数、嵌套 images 字节、原地改写文件后指纹校准。
- SQLite 模拟（项目 chapters 表结构 + 原始 SQL）：10 万章时新查询约 11 万指令 vs 旧全库聚合约 110 万，`SEARCH ... USING INDEX index_chapters_bookUrl`。
- `git diff --check` 通过；变更 13 改 + 5 新增，未触碰 build.gradle / 版本目录 / schema。

**未验证（环境受限，不算通过）**：`./gradlew test`、`./gradlew lint`、真机/模拟器端到端、Compose UI 回归。

## 4. 审查情况

- 并行 Spec 审查子代理报出 4 项，**均已修复并补测试**：①章数与占用共用 TTL 导致整类过期全量重算（已拆分：章数按书目版本、占用按指纹 + 错峰校准）；②统计进行中强刷/新版请求被吞（已取消旧任务并补跑）；③媒体找回误用书目 `totalChapterNum`（已传去卷后的 `totalChapterCount`）；④进程级 30 秒统计缓存与页面版号生命周期不一致（已加 `invalidateBookCache()` 并在删除/下载路径调用）。
- Standards 审查子代理运行失败，**未拿到报告，需补做**。
- 代码审查 skill（CLAUDE.md 核心规则 8）尚未执行。

## 5. 下一步清单

1. **有 Android 环境的机器上**：`./gradlew app:downloadCronet`（若未做）→ `./gradlew :app:testAppMaxDebugUnitTest` → `./gradlew lint`。
2. 补跑 Standards 维度 code-review（`code-review` skill，Standards + Spec 两份独立报告），处理存量 TAG/注释规范项。
3. 真机验证（参考 `docs/architecture/` E2E/adb 免点击方法）：大书库（几十万章）下首帧、重进、切 Tab、下载进度、清理后切回分类的数字一致性。
4. 检查 `git diff` 中 `StorageCalculator` 无关清理项是否保留；确认 `getChapterCounts(urls)` 删掉的旧全量方法无其他调用方（已全局 grep 仅余本特性调用）。
5. 提交（Conventional Commits 中文，`perf(缓存管理): ...`），同批带 updateLog 与 bookCacheHelp 改动以满足 pre-commit 帮助文档门禁；**未经用户授权不得 push**。
6. 收尾：删除或归档本 HANDOFF.md（按 CLAUDE.md「计划/方案文档的收尾」）。

## 6. 已知边界

- 快照是**进程内**的：杀掉进程后首次打开仍是「书名先行 + 后台补全」，不落盘（刻意，避免文件快照与真实缓存漂移）。
- 目录指纹用 `lastModified`，原地覆盖同大小文件可能漏检，靠 5 分钟错峰校准 + 手动刷新兜底。
- `refreshItem` 现在每次下载事件都 `markBooksChanged()`（+1 版号并失效进程级书籍统计），事件频率高时只增加计数与一次 volatile 写，不触发扫描；若后续发现统计抖动可再把失效收敛到「计数/大小真的变化」时。
- 未提交任何代码；未 push。
