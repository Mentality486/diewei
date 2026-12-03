# PROJECT_PROGRESS — DIEWEI 进度真相源

> 本文件是进度的**唯一真相源**。每轮工作结束必须更新：做了什么 / 没做什么 / 下一步。
> 任何 Agent 接手项目时，先读本文件恢复到当前状态，不得从零开始。

**最后更新**：阶段 1 完成
**当前阶段**：阶段 1（需求分析 + 正式 PRD）— **已完成，等待用户确认**
**下一阶段**：阶段 2（系统架构设计）

---

## 一、阶段总览

| 阶段 | 内容 | 状态 | 出口条件 | 确认状态 |
| --- | --- | --- | --- | --- |
| 1 | 需求分析 + PRD | ✅ 完成 | docs/01-product 齐备 | ⏳ 等待用户确认 |
| 2 | 系统架构设计 | ⬜ 未开始 | Mermaid 图 + 选型理由 | — |
| 3 | 数据库设计 | ⬜ 未开始 | 空库一次性执行成功 | — |
| 4 | API 设计 | ⬜ 未开始 | OpenAPI 可解析 | — |
| 5 | 工程结构落地 | ⬜ 未开始 | 编译/构建/compose 通过 | — |
| 6 | 模块开发（11 批） | ⬜ 未开始 | 每批 DoD 通过 | — |
| 7 | 集成测试 + 业务闭环 | ⬜ 未开始 | E2E 13 条全绿 | — |
| 8 | 部署上线 + 交付 | ⬜ 未开始 | 备份恢复演练通过 | — |

---

## 二、阶段 1 完成明细

### 2.1 产出文件（全部已落盘，非占位）

| 文件 | 规模 | 内容要点 |
| --- | --- | --- |
| `docs/01-product/PRD.md` | 465 行 | 产品定义与边界、价值主张、用户画像 C1/C2/C3/O1、场景 S1–S8、角色权限矩阵（6 角色）、**127 条 FR**（AUTH 12 / AGENT 8 / CONV 12 / MEM 14 / KB 9 / MODEL 9 / CTX 5 / MEDIA 8 / SYNC 6 / BILL 8 / ADMIN 12 / SYS 8 / SEC 6 / PERF 3 / OBS 2 / AVAIL 2 / COMPAT 1 / COST 1 / MAINT 1）、13 条流程索引、数据与状态约束、NFR、**§9 需求冲突裁决 C1–C14**、§10 待验证项 TBD-01~06 |
| `docs/01-product/USER_STORIES.md` | 156 行 | **80 条故事**，10 组（US-AUTH/AGENT/CONV/MEM/KB/MODEL/MM/BILL/ADM/SYS），带优先级与 FR 关联，P2 备档 |
| `docs/01-product/USER_FLOWS.md` | 420 行 | **F-01~F-13 共 13 条流程**（Mermaid 图 + 状态表）+ §15 跨流程约束 |
| `docs/01-product/APP_PAGE_LIST.md` | 421 行 | **55 个页面/组件**（P-01~P-98 分段编号，P0 52 + P1 3），含 lib 分层、6 态规范、页面-接口映射、页面 DoD |
| `docs/01-product/ADMIN_PAGE_LIST.md` | 359 行 | **39 个页面**（A-01~A-111 分段编号，P0 31 + P1 8），含权限码、数据四条红线、页面-接口映射、后台 DoD |
| `docs/01-product/MVP_SCOPE.md` | 136 行 | 必须做 / 允许降级 10 项 / 明确不做 13 项 / 11 批判据 / M1–M8 / 成功判据 |
| `docs/01-product/ACCEPTANCE_CRITERIA.md` | 306 行 | 通用规则 G-01~G-07、阶段关卡、**126 条 AC**（AUTH 16 / AGENT 10 / CONV 11 / MEM 15 / CTX 6 / MODEL 10 / KB 8 / MM 8 / BILL 10 / ADM 10 / ENG 13 / SEC 9）、E2E-01~13、阶段 1 自身验收、§16 需求覆盖映射 |
| `docs/01-product/RISK_REGISTER.md` | 115 行 | **35 条风险**（P0 9 / P1 19 / P2 7），含概率/影响/应对/负责人/触发信号 |
| `docs/01-product/STAGE1_ACCEPTANCE_REPORT.md` | — | 阶段 1 验收报告：15 项任务核对、16 份文件清单、23 项真实验证、判定结论 |
| `AGENTS.md` | 8.6 KB | 最高约定：身份、技术栈、目录、阶段关卡、10 条质量禁令、编码约定、提交约定、文档纪律、6 条安全红线 |
| `README.md` | 4.6 KB | 项目说明、当前状态、能力清单、文档索引、本地开发命令 |
| `docs/DECISION_LOG.md` | 6 KB | D-001~D-018，含理由与影响 |
| `docs/TODO.md` | — | 待办与阻塞 |
| `docs/RISK_REGISTER.md` | — | 风险索引（指向 01-product 明细） |
| `docs/PROJECT_PROGRESS.md` | 本文件 | 进度真相源 |

### 2.2 关键裁决（详见 DECISION_LOG）

- **C1** 一用户一租户（所有表必须带 `tenant_id`）
- **C3** 推送降级为前台通知（无 FCM/APNs 凭据）
- **C7** 管理员默认不可读用户聊天/记忆/文档正文
- **C8** V1 硬限 1 个活跃 Agent，但结构按 N 设计
- **C10** Java 21（非 17）+ Spring Boot 3.x
- **C11** iOS 只到静态检查与签名文档，不产出 IPA
- **C12** 无支付/邮件凭据 → 后台手工开通 + 验证码落日志（生产未接则阻断）
- **C13** security 模块承载认证与租户上下文，admin 模块不反向依赖
- **C14** 锁定记忆的自动更新转"待确认建议"

### 2.3 本阶段真实执行过的验证

| 验证 | 命令/方式 | 结果 |
| --- | --- | --- |
| 工作区可写 | write 工具写入 UNC 路径 | 通过（修复属主后） |
| 属主修复 | `wsl.exe -d Ubuntu-24.04 -u root -- chown -R wangchong:wangchong /home/wangchong/projects/diewei` | 输出 CHOWN_OK |
| 工具链探测 | `java -version` / `mvn -v` / `node -v` / `docker compose version` | JDK 21.0.13.1、Maven 3.9.9、Node v22.22.0、Compose v5.7.0 均可用 |
| 缺失项探测 | `which flutter` / `which pnpm` / `which psql` / `which redis-cli` | 四项均缺失，已登记 R-ENV-01/03 |
| 文件落盘核对 | `Get-ChildItem -Recurse -File` | 16 个文件，总计约 200 KB，无 0 字节文件 |
| 文档自洽核对 | `grep`/`wc` 统计 FR/冲突/页面/故事/AC/风险 | 127 FR、14 冲突、55/39 页面、80 故事、13 流程、126 AC、13 E2E、35 风险，均与正文一致 |
| git 基线 | `git log --oneline` | `a6fbbc3`（产品文档）、`f7f6d37`（治理文档+验收报告），工作区干净 |

---

## 三、未完成 / 明确不做（当前阶段）

- 未写任何业务代码（**按流程要求**，阶段 1–4 不写代码，见 D-014）。
- 未创建 `diewei-server` / `diewei-app` / `diewei-admin-web` 目录（阶段 5 起）。
- 未建数据库（阶段 3）。
- iOS 真机包、推送、支付、邮件：环境无凭据，已降级并登记。

---

## 四、下一步（阶段 2 计划）

进入阶段 2 后产出 `docs/02-architecture/`：

1. `ARCHITECTURE.md` — 分层架构、模块划分（Maven 多模块）、依赖方向、系统上下文图
2. `MODULE_DESIGN.md` — 每个模块职责/对外接口/依赖，边界纪律
3. `SEQUENCE_DIAGRAMS.md` — 关键时序（对话流式+断线续传、记忆提取注入、知识检索、额度扣减、BYOK 调用）
4. `DATA_FLOW.md` — 数据流向（消息、媒体、向量、任务）
5. `DEPLOYMENT_ARCHITECTURE.md` — 容器编排拓扑、网络、存储、备份
6. `TECH_STACK_DECISION.md` — 选型对比与理由
7. `NON_FUNCTIONAL_DESIGN.md` — 性能/可用性/可观测性/容量估算

出口：所有图用 Mermaid 可渲染；每项选型有理由与被否方案；用户确认后才进阶段 3。

---

## 五、环境快照（阶段 1 实测）

| 项 | 值 |
| --- | --- |
| OS | Ubuntu 24.04（WSL2），20 核 / 15 GB 内存 / 922 GB 可用 |
| 工作区 | `/home/wangchong/projects/diewei`（UNC：`\\wsl.localhost\Ubuntu-24.04\home\wangchong\projects\diewei`） |
| 属主 | wangchong:wangchong |
| JDK | OpenJDK 21.0.13.1 |
| Maven | 3.9.9（/usr/local/bin/mvn） |
| Node / npm | v22.22.0 / 10.9.4 |
| Docker | 可用，Compose v5.7.0；已有容器 aihub-mysql、aihub-redis |
| Git | 2.43.0，user.name=WangChong，user.email=17638357663@163.com |
| **缺失** | flutter、pnpm、psql、redis-cli |
| 无 macOS/Xcode | 影响 iOS 交付范围（C11） |
