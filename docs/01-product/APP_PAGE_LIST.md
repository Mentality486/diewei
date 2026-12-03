# DIEWEI App 页面清单

| 项 | 内容 |
| --- | --- |
| 文档编号 | DW-APP-001 |
| 版本 | v1.0 |
| 状态 | 阶段 1 交付物 · 待用户审核 |
| 技术栈 | Flutter + Dart（Android + iOS） |
| 上游 | [PRD.md](PRD.md) §3、[USER_FLOWS.md](USER_FLOWS.md) |

---

## 0. 全局约定

### 0.1 分层与目录（页面不得承载业务逻辑）

```
lib/
├── main.dart
├── app/            # 应用入口、路由表、主题、本地化
├── core/           # 网络(Dio 拦截器)、SSE 客户端、存储、错误、日志、权限
├── domain/         # 实体、值对象、用例接口（纯 Dart，可单测）
├── data/           # DTO、Repository 实现、本地缓存(drift/sqflite)
└── features/
    └── <feature>/
        ├── presentation/   # page / widget / controller(状态)
        ├── application/    # 用例编排、状态机
        └── data/           # 该 feature 的远端/本地数据源
```

规则：`presentation` 只能调用 `application`，禁止直接 `Dio`；`domain` 不依赖 Flutter。

### 0.2 每个页面的必备状态

所有页面必须实现 6 态，不得只做静态 UI（PRD 3.2）：

| 状态 | 规范 |
| --- | --- |
| Loading | 骨架屏或进度条；列表用骨架，详情用 spinner |
| Empty | 图文 + 明确主行动按钮（如"创建你的 Agent"） |
| Error | 可读原因 + 重试 + 错误码（折叠显示，便于客服定位） |
| Success | 正常内容 |
| Disabled | 按钮禁用 + 说明（如额度不足时"发送"禁用并提示原因） |
| Unauthorized | 401/403 引导重新登录，或"无权限"说明 |

### 0.3 通用交互

- 下拉刷新、上拉加载（游标分页）、离线缓存读。
- 全局 Toast/Snackbar 只用于短反馈；破坏性操作必须二次确认。
- 录音、拍照、通知、存储需运行时权限申请，拒绝后有降级路径。
- 深色模式、字号缩放跟随系统。

---

## 1. 页面总表

| 编号 | 页面 | 路由 | 分组 | 优先级 |
| --- | --- | --- | --- | --- |
| P-01 | 启动页 | `/splash` | 认证 | P0 |
| P-02 | 欢迎页 | `/welcome` | 认证 | P0 |
| P-03 | 注册页 | `/auth/register` | 认证 | P0 |
| P-04 | 登录页 | `/auth/login` | 认证 | P0 |
| P-05 | 找回密码 | `/auth/forgot` | 认证 | P0 |
| P-06 | 用户协议 | `/legal/terms` | 认证 | P0 |
| P-07 | 隐私政策 | `/legal/privacy` | 认证 | P0 |
| P-08 | 邮箱验证 | `/auth/verify-email` | 认证 | P1 |
| P-10 | Agent 首页 | `/home` | 首页 | P0 |
| P-11 | 最近会话列表 | `/conversations` | 首页 | P0 |
| P-20 | 创建方式选择 | `/agent/create` | 创建 | P0 |
| P-21 | 引导式创建 | `/agent/create/guided` | 创建 | P0 |
| P-22 | Prompt 创建 | `/agent/create/prompt` | 创建 | P0 |
| P-23 | 模板选择 | `/agent/create/template` | 创建 | P0 |
| P-24 | 人格编辑器 | `/agent/:id/persona/edit` | 创建 | P0 |
| P-25 | Agent 预览 | `/agent/:id/preview` | 创建 | P0 |
| P-26 | 创建完成 | `/agent/create/done` | 创建 | P0 |
| P-30 | 聊天页 | `/agent/:id/chat/:conversationId` | 聊天 | P0 |
| P-31 | 会话列表（抽屉/独立页） | `/chat/conversations` | 聊天 | P0 |
| P-32 | 消息长按菜单（组件） | — | 聊天 | P0 |
| P-33 | 语音录制浮层（组件） | — | 聊天 | P0 |
| P-34 | 图片选择/预览（组件） | — | 聊天 | P0 |
| P-35 | 会话详情/重命名（组件） | — | 聊天 | P0 |
| P-40 | 记忆概览 | `/memory` | 记忆 | P0 |
| P-41 | 记忆分类列表 | `/memory/:category` | 记忆 | P0 |
| P-42 | 待确认记忆 | `/memory/pending` | 记忆 | P0 |
| P-43 | 记忆详情 | `/memory/item/:memoryId` | 记忆 | P0 |
| P-44 | 记忆编辑 | `/memory/item/:memoryId/edit` | 记忆 | P0 |
| P-45 | 记忆冲突裁决 | `/memory/conflict/:conflictId` | 记忆 | P0 |
| P-50 | 成长档案 | `/growth` | 成长 | P0 |
| P-51 | 人格版本历史 | `/growth/persona-versions` | 成长 | P0 |
| P-52 | 人格版本对比/回滚 | `/growth/persona-versions/:version` | 成长 | P0 |
| P-53 | 成长记录详情 | `/growth/records/:recordId` | 成长 | P0 |
| P-60 | 知识库列表 | `/knowledge` | 知识库 | P0 |
| P-61 | 知识空间详情 | `/knowledge/space/:spaceId` | 知识库 | P0 |
| P-62 | 文件上传 | `/knowledge/space/:spaceId/upload` | 知识库 | P0 |
| P-63 | 文档详情/解析状态 | `/knowledge/doc/:docId` | 知识库 | P0 |
| P-70 | 模型列表 | `/models` | 模型 | P0 |
| P-71 | 模型详情/能力 | `/models/:modelId` | 模型 | P0 |
| P-72 | 模型切换 | `/models/switch` | 模型 | P0 |
| P-73 | API Key 列表 | `/keys` | 模型 | P0 |
| P-74 | API Key 添加 | `/keys/add` | 模型 | P0 |
| P-75 | API Key 测试结果 | `/keys/:keyId/test` | 模型 | P0 |
| P-80 | 使用中心 | `/usage` | 使用 | P0 |
| P-81 | 额度流水 | `/usage/transactions` | 使用 | P0 |
| P-82 | 订阅状态/升级 | `/usage/subscription` | 使用 | P0 |
| P-90 | 个人中心 | `/me` | 个人 | P0 |
| P-91 | 用户资料 | `/me/profile` | 个人 | P0 |
| P-92 | App 设置 | `/me/settings` | 个人 | P0 |
| P-93 | 语音设置 | `/me/settings/voice` | 个人 | P0 |
| P-94 | 消息通知设置 | `/me/settings/notification` | 个人 | P1 |
| P-95 | 隐私设置 | `/me/settings/privacy` | 个人 | P0 |
| P-96 | 设备管理 | `/me/devices` | 个人 | P0 |
| P-97 | 数据导出 | `/me/export` | 个人 | P1 |
| P-98 | 账号注销 | `/me/delete-account` | 个人 | P0 |

总计 P0 32 个整页 + 4 个组件级页面；P1 4 个。

---

## 2. 认证模块

### P-01 启动页 `/splash`
- 内容：品牌标识、口号"让智能，持续进化。"、加载指示。
- 逻辑：读取安全存储 → 有 refresh token 则静默刷新 → 成功进 `/home`；失败进 `/welcome`。超时 3s 不阻塞。
- 状态：Loading（唯一态）、Error（折叠"网络异常，点击重试"）。

### P-02 欢迎页 `/welcome`
- 内容：三张价值卡（独立人格 / 长期记忆 / 越用越懂你）、"注册"主按钮、"已有账号登录"次按钮、协议勾选区。
- 约束：未勾选协议时主按钮 Disabled 并给出说明。

### P-03 注册页 `/auth/register`
- 字段：邮箱、密码、确认密码、同意协议多选。
- 校验：邮箱格式、密码 ≥10 位含字母数字、两次一致、协议必选。
- 状态：Loading（禁用重复提交）、Error（字段级）、Success（跳 P-08 或 P-20）。
- 幂等：提交带 `Idempotency-Key`。

### P-04 登录页 `/auth/login`
- 字段：邮箱、密码、"记住我"（影响 refresh 存储策略）、忘记密码入口。
- 错误：账号或密码错误（不区分，防枚举）、锁定 15 分钟提示、未验证邮箱提示。

### P-05 找回密码 `/auth/forgot`
- 两步：输入邮箱 → 输入验证码 + 新密码。
- 成功：提示"已重置，请用新密码登录"，并说明其他设备已登出。

### P-06 / P-07 协议与隐私
- 静态长文本，支持锚点跳转、版本号与生效日期展示。

### P-08 邮箱验证 `/auth/verify-email`
- 输入 6 位验证码、倒计时重发（60s）、"稍后验证"。
- 未验证影响：平台模型调用被拦截，页内明确说明影响范围（不影响创建 Agent、不影响 BYOK）。

---

## 3. 首页

### P-10 Agent 首页 `/home`
- 结构：
  - 顶部：Agent 头像、名称、一句状态语（如"已记住关于你的 37 件事"）。
  - 主行动：大按钮"开始聊天"（进入最近会话或新建）。
  - 快捷入口：记忆中心（带待确认角标）、知识库、成长档案、使用中心。
  - 最近会话：3 条，见更多跳 P-11。
  - 额度摘要：本月剩余额度条 + "查看详情"。
- 状态：Empty（未创建 Agent → 引导 P-20）、Error、Loading 骨架、Disabled（Agent 归档态时提示恢复）。

### P-11 最近会话列表 `/conversations`
- 游标分页、按最近活跃排序、滑动删除（二次确认）、长按重命名。

---

## 4. Agent 创建

### P-20 创建方式选择 `/agent/create`
- 三张卡：引导式（推荐）、Prompt、模板。卡内有示例说明"适合谁"。
- 若已有活跃 Agent：顶部提示当前限制，提供"归档现有 Agent"跳转。

### P-21 引导式创建 `/agent/create/guided`
- 分 5 步（可回退、每步可跳过，最终可编辑）：
  1. 基本：名称、性别设定、年龄设定。
  2. 外貌与背景：外貌描述、背景故事。
  3. 性格与兴趣：性格关键词、兴趣爱好。
  4. 表达与规则：表达风格、行为规则（条目式）。
  5. 欢迎语：欢迎语内容。
- 每步校验：必填（名称、性格、表达风格）、长度上限、敏感词。
- 进度条 + 草稿本地保存（防退出丢失）。

### P-22 Prompt 创建 `/agent/create/prompt`
- 大文本域（≤2000 字）+ 示例模板 chips + "帮我结构化"按钮。
- 结构化结果进入 P-24 编辑；失败时给出可读原因并允许手动填写。

### P-23 模板选择 `/agent/create/template`
- 分类标签 + 卡片列表（名称、一句简介、标签）。
- 选中 → 预填 → P-24。

### P-24 人格编辑器 `/agent/:id/persona/edit`
- 表单化全部 10 个字段，每个字段有说明与字数计数。
- 行为规则为可增删条目列表（非自由大文本）。
- 底部："预览"（P-25）、"保存草稿"。

### P-25 Agent 预览 `/agent/:id/preview`
- 展示：头像占位、名称、自我介绍（动态生成）、欢迎语、人格摘要卡。
- 动作：返回修改 / 确认创建（提交，幂等）/ 放弃。
- 额度不足：降级为模板文案并提示，不阻断。

### P-26 创建完成 `/agent/create/done`
- 成功态：欢庆动效（轻量）+ "去打个招呼"主按钮 + "先看看记忆中心"次按钮。

---

## 5. 聊天

### P-30 聊天页 `/agent/:id/chat/:conversationId`
- 区域：顶部栏（Agent 名、模型标识、更多菜单）、消息列表、输入区。
- 消息列表：
  - 用户气泡 / Agent 气泡，支持 Markdown 渲染、代码块复制。
  - 流式逐字渲染、光标动画。
  - 时间分隔、状态标记（排队/生成中/失败/已取消）。
  - 长按菜单（P-32）：复制、重新生成、删除、朗读。
  - 上拉加载历史（游标）。
- 输入区：
  - 文本输入（自适应高度，≤4000 字）、图片按钮、语音按钮、发送/停止按钮互斥切换。
  - 额度不足：发送按钮 Disabled + 内联提示"平台额度已用完，绑定自己的 Key 可继续"。
  - 模型不支持当前附件类型：发送前提示换模型。
- 断线：顶部提示条 + 自动重连（指数退避，最多 5 次），重连按 `since_seq` 补齐。
- 语音回复：Agent 气泡下方播放条（进度、倍速、重试生成）。

### P-31 会话列表 `/chat/conversations`
- 新建会话、搜索（按标题/内容摘要，服务端检索）、滑动删除。

### P-32 消息长按菜单（组件）
- 动作按消息状态与角色动态显隐（如失败消息显示"重试"，生成中显示"停止"）。

### P-33 语音录制浮层（组件）
- 按住说话，显示时长、波形、上滑取消；到达上限（默认 120s）自动停止。
- 权限被拒：引导去系统设置或改用文字。

### P-34 图片选择/预览（组件）
- 多选（≤9 张）、压缩策略、裁剪、逐张上传进度、失败单张重试。

### P-35 会话重命名/详情（组件）
- 重命名、查看创建时间、消息数、清空会话（二次确认）。

---

## 6. 记忆中心

### P-40 记忆概览 `/memory`
- 卡片：总记忆数、待确认数、冲突数、本週新增。
- 分类入口：用户资料 / 偏好 / 重要事实 / 关键事件 / 关系记忆 / 对话摘要 / 成长状态。
- 顶部说明文案（一句话解释"记忆是什么、你能控制什么"）。

### P-41 记忆分类列表 `/memory/:category`
- 列表项：内容摘要、置信度（人话表达：很可能/较可能/待确认）、来源时间、状态标签（已确认/待确认/冲突/已锁定/已过期）。
- 筛选：状态、时间范围；排序：最近更新/置信度。
- 批量：多选删除。

### P-42 待确认记忆 `/memory/pending`
- 卡片式逐条确认：确认 / 编辑后确认 / 忽略。
- 顶部说明"确认后 Agent 才会记住"。

### P-43 记忆详情 `/memory/item/:memoryId`
- 内容、类别、置信度、状态、来源消息引用（"你说过：……"，可跳转到会话定位）、创建/更新时间、过期时间、版本历史入口。
- 动作：编辑、锁定/解锁、删除。

### P-44 记忆编辑 `/memory/item/:memoryId/edit`
- 可编辑内容与类别；保存产生新版本；锁定态提示"锁定后不会被自动更新"。

### P-45 冲突裁决 `/memory/conflict/:conflictId`
- 并列展示冲突双方（各自的来源、时间、置信度），提供：选 A / 选 B / 都保留（分别适用于不同场景）/ 都删除。
- 裁决结果写入 `memory_conflict` 与 `memory_version`。

---

## 7. 成长中心

### P-50 成长档案 `/growth`
- 叙事型展示（非等级/经验条，见冲突 C6）：
  - Agent 初始人格摘要。
  - 人格演变时间线（版本节点 + 一句话差异）。
  - 已掌握的用户偏好（按主题聚合）。
  - 重要关系事件时间线。
  - 成长摘要（阶段性总结，可由模型生成并落库）。
- Pro 权益：更详细的历史检索与成长摘要（未订阅时展示能力与升级入口，不显示空壳）。

### P-51 人格版本历史 `/growth/persona-versions`
- 版本列表：版本号、时间、变更来源（用户/模板/AI 建议）、变更摘要。

### P-52 人格版本对比 `/growth/persona-versions/:version`
- 字段级 diff（新增/修改/删除），支持"回滚到此版本"（生成新版本，不销毁历史）。

### P-53 成长记录详情 `/growth/records/:recordId`
- 单条成长事件：发生了什么、影响哪些记忆/人格字段、来源消息。

---

## 8. 知识库

### P-60 知识库列表 `/knowledge`
- 两个空间卡片：我的知识库（个人）、Agent 专属知识库。展示文档数、占用空间/配额、隔离说明。
- 状态：Empty（引导上传）、Error、Loading。

### P-61 知识空间详情 `/knowledge/space/:spaceId`
- 文档列表：文件名、类型、大小、状态（解析中/可检索/失败）、上传时间、chunk 数。
- 操作：上传、删除（二次确认，提示"删除后 Agent 将无法引用"）、失败重试。

### P-62 文件上传 `/knowledge/space/:spaceId/upload`
- 选择文件/拖拽（App 为文件选择器）、多选、逐项进度、格式与大小前置校验、配额提示。
- 上传后立即返回列表并显示 `PENDING`，不等解析完成。

### P-63 文档详情 `/knowledge/doc/:docId`
- 元信息、解析状态与错误原因、切片数量、可查看"片段预览"（仅自己可见）、删除、重试。
- 若被回答引用过：显示"被引用次数"（不含引用内容外泄）。

---

## 9. 模型中心

### P-70 模型列表 `/models`
- 分组：平台模型 / 我的 BYOK 模型。
- 每项：名称、Provider、能力徽标（文本/图片/音频/流式/工具/Embedding）、上下文窗口、当前是否在用。

### P-71 模型详情 `/models/:modelId`
- 能力明细、上下文窗口、价格展示（若平台配置）、可用性状态、"设为当前模型"。
- 明确说明"切换模型不影响人格与记忆"。

### P-72 模型切换 `/models/switch`
- 列表单选 + 影响说明（"下一条消息起生效，历史上下文会重建"）+ 确认。
- 若模型能力不满足当前 Agent 使用中的附件类型：提示但允许（运行时再校验）。

### P-73 API Key 列表 `/keys`
- 每项：Provider、别名、脱敏 Key（`sk-****abcd`）、状态（有效/无效/未测试）、使用次数、最后使用时间。
- 操作：测试、设为可用、删除。

### P-74 API Key 添加 `/keys/add`
- 字段：Provider 选择 或 自定义（Base URL + Model ID + 可选组织）、显示名、Key。
- 保存后立即脱敏；提示"保存后不可查看完整 Key"。

### P-75 API Key 测试结果 `/keys/:keyId/test`
- 结果：成功（延迟、返回模型名）/ 失败（分类：Key 无效、额度不足、网络不可达、模型不存在、不支持流式）。
- 失败给出针对性建议文案。

---

## 10. 使用中心

### P-80 使用中心 `/usage`
- 区块：本月额度（进度环 + 剩余/总量）、模型 Token 用量（按模型拆分）、调用次数、记忆处理量、知识库存储、当前模型、Key 状态、订阅状态。
- 口径说明：数据截至时间、"平台额度"与"BYOK 消耗"分开呈现。
- 状态：Empty（无使用数据 → 展示引导）、Disabled（额度耗尽 → 突出 BYOK 引导）。

### P-81 额度流水 `/usage/transactions`
- 不可变流水列表：时间、类型（赠送/扣减/调整/退款）、数量、余额、关联（模型/会话/后台调整原因）。
- 游标分页 + 类型筛选。

### P-82 订阅状态 `/usage/subscription`
- 当前套餐、权益清单、到期时间、续费入口。
- 未订阅：Pro 权益对比表 + "了解 Pro"（V1 不做真实支付，需明确标注"即将开放"，不得假装可支付）。

---

## 11. 个人中心

### P-90 个人中心 `/me`
- 头像、昵称、邮箱（脱敏）、订阅标识、各设置入口、版本号、退出登录。

### P-91 用户资料 `/me/profile`
- 昵称、头像（裁剪上传）、时区（影响"今天"语义）、语言。

### P-92 App 设置 `/me/settings`
- 深色模式、字号、默认起始页、清除缓存（仅本地缓存，说明不影响云端数据）。

### P-93 语音设置 `/me/settings/voice`
- 自动播放语音回复、音色选择（若平台支持）、语速、仅 Wi-Fi 生成语音。

### P-94 通知设置 `/me/settings/notification`
- 前台通知开关；真机推送项标注"V1.1 开放"（见冲突 C3，不得显示可用但实际无效）。

### P-95 隐私设置 `/me/settings/privacy`
- 记忆自动提取开关、待确认提醒、数据导出入口、注销入口、隐私政策链接。
- 关闭自动提取的影响说明（已有记忆保留，新记忆不再产生）。

### P-96 设备管理 `/me/devices`
- 列表：设备名、平台、最近活跃、当前设备标记。
- 操作：踢下线（二次确认）、全部登出。

### P-97 数据导出 `/me/export`
- 发起导出（异步）、状态列表（处理中/可下载/已过期）、下载（签名链接，有效期说明）。

### P-98 账号注销 `/me/delete-account`
- 强确认：输入邮箱确认 + 勾选"我知道这会删除全部数据"。
- 冷静期说明（7 天）+ 期间可撤销入口 + 到期后不可恢复说明。
- 状态：提交中 / 冷静期（可撤销）/ 执行中 / 已完成。

---

## 12. 页面-接口映射（供阶段 4 对齐）

| 页面 | 主要接口（初步，最终以 API 文档为准） |
| --- | --- |
| P-03/P-04/P-05 | `POST /auth/register`、`/auth/login`、`/auth/refresh`、`/auth/password/reset` |
| P-10 | `GET /agents/current`、`GET /conversations?limit=3`、`GET /usage/summary`、`GET /memory/stats` |
| P-20~P-26 | `POST /agents/drafts`、`POST /agents/drafts/{id}/structure`、`POST /agents`、`GET /agent-templates` |
| P-30 | `POST /conversations/{id}/messages`、`GET /messages/stream`、`POST /messages/{id}/cancel`、`POST /messages/{id}/regenerate`、`GET /conversations/{id}/messages` |
| P-40~P-45 | `GET /memories`、`GET /memories/{id}`、`PATCH /memories/{id}`、`POST /memories/{id}/confirm`、`POST /memories/{id}/lock`、`DELETE /memories/{id}`、`GET /memories/conflicts`、`POST /memories/conflicts/{id}/resolve` |
| P-50~P-53 | `GET /agents/{id}/growth`、`GET /agents/{id}/persona-versions`、`POST /agents/{id}/persona-versions/{v}/rollback` |
| P-60~P-63 | `GET /knowledge/spaces`、`POST /knowledge/documents`、`GET /knowledge/documents/{id}`、`DELETE /knowledge/documents/{id}` |
| P-70~P-75 | `GET /models`、`PUT /agents/{id}/model-config`、`GET/POST/DELETE /user-api-keys`、`POST /user-api-keys/{id}/test` |
| P-80~P-82 | `GET /usage/summary`、`GET /usage/transactions`、`GET /subscription` |
| P-90~P-98 | `GET/PATCH /me`、`GET /me/devices`、`DELETE /me/devices/{id}`、`POST /me/export`、`POST /me/delete-request` |

---

## 13. 页面实现的 Definition of Done

一个页面在阶段 6 视为"完成"，必须同时满足：

1. 6 态齐备且可在开发构建中手动触发验证。
2. 真实接口联调（禁止假数据；空数据用真实空响应）。
3. 错误码映射到可读文案，且带 requestId 折叠显示。
4. 破坏性操作二次确认；关键按钮有幂等保护（防连点）。
5. 无权限/未登录路径正确跳转。
6. Widget 测试至少覆盖：渲染、空态、错误态、主行动回调。
7. 深色模式与字号缩放不破版。
