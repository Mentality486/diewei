# 迭未 DIEWEI

> 让智能，持续进化。

DIEWEI 是一个**个人 AI Agent SaaS 平台**：每个用户拥有一个有独立身份、人格、性格、背景故事、行为规则、长期记忆、用户认知、关系记忆、专属知识库、模型配置与成长档案的 Agent，并随长期交互持续进化。

它不是聊天机器人，也不是大模型 API 转发工具。

---

## 当前状态

| 项 | 值 |
| --- | --- |
| 当前阶段 | **阶段 1 已完成，等待用户确认后进入阶段 2** |
| 已完成交付物 | `docs/01-product/` 下 8 份产品文档；根目录 5 份治理文档 |
| 下一步 | 阶段 2：系统架构设计（`docs/02-architecture/`） |
| 代码状态 | 尚无业务代码（按流程要求，阶段 1–4 不写业务代码） |

进度真相源：[`docs/PROJECT_PROGRESS.md`](docs/PROJECT_PROGRESS.md)。修改本仓库前请先读 [`AGENTS.md`](AGENTS.md)。

---

## 产品形态（第一阶段锁定）

| 端口 | 技术 | 使用者 |
| --- | --- | --- |
| 移动 App | Flutter（Android + iOS 同源） | 端用户（唯一面向普通用户的产品形态） |
| 管理后台 | Vue 3 + TypeScript + Element Plus | 平台运营/管理员（**不是**用户聊天端） |
| 后端服务 | Java 21 + Spring Boot 3.x（Modular Monolith） | 两者共用 |

第一阶段**不做**但架构预留：用户 Web 聊天端、Windows EXE、macOS DMG、个人微信接入、微信小程序、多 Agent 同时管理。

---

## 一阶段能力清单

- 注册登录、资料、设备与安全、注销与数据导出
- Agent 创建（引导式 / Prompt / 模板）、人格版本与回滚、成长档案
- 对话（流式、停止、重试、断线续传、幂等、分页历史、摘要）
- **长期记忆**（提取、分类、去重、置信度、冲突、待确认、锁定、版本、三级删除）
- Context Builder（统一上下文构建、Token 预算裁剪、换模型重建）
- 多模型网关与 BYOK（Key 加密脱敏、能力元数据、用量与成本）
- 个人知识库（pgvector 检索、来源回溯）
- 多模态（图片分析、语音转写、语音合成降级）
- 商业化（免费额度、流水账本、订阅权益、资源计量）
- 管理后台（用户/模型/配置/任务/审计，6 角色 RBAC）

---

## 文档索引

| 文档 | 说明 |
| --- | --- |
| [`AGENTS.md`](AGENTS.md) | 最高约定：技术栈、目录、质量禁令、安全红线 |
| [`docs/01-product/PRD.md`](docs/01-product/PRD.md) | 正式 PRD：角色、功能需求、冲突裁决、NFR |
| [`docs/01-product/USER_STORIES.md`](docs/01-product/USER_STORIES.md) | 约 70 条用户故事 |
| [`docs/01-product/USER_FLOWS.md`](docs/01-product/USER_FLOWS.md) | 13 条核心流程（Mermaid） |
| [`docs/01-product/APP_PAGE_LIST.md`](docs/01-product/APP_PAGE_LIST.md) | App 页面清单（55 个页面/组件，P-01~P-98 分段编号） |
| [`docs/01-product/ADMIN_PAGE_LIST.md`](docs/01-product/ADMIN_PAGE_LIST.md) | 后台页面清单（39 个页面，A-01~A-111 分段编号） |
| [`docs/01-product/MVP_SCOPE.md`](docs/01-product/MVP_SCOPE.md) | MVP 范围、降级项、里程碑 |
| [`docs/01-product/ACCEPTANCE_CRITERIA.md`](docs/01-product/ACCEPTANCE_CRITERIA.md) | 验收标准（含 E2E 13 条闭环） |
| [`docs/01-product/RISK_REGISTER.md`](docs/01-product/RISK_REGISTER.md) | 风险登记册 |
| [`docs/DECISION_LOG.md`](docs/DECISION_LOG.md) | 决策日志（只追加） |
| [`docs/TODO.md`](docs/TODO.md) | 待办与阻塞 |
| [`docs/PROJECT_PROGRESS.md`](docs/PROJECT_PROGRESS.md) | 进度真相源 |

---

## 本地开发（阶段 5 起生效）

> 当前仓库尚无应用代码，以下命令在阶段 5 后可用。环境要求：JDK 21、Maven 3.9+、Node 22、pnpm、Flutter 3.x、Docker + Compose。

```bash
# 基础设施
docker compose -f docker/docker-compose.yml up -d      # PostgreSQL(pgvector) / Redis / MinIO

# 后端
cd diewei-server && mvn -q spring-boot:run              # http://localhost:8080

# 管理后台
cd diewei-admin-web && pnpm install && pnpm dev         # http://localhost:5173

# App
cd diewei-app && flutter pub get && flutter run         # Android 优先
```

后端 API 前缀：`/api/v1`；健康检查：`/actuator/health`。

---

## 目录

```
docs/                 产品与工程文档（按阶段编号）
database/migrations/  Flyway 迁移脚本
diewei-server/        后端
diewei-app/           Flutter App
diewei-admin-web/     管理后台
docker/               compose / nginx / env 模板
```

---

## 安全红线摘要

1. Agent 默认无工具执行权限（无 Shell / Python / SSH / Docker Socket / 主机文件 / 未授权 MCP）。
2. 租户隔离：`tenant_id` 只从服务端认证上下文取；跨租户访问一律 404。
3. 管理员默认不可读取用户私人聊天内容。
4. BYOK 密钥加密存储、全链路脱敏。
5. 用户可导出与删除数据，三种删除粒度各自级联。

完整清单见 [`AGENTS.md`](AGENTS.md) §9。
