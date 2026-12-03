# TODO — DIEWEI 待办与阻塞

> 每轮更新。`[ ]` 未开始 / `[~]` 进行中 / `[x]` 完成 / `[!]` 阻塞。
> 阻塞项必须写清"卡在哪、需要谁、需要什么"。

---

## 阶段 1（需求分析 + PRD）

- [x] 读总控提示词并梳理全部需求
- [x] 冲突检测与裁决（C1–C14）
- [x] 明确第一阶段只做 App + 后台
- [x] 明确 Android/iOS 交付范围（C11）
- [x] 明确 App 与后台职责边界（C7）
- [x] 明确 MVP 与后续版本（MVP_SCOPE.md）
- [x] 用户流程设计（USER_FLOWS.md，F-01~F-13）
- [x] App 页面结构（APP_PAGE_LIST.md，P-01~P-98）
- [x] 后台页面结构（ADMIN_PAGE_LIST.md，A-01~A-111）
- [x] 验收标准（ACCEPTANCE_CRITERIA.md）
- [x] 风险清单（RISK_REGISTER.md）
- [x] 根目录治理文档（AGENTS.md / README.md / PROGRESS / DECISION_LOG / TODO）
- [x] git 仓库初始化并提交阶段 1 基线（`a6fbbc3`、`f7f6d37`）
- [x] 阶段 1 验收报告（`docs/01-product/STAGE1_ACCEPTANCE_REPORT.md`）
- [x] **用户确认阶段 1**（m00209「确认」）

---

## 阶段 2（系统架构）— 文档已完成，待校验与确认

- [x] ARCHITECTURE.md（分层、模块、依赖方向、上下文图、C1–C14、TBD 挂接、表级归属 63/63）430 行
- [x] MODULE_DESIGN.md（模块职责与边界、真实签名、错误码分段、ArchUnit 规则）589 行
- [x] SEQUENCE_DIAGRAMS.md（F-01~F-13 实现级时序 + 后台时序）900 行
- [x] DATA_FLOW.md（记忆流水线、上下文预算、向量与分区、规模估算）442 行
- [x] DEPLOYMENT_ARCHITECTURE.md（单机 Compose、15G 内存配比、备份恢复、监控阈值）381 行
- [x] TECH_STACK_DECISION.md（含被否方案与被否理由）210 行
- [x] NON_FUNCTIONAL_DESIGN.md（延迟预算、缓存、幂等、STRIDE、容量、已知缺口）328 行
- [x] ARCHITECTURE_REVIEW.md（15 项核对 + Q1~Q20 自检 + 10 条自我批评 + 6 个待决项）
- [x] DECISION_LOG 追加 AD-01~AD-15（D-019~D-033）与 D-034 挂起项
- [x] **Mermaid 图渲染校验**：33 图块，`mermaid.parse()` OK 33/33 + jsdom 真渲染 RENDERED 33/33
- [x] 一致性校验：FR 分组 19/19、冲突 14/14、TBD 6/6、PRD 表 63/63、表格列数 0 不一致
- [x] 阶段 2 验收报告 `docs/02-architecture/STAGE2_ACCEPTANCE_REPORT.md`
- [x] git 提交阶段 2 基线（`dd065ed`）
- [ ] **用户确认阶段 2** ← 唯一门禁

### 阶段 2 遗留待决（D-034，不编造）

- [ ] ①`agent_draft` 存储介质：独立表 or Redis(TTL 24h) — 阶段 3 定
- [ ] ②`quota_transaction` / `audit_log` 注销后处理：脱敏保留 or 删除 — **需用户确认口径**
- [ ] ③记忆提取触发策略：每条消息 or 阈值触发 — 阶段 6 定默认值
- [ ] ④平台模型清单与初始额度数值 — **需用户输入**
- [ ] ⑤向量维度与是否用 `halfvec` — 阶段 3（TBD-05）
- [ ] ⑥ASR/TTS 供应商 — TBD-02

---

## 阶段 3（数据库）

- [ ] ER 图（Mermaid）
- [ ] 数据字典（全表字段/类型/约束/索引）
- [ ] DDL 脚本 + Flyway 迁移
- [ ] 初始化数据（角色、权限、模型、配置、计费规则）
- [ ] 空库执行验证（**需先装 psql 或用 docker exec psql**）

---

## 阶段 4（API）

- [ ] API_SPEC.md（30 类接口）
- [ ] OPENAPI.yaml（可被 Swagger Editor 解析）
- [ ] ERROR_CODES.md
- [ ] API_EXAMPLES.md

---

## 阶段 5（工程结构）

- [ ] 后端 Maven 多模块骨架 + 可 `mvn package`
- [ ] 后台 Vue3 工程 + `pnpm build` 通过
- [ ] Flutter 工程 + `flutter analyze` 无 error
- [ ] docker-compose（PG/Redis/MinIO/后端/Nginx）
- [ ] 工程规范文档

---

## 环境待办（阻塞后续阶段）

- [!] 安装 Flutter SDK — 阻塞阶段 5 的 App 构建与 analyze（R-ENV-01）
- [!] 安装 pnpm（`corepack enable pnpm`）— 阻塞阶段 5 后台构建（R-ENV-03）
- [!] 安装 postgresql-client（psql）或改用 `docker exec` — 阻塞阶段 3 的 DDL 验证（R-ENV-03）
- [ ] 安装 redis-cli（可选，仅排障用）
- [ ] 确认可用的模型 Provider Key（至少 1 家真实 Key 供端到端验证）
- [ ] 确认 ASR/TTS 供应商（TBD-02）
- [ ] 确认支付与邮件方案（V1 降级，需产品确认）

---

## 产品侧待用户决策

- [ ] 免费额度具体数值（注册赠多少 Token / 每日上限）
- [ ] Pro 订阅价格与权益边界
- [ ] 模型清单：V1 首发接入哪几家、哪几个模型
- [ ] 记忆待确认阈值是否采用 0.75
- [ ] 媒体保留期默认天数
- [ ] 是否需要第一阶段就做数据导出（AC-AUTH-16 工作量不小）
