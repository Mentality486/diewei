# E2E 集成测试结果（阶段 7）

> 本文件由 `database/scripts/e2e/run_e2e.sh` 于真跑后覆盖生成，数字均为**本次实测**，非估算、非历史。
> 生成时间：2026-12-08T17:58:09+08:00 ｜ git HEAD：`d65dc34` ｜ jar：96498840 bytes ｜ 上游 3425 `/v1/models`：200

## 1. 场景结果总表

| E2E | 场景 | 结果 | 映射脚本 | 备注 |
| --- | --- | --- | --- | --- |
| E2E-01 | 注册→登录→资料→创建Agent→首页 | PASS | smoke_auth / smoke_agent |  |
| E2E-02 | 三种创建方式→人格→生成→预览→保存→开聊 | PASS | smoke_agent |  |
| E2E-03 | 发送→保存→上下文→调模型→流式→存回复→展示 | PASS | smoke_chat |  |
| E2E-04 | 聊天→抽取→分类→置信→确认→下轮检索注入 | PASS | smoke_memory | 嵌入/向量部分视上游而定 |
| E2E-05 | 模型A→累积记忆→切模型B→人格/记忆/历史一致 | PASS | e2e_gap §A |  |
| E2E-06 | 加Key→加密→测试→使用→统计→删除→失效 | PASS | smoke_byok |  |
| E2E-07 | 上传→解析→切片→Embedding→存储→检索→来源 | PASS | smoke_knowledge | R-EXT-09：无 embedding 上游；本地哈希仅演示兜底 |
| E2E-08 | 图片分析 + 语音 ASR/TTS | PASS | smoke_media | ASR/TTS 无供应商(1806/1807)，图片分析可 PASS |
| E2E-09 | 免费额度→扣减→达限→停平台→引导BYOK→续用 | PASS | smoke_quota / smoke_byok | 付费引导受 1706 |
| E2E-10 | 管理员→总览→管用户→配模型→调额度→任务→审计 | PASS | smoke_admin |  |
| E2E-11 | 三种删除粒度（记忆/聊天/注销）级联 | PASS | smoke_memory / smoke_billing |  |
| E2E-12 | 多设备同步与断线恢复 | PASS | e2e_gap §B |  |
| E2E-13 | 幂等与重试（不重复数据/不重复扣费） | PASS | smoke_chat §9 幂等 |  |

## 2. 原始脚本结果（逐脚本 PASS/FAIL）

| 脚本 | rc | PASS | FAIL | 判定 | 日志 |
| --- | --- | --- | --- | --- | --- |
| smoke_quota | 0 | 22 | 0 | PASS | /tmp/e2e_smoke_quota.log |
| smoke_auth | 0 | 48 | 0 | PASS | /tmp/e2e_smoke_auth.log |
| smoke_agent | 0 | 118 | 0 | PASS | /tmp/e2e_smoke_agent.log |
| smoke_chat | 0 | 77 | 0 | PASS | /tmp/e2e_smoke_chat.log |
| smoke_memory | 0 | 107 | 0 | PASS | /tmp/e2e_smoke_memory.log |
| smoke_byok | 0 | 48 | 0 | PASS | /tmp/e2e_smoke_byok.log |
| smoke_knowledge | 0 | 86 | 0 | PASS | /tmp/e2e_smoke_knowledge.log |
| smoke_media | 0 | 91 | 0 | PASS | /tmp/e2e_smoke_media.log |
| smoke_admin | 0 | 319 | 0 | PASS | /tmp/e2e_smoke_admin.log |
| smoke_billing | 0 | 117 | 0 | PASS | /tmp/e2e_smoke_billing.log |
| e2e_gap | 0 | 25 | 0 | PASS | /tmp/e2e_e2e_gap.log |

## 3. 口径与限制

- **总断言数：PASS=1058 / FAIL=0**（11 个脚本合计：22+48+118+77+107+48+86+91+319+117+25）。PASS 判定＝该脚本 `rc=0` 且输出末行 `FAIL=0`。
- **外部依赖受限（LIMITED，非真实全功能）**——这些项脚本按「链路正确到边界 + 诚实失败码」验收，**不声称功能已完成**：
  - **E2E-07 检索**：本环境无真实 embedding 上游（R-EXT-09，`/v1/embeddings` 404/500）。当前通过并行批次的 `LocalHashingEmbedder`（`embedding.local-fallback`，**字面 1536 维哈希，非语义向量**）兜底；**语义召回质量未验证**，生产必须接真实 embedding 后复验。
  - **E2E-08 语音 ASR/TTS**：无供应商，接口按契约返回 `1807/1806` 诚实失败；**语音功能实际不可用**，图片分析（analyze）可真实 PASS。
  - **E2E-09 付费**：支付未接真实商户（R-OPS-03），付费变更按契约返回 `1706`，不伪造成功。
- **安全语义（E2E-12）**：access token 为无状态 JWT（`jwt.user.access-ttl=900s`），过滤器只验签+过期、不查会话状态；吊销会话在 **refresh 时生效**（旧 access token 在 ≤15 分钟内仍可用，属已知设计权衡，见 `docs/TODO.md`）。E2E-12 断言的是「被吊销会话的 refresh 失效」。
- **未覆盖**：iOS（需 macOS）、真实支付商户参数与退款、跨区/异地备份、多实例 HA。
- 逐条日志见 `/tmp/e2e_<脚本名>.log`；本文件由 `bash database/scripts/e2e/run_e2e.sh` 覆盖生成。
