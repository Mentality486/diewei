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
- [ ] **用户确认阶段 1** ← 唯一门禁

---

## 阶段 2（系统架构）

- [ ] ARCHITECTURE.md（分层、模块、依赖方向、上下文图）
- [ ] MODULE_DESIGN.md（模块职责与边界）
- [ ] SEQUENCE_DIAGRAMS.md（5 条关键时序）
- [ ] DATA_FLOW.md
- [ ] DEPLOYMENT_ARCHITECTURE.md
- [ ] TECH_STACK_DECISION.md（含被否方案）
- [ ] NON_FUNCTIONAL_DESIGN.md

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
- [ ] 确认 ASR/TTS 供应商（TBD-03/TBD-04）
- [ ] 确认支付与邮件方案（V1 降级，需产品确认）

---

## 产品侧待用户决策

- [ ] 免费额度具体数值（注册赠多少 Token / 每日上限）
- [ ] Pro 订阅价格与权益边界
- [ ] 模型清单：V1 首发接入哪几家、哪几个模型
- [ ] 记忆待确认阈值是否采用 0.75
- [ ] 媒体保留期默认天数
- [ ] 是否需要第一阶段就做数据导出（AC-AUTH-16 工作量不小）
