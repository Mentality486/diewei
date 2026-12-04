# 迭未 DIEWEI

> 让智能，持续进化。

DIEWEI 是一个**个人 AI Agent SaaS 平台**：每个用户拥有一个有独立身份、人格、性格、背景故事、行为规则、长期记忆、用户认知、关系记忆、专属知识库、模型配置与成长档案的 Agent，并随长期交互持续进化。

它不是聊天机器人，也不是大模型 API 转发工具。

---

## 当前状态

| 项 | 值 |
| --- | --- |
| 当前阶段 | **阶段 6 第 2 批已完成，等待用户审核** |
| 已完成阶段 | 1 需求 · 2 架构 · 3 数据库 · 4 API · 5 工程结构 · 6 第 1~2 批 |
| 已实现端点 | **20 个**：认证 13 + 资料 4 + 设备 3 |
| 代码规模 | 后端 9 个 Maven 模块（main 121 文件 / 9527 行，test 7 文件 / 943 行）；App 3 页；管理后台 8 页 |
| 可演示 | **可以**，见下方「跑起来看」 |
| 下一步 | 阶段 6 第 3 批：Agent 与人格 |

进度真相源：[`docs/PROJECT_PROGRESS.md`](docs/PROJECT_PROGRESS.md)。修改本仓库前请先读 [`AGENTS.md`](AGENTS.md)。

### 跑起来看

三条命令（WSL 内执行，前置：Docker 已起、`diewei-boot` 的 jar 已 `mvn package` 过）：

```bash
bash database/scripts/start_demo.sh   # 后端 8080 + 造演示账号 + 自检（/me、会话、限流）
bash database/scripts/build_web.sh    # 构建 Flutter Web（含 analyze/test）
bash database/scripts/serve_web.sh    # 前端 8081
```

浏览器打开 <http://localhost:8081>，用 `demo@diewei.local` / `demo12345678` 登录。

实际跑通的样子（无头浏览器 CDP 驱动，非手绘）：

| 登录页 | 已登录首页 |
| --- | --- |
| ![登录页](docs/05-engineering/assets/01-login.png) | ![首页](docs/05-engineering/assets/03-home.png) |

截图脚本：`bash database/scripts/shot_login.sh`（复用同一套 CDP 驱动，产出 `docs/05-engineering/assets/{01,02,03}-*.png`）。

> **演示链路的两个必要前提**（都踩过，写在这里免得下一个人重复踩）：
> 1. **Docker 端口转发可能坏掉**：容器显示 `healthy`，但宿主 `127.0.0.1:5432` 的 TCP 能连上、SSL 协商阶段被对端直接关闭。后端会报 `PSQLException: The connection attempt failed` + `Caused by: java.io.EOFException`（**不是「连接被拒绝」**，这是两者的区别）。修法：`docker compose up -d --force-recreate postgres redis minio`。
> 2. **浏览器是 Windows 进程**：它的 `127.0.0.1` 是 Windows 回环。Docker Desktop 正常时会做转发，转发坏掉时后端在 WSL 里 `curl` 通、浏览器却报 `ERR_CONNECTION_REFUSED`。判据同上。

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

## 本地开发

> 环境要求：JDK 21、Maven 3.9+、Node 22、pnpm、Flutter 3.x、Docker + Compose。本机实测无 sudo、无 Android SDK、无 Chrome（用 Edge）。

```bash
# 基础设施（redis 映射到宿主 6380，因为 6379 被 Windows 侧占用）
cd docker && cp .env.example .env && docker compose up -d postgres redis minio

# 后端
cd diewei-server && mvn -q -DskipTests package
java -jar diewei-boot/target/diewei-boot-1.0.0-SNAPSHOT.jar --server.port=8080

# 管理后台
cd diewei-admin-web && pnpm install && pnpm dev         # http://localhost:5173

# App（Android 优先）
cd diewei-app && flutter pub get && flutter run
```

后端 API 前缀：`/api/v1`；健康检查：`/actuator/health`。

**门禁一键复现**：

```bash
bash database/scripts/gate_stage5.sh          # 阶段 5 七道门禁
bash database/scripts/gate_stage6_batch1.sh   # 阶段 6 第 1 批
bash database/scripts/gate_stage6_batch2.sh   # 阶段 6 第 2 批
bash database/scripts/smoke_auth.sh           # 认证链路冒烟（48 条断言）
```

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
