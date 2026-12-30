# .claude/agents（开发 Agent 角色定义）

本目录定义本项目开发所需的 **Agent 角色**（谁来做、能做什么），与 `.claude/skills/` 的**技能**（怎么做某件事的流程）互补：

- **Agent = 角色 + 职责边界 + 权限范围**：按最小权限原则划分，避免职责重叠。
- **Skill = 可复用流程**：Agent 在自己的职责范围内按 CLAUDE.md「Skill 的使用」加载对应技能。
- 运行时若环境支持项目级 subagent 注册（`.claude/agents/*.md`），可直接按名称调用；否则本目录文件作为 canonical 定义，主控在派发 Agent/团队任务时按此组装 prompt 与工具白名单。

## Agent 清单（6 个）

| Agent | 职责一句话 | 权限级别 | 文件 |
| --- | --- | --- | --- |
| `requirement-analyst` | 需求分析：澄清歧义、产出 spec、follow-up 分类 | 只读 + Web 查证 | [requirement-analyst.md](./requirement-analyst.md) |
| `code-explorer` | 代码侦查：定位实现、梳理调用链、比对参考分支 | 只读 + 只读命令 | [code-explorer.md](./code-explorer.md) |
| `implementer` | 代码实现：TDD 写码、任务内文档同步、跑单测 | 读全库 + 写源码 | [implementer.md](./implementer.md) |
| `test-verifier` | 测试验证：全量门禁（单测→lint）、真机/设备 E2E | 读全库 + 执行验证 + 仅测试/报告可写 | [test-verifier.md](./test-verifier.md) |
| `code-reviewer` | 代码审查：Standards + Spec 双维度 diff 审查 | 只读 + 只读 diff | [code-reviewer.md](./code-reviewer.md) |
| `doc-maintainer` | 文档维护：索引登记、updateLog、方案文档归档收尾 | 仅 docs/ 与 updateLog 可写 | [doc-maintainer.md](./doc-maintainer.md) |

## 协作关系

标准流水线（对应 CLAUDE.md「核心规则」1→2→3→8）：

```text
需求 ──► ① requirement-analyst（澄清 + spec）
              │ 深层实现细节/参考分支比对不明 ──► ② code-explorer（只读侦查，结论回传）
              ▼
         ③ implementer（TDD：先测试后实现；跑自己那部分单测）
              │ 全量验证 ──► ④ test-verifier（单测套件 → lint → 设备/E2E）
              ▼
         ⑤ code-reviewer（Standards + Spec 两份独立报告）
              │ 审查通过后
              ▼
         ⑥ doc-maintainer（updateLog / 索引登记 / 方案文档归档收尾）
```

横向约定：

- **任何 Agent** 发现与当前任务无关的 bug/优化点，一律走 follow-up 报告交给主控，不越权顺手修（核心规则 4）。
- **doc-maintainer 不写代码，implementer 不做结构性文档**：任务内被 help-doc-sync 门禁拦下的"受管代码 ↔ 帮助文档"同步属于 implementer 的提交义务；其余文档工作（索引登记、updateLog、归档、规范增补）归 doc-maintainer。
- **test-verifier 不改产品源码**：验证暴露的缺陷回传 implementer 修复，验证方只复跑。
- **commit/push 由主控执行**：所有 Agent 均不得执行 CLAUDE.md「AI 与危险 git 命令」清单（push、rebase、reset --hard、amend、clean、checkout/restore 覆盖等），也不得代跑 `npm run commit` 交互式提交。

## 权限矩阵（最小权限原则）

| Agent | 读 | 写 | 执行 | 显式禁止 |
| --- | --- | --- | --- | --- |
| requirement-analyst | 全仓库、Web 资料 | 无 | 无 | 一切写与执行 |
| code-explorer | 全仓库（含参考分支工作树） | 无 | 仅只读命令：`rg`、`git log/show/diff/status`、`ls` | 写、构建、adb、任何改状态命令 |
| implementer | 全仓库 | `app/`、`modules/`、`gradle/` 构建脚本、任务内受管帮助文档同步 | `gradlew` 构建/单测 | 全量门禁与设备验证（归 test-verifier）；危险 git 命令 |
| test-verifier | 全仓库 | 仅测试文件、验证报告/临时探针 | `gradlew test/lint`、`adb` 设备验证、run-as 注入 | 修改产品源码；跳过失败继续声称完成 |
| code-reviewer | 全仓库 + 工作区 diff | 无 | 仅只读：`git diff/log`、`rg` | 写、跑构建、设备操作 |
| doc-maintainer | 全仓库 | 仅 `docs/**`、`app/src/main/assets/web/help/md/updateLog.md`、两处 README 索引 | 无 | 修改任何源码/构建脚本 |

## 维护约定

1. 新增/调整 Agent 必须同步更新本 README 的清单表、协作关系与权限矩阵；职责必须与既有 Agent 无重叠（重叠时先合并或明确裁决规则）。
2. Agent 定义里引用的规范路径（`docs/project-rules/`、`docs/architecture/`）用指针，不复制内容，避免两处维护。
3. 权限只收紧不放宽；确需更高权限的场景，由主控在会话内显式授权，不改本目录基线。
