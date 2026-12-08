# E2E 集成测试计划（阶段 7）

> 本文件是阶段 7「集成测试 + 业务闭环」的执行计划与验收依据。
> 出口条件（AGENTS.md §4）：**E2E-01 ~ E2E-13 全绿**；受外部依赖限制无法真跑的项，必须在此**诚实登记**并在结果中标注 `LIMITED`/`SKIP`，不得伪绿。
>
> ✅ **状态（2026-12-08 已全量真跑）**：`database/scripts/e2e/run_e2e.sh` 一条命令真跑 11 个脚本，**13 条 E2E 全部 PASS，合计 1058 条断言 0 失败**；结果见 `docs/07-testing/E2E_RESULTS.md`（覆盖生成）。其中 **E2E-07/08/09 为 LIMITED**（embedding / ASR-TTS / 支付三处外部依赖缺失，按「链路正确到边界 + 诚实失败码」验收，不声称功能已完成）。阶段 7 出口：**能真实执行的场景已全绿；受外部依赖限制项已诚实登记**，上游补齐后需复验 E2E-07/08/09。

## 1. 原则

1. **能跑的真跑**：每条 E2E 都打到真实后端（真实 HTTP、真实 PG/Redis/对象存储、真实 worker），不用 mock 冒充（AGENTS.md §5.3）。
2. **外部依赖受限的诚实登记**：本环境有三处硬缺口——
   - **Embedding 上游缺失（R-EXT-09）**：3425 网关 `/v1/embeddings` 不可用 → 向量召回/HNSW/融合排序无法真跑，`MemoryVectorizer` 与知识检索只能稳定返回 `1509`。
   - **ASR/TTS 无供应商**：语音识别/合成返回 `1806`/`1807`。
   - **支付通道未接**：`POST /subscription/change` 到付费档返回 `1706`，订阅表恒空（D-131）。
   这些不是代码缺陷，是外部依赖；对应用例验收「链路正确到边界 + 诚实失败码」，不伪造成功。
3. **复用已验证的真跑脚本**：阶段 6 已积累 11 套 `smoke_*.sh`（历史 319/319 断言全绿），它们本身就是「真后端 + 真 worker」的端到端验证。阶段 7 通过**依次执行这些 `smoke_*.sh`** 把结果映射到 E2E 场景，并为未被冒烟覆盖的 E2E-05/12 新增 `e2e_gap.sh`，由编排器 `run_e2e.sh` 一键串跑（见 §3）。

## 2. 场景与映射

| E2E | 场景（ACCEPTANCE_CRITERIA.md:257-269） | 执行 | 预期 | 外部依赖 |
| --- | --- | --- | --- | --- |
| E2E-01 | 注册→登录→资料→创建 Agent→首页 | `smoke_auth.sh` + `smoke_agent.sh` | PASS | 无 |
| E2E-02 | 三种创建方式→人格→生成→预览→保存→开聊 | `smoke_agent.sh`（+`smoke_memory.sh` 的 `POST /personas/generate` SSE） | PASS（人格版本/回滚全绿） | 上游 LLM |
| E2E-03 | 发送→保存→上下文→调模型→流式→存回复→展示 | `smoke_chat.sh` | PASS | 上游 LLM |
| E2E-04 | 聊天→提取→分类→置信→自动/待确认→确认→下轮检索注入 | `smoke_memory.sh` | PASS（抽取+注入链路） | 上游 LLM（+embedding 部分受限） |
| E2E-05 | 模型 A→累积记忆→切模型 B→人格/记忆/历史一致 | `e2e_gap.sh` §A | PASS | 无（仅切配置） |
| E2E-06 | 加 Key→加密→测试→使用→统计→删除→失效 | `smoke_byok.sh` | PASS（加密/明文不出/删除降级） | 上游（BYOK 真 Key 另计） |
| E2E-07 | 上传→解析→切片→Embedding→存储→检索→来源 | `smoke_knowledge.sh` | **LIMITED**（解析/切片/存储 PASS；Embedding/向量召回受 R-EXT-09） | embedding 上游缺失 |
| E2E-08 | 图片分析 + 语音 ASR/TTS | `smoke_media.sh` | **LIMITED**（图片分析 PASS；ASR/TTS 诚实 1806/1807） | ASR/TTS 供应商缺失 |
| E2E-09 | 免费额度→扣减→达限→停平台→引导 BYOK→续用 | `smoke_quota.sh` + `smoke_byok.sh` | PASS（扣减/达限）；付费引导受 1706 | 上游 LLM |
| E2E-10 | 管理员登录→总览→管用户→配模型→调额度→任务→审计 | `smoke_admin.sh` | PASS | 无 |
| E2E-11 | 三种删除粒度（记忆/聊天/注销）级联 | `smoke_memory.sh` + `smoke_billing.sh` | PASS | 无 |
| E2E-12 | 多设备同步与断线恢复 | `e2e_gap.sh` §B（+`smoke_auth.sh` devices/sessions、`smoke_chat.sh` SSE 续传） | PASS（多设备同步/设备管理）；SSE Last-Event-ID 在 smoke_chat 覆盖 | 无 |
| E2E-13 | 幂等与重试（不重复数据/不重复扣费） | `e2e_gap.sh` §C（+`smoke_chat.sh` 缺键 1013） | PASS | 上游 LLM |

## 3. 执行方式（逐个真跑）

```bash
cd /home/wangchong/projects/diewei
# 前置：jar 已构建（mvn -DskipTests package）、docker 容器 healthy、3425 网关可达
for s in smoke_auth smoke_agent smoke_chat smoke_memory smoke_byok \
         smoke_knowledge smoke_media smoke_quota smoke_admin smoke_billing; do
  echo "=== $s ==="; bash database/scripts/$s.sh
done
# 缺口场景（E2E-05/12/13，自带 api+worker，端口 18111）
bash database/scripts/e2e/e2e_gap.sh
```

脚本约定：每个 `smoke_*.sh` 自己起服务（各自端口，串行不冲突），结束时打印 `PASS=x FAIL=y` 与 `*_PASSED` 标记。**编排器 `run_e2e.sh` 已实现**，一条命令 `bash database/scripts/e2e/run_e2e.sh` 即串跑全部脚本并自动生成 `E2E_RESULTS.md`。

## 4. 产出

- 本计划：`docs/07-testing/E2E_TEST_PLAN.md`
- 缺口脚本：`database/scripts/e2e/e2e_gap.sh`（覆盖 E2E-05/12 语义：切模型一致性、多设备同步与吊销）
- 编排器：`database/scripts/e2e/run_e2e.sh`（一键串跑 + 自动汇总）
- 结果：`docs/07-testing/E2E_RESULTS.md` —— **已生成**（真跑 13/13 场景 PASS、1058 断言 0 失败；含 LIMITED 说明）
- 环境缺口与残留登记：见 `docs/TODO.md` 的 R-EXT-09 / ASR-TTS / 支付 条目。

## 5. 完成情况与残留（如实登记）

1. **编排器 `run_e2e.sh` 已实现**：一条命令串行真跑 11 个脚本，自动解析 PASS/FAIL 并生成 `E2E_RESULTS.md`。
2. **全量真跑已执行（2026-12-08）**：13 条 E2E 全部 PASS，合计 **1058 条断言 0 失败**（见 `E2E_RESULTS.md`）。
3. **受外部依赖限制项（LIMITED，未真正功能完成）**：E2E-07 embedding（R-EXT-09，仅本地哈希兜底、语义召回未验）、E2E-08 ASR/TTS（1806/1807 无供应商）、E2E-09 付费（1706 未接真实商户）。这些项只验到边界，上游/商户接入后必须复验。
4. **未覆盖**：iOS（需 macOS）、真实支付退款、跨区/异地备份、多实例 HA。
5. **安全语义备注**：吊销会话对无状态 access token 的生效窗口 ≤15 分钟（refresh 时生效），见 `docs/TODO.md`。
