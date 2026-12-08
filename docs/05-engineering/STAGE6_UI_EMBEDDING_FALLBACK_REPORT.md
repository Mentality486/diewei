# 阶段 6 收尾：无 embedding 上游的本地兜底 + 后台 UI/UX 优化

> 触发：用户 m25806「http://127.0.0.1:3425/v1 本机网关 或者有没有免费的模型先用。优化前端ui\ux」
> 日期：2026-12-08　决策：D-165（向量兜底）、D-166（UI/UX 统一）

## 1. 结论先说

1. **本机没有任何可用的 embedding 上游。** 网关只挂对话模型，`/v1/embeddings` 对所有模型都报错；本机无离线向量运行时、无外网。→ 用「本地哈希向量」兜底，链路能跑通但**不是语义检索**。
2. **免费模型先用**：演示库默认聊天模型已切到 `workbuddy/hy4flash-free`（东侧网关的免费档），仅改演示库，不进迁移。
3. **后台 UI/UX 已统一**：全局样式 + 可折叠布局 + 面包屑 + 用户下拉 + 登录双栏；`pnpm build` 0 错，7 张截图。

## 2. 网关实测（2026-12-08）

| 模型 id | `/v1/embeddings` 结果 |
| --- | --- |
| `group/never-stuck` | 400 `api.z.ai: Invalid API parameter` + workbuddy 500 `11351:embedding model ... not found` |
| `zai/glm-5.4` | 400 |
| `zai/glm-5.3-flash` | 400 |
| `workbuddy/hy4flash-free`（free:true） | 500 `11351:embedding model [hy4flash-free] not found` |
| `workbuddy/deepseek-v4.1-flash` | 500 |

本机端口 11434/8000/1234/5000 全不可用；python 无 torch/transformers/sentence_transformers/fastembed/onnxruntime；docker 无任何向量服务镜像。

## 3. 本地哈希向量兜底（D-165）

- **实现**：`diewei-server/diewei-application/src/main/java/com/diewei/application/memory/LocalHashingEmbedder.java`
  - CJK：单字权重 1.0 + 相邻二元组 1.6；拉丁/数字：整词 1.2（小写）。
  - 特征 → 双哈希 `index = floorMod(h ^ (h>>>16), 1536)`、`sign = ((h>>>8)&1)==0 ? 1 : -1`、`+= sqrt(weight)`；L2 归一化；空文本返回全零。
  - `MODEL_CODE = "local-hashing-1536"`（写入 `embedding_model`，可与真实模型区分、可重算）。
- **接入**：`MemoryVectorizer` 注入 `@Value("${diewei.embedding.local-fallback:false}")`，在「路由解析失败 / 上游异常 / 空结果 / 维度不符」四处降级到 `fallbackEmbedded()`；`BizException` 分支仍原样抛。
- **配置**：`application.yml` 的 `diewei.embedding.local-fallback`（env `DIEWEI_EMBEDDING_LOCAL_FALLBACK`），默认 false；演示 `docker/.env` 置 true。
- **单测**：`LocalHashingEmbedderTest` 5 用例（1536 维 + 归一化、确定性、空文本全零、字面相近 > 不相关、英文大小写不敏感）。全仓后端单测 192 全绿。
- **端到端**：`bash database/scripts/smoke_knowledge.sh` → **PASS=87 FAIL=0**（`embedding 表已有向量行=True`、`检索 200`、`code=0`、`召回非空=True`）。jar `96498840`。
- **边界（必须记住）**：这是字面哈希，**「电脑」与「计算机」不相似**。只用于让向量写入 / pgvector 召回 / 融合排序链路在无上游环境下可运行；生产必须接真实 embedding。

## 4. 冒烟双模改造

`smoke_knowledge.sh` §14/§15、`smoke_memory.sh` §16：
- `DIEWEI_EMBEDDING_LOCAL_FALLBACK=true` → 断言 200 / `code=0` / 召回非空 / 向量行 > 0；
- 否则 → 断言 1509 / 502。

避免「开兜底时断言 1509」或「关兜底时断言 200」的错配（本项目已多次踩「假断言」）。

## 5. 后台 UI/UX（D-166）

| 改动 | 文件 |
| --- | --- |
| 全局设计令牌与基础样式 | `diewei-admin-web/src/styles/global.css`（新增，`main.ts` 引入） |
| 布局壳：可折叠分组菜单（localStorage 记忆、<1100px 自动折叠）、面包屑、用户下拉、内容最大宽 1440、路由淡入 | `src/layouts/AdminLayout.vue`（重写） |
| 登录页双栏（品牌面板 + 表单，<760px 单列） | `src/views/LoginView.vue` |
| 支付订单表 10 列列宽收敛 + 溢出 tooltip | `src/views/payments/PaymentOrdersView.vue` |

- 未新增依赖（`@element-plus/icons-vue` 未安装，不为此加包），用几何标记与排版层级表达。
- `pnpm build`（`vue-tsc --noEmit && vite build`）**0 TS 错误**。
- 截图（headless Edge + CDP，1440×900）：`docs/05-engineering/assets/admin/01-login.png`、`02-dashboard.png`、`03-users.png`、`04-payments.png`、`05-system-config.png`、`06-subscriptions.png`、`07-audit.png`。

## 6. 免费模型切换

演示库：`UPDATE model_definition SET is_default=(code='hy4flash-free') WHERE model_type='CHAT'`（单条会撞 `ux_model_definition_default`，需先全清再设）。改后 `hy4flash-free` 为唯一默认对话模型；生产默认仍应为高质量模型，后台 `/models` 可切换。

## 7. 遗留

- **R-EXT-09 未关闭**：需要真实 embedding 上游（本地 bge/nomic 权重 + 运行时，或采购 API）。
- `model_definition` id=5 `text-embedding-3-small` 仍标 ENABLED 但上游 404 → 建议停用或改指真实上游。
- ~~34 个后台页仅 7 页视觉走查~~ → 已补：27 页逐页走查完成，详见 §8（R-UX-01 已缓解，窄屏回归仍缺）。
- **R-OPS-03**：支付仅 mock，真实商户参数待用户提供。

## 8. 后台 27 页视觉走查（2026-12-08）

**方法**：`walk_admin.py` 用 Chrome DevTools Protocol 连 headless Edge，注入管理员 token 后逐路由 `Page.navigate` → `Page.captureScreenshot`（1416×774），同时收集 `Runtime.exceptionThrown`、`Log.entryAdded`、`Network.responseReceived` 中 HTTP≥400。两轮全量走查，27 页 `console_error=0 / js_exception=0 / http≥400=0`。截图落 `docs/05-engineering/assets/admin/walkthrough/`。

**覆盖清单（27）**：01 系统运行状态 / 02 用户详情 / 03 注销申请 / 04 模型供应商 / 05 模型列表 / 06 失败记录 / 07 用量统计 / 08 模型详情 / 09 模型测试 / 10 额度账户 / 11 额度流水 / 12 计费与赠送规则 / 13 额度异常 / 14 订阅列表 / 15 到期订阅 / 16 内容文档 / 17 内容存储 / 18 清理任务 / 19 异步任务 / 20 清理任务(同视图) / 21 任务详情 / 22 配置变更历史 / 23 安全策略 / 24 管理员账户 / 25 角色权限目录 / 26 审计详情 / 27 我的账号。

**修掉的 12 类真实缺陷**（`patch_ux.py` 24 处替换，`pnpm build` 0 TS 错误）：

| # | 页面 | 现象 | 修法 |
| --- | --- | --- | --- |
| 1 | 01 系统运行状态 | 「后端探测于」直接渲染 ISO（`2026-12-08T18:06:22.123456Z`，含纳秒） | 改 `formatDateTime()` |
| 2 | 03 注销申请 | 「失败原因」整段 Java 堆栈撑爆行高 | `stripException()` 剥类名前缀 + `show-overflow-tooltip` |
| 3 | 06 失败记录 | 错误码、请求 ID 全空白列 | `orDash()` 显示「—」（根因：DB `error_code` 为 NULL，见 R-UX-02） |
| 4 | 04 模型供应商 | 表头英文 `code` | 改「标识」 |
| 5 | 05 模型列表 | 看不出哪个是默认模型 | 新增「默认」列（`isDefault` → tag） |
| 6 | 12 计费规则 | 单价输入框被压窄看不清 6 位小数 | 列宽 140→160、input `width:140px` |
| 7 | 12 计费规则 | 长期有效规则显示 `from ~ —` | `effectiveTo` 空显示「至今」 |
| 8 | 16 内容文档 | 错误摘要带 `com.xxx.Exception:` 前缀 | `stripException` + tooltip |
| 9 | 19 异步任务 | 类型列 `MEMORY_EXTRACT` 折行；日期筛选 placeholder 是 `from/to` | 列宽 150→175；placeholder「开始日期/结束日期」 |
| 10 | 21 任务详情 | 错误摘要同上 | `stripException` |
| 11 | 22 配置变更历史 | 操作人显示裸数字 id | 「管理员 #id」 |
| 12 | 24/27 双重验证 | 一处叫「TOTP」一处叫「双重验证」 | 统一「双重验证（TOTP）」 |
| 13 | 14 订阅列表 | 无用户归属 | 新增「用户 ID」列 |

（另：`utils/format.ts` 新增通用 `stripException` / `orDash` 两个纯函数。）

**遗留（已登记 RISK）**：R-UX-01 窄屏回归、R-UX-02 后端补写 `error_code`、R-UX-03 前端按需引入、R-UX-04 交互点击回归。
