# DIEWEI 非功能设计与容量规划

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-007 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 待用户审核 |
| 上游 | [PRD.md](../01-product/PRD.md) §8 NFR、[ACCEPTANCE_CRITERIA.md](../01-product/ACCEPTANCE_CRITERIA.md) §11/§12 |
| 说明 | 每条 NFR 必须落到**可执行的手段**与**可测量的阈值**，否则视为未设计。 |

---

## 1. NFR 落地总表

| NFR | 要求（PRD） | 设计手段 | 测量方式 | 达成判据 |
| --- | --- | --- | --- | --- |
| PERF-01 | 首 token P95 ≤ 3s；非流式 P95 ≤ 500ms | 上下文构建纯内存（无 N+1）；记忆检索并行化；本地缓存系统配置 | 埋点：`request_received_at` → `first_token_at`；Micrometer Timer | 阶段 7 压测报告 |
| PERF-02 | 200 并发 SSE；1 万用户不重构 | 虚拟线程；SSE 信号量上限；Nginx `proxy_buffering off` | 压测脚本 200 长连接 | 阶段 7 |
| PERF-03 | 游标分页，单页 ≤ 100 | `CursorPage` + `(last_active_at, id)` 复合游标 | 接口契约断言 | 阶段 4 |
| AVAIL-01 | 单体 99.5%；上游故障不丢数据 | 消息先落库（AD-06）；fail-closed 仅用于额度与鉴权 | 故障注入测试 | 阶段 7 |
| AVAIL-02 | 写接口幂等 | `Idempotency-Key` + Redis SETNX + DB 唯一索引 | 重复提交测试 | 阶段 7 |
| SEC-01 | HTTPS；Key AES-GCM；密码强哈希 | Nginx HSTS；`AES/GCM/NoPadding` + 随机 IV；Argon2id | 静态检查 + 抓包 | 阶段 7/8 |
| SEC-02 | Agent 无工具执行 | 代码中无 `ProcessBuilder`/`Runtime.exec`/SSH/Docker SDK；ArchUnit + 静态扫描 | `grep` + 依赖树检查 | 阶段 6/7 |
| SEC-03 | 越权返回 404 | 所有仓储方法强制 `tenant_id` 条件；`NOT_FOUND` 统一 | 越权用例集 | 阶段 7 |
| SEC-04 | Token 域隔离 | 双密钥双 audience | 交叉访问测试 | 阶段 7 |
| SEC-05 | 正文不进日志 | 日志脱敏器 + DTO `@ToString.Exclude` | `grep` 日志 | 阶段 7 |
| SEC-06 | 限流 | Redis Lua 令牌桶 | 压测超限请求 | 阶段 7 |
| OBS-01 | 结构化日志 + request_id | MDC + Logback JSON encoder | 抽样日志 | 阶段 6 |
| OBS-02 | 敏感操作审计 | `@Audit` 切面 | 操作后查 `audit_log` | 阶段 7 |
| COMPAT-01 | Android 8+ / iOS 14+ | Flutter `minSdk 26`；iOS deployment target 14 | 构建产物检查 | 阶段 8 |
| I18N-01 | 文案外置 | ARB + `flutter_localizations`；后台 `vue-i18n` | 代码扫描无硬编码 | 阶段 6 |
| A11Y-01 | 语义标签 + WCAG AA 对比度 | Flutter `Semantics`；Element Plus 主题校验 | 手动 + 工具 | 阶段 8 |
| COST-01 | 每次调用记录 Token 与成本 | `model_usage` 全字段 | 按用户聚合查询 | 阶段 7 |
| MAINT-01 | 模块间只经应用服务 | ArchUnit AR-01~AR-08 | CI 失败即阻断 | 阶段 5 |

---

## 2. 性能设计

### 2.1 请求延迟预算（非流式接口，目标 P95 ≤ 500ms）

| 阶段 | 预算 | 手段 |
| --- | --- | --- |
| 网络（客户端↔Nginx） | 50ms | 同区域部署；HTTP/2 |
| Nginx 转发 | 5ms | — |
| 过滤器链（鉴权 + 限流） | 20ms | JWT 本地验签（不查库）；限流一次 Redis Round-Trip（Lua） |
| 参数校验 | 2ms | 纯内存 |
| 业务查询 | 150ms | 索引覆盖；避免 N+1；列表查询只取必要列 |
| 序列化与响应 | 20ms | Jackson 复用 `ObjectMapper` |
| 余量 | 253ms | 抖动与 GC |

**超预算时的第一手段**：看是否触发 N+1（MyBatis 日志中同一 SQL 重复次数 > 5 即告警）。

### 2.2 首 token 延迟（目标 P95 ≤ 3s，不含上游排队）

| 步骤 | 预算 | 手段 |
| --- | --- | --- |
| 鉴权 + 校验 | 30ms | — |
| 幂等检查 | 10ms | Redis GET |
| 消息落库（T1） | 30ms | 单事务 4 次写 |
| 上下文数据加载 | 150ms | **并行**加载：persona / profile / memories / summary / recent（`CompletableFuture` 并行 5 路） |
| 向量检索 | 80ms | HNSW 索引；`ef_search=40` |
| Prompt 组装 | 10ms | 纯内存 |
| 额度预扣 | 20ms | 单行 `UPDATE ... WHERE balance >= ?` |
| 上游首字节 | 剩余 | 不可控，单独计入"上游排队"指标 |

**并行化关键**：上下文加载若串行，5 次查询 × 30ms = 150ms 起步。并行后取最慢一路（约 60ms）。这是 PERF-01 能否达标的分水岭。

### 2.3 数据库访问策略

| 场景 | 策略 |
| --- | --- |
| 列表查询 | 强制走索引；禁止 `SELECT *`；只投影需要字段 |
| 分页 | 游标（`WHERE (last_active_at, id) < (?, ?)`），禁止深 offset |
| 计数 | 列表页不返回总数（改"是否还有更多"），避免 `COUNT(*)` 全表扫描 |
| 批量插入 | `message_part` 批量；`INSERT ... VALUES (...),(...)` |
| 向量检索 | 先按 `tenant_id` 过滤再排序；复合索引 `(tenant_id, agent_id)` 支撑 |
| 大事务 | 禁止；单个事务内 SQL 数 ≤ 10 |

### 2.4 缓存设计

| 数据 | 缓存 | TTL | 失效 |
| --- | --- | --- | --- |
| 系统配置 | Caffeine（本地）+ Redis | 本地 60s；Redis 300s | 后台变更后广播 `config:reload` 消息 |
| 模型定义 + 能力 | Caffeine | 300s | 后台模型变更时失效 |
| 订阅权益 | Redis | 60s | 订阅变更时删除 |
| 用户资料 | 不缓存 | — | 数据小、查询快，缓存收益低 |
| 会话元数据 | 不缓存 | — | 变更频繁 |
| 记忆检索结果 | 不缓存 | — | 依赖当前问题，缓存会答非所问 |

**缓存纪律**：**不缓存正文类数据**（消息、记忆内容），降低越权泄露风险与失效复杂度。

### 2.5 连接池

| 池 | 大小 | 依据 |
| --- | --- | --- |
| HikariCP（api） | 20 | 20 核，20 个并发 DB 操作足够；SSE 期间**不占连接** |
| HikariCP（worker） | 10 | 消费者并发度 4~8 |
| Redis（Lettuce） | 共享连接 + 池化 16 | — |
| HTTP 上游（每 Provider） | 信号量 50 | 防打爆上游 |

**SSE 不占 DB 连接的保证**：T1 提交后才开始流式（MODULE_DESIGN §6.2），流式期间只有 Redis 写与 SSE 推送。

---

## 3. 可用性与容错

### 3.1 故障模式与响应（与 ARCHITECTURE §8 对应）

| 故障 | 检测 | 自动响应 | 人工介入 |
| --- | --- | --- | --- |
| 上游 5xx/超时 | 网关捕获 | 重试 2 次 → 熔断 → `FAILED` | 看 `model_usage` 失败率 |
| 上游 429 | 网关捕获 | 退避重试，记录 `rate_limited` | 调整限流配置 |
| DB 连接耗尽 | Hikari 指标 | 请求排队超时 → 503 | 扩池或查慢 SQL |
| Redis 不可用 | 连接异常 | 限流降级本地；Stream 停消费 | 重启 Redis |
| 磁盘满 | cron 检查 | 拒绝上传；清理任务失败告警 | 扩容/清理 |
| JVM OOM | 容器重启 | `restart: unless-stopped` 自动拉起 | 分析堆转储 |

### 3.2 幂等设计矩阵

| 接口 | 幂等键 | 存储 | 窗口 |
| --- | --- | --- | --- |
| 发送消息 | `idempotency_key`（客户端 UUID） | Redis SETNX + `message.idempotency_key` 唯一索引 | 24h |
| 注册 | 邮箱唯一索引 | DB | 永久 |
| 额度扣减 | `quota_transaction.idem_key` | DB 唯一索引 | 永久 |
| 上传完成 | `document_id + etag` | DB 状态机 | 永久 |
| 任务提交 | `async_job.dedup_key` | DB 唯一索引 | 永久 |
| 后台调整额度 | 请求 `idempotency_key` | Redis | 1h |

**双保险原则**：Redis 幂等是为快速失败，DB 唯一索引是最终防线。Redis 挂掉时 DB 仍能保证不重复。

### 3.3 优雅关闭

```yaml
server:
  shutdown: graceful
spring:
  lifecycle:
    timeout-per-shutdown-phase: 30s
```

- API 关闭时：停止接收新请求 → 等待进行中的 SSE 完成（最长 30s）→ 关闭连接池。
- Worker 关闭时：停止拉取新消息 → 处理完已领取消息 → `XACK` → 退出。
- **未 ACK 的消息**：留在 Pending List，重启后由 `XAUTOCLAIM`（超 5 分钟未 ACK）重新领取。

---

## 4. 安全设计

### 4.1 威胁模型（STRIDE 简表）

| 威胁 | 场景 | 对策 |
| --- | --- | --- |
| Spoofing | 伪造 token / 越权访问他人数据 | JWT 签名校验 + `tenant_id` 强制注入 + 资源归属校验 |
| Tampering | 前端传 `tenant_id`/`role` 篡改 | 服务端忽略请求体中的租户与角色字段 |
| Repudiation | 管理员否认做过操作 | `audit_log` 不可变 + actor + IP + UA |
| Information Disclosure | 日志泄露 Key；后台看聊天；跨租户检索 | 脱敏；后台 DTO 无正文字段；检索强制 `tenant_id` |
| Denial of Service | 刷登录、刷消息、超大文件 | 限流；文件大小前置校验；SSE 并发上限 |
| Elevation of Privilege | 端用户 token 调后台接口 | 双密钥双 audience；`/admin/**` 只接受 ADMIN token |

### 4.2 密钥管理

| 密钥 | 存储 | 轮换 |
| --- | --- | --- |
| JWT 用户密钥 | 环境变量 `JWT_USER_SECRET` | 支持双密钥共存（`kid`），90 天轮换 |
| JWT 管理端密钥 | 环境变量 `JWT_ADMIN_SECRET` | 同上 |
| AES 主密钥（加密用户 API Key） | 环境变量 `AES_MASTER_KEY` | 轮换需重加密全部 `user_api_key`（提供迁移脚本） |
| 平台模型 Key | 加密存 `model_provider` 表 或环境变量 | 按需 |
| DB/Redis 密码 | `.env`（600 权限） | 90 天 |

**禁止**：密钥写入代码、写入镜像、写入日志、写入 git（`.env` 已在 `.gitignore`）。

### 4.3 输入校验与输出编码

| 面 | 手段 |
| --- | --- |
| 请求体 | `@Valid` + 字段注解（长度、格式、范围、枚举） |
| 文件上传 | MIME + 扩展名 + 魔数三重校验；大小前置 |
| SQL | MyBatis `#{}` 参数化；**禁止** `${}` 拼接（ArchUnit/grep 检查） |
| 输出 | JSON 序列化（无 XSS 面）；后台富文本渲染用白名单 |
| Prompt 注入 | 用户内容作为 `user` 角色消息，**永不**拼进 system 区块；人格与规则固定在前 |

**Prompt 注入防护的具体设计**：`ContextBuilder` 输出的 `SYSTEM_IDENTITY` + `PERSONA` + `BEHAVIOR_RULES` 与用户输入**结构分离**（不同 message role），任何用户文本不进入 system 区块。这是本项目对提示注入的主要防线。

---

## 5. 可观测性

### 5.1 日志规范

```json
{
  "ts": "2026-12-03T10:15:30.123Z",
  "level": "INFO",
  "logger": "c.d.a.c.ConversationApplicationService",
  "request_id": "01HQ...",
  "tenant_id": 1001,
  "user_id": 2002,
  "msg": "message_sent",
  "conversation_id": 3003,
  "message_id": 4004,
  "duration_ms": 42
}
```

| 级别 | 使用场景 |
| --- | --- |
| ERROR | 需要人工介入（DB 不可用、审计写失败、任务死信） |
| WARN | 可自愈（重试成功、缓存降级、向量检索超时跳过） |
| INFO | 业务关键节点（登录、发消息、订阅变更、配置变更） |
| DEBUG | 开发期；生产默认关闭 |

**禁止记录**：密码、API Key 明文、完整聊天内容、记忆内容、文档文本。

### 5.2 指标（Micrometer）

| 指标 | 类型 | 标签 |
| --- | --- | --- |
| `diewei.request.duration` | Timer | `uri`, `method`, `status` |
| `diewei.llm.duration` | Timer | `provider`, `model`, `stream` |
| `diewei.llm.tokens` | Counter | `provider`, `model`, `type(input/output)` |
| `diewei.llm.first_token` | Timer | `provider`, `model` |
| `diewei.stream.active` | Gauge | — |
| `diewei.job.backlog` | Gauge | `stream` |
| `diewei.memory.extract.result` | Counter | `result(success/fail)` |
| `diewei.quota.reconcile.diff` | Gauge | `tenant` |

暴露：`/actuator/prometheus`（仅内网）。V1 不部署 Prometheus 服务端，指标先落日志与 `/actuator/metrics` 供排查；**明确声明**：完整监控体系建设推迟到 V1.1。

### 5.3 链路追踪

`request_id` 贯穿：Nginx（`$request_id`）→ MDC → 日志 → `audit_log.request_id` → `model_usage.request_id` → SSE `meta` 事件（回传客户端，便于用户报障时提供）。

**不引入** OpenTelemetry（单机单体，request_id + 日志足够；引入成本 > 收益）。

---

## 6. 容量规划

### 6.1 目标规模

| 指标 | V1 目标 | 设计上限（不重构） |
| --- | --- | --- |
| 注册用户 | 1,000 | 10,000 |
| 日活 | 200 | 2,000 |
| 峰值并发 SSE | 50 | 200 |
| 日消息量 | 20,000 | 300,000 |
| 存储（首年） | 30GB | 260GB |

### 6.2 存储估算

| 数据 | 单条大小 | 1 万用户首年 |
| --- | --- | --- |
| message + part | ~1.5KB | 4 亿行 ≈ 80GB（含索引） |
| memory + embedding（1536 维 float32） | 6KB + 元数据 | 2000 万 ≈ 120GB |
| knowledge chunk + embedding | 8KB | 取决于上传 |
| media 对象（30 天滚动） | 平均 500KB | 稳态约 5–20GB |
| 日志 | — | 10GB/年 |

**结论**：单机 1TB 磁盘可支撑 1 万用户首年，但向量占比最高（46%）。**优化优先项**：向量降维或 `halfvec`（见 DATA_FLOW §11）。

### 6.3 扩展路径（不重构的前提下）

| 瓶颈 | 第一步 | 第二步 |
| --- | --- | --- |
| API CPU | 加 `api` 容器副本（无状态，Nginx upstream 轮询） | — |
| Worker 积压 | 加 `worker` 副本（消费组天然分片） | 拆分 consumer 到独立进程 |
| DB 读 | 加只读副本（读多写少的统计查询） | — |
| DB 写 | 分区表已缓解 | 按 `tenant_id` 拆库（V2） |
| 向量检索慢 | 降维 / `halfvec` / 调 `ef_search` | 独立向量库（V2） |
| 对象存储 | MinIO 加盘 / 迁云 OSS | CDN |

**API 无状态**：这是能水平扩展的前提 —— 不存本地会话、不存本地文件、SSE 状态在 Redis（ticket + chunk）。

---

## 7. 兼容性

| 项 | 要求 | 实现 |
| --- | --- | --- |
| Android | 8.0+（API 26） | `minSdk: 26` |
| iOS | 14+ | `deployment_target: 14.0`（仅静态检查，C11） |
| 后台浏览器 | Chrome/Edge/Safari 最近两版 | Vite `build.target: es2020` |
| 屏幕 | 手机 320pt 起 | Flutter 响应式布局 |
| 时区 | 用户时区影响"今天/昨天"表述 | `user_profile.timezone`，服务端 UTC 存储 |
| 语言 | 中文为主，结构预留英文 | ARB 文件 |

---

## 8. 成本控制

| 成本项 | 控制手段 |
| --- | --- |
| 模型 Token | 上下文预算硬上限；历史消息按需加载；摘要压缩；`max_tokens` 上限 |
| Embedding | 批量请求；文档仅切片后一次性 embedding；不做无意义重建 |
| 存储 | 媒体 30 天清理；日志 30 天轮转；向量降维 |
| 带宽 | 媒体预签名直传（不经应用）；后台静态资源 gzip + 长缓存 |
| 服务器 | 单机；按需扩容 |

**成本可见性**：`model_usage` 记录每次调用的 token 与成本，后台可按用户/模型/日聚合 —— 这是"商业化可行性"的数据基础（NFR-COST-01）。

---

## 9. 可维护性

| 项 | 手段 |
| --- | --- |
| 模块边界 | ArchUnit 8 条规则，CI 阻断 |
| 接口演进 | 版本前缀 `/api/v1`；破坏性变更走 `/api/v2` |
| 数据库演进 | Flyway 只前进；破坏性变更分两步 |
| 配置演进 | `system_config` 带版本与历史；代码中不硬编码业务阈值 |
| 故障定位 | `request_id` 全链路；任务有 `job_execution_log` |
| 文档同步 | AGENTS §8：代码改则文档改 |

---

## 10. 已知非功能缺口（如实声明）

| # | 缺口 | 影响 | 计划 |
| --- | --- | --- | --- |
| NF-01 | 无完整监控体系（Prometheus/Grafana/告警） | 故障发现依赖日志巡检 | V1.1 |
| NF-02 | 无链路追踪（OTel） | 跨组件问题定位靠 request_id 手工串联 | V1.1 视需要 |
| NF-03 | 单机无高可用 | 主机故障中断服务 | 备份 + 2h RTO |
| NF-04 | 无 CDN | 媒体下载依赖源站带宽 | V2 |
| NF-05 | 无 WAL 归档（RPO 24h） | 极端情况丢 1 天数据 | V1.1 |
| NF-06 | 未做 200 并发 SSE 实测 | PERF-02 未验证 | 阶段 7 压测 |
| NF-07 | 未做 10,000 用户容量实测 | 容量规划基于估算 | 阶段 7/8 |
| NF-08 | 无蓝绿/灰度发布 | 发布有短暂中断 | 单机阶段可接受 |
