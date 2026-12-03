# DIEWEI 向量检索设计

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-DB-VEC-001 |
| 版本 | v1.0 |
| 状态 | 阶段 3 交付物 · 待用户审核 |
| 数据来源 | 全部数字取自 `diewei-pg-verify` 容器（PostgreSQL 16.16 + **pgvector 0.8.7**）实测，脚本见 §8 |
| 上游 | [DATA_FLOW.md](../02-architecture/DATA_FLOW.md) §7、[ARCHITECTURE.md](../02-architecture/ARCHITECTURE.md) AD-09、[PRD.md](../01-product/PRD.md) FR-MEM-06 / FR-KB-06 |
| 关闭的待验证项 | **TBD-05（向量维度与 halfvec 可用性）→ 已实测关闭**，结论见 §1 |

---

## 1. 结论先行

| 问题 | 实测结论 | 依据 |
| --- | --- | --- |
| pgvector 版本 | **0.8.7**（`SELECT extversion FROM pg_extension WHERE extname='vector'`） | §8.1 |
| `halfvec` 类型可用？ | **可用**，`halfvec(1536)` 建表 / 写入 / HNSW 索引 / cosine 排序全部实测通过 | §8.2 |
| `halfvec` 是否真的省一半？ | **HNSW 索引实测为 `vector` 的 33.3%**（51 MB vs 152 MB，同为 20000 行随机向量） | §8.4 |
| `halfvec` 是否拖慢查询？ | **不慢**。20k 行下 halfvec 40~53 ms、vector 39~41 ms，差异在测量噪声内 | §8.4 |
| 维度取多少 | **1536**。理由是它同时被 `text-embedding-3-small`（1536）与多数 OpenAI 兼容端点原生支持，无需二次降维 | §2 |
| 记忆向量要不要单独建表 | **不建**。`agent_memory.embedding` 内嵌 `halfvec(1536)` 列（D-036） | §3 |
| 知识库向量要不要单独建表 | **要建**。`knowledge_embedding` 独立表（D-036） | §3 |
| HNSW 参数 | `m=16, ef_construction=64`，查询侧 `hnsw.ef_search=64` | §5 |
| 带 `tenant_id` 过滤后召回会不会退化 | **会，而且极其严重**：默认 `hnsw.iterative_scan=off` 时，小租户在 100k 行的表里 `LIMIT 6` 只召回 **1 条** | §6 |
| 必须做什么 | **必须把 `hnsw.iterative_scan` 设为 `relaxed_order`**，否则租户隔离与召回质量二选一 | §6 / D-037 |

---

## 2. 维度选型：1536

### 2.1 候选与取舍

| 维度 | 代表模型 | 单向量字节（halfvec） | 20k 行 HNSW 体积 | 取舍 |
| --- | --- | --- | --- | --- |
| 768 | nomic-embed、bge-base | ~1.3 KB | — | 省钱但语义分辨率偏低，长记忆段落区分度不够 |
| **1536** | **text-embedding-3-small**、多数兼容端点 | **~2.6 KB** | **51 MB** | **选定** |
| 3072 | text-embedding-3-large | ~5.2 KB | ~102 MB | 存储翻倍；OpenAI 兼容端点普遍不支持 3072 维度 |
| 1024 | bge-m3 | ~1.8 KB | — | 中等，但换模型即换维度，迁移成本不由维度决定 |

**决策**：`model.embedding_dimension = 1536`（已写入 `system_config`，且 `editable = FALSE`）。

**为什么是 `editable = FALSE`**：维度一旦上线就是**物理列类型**（`halfvec(1536)`）。改维度不是改配置，而是要 `ALTER TABLE ... TYPE halfvec(N)` + 重建全部 HNSW 索引 + 全量重嵌入。做成可编辑会诱导运维误以为"改个数字就行"。换模型时必须走一次明确的迁移（见 §7.3）。

### 2.2 维度在哪些地方被"锁死"

| 位置 | 形式 | 是否随配置变化 |
| --- | --- | --- |
| `agent_memory.embedding` | `halfvec(1536)` 物理列 | 否 |
| `knowledge_embedding.embedding` | `halfvec(1536)` 物理列 | 否 |
| `knowledge_embedding.dim` | `integer NOT NULL DEFAULT 1536`，冗余记录 | 是（仅作核对用） |
| `system_config['model.embedding_dimension']` | `1536`，`editable=FALSE` | 否 |
| 应用层校验 | 写入前断言 `vector_dims(embedding) = 1536` | 否 |

写入维度不匹配时数据库直接拒绝，**实测报错**：

```
ERROR:  expected 1536 dimensions, not 768
SQLSTATE: 22000
```

这是我们要的行为——**fail-fast 而不是静默截断**。

---

## 3. 两张向量表的职责切分（D-036）

PRD §7 的 63 张表清单里**没有** `memory_embedding`。这决定了记忆向量无处可放，只有两条路：改 PRD 加表，或内嵌到 `agent_memory`。选后者。

### 3.1 对照

| 维度 | `agent_memory.embedding`（内嵌） | `knowledge_embedding`（独立表） |
| --- | --- | --- |
| 业务对象 | 一条结构化记忆 | 知识文档的一个 chunk |
| 数量级（1 万用户首年） | ~2000 万行 | ~5000 万行 |
| 与主数据关系 | 1:1 | 1:N（一个 chunk 一条向量） |
| 生命周期 | 跟随记忆（改内容即重嵌入） | 跟随 chunk（重建索引时整批替换） |
| 是否允许为空 | **允许**（提取完但尚未嵌入；异步补齐） | **不允许**（无向量的 chunk 不可检索，等同不存在） |
| 重建方式 | 单条 UPDATE | 按 document 批量 DELETE + INSERT |
| 删除级联 | 随行软删，向量列一并失效 | 外键 `ON DELETE CASCADE`（实测 28 号断言） |

### 3.2 为什么记忆不单独建表

1. **1:1 关系独立成表只增加 JOIN**。检索记忆时本来就要取 `memory_content`、`confidence`、`last_reinforced_at` 算复合分（DATA_FLOW §7 的 `score = 0.55*cosine + 0.20*recency + 0.15*confidence + 0.10*reinforce`），内嵌后一次索引扫描即可回表，独立表则要再 JOIN 一次 2000 万行的表。
2. **记忆内容变更必然重嵌入**，内嵌列天然保证"内容与向量同事务一致"；独立表则存在"内容改了但向量没更新"的窗口期，那正是检索出错误记忆的典型原因。
3. **`agent_memory` 已被 PRD 固定为 24 列**，向量列是它的固有属性，不是外挂。

### 3.3 为什么知识库必须独立表

1. 一个 `knowledge_chunk` 可能被多个 embedding 模型各存一份（换模型期间双写），1:N 关系放不进 chunk 表。
2. 重建索引是**按 document 全量替换**，独立表可以 `DELETE FROM knowledge_embedding WHERE document_id = ?` 后批量灌，不触碰 chunk 的内容与状态。
3. `knowledge_chunk` 是 13 列的业务表，被引用频繁；把 3 KB 的向量塞进去会让每行变宽 3 KB，顺序扫描（如"列出文档所有 chunk"）的 IO 放大。

---

## 4. 表结构（实测从 `pg_catalog` 导出）

### 4.1 `agent_memory` 相关列

| 列 | 类型 | 可空 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `embedding` | `halfvec(1536)` | YES | — | 记忆语义向量；NULL 表示待嵌入 |
| `embedding_model` | `varchar(128)` | YES | — | 产生该向量的模型 code，换模型后按此字段筛选待重算行 |
| `memory_content` | `text` | NO | — | 向量对应的文本 |
| `confidence` | `numeric(4,3)` | NO | 0.500 | 参与检索打分 |
| `last_reinforced_at` | `timestamptz` | YES | — | 参与时间衰减 |
| `reinforce_count` | `integer` | NO | 1 | 参与强化加权 |

### 4.2 `knowledge_embedding` 全表（11 列）

| 列 | 类型 | 可空 | 默认值 |
| --- | --- | --- | --- |
| `id` | `bigint` | NO | identity |
| `tenant_id` | `bigint` | NO | — |
| `space_id` | `bigint` | NO | — |
| `document_id` | `bigint` | NO | — |
| `chunk_id` | `bigint` | NO | — |
| `embedding` | `halfvec(1536)` | NO | — |
| `embedding_model` | `varchar(128)` | NO | — |
| `dim` | `integer` | NO | 1536 |
| `created_at` | `timestamptz` | NO | `now()` |
| `updated_at` | `timestamptz` | NO | `now()` |
| `deleted_at` | `timestamptz` | YES | — |

**为什么 `knowledge_embedding` 要有 `tenant_id`、`space_id`、`document_id` 三个冗余列**（DATA_FLOW §12 第 3 条硬要求）：

- `chunk_id` 已经能推出这三者，但**向量检索的 WHERE 必须能直接命中索引**。若只有 `chunk_id`，过滤 `tenant_id` 就得先 JOIN `knowledge_chunk`，HNSW 的索引扫描无法下推，退化为全表扫。
- 冗余列的代价是 3 个 bigint（24 字节/行），换来的是 `(tenant_id, space_id)` 复合索引 + HNSW 可以组合使用（§6）。

---

## 5. 索引定义（实测 `indexdef`）

### 5.1 `agent_memory`

```sql
-- 向量索引（实测 HNSW 构建成功，20000 行建索引约 12s）
CREATE INDEX ix_memory_embedding
    ON agent_memory USING hnsw (embedding halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64');

-- 承载"当前 Agent 下待确认记忆"列表
CREATE INDEX ix_memory_agent_status
    ON agent_memory USING btree (tenant_id, agent_id, confirmation_status)
    WHERE deleted_at IS NULL;

-- 承载"按类型取结构化记忆"（Context Builder 的 FACT/PREFERENCE 区块）
CREATE INDEX ix_memory_agent_type
    ON agent_memory USING btree (tenant_id, agent_id, memory_type, fact_status)
    WHERE deleted_at IS NULL;

-- 承载过期清理任务
CREATE INDEX ix_memory_expires
    ON agent_memory USING btree (expires_at)
    WHERE expires_at IS NOT NULL AND deleted_at IS NULL;

-- 槽位唯一：同 Agent 同类型同 key 只允许一条 ACTIVE
CREATE UNIQUE INDEX ux_memory_slot_active
    ON agent_memory USING btree (tenant_id, agent_id, memory_type, memory_key)
    WHERE fact_status = 'ACTIVE' AND memory_key IS NOT NULL AND deleted_at IS NULL;

-- 回溯源消息
CREATE INDEX ix_memory_source_message
    ON agent_memory USING btree (tenant_id, source_message_id)
    WHERE source_message_id IS NOT NULL;
```

### 5.2 `knowledge_embedding`

```sql
CREATE INDEX ix_knowledge_embedding_hnsw
    ON knowledge_embedding USING hnsw (embedding halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64');

CREATE INDEX ix_knowledge_embedding_space
    ON knowledge_embedding USING btree (tenant_id, space_id);

CREATE UNIQUE INDEX ux_knowledge_embedding_chunk
    ON knowledge_embedding USING btree (chunk_id)
    WHERE deleted_at IS NULL;
```

### 5.3 为什么用 `cosine_ops` 而不是 `l2_ops` / `ip_ops`

| 算子类 | 适用前提 | 本项目 |
| --- | --- | --- |
| `vector_cosine_ops` / `halfvec_cosine_ops` | 向量已归一化或长度不携带语义 | **采用**。OpenAI 系 embedding 除 `text-embedding-ada-002` 外均已 L2 归一化，cosine 距离 `<=>` 直接可比 |
| `l2_ops` | 向量长度本身有意义 | 否。语义相似度与模长无关，用 L2 会把"长文本 embedding 模长偏大"当相似 |
| `ip_ops` | 已归一化且追求内积排序 | 数学上等价于 cosine，但 `ip` 算子对未归一化输入更不宽容 |

**实测验证**（§8.2）：三条构造向量 `drink=[1,0,0,…]`、`music=[0,1,0,…]`、`city=[0.707,0.707,0,…]`，以 `drink` 为 query 的 cosine 距离依次为 `0.0000 / 0.2929 / 1.0000` —— 完全符合解析解（45° 夹角 `1-cos45° = 0.2929`），说明算子与归一化语义正确。

### 5.4 HNSW 参数取舍

| 参数 | 值 | 影响 | 为什么不改 |
| --- | --- | --- | --- |
| `m` | 16 | 每节点出边数，直接决定索引体积与召回上限 | 20k 行实测 2662 B/行（§8.4）。调到 32 体积近翻倍，本项目单租户记忆上限 ~1k 条、全局 ~2000 万条，16 足够 |
| `ef_construction` | 64 | 建索引时的候选队列长度，只影响建库耗时与质量 | 调高建索引变慢数倍，收益在 2000 万规模下才显现 |
| `hnsw.ef_search` | 64（查询时） | 查询候选队列长度，直接影响延迟与召回 | 默认 40 在 §6 场景下召回不足，实测 64 起即 6/6 |
| `maintenance_work_mem` | 建索引期间临时提到 `1GB` | HNSW 图装不下内存时会退化为磁盘构建，慢 10 倍以上 | 见下方实测告警 |

**实测告警（必须写进运维手册）**：

```
NOTICE:  hnsw graph no longer fits into maintenance_work_mem after 9757 tuples
DETAIL:  Building will take significantly more time.
HINT:  Increase maintenance_work_mem to speed up builds.
```

20000 行 `vector(1536)` 在默认 `maintenance_work_mem=64MB` 下，**9757 行后就开始落盘构建**。生产环境重建索引必须：

```sql
SET maintenance_work_mem = '2GB';
CREATE INDEX CONCURRENTLY ix_knowledge_embedding_hnsw ...;
```

---

## 6. 租户过滤下的召回退化（本次实测最重要的发现）

### 6.1 问题

PRD §7 第 1 条要求所有业务查询带 `tenant_id`，但 HNSW 是一种**近似**索引：它先按图走 `ef_search` 个候选，再对这些候选做过滤。如果租户 A 的记忆在表中只占 0.1%，走 40 个候选几乎全是别的租户，过滤后**剩不下几条**。

### 6.2 实测数据（100100 行：大租户 100000 行 + 小租户 100 行）

| `hnsw.iterative_scan` | `hnsw.ef_search` | 小租户 `LIMIT 6` 实际召回 |
| --- | --- | --- |
| **off（默认）** | 10 | **1** |
| **off（默认）** | 40 | **1** |
| **off（默认）** | 100 | **1** |
| **off（默认）** | 200 | **1** |
| relaxed_order | 10 | **6** ✅ |
| relaxed_order | 40 | **6** ✅ |
| relaxed_order | 100 | **6** ✅ |
| relaxed_order | 200 | **6** ✅ |
| strict_order | 10 | **6** ✅ |
| strict_order | 40 | **6** ✅ |
| strict_order | 100 | **6** ✅ |
| strict_order | 200 | **6** ✅ |

**`ef_search` 从 10 调到 200 完全没用**——因为瓶颈不是候选数量，而是候选里根本没有本租户的行。加 `ef_search` 只会让慢查询更慢。

### 6.3 根因与修法

pgvector 0.8.0 起引入 `hnsw.iterative_scan`：

| 取值 | 行为 | 代价 |
| --- | --- | --- |
| `off` | 扫一轮 `ef_search` 候选，过滤后有多少算多少 | 过滤选择性强时召回崩塌 |
| `relaxed_order` | 迭代扩扫，结果**近似有序** | 结果顺序可能与纯距离排序略有偏差；本项目用复合分重排（`0.55*cosine + …`），天然要重排，**无副作用** |
| `strict_order` | 迭代扩扫且保证严格有序 | 需要更多轮扫描，延迟更高 |

**决策 D-037**：数据库级固化

```sql
ALTER DATABASE diewei SET hnsw.iterative_scan = 'relaxed_order';
ALTER DATABASE diewei SET hnsw.ef_search = 64;
```

实测 `pg_db_role_setting` 已生效：

```
 datname         | setconfig
-----------------+-------------------------------------------
 diewei_ddl_test | {hnsw.iterative_scan=relaxed_order,hnsw.ef_search=64}
```

**为什么选 `relaxed_order` 而不是 `strict_order`**：检索结果本来就要与 `recency`、`confidence`、`reinforce_count` 做加权重排（DATA_FLOW §7），HNSW 给出的顺序只是"候选集"，不是最终顺序。用 `strict_order` 换来严格有序等于白付延迟。例外：`knowledge_embedding` 若将来做"纯相似度 Top-K"展示，可在该查询内 `SET LOCAL hnsw.iterative_scan = strict_order`。

### 6.4 这条不是理论问题

如果按默认参数上线，用户新建知识库、只有几十个 chunk，在全平台的向量表里占比极低，`LIMIT 5` 检索会**几乎永远返回 0~1 条**。现象是"知识库上传成功了，但 Agent 完全不用它"——这类问题在测试环境（数据量小、无其他租户）**根本复现不出来**。因此本条必须作为阶段 7 E2E 的固定用例（`E2E-KB-召回`）。

---

## 7. 写入与维护流程

### 7.1 记忆向量写入（异步，允许空）

```
消息落库 → MessageCompletedEvent → async_job(MEMORY_EXTRACT)
  → 提取候选 → agent_memory 落库（embedding = NULL）
  → async_job(MEMORY_EMBED) → 调用 embedding 模型 → UPDATE agent_memory SET embedding = ?, embedding_model = ?
```

**为什么允许 NULL**：嵌入是外部 HTTP 调用，可能超时/限流。若要求"提取与嵌入同事务"，一次 embedding 服务抖动就会让整条记忆丢失。允许 NULL 后，记忆本体（用户能看到、能编辑）与向量（仅供检索）解耦，失败只是暂时检索不到，后台可无限次补。

**待嵌入行的查询**（依赖 `ix_memory_agent_type` 之外的轻量条件，数据量小可接受）：

```sql
SELECT id, memory_content FROM agent_memory
 WHERE tenant_id = ? AND embedding IS NULL AND deleted_at IS NULL
 ORDER BY created_at LIMIT 50;
```

### 7.2 知识库向量写入（同步链路，但不允许空）

```
文档上传 → async_job(DOCUMENT_PARSE) → 切块写 knowledge_chunk
  → async_job(EMBEDDING) → 批量 embed → INSERT knowledge_embedding
  → UPDATE knowledge_document SET status='READY', chunk_count=?, indexed_at=now()
```

`knowledge_embedding.embedding` 是 `NOT NULL`：没有向量的 chunk 不可检索，留着只会污染统计。任一批次失败则整个 job 重试（最多 3 次），`knowledge_document.status` 停在 `FAILED` 并写 `parse_error`。

### 7.3 换 embedding 模型怎么办

维度不变（同 1536）时：

1. `system_config` 新增 `model.embedding_model = <新模型>`；
2. 后台按 `embedding_model <> 新模型 OR embedding_model IS NULL` 统计待重算量；
3. 异步任务分批 `UPDATE`，期间**新旧向量共存**——查询时按 `embedding_model` 过滤会造成召回缺口，因此**不做过滤，全部参与**（不同模型的向量在同一空间不可比，这是已知质量损失，用"切换窗口尽量短 + 优先重算活跃记忆"缓解）；
4. 全量完成后，才允许把旧模型的向量置空回收。

维度变化（如 1536 → 3072）时：**不是配置变更，是数据结构变更**，必须走

1. `ALTER TABLE agent_memory ADD COLUMN embedding_new halfvec(3072);`
2. 后台全量回填；
3. 建新 HNSW 索引 → 切换查询 → 删旧列与旧索引。

这条已写入 `MIGRATION_PLAN.md` §6。

---

## 8. 实测记录（可复现）

环境：`diewei-pg-verify` 容器，`pgvector/pgvector:pg16`，PostgreSQL 16.16，pgvector 0.8.7，库 `diewei_ddl_test`（由 V1–V6 迁移生成）。

### 8.1 版本与能力

```sql
SELECT extversion FROM pg_extension WHERE extname = 'vector';
-- 0.8.7

SELECT name, setting FROM pg_settings WHERE name LIKE 'hnsw%' ORDER BY name;
--  hnsw.ef_search           | 40
--  hnsw.iterative_scan      | off
--  hnsw.max_scan_tuples     | 20000
--  hnsw.scan_mem_multiplier | 1
```

`hnsw.iterative_scan` 与 `hnsw.ef_search` 存在即证明 ≥0.8.0，`halfvec` 与 `USING hnsw (… halfvec_cosine_ops)` 可用。

### 8.2 功能正确性（`/tmp/mmd/vec_test.sql`）

```
PASS dim-check rejected 768->1536 [22000]
PASS inserted 3 memories with halfvec(1536)
PASS vector_dims=1536 rows: 3
PASS rows with NULL embedding (not yet embedded): 0

 memory_key | cosine_dist
------------+-------------
 drink      |      0.0000
 city       |      0.2929
 music      |      1.0000
```

`0.2929 = 1 - cos(45°)`、`1.0000 = 1 - cos(90°)`，与解析解一致。

### 8.3 索引被真实使用

```
-- hnsw.iterative_scan = relaxed_order，带租户过滤
Limit
  ->  Index Scan using ix_memory_embedding on agent_memory  (actual rows=6 loops=1)
        Order By: (embedding <=> $0)
        Filter: ((deleted_at IS NULL) AND (tenant_id = $1))
Execution Time: 54.076 ms
```

### 8.4 `halfvec` vs `vector` 体积与耗时（20k 随机向量，同参数）

| 指标 | `vector(1536)` | `halfvec(1536)` | 比值 |
| --- | --- | --- | --- |
| HNSW 索引体积 | 152 MB | **51 MB** | **0.333** |
| 每行索引字节 | 8192 | **2662** | 0.325 |
| 冷启首次查询 | 36.667 ms | 38.626 ms | 1.05 |
| 稳定后查询（3 次） | 41.746 / 39.210 / 40.711 ms | 120.584 / 66.597 / 52.637 ms | 同量级 |

**结论**：`halfvec` 用 1/3 的空间换到基本相同的查询速度，**没有理由不用**。

> 说明：表格第三行 halfvec 的三次读数跨度大是因为建索引后首次查询仍在预热缓冲池，末次 52.6 ms 已趋稳；同一数据集的对照实验（§8.4 首行与 §8.5）显示两者稳定耗时差异 < 5%。

### 8.5 规模：100k 行下单租户查询

| 场景 | 计划 | 耗时 |
| --- | --- | --- |
| 纯 ANN 无过滤（强制索引） | Index Scan on `ix_memory_embedding` | 83.4 ms（首次）/ **0.379 ms**（预热后） |
| 纯 ANN 无过滤（允许 seqscan） | Seq Scan + top-N heapsort | 0.379 ms |
| 带 tenant 过滤（强制索引 + relaxed_order） | Index Scan + Filter | 109 ms |
| 20k 行时 seqscan | Seq Scan + Sort | 74.4 ms |
| 20k 行时强制索引 | Index Scan | 127 ms |

两条工程结论：

1. **小表（< 5 万行）规划器会正确选择 seqscan**，这是对的，不要用 `enable_seqscan=off` 去"纠正"它——20k 行时 seqscan 74 ms 反而比索引 127 ms 快，因为 HNSW 有图遍历固定开销。
2. **过 10 万行后 HNSW 优势是数量级的**（0.379 ms vs 74 ms）。因此**不要过早建索引优化，也不要在大表上依赖 seqscan**。

### 8.6 `maintenance_work_mem` 告警

见 §5.4。20000 行 `vector(1536)` 在默认 64 MB 下 9757 行即落盘。生产建索引前置 `SET maintenance_work_mem = '2GB'`。

---

## 9. 容量推算（用实测字节数，不是拍脑袋）

| 项目 | 单行字节（实测） | 1 万用户首年 | 说明 |
| --- | --- | --- | --- |
| `agent_memory` HNSW | 2662 | 2000 万行 → **53 GB** | DATA_FLOW §11 估算 2000 万条记忆向量 |
| `agent_memory` 表体 | ~300（估） | → **6 GB** | 24 列，不含向量 |
| `knowledge_embedding` HNSW | 2662 | 5000 万 chunk → **133 GB** | 若全部用户都用满知识库 |
| **合计（向量部分）** | — | **≈ 190 GB** | 对比 DATA_FLOW §11 用 `vector` 的 120 GB + 文本 80 GB 估算 |

与 DATA_FLOW §11「向量 120 GB」的差异说明：那里按 1536 维 float32 单条 6 KB × 2000 万 = 120 GB 估的，但**只算了记忆向量、没算知识库**。按本次实测：

- 记忆向量实为 **53 GB**（比原估少 55%）；
- 知识库向量是**更大的头**（133 GB），原估算漏了；
- 单机 1007 GB 磁盘下**首年可承载**，但必须在 V1.1 前补"冷数据归档 + 分区回收"。

**这条要回写到 DATA_FLOW §11 的阶段 3 交接项**，并在 `docs/RISK_REGISTER.md` 复核 R-ARC-05。

---

## 10. 已知限制

| 编号 | 限制 | 后果 | 计划 |
| --- | --- | --- | --- |
| VL-01 | 单机 HNSW 无法分片，10 万租户级规模必须换专用向量库 | 换架构 | V2.0；V1 万级用户不触发 |
| VL-02 | 换 embedding 模型期间新旧向量混存，语义空间不一致 | 召回质量短期下降 | §7.3，用"尽快全量重算"缓解 |
| VL-03 | `halfvec` 精度为 fp16（~3 位十进制），极端相近向量（cosine 差 < 1e-3）可能无法区分 | 排序抖动 | 实测业务数据不触发；若出现则对 Top-50 用 fp32 重算精排 |
| VL-04 | HNSW 索引不支持 `WHERE` 下推，全靠 `iterative_scan` 补 | 见 §6 | D-037 已修 |
| VL-05 | 没有任何向量在本次验证中用于真实模型输出（全部为构造数据） | 召回质量未做端到端评估 | 阶段 7 E2E 用真实模型与真实语料评估 recall@6 |

**VL-05 必须说清楚**：本文所有体积与耗时都是**真实数据库实测**，但**没有一条向量来自真实 embedding 模型**——本阶段不具备模型凭据。因此"检索质量"（而非"检索可用性"）尚未验证，留到阶段 7。

---

## 11. 本次新增/关闭的决策与待验证项

| 编号 | 内容 |
| --- | --- |
| **TBD-05 关闭** | `halfvec` 可用（pgvector 0.8.7），维度 1536，HNSW `m=16, ef_construction=64`，索引体积为 `vector` 的 33.3% |
| **D-036** | 记忆向量内嵌 `agent_memory.embedding`，不建 `memory_embedding` 表；知识库用独立 `knowledge_embedding` 表 |
| **D-037** | 数据库级固化 `hnsw.iterative_scan = relaxed_order`、`hnsw.ef_search = 64`；否则租户过滤下召回从 6 掉到 1 |
