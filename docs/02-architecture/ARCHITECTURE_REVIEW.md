# 阶段 2 架构评审清单与自检记录

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-ARCH-008 |
| 版本 | v1.0 |
| 状态 | 阶段 2 交付物 · 评审用 |
| 用途 | 逐项核对阶段 2 是否满足 PRD 与 AGENTS 的要求；记录自检结论与遗留问题 |

---

## 1. 交付物核对

| # | 第十一章要求的架构产出 | 落点 | 状态 |
| --- | --- | --- | --- |
| 1 | 总体架构图 | ARCHITECTURE §2、§3 | ✅ |
| 2 | 技术架构 | ARCHITECTURE §3、§5；TECH_STACK_DECISION 全文 | ✅ |
| 3 | 模块划分（前后端） | ARCHITECTURE §4、§6；MODULE_DESIGN 全文 | ✅ |
| 4 | 后端模块职责 | MODULE_DESIGN §2–§10 | ✅ |
| 5 | 数据流 | DATA_FLOW 全文 | ✅ |
| 6 | 请求流 | SEQUENCE_DIAGRAMS §1–§14 | ✅ |
| 7 | 上下文构建流程 | DATA_FLOW §5（含预算算法与 7 条不变量） | ✅ |
| 8 | 记忆处理流程 | DATA_FLOW §4；SEQUENCE_DIAGRAMS §4、§5 | ✅ |
| 9 | 模型调用流程 | MODULE_DESIGN §5；SEQUENCE_DIAGRAMS §3、§6、§7 | ✅ |
| 10 | 异步任务架构 | MODULE_DESIGN §9；ARCHITECTURE §8 | ✅ |
| 11 | 鉴权与租户隔离 | MODULE_DESIGN §4；ARCHITECTURE §4.1 | ✅ |
| 12 | 部署架构 | DEPLOYMENT_ARCHITECTURE 全文 | ✅ |
| 13 | 技术选型理由 | TECH_STACK_DECISION §2–§5（含被否方案） | ✅ |
| 14 | 非功能设计 | NON_FUNCTIONAL_DESIGN 全文 | ✅ |
| 15 | 风险与待验证 | ARCHITECTURE §13；TECH_STACK_DECISION §7 | ✅ |

---

## 2. 架构自检问句（逐条回答）

| # | 问题 | 回答 |
| --- | --- | --- |
| Q1 | 用户数据如何隔离？ | `tenant_id` 由 `TenantContextFilter` 从 JWT 写入 `TransmittableThreadLocal`，MyBatis 拦截器强制拼接；Controller 签名不出现 `tenantId` 参数；越权返回 404。 |
| Q2 | 模型调用会经过哪些步骤？ | 消息落库 → 额度预扣 → ContextBuilder 构建 PromptPlan → ModelGateway 选适配器 → 上游流式 → chunk 双写（Redis + SSE）→ 结束落库 + usage 记账 + 结算。 |
| Q3 | Prompt 如何构建？为什么不会散落各处？ | 只有 `ContextBuilder` 一个入口；ArchUnit R-06 禁止其他类拼 system prompt；单测 7 条不变量（DATA_FLOW §5.5）。 |
| Q4 | 长期记忆如何提取和保存？ | 消息完成事件 → 异步任务 → LLM 结构化提取（JSON Schema + 证据回链校验）→ 去重/冲突/置信度 → 自动或待确认 → 向量异步生成。 |
| Q5 | 如何避免记忆污染？ | ①`evidenceQuote` 必须是原文子串，否则丢弃；②重要事实必须用户确认；③`locked` 记忆自动更新转建议；④待确认记忆不注入上下文。 |
| Q6 | 上下文超长怎么办？ | 按 14 个区块的优先级与百分比上限分配；超限按固定顺序裁剪；人格/规则/当前输入不可裁剪；极端情况报 `CONTEXT_TOO_LARGE` 并建议换模型。 |
| Q7 | 换模型后会发生什么？ | 下一条消息用新 `contextWindow` 重新 `build()`，不复用旧 PromptPlan；历史消息内容不变。 |
| Q8 | 异步任务如何保证不丢？ | Redis Stream 消费组 + `async_job` 落库 + `XAUTOCLAIM` 重领（>5min 未 ACK）+ 最多 3 次重试 + 死信 + 后台可见。 |
| Q9 | 异步任务重复执行会怎样？ | `async_job (type, dedup_key)` 唯一索引；消费前查状态，`SUCCESS` 直接 XACK。 |
| Q10 | 额度如何保证不透支？ | 预扣（单行 `UPDATE ... WHERE balance >= ?`）+ 结算多退少补 + 每日对账（余额 == 流水求和）。 |
| Q11 | 余额服务挂了会怎样？ | fail-closed：拒绝平台模型调用，不免费放行；BYOK 路径不受影响。 |
| Q12 | 上游模型挂了会怎样？ | 重试 2 次 → 熔断 → 消息 `FAILED` 但原文在库；用户可重试（幂等）。 |
| Q13 | 用户删除一段聊天，记忆会怎样？ | 记忆保留，来源快照保留（C5）；向量不删（记忆仍在）。 |
| Q14 | 用户删除单条记忆，聊天会怎样？ | 聊天保留；记忆、版本、来源、向量一并删除。 |
| Q15 | 注销账号后管理员还能看到什么？ | 只剩脱敏后的 `audit_log`、`model_usage`、`quota_transaction`（归属键置 NULL/哨兵 0，`subject_hash` 保留，自由文本清空，保留 3 年后删除）；业务数据与主体行全删（D-041）。 |
| Q16 | 管理员能看到用户聊天吗？ | 不能。架构层不存在该接口；后台 DTO 无正文字段（ArchUnit AR-07 强制）。 |
| Q17 | 端用户 token 能调后台接口吗？ | 不能。独立密钥 + 独立 audience，`/admin/**` 只接受 ADMIN token（NFR-SEC-04）。 |
| Q18 | Agent 能执行命令吗？ | 不能。代码中无 `ProcessBuilder`/`Runtime.exec`/SSH/Docker SDK；AR-08 静态扫描阻断；`TOOL_REQUEST` part 类型预留但 V1 恒为空。 |
| Q19 | API 能否水平扩展？ | 能。无本地状态；SSE 状态在 Redis（ticket + chunk）；会话与任务状态在 DB。 |
| Q20 | 数据库成为瓶颈时第一步做什么？ | 分区表（message/model_usage/audit_log 按月）→ 只读副本 → 向量降维/halfvec → 按 tenant 拆库（V2）。 |

---

## 3. 与阶段 1 文档的一致性核对

| 阶段 1 文档 | 架构承接点 | 一致性 |
| --- | --- | --- |
| PRD §5.1 认证（FR-AUTH-01~12） | MODULE_DESIGN §4；SEQUENCE §1 | ✅ 覆盖 12 条 |
| PRD §5.2 Agent（FR-AGENT-01~08） | MODULE_DESIGN §3.2；SEQUENCE §2 | ✅ 覆盖 8 条 |
| PRD §5.3 会话（FR-CONV-01~12） | MODULE_DESIGN §3.2.1；SEQUENCE §3 | ✅ 覆盖 12 条 |
| PRD §5.4 记忆（FR-MEM-01~14） | DATA_FLOW §4；SEQUENCE §4、§5 | ✅ 覆盖 14 条 |
| PRD §5.5 知识库（FR-KB-01~09） | DATA_FLOW §6；SEQUENCE §8；ARCHITECTURE §14 知识域 4 张表 | ✅ 覆盖 9 条 |
| PRD §5.6 模型（FR-MODEL-01~09） | MODULE_DESIGN §5；SEQUENCE §6、§7 | ✅ 覆盖 9 条 |
| PRD §5.7 上下文（FR-CTX-01~05） | DATA_FLOW §5（含 CB-01~CB-07 不变量） | ✅ 覆盖 5 条 |
| PRD §5.8 多模态（FR-MEDIA-01~08） | DATA_FLOW §7；SEQUENCE §9、§10 | ✅ 覆盖 8 条 |
| PRD §5.9 同步（FR-SYNC-01~06） | DATA_FLOW §3.2；MODULE_DESIGN §3.2.1 | ✅ 覆盖 6 条 |
| PRD §5.10 商业化（FR-BILL-01~08） | MODULE_DESIGN §3.2.3；SEQUENCE §11 | ✅ 覆盖 8 条 |
| PRD §5.11 后台（FR-ADMIN-01~12） | MODULE_DESIGN §8；SEQUENCE §12、§14 | ✅ 覆盖 12 条 |
| PRD §5.12 系统（FR-SYS-01~08） | MODULE_DESIGN §3.2.4、§9；SEQUENCE §13 | ✅ 覆盖 8 条 |
| PRD §8 NFR-AVAIL-01/02 | NON_FUNCTIONAL_DESIGN §1、§3 | ✅ |
| PRD §8 NFR-COMPAT-01 | TECH_STACK_DECISION §2、§3、§4 | ✅ |
| PRD §8 NFR-SEC-01~06 | NON_FUNCTIONAL_DESIGN §4；MODULE_DESIGN §4 | ✅ |
| PRD §8 NFR-OBS-01/02 | NON_FUNCTIONAL_DESIGN §5 | ✅ |
| PRD §8 NFR-COST-01 | MODULE_DESIGN §5（`model_usage` 单点计量） | ✅ |
| PRD §8 NFR-MAINT-01 | ARCHITECTURE §4（R-05 禁跨模块直连 Mapper） | ✅ |
| PRD §7 数据约束 7 条 | MODULE_DESIGN §13；DATA_FLOW §2、§12 | ✅ |
| PRD §9 冲突 C1–C14 | ARCHITECTURE §12（逐条落地，14/14） | ✅ |
| PRD §10 TBD-01~06 | ARCHITECTURE §13（逐条挂接风险与验证时点，6/6） | ✅ |
| PRD §6 表清单 63 张 | ARCHITECTURE §14（表级归属索引，63/63 对齐） | ✅ |
| USER_FLOWS F-01~F-13 | SEQUENCE_DIAGRAMS §1–§13（一一对应） | ✅ |
| APP_PAGE_LIST 分层 | TECH_STACK_DECISION §3（Riverpod 等） | ✅ 需阶段 5 落实 |
| ADMIN_PAGE_LIST 权限码 | MODULE_DESIGN §4.2（`domain:action`） | ✅ |
| ACCEPTANCE §11 ADM/ENG/SEC | NON_FUNCTIONAL_DESIGN §1 | ✅ |

---

## 4. 关键设计缺陷自查（自我批评）

| # | 潜在问题 | 是否已在设计中回应 | 说明 |
| --- | --- | --- | --- |
| 1 | `TransmittableThreadLocal` 在虚拟线程下是否可靠？ | 部分是 | 已要求 finally clear + TTL；但虚拟线程调度下的继承行为需阶段 6 实测（R-ARC-03），若不稳则改为显式传参 + 拦截器注入。**这是已知风险，不是已解决问题。** |
| 2 | 200 并发 SSE 内存是否够？ | 未验证 | 预算 3G 堆 + 150 信号量上限；需阶段 7 压测确认（NF-06）。 |
| 3 | 记忆提取的 LLM 成本是否可接受？ | 部分 | 每条消息一次提取会显著增加调用量；可在配置中改为"每 N 轮或价值阈值触发"，属可配置策略（阶段 6 定默认值）。**当前未定最终策略。** |
| 4 | 向量检索与结构化检索的合并排序是否合理？ | 部分 | 权重（0.55/0.20/0.15/0.10）是初始值，需真实数据调参（TBD-05）。 |
| 5 | 单机 15G 内存跑 6 个容器是否吃紧？ | 是 | 已给实际配比（DEPLOYMENT §3.1），余量约 5.5G；风险登记 R-DLV-02。 |
| 6 | Redis 同时做缓存、限流、队列，故障影响面是否过大？ | 是 | 已降级：限流→本地令牌桶；队列→暂停消费（不影响在线聊天）；缓存→回源 DB。但**Redis 挂掉时异步能力全部停止**，这是真实限制。 |
| 7 | `agent_draft` 用表还是 Redis？ | 未决 | MODULE_DESIGN 写"表或 Redis（TTL 24h）"，留到阶段 3 定。**属待决项，已在 §5 列出。** |
| 8 | 账号删除时 `quota_transaction` 是否删除？ | **已定（D-041）** | 用户 2026-12-03 拍板：三张事实表（`audit_log`/`model_usage`/`quota_transaction`）**脱敏保留 3 年**，其余数据物理删除；到期由 `retention_sweep.sql` 删除。DDL 已落（含脱敏一致性 CHECK），并有可重复执行的注销演练。 |
| 9 | 分区表的迁移与查询复杂度 | 未充分展开 | 阶段 3 专门设计；本文只提出要求（DATA_FLOW §11）。 |
| 10 | 无灰度发布，如何降低发布风险？ | 部分 | 保留最近 3 个镜像 + 健康检查失败回滚；无流量灰度。属已知限制 NF-08。 |

---

## 5. 必须在阶段 2 结束前明确、但本文档仍未定的事项

| # | 待决事项 | 影响 | 建议时点 |
| --- | --- | --- | --- |
| 1 | `agent_draft` 存储介质（表 or Redis） | 阶段 3 建表 | 阶段 3 |
| 2 | `quota_transaction` / `audit_log` 注销后处理（保留脱敏 or 删除） | 合规与财务 | 阶段 3，需用户确认口径 |
| 3 | 记忆提取触发策略（每条消息 or 阈值触发） | 成本与效果 | 阶段 6，默认值先给"每条消息"，可配置 |
| 4 | 平台模型清单与初始额度数值 | 商业模型 | 需用户输入（TODO 已列） |
| 5 | 向量维度与是否用 `halfvec` | 存储成本 | 阶段 3 |
| 6 | ASR/TTS 供应商 | 多模态可用性 | 阶段 6 前（TBD-02） |

**说明**：以上均为"需要数据或外部输入才能定"的事项，**不在阶段 2 强行拍板**（AGENTS 铁律 10：不确定的必须标注，不能编造）。

---

## 6. 架构决策完整性

| 决策编号 | 主题 | 记录位置 |
| --- | --- | --- |
| AD-01 | 单体 + 双 profile | ARCHITECTURE §7 |
| AD-02 | TenantContext 放 common | ARCHITECTURE §4.1 |
| AD-03 | 模型调用单出口 | ARCHITECTURE §7 |
| AD-04 | 上下文单入口 | ARCHITECTURE §7 |
| AD-05 | Redis Stream + async_job | ARCHITECTURE §7 |
| AD-06 | 先落库后调模型 | ARCHITECTURE §7 |
| AD-07 | SSE 而非 WebSocket | ARCHITECTURE §7 |
| AD-08 | 额度预扣 + 结算 | ARCHITECTURE §7 |
| AD-09 | 向量与业务同库 | ARCHITECTURE §7 |
| AD-10 | 媒体只存对象存储 | ARCHITECTURE §7 |
| AD-11 | 不用 WebFlux | TECH_STACK_DECISION §2.4 |
| AD-12 | 不用 Lombok `@Data` | TECH_STACK_DECISION §2.3 |
| AD-13 | App 用 Riverpod | TECH_STACK_DECISION §3 |
| AD-14 | 不引入 OTel | NON_FUNCTIONAL_DESIGN §5.3 |
| AD-15 | 后台不做 SSR | TECH_STACK_DECISION §4 |

→ 阶段 2 需将 AD-01~AD-15 补入 `docs/DECISION_LOG.md`（见验收报告）。

---

## 7. 评审建议关注点（给用户）

1. **§4.1 TenantContext 的位置** —— 这是打破循环依赖的关键，若你有不同的分层偏好，这里改动成本最低（阶段 2 内）。
2. **§2.4 不用 WebFlux** —— 与"高并发应该响应式"的常见直觉相反，理由已写明；若你更看重未来万级并发，可改。
3. **DATA_FLOW §5.3 预算算法** —— 14 个区块的百分比上限（10%/20%/15%…）是经验值，需真实对话调优。
4. **NON_FUNCTIONAL_DESIGN §10 的 8 个缺口** —— 特别是 NF-03（单机无 HA）与 NF-06（200 并发未实测），这是"如实声明"而非已解决。
5. **§5 的 6 个待决事项** —— 其中第 2、4 项需要你给出口径或数值。
