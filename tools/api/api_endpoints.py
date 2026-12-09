"""阶段 4 接口单一事实源（30 类接口）。

字段含义见 `gen_openapi.py`：
    cat      —— 30 类接口的序号（1~30），与 m00002 第七章一致
    method   —— HTTP 方法
    path     —— 以 /api/v1 开头的完整路径（OpenAPI 里原样使用）
    summary  —— 一句话功能
    desc     —— 详细说明（写进 OpenAPI description，也用于 API_SPEC 的「功能」列）
    auth     —— NONE / USER / ADMIN
    perm     —— 权限码（USER 侧为资源归属校验，ADMIN 侧为 RBAC 权限码）
    body     —— 请求体 schema 名（None 表示无请求体）
    resp     —— 成功响应 data 的 schema 名（None 表示 data 为 null）
    status   —— 成功 HTTP 状态（默认 200）
    errors   —— 可能返回的业务码（'0' 不写）
    idem     —— 幂等要求说明（None 表示天然幂等或只读）
    page     —— CURSOR / OFFSET / None
    rate     —— 限流策略键（见 RATE_POLICIES）
    produces —— 默认 application/json；SSE 为 text/event-stream
"""

from api_schemas import F

RATE_POLICIES = {
    "auth.register": ("10 次/小时/IP", "注册接口，防批量注册"),
    "auth.verify": ("20 次/小时/IP", "验证码校验，防爆破（6 位数字）"),
    "auth.login": ("10 次/分钟/IP；同账号连续失败 5 次锁定 15 分钟", "FR-AUTH-12"),
    "auth.refresh": ("60 次/分钟/用户", "正常客户端每 15 分钟一次"),
    "auth.forgot": ("5 次/小时/IP", "找回密码，防邮件轰炸"),
    "auth.password": ("5 次/小时/用户", "改密需旧密码校验"),
    "user.read": ("600 次/分钟/用户", "通用读接口"),
    "user.write": ("120 次/分钟/用户", "通用写接口"),
    "chat.send": ("60 次/分钟/用户", "发消息"),
    "chat.stream": ("3 并发/用户；实例信号量 150", "超出返回 1310；实例上限见 R-DLV-02"),
    "media.upload": ("30 次/小时/用户", "预签名申请"),
    "knowledge.upload": ("30 次/小时/用户", "预签名申请"),
    "memory.search": ("60 次/分钟/用户", "语义检索"),
    "usage.read": ("60 次/分钟/用户", "用量统计"),
    "admin.read": ("300 次/分钟/管理员", "后台读接口"),
    "admin.write": ("60 次/分钟/管理员", "后台写接口"),
    "admin.login": ("5 次/分钟/IP；连续失败 5 次锁定 15 分钟", "后台登录"),
    "admin.quota_adjust": ("30 次/小时/管理员", "额度调整，防误操作刷量"),
    "admin.model_test": ("20 次/小时/管理员", "模型连通性测试会真实调用上游"),
}

# ---------------------------------------------------------------- 限流阈值（结构化）
#
# 上面 RATE_POLICIES 的展示串是「给人读的」，但限流器需要的是「能算的」数字：
# 阈值、窗口秒数、按什么维度计数。把阈值写进中文描述里再由人肉解释，
# 意味着改阈值要同时改文档、改代码、改测试三处，且没有任何东西能发现漏改。
#
# 所以这里补一份结构化定义，并在模块导入时就断言「结构化定义渲染出的文案
# 与 RATE_POLICIES 的展示串逐字相同」。这样：
#   * 改阈值只改这一处，展示串由渲染得出（gen_openapi 继续读 RATE_POLICIES）；
#   * 两者一旦漂移，import 即报错，而不是等某天线上限流数字与文档对不上。

# 窗口秒数 -> 中文单位（只登记项目实际用到的两种）
_WINDOW_UNIT = {60: "分钟", 3600: "小时"}

# 计数维度 -> 中文
_SCOPE_UNIT = {"IP": "IP", "USER": "用户", "ADMIN": "管理员"}


def _limit(kind, limit, window=None, scope="USER", note=None):
    """结构化限流定义。

    kind   —— BUCKET（令牌桶）或 CONCURRENCY（并发闸门）
    limit  —— 阈值（BUCKET 为窗口内允许次数，CONCURRENCY 为并发数）
    window —— 窗口秒数；CONCURRENCY 为 None
    scope  —— 计数维度：IP / USER / ADMIN
    note   —— 附加约束（如账号锁定规则），渲染时接在「；」之后
    """
    return {
        "kind": kind,
        "limit": limit,
        "window": window,
        "scope": scope,
        "note": note,
    }


RATE_LIMITS = {
    "auth.register": _limit("BUCKET", 10, 3600, "IP"),
    "auth.verify": _limit("BUCKET", 20, 3600, "IP"),
    "auth.login": _limit("BUCKET", 10, 60, "IP", note="同账号连续失败 5 次锁定 15 分钟"),
    "auth.refresh": _limit("BUCKET", 60, 60, "USER"),
    "auth.forgot": _limit("BUCKET", 5, 3600, "IP"),
    "auth.password": _limit("BUCKET", 5, 3600, "USER"),
    "user.read": _limit("BUCKET", 600, 60, "USER"),
    "user.write": _limit("BUCKET", 120, 60, "USER"),
    "chat.send": _limit("BUCKET", 60, 60, "USER"),
    "chat.stream": _limit("CONCURRENCY", 3, None, "USER", note="实例信号量 150"),
    "media.upload": _limit("BUCKET", 30, 3600, "USER"),
    "knowledge.upload": _limit("BUCKET", 30, 3600, "USER"),
    "memory.search": _limit("BUCKET", 60, 60, "USER"),
    "usage.read": _limit("BUCKET", 60, 60, "USER"),
    "admin.read": _limit("BUCKET", 300, 60, "ADMIN"),
    "admin.write": _limit("BUCKET", 60, 60, "ADMIN"),
    "admin.login": _limit("BUCKET", 5, 60, "IP", note="连续失败 5 次锁定 15 分钟"),
    "admin.quota_adjust": _limit("BUCKET", 30, 3600, "ADMIN"),
    "admin.model_test": _limit("BUCKET", 20, 3600, "ADMIN"),
}


def render_rate_limit(key):
    """把结构化限流定义渲染成 RATE_POLICIES 的展示串。"""
    d = RATE_LIMITS[key]
    scope = _SCOPE_UNIT[d["scope"]]
    if d["kind"] == "CONCURRENCY":
        s = "%d 并发/%s" % (d["limit"], scope)
    else:
        s = "%d 次/%s/%s" % (d["limit"], _WINDOW_UNIT[d["window"]], scope)
    if d["note"]:
        s += "；" + d["note"]
    return s


# 导入即自检：结构化定义与展示串必须逐字一致，且两边键集合相同。
assert set(RATE_LIMITS) == set(RATE_POLICIES), (
    "RATE_LIMITS 与 RATE_POLICIES 的键集合不一致："
    "缺 %s / 多 %s" % (set(RATE_POLICIES) - set(RATE_LIMITS), set(RATE_LIMITS) - set(RATE_POLICIES))
)
for _k in RATE_POLICIES:
    _rendered = render_rate_limit(_k)
    assert _rendered == RATE_POLICIES[_k][0], (
        "限流策略 %s 的展示串与结构化定义漂移：\n  展示串  = %r\n  渲染结果= %r"
        % (_k, RATE_POLICIES[_k][0], _rendered)
    )

E = lambda **kw: kw  # 仅作可读性占位


def _e(cat, method, path, summary, desc, auth, perm=None, body=None, resp=None,
       status=200, errors=(), idem=None, page=None, rate=None, path_params=(),
       query=(), produces="application/json", tags=(), page_items=None):
    """构造一条接口定义。

    page_items：列表类接口的元素 schema 名。给出时生成器会自动合成
    `CursorPageOf<X>` / `OffsetPageOf<X>` 强类型分页包装，`resp` 留空即可。
    """
    if page_items:
        resp = ("CursorPageOf%s" if page == "CURSOR" else "OffsetPageOf%s") % page_items

    # 分页参数统一由这里注入：原来 28 个分页接口没有一个声明 cursor/limit 或
    # page/size，客户端无从知道参数名与上限。集中注入保证全站同名同约束。
    q = list(query)
    if page == "CURSOR":
        have = {f.name for f in q}
        if "cursor" not in have:
            q.append(F("cursor", "string", "上一页返回的 nextCursor；首页不传",
                       req=False, max=128))
        if "limit" not in have:
            q.append(F("limit", "int32", "每页条数，默认 20，上限 100",
                       req=False, min=1, max=100))
    elif page == "OFFSET":
        have = {f.name for f in q}
        if "page" not in have:
            q.append(F("page", "int32", "页码，从 1 起，默认 1", req=False, min=1))
        if "size" not in have:
            q.append(F("size", "int32", "每页条数，默认 20，上限 100",
                       req=False, min=1, max=100))

    return dict(cat=cat, method=method, path=path, summary=summary, desc=desc,
                auth=auth, perm=perm, body=body, resp=resp, status=status,
                errors=list(errors), idem=idem, page=page, rate=rate,
                path_params=list(path_params), query=q,
                produces=produces, tags=list(tags), page_items=page_items)


ENDPOINTS = []


def add(*items):
    ENDPOINTS.extend(items)


P_ID = F("id", "int64", "资源 ID")
P_ORDER_NO = F("orderNo", "string", "商户订单号")

# 分页参数的统一构造器：所有分页接口共用同一套名字与约束，避免各写各的。
def _cursor_params(extra=None):
    out = list(extra or [])
    out += [
        F("cursor", "string", "上一页返回的 nextCursor；首页不传", req=False, max=128),
        F("limit", "int32", "每页条数，默认 20，上限 100", req=False, min=1, max=100),
    ]
    return out


def _offset_params(extra=None):
    out = list(extra or [])
    out += [
        F("page", "int32", "页码，从 1 起，默认 1", req=False, min=1),
        F("size", "int32", "每页条数，默认 20，上限 100", req=False, min=1, max=100),
    ]
    return out



# =========================================================================== #
# 1. 用户认证
# =========================================================================== #
C = 1
add(
    _e(C, "POST", "/api/v1/auth/register", "注册账号",
       "同一事务内创建 `tenant`（`type='PERSONAL'`，`code` 由服务端生成）+ `app_user`"
       "（`tenant_id` 指向该租户，`status='ACTIVE'`，`registered_channel` 记录来源）+ "
       "`user_profile` / `user_setting` 默认行 + 发放初始额度（`quota_account` + `quota_transaction` 一条 GRANT）。"
       "**不签发 token**，必须验证邮箱后才能登录。邮箱按 `email_normalized`（小写去空格）判重。"
       "V1 一人一租户，归属直接由 `app_user.tenant_id` 表达，**不建 tenant_member 表**。",
       "NONE", body="RegisterRequest", resp="RegisterResponse", status=201,
       errors=["1101", "1102", "1001", "1005", "1006"],
       idem="邮箱唯一索引（永久）", rate="auth.register", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/verify-email", "验证邮箱",
       "校验 6 位数字验证码，成功后置 `app_user.status='ACTIVE'` 并允许登录。"
       "验证码一次性、10 分钟过期、同一验证码最多试 5 次（超限作废需重发）。"
       "重复验证已激活的邮箱视为成功（幂等）。",
       "NONE", body="VerifyEmailRequest", resp=None,
       errors=["1108", "1109", "1001", "1005", "1004"],
       idem="重复提交同一验证码：已验证的邮箱直接返回成功",
       rate="auth.verify", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/resend-verification", "重发验证邮件",
       "同一邮箱 60 秒内只能重发一次；每日上限 5 次。**无论邮箱是否存在、是否已验证都返回成功**"
       "（防账号枚举），仅在确实需要重发时才真正投递。",
       "NONE", body="ResendVerificationRequest", resp=None,
       errors=["1005", "1004", "1001"], rate="auth.forgot", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/login", "登录",
       "校验邮箱密码 → 签发 access JWT（aud=USER，900s）+ refresh token（30 天，服务端只存 SHA-256）。"
       "失败不区分「邮箱不存在」与「密码错误」。连续 5 次失败锁定 15 分钟。"
       "账号处于 PENDING_DELETION 时拒绝登录（1113）。",
       "NONE", body="LoginRequest", resp="LoginResponse",
       errors=["1002", "1005", "1103", "1104", "1105", "1113", "1001"],
       rate="auth.login", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/refresh", "刷新访问令牌",
       "refresh token 轮换（ROTATED）：旧 token 立即失效，签发新的一对。"
       "**重放已轮换的 token → 吊销该 device 全部会话并返回 1107**。",
       "NONE", body="RefreshRequest", resp="TokenPair",
       errors=["1106", "1107", "1002", "1001", "1005"],
       idem="token_family_id + refresh_token_hash（一次性消费）",
       rate="auth.refresh", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/logout", "登出",
       "吊销当前 refresh token；allDevices=true 时吊销该用户全部会话。access token 无法即时作废（最长 15 分钟内仍有效，见 §风险）。",
       "USER", body="LogoutRequest", resp=None,
       errors=["1002", "1001"], idem="重复登出幂等（已吊销的会话直接返回成功）",
       rate="user.write", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/forgot-password", "找回密码——发送重置邮件",
       "**无论邮箱是否存在都返回成功**（防账号枚举）。邮件内含一次性 reset token，30 分钟有效。",
       "NONE", body="ForgotPasswordRequest", resp=None,
       errors=["1005", "1001"], rate="auth.forgot", tags=["认证"]),
    _e(C, "POST", "/api/v1/auth/reset-password", "找回密码——重置",
       "用邮件 token 设置新密码，成功后吊销该用户全部会话（强制重新登录）。",
       "NONE", body="ResetPasswordRequest", resp=None,
       errors=["1110", "1102", "1001", "1005"], rate="auth.forgot", tags=["认证"]),
    _e(C, "PUT", "/api/v1/auth/password", "修改密码",
       "校验旧密码 → 设新密码 → 吊销除当前会话外的全部会话。",
       "USER", body="ChangePasswordRequest", resp=None,
       errors=["1907", "1102", "1002", "1001", "1005"], rate="auth.password", tags=["认证"]),
    _e(C, "GET", "/api/v1/auth/sessions", "查询登录会话列表",
       "返回该用户全部未吊销会话（user_session），current 标记本次请求所用会话。",
       "USER", resp="SessionList", errors=["1002"], rate="user.read", tags=["认证"]),
    _e(C, "DELETE", "/api/v1/auth/sessions/{id}", "吊销指定会话",
       "吊销一条登录会话（踢下线）。不能吊销当前会话（用登出）。",
       "USER", resp=None, errors=["1111", "1002", "1004", "1003"],
       path_params=[P_ID], rate="user.write", tags=["认证"]),
    _e(C, "DELETE", "/api/v1/auth/sessions", "吊销全部会话",
       "强制所有设备下线（改密后自动触发，也可手动）。当前会话一并失效。",
       "USER", resp=None, errors=["1002"], rate="user.write", tags=["认证"]),
)

# =========================================================================== #
# 2. 用户资料
# =========================================================================== #
C = 2
add(
    _e(C, "GET", "/api/v1/me", "获取当前用户聚合信息",
       "一次返回账号、资料、设置、额度摘要与订阅，供 App 启动时拉取（避免首屏多次请求）。",
       "USER", resp="MeResponse", errors=["1002", "1113"], rate="user.read", tags=["资料"]),
    _e(C, "PATCH", "/api/v1/me/profile", "更新资料",
       "只传要改的字段（null 表示清空，不传表示不改）。preferredName 会在 Prompt 中优先于 nickname 使用。",
       "USER", body="UserProfileUpdateRequest", resp="UserProfileDto",
       errors=["1001", "1002", "1801"], rate="user.write", tags=["资料"]),
    _e(C, "GET", "/api/v1/me/settings", "获取设置",
       "返回 user_setting 全部字段。",
       "USER", resp="UserSettingDto", errors=["1002"], rate="user.read", tags=["资料"]),
    _e(C, "PATCH", "/api/v1/me/settings", "更新设置",
       "只传要改的字段。memoryConfirmThreshold 影响记忆自动保存策略（FR-MEM-03）。",
       "USER", body="UserSettingUpdateRequest", resp="UserSettingDto",
       errors=["1001", "1002", "1604"], rate="user.write", tags=["资料"]),
    _e(C, "GET", "/api/v1/me/models", "我的模型列表",
       "平台可用模型 + 用户自建的自定义模型。custom=true 表示用户自建（可删除）。",
       "USER", resp="UserModelList", errors=["1002"], rate="user.read", tags=["资料"]),
    _e(C, "POST", "/api/v1/me/models", "新建自定义模型",
       "需要已配置自定义服务 Key（baseUrl + Key）。创建后可在 Agent 设置中按用途绑定，"
       "对话/摘要/记忆抽取/向量化都会用你自己的 Key 调用（D-168）。价格记 0，不走平台计费。",
       "USER", body="UserModelCreateRequest", resp="UserModelDto", status=201,
       errors=["1001", "1002", "1604", "1612"], rate="user.write", tags=["资料"]),
    _e(C, "DELETE", "/api/v1/me/models/{id}", "删除自定义模型",
       "仅能删除自己的自定义模型；被 Agent 用途绑定时拒绝并提示先改绑。",
       "USER", resp=None, errors=["1604", "1001", "1002"],
       path_params=[P_ID], rate="user.write", tags=["资料"]),
)

# =========================================================================== #
# 3. 用户设备
# =========================================================================== #
C = 3
add(
    _e(C, "POST", "/api/v1/devices", "注册或更新设备",
       "按 deviceId upsert。同一用户同一 deviceId 只保留一条记录；重复注册只更新元数据与 last_active_at。",
       "USER", body="DeviceRegisterRequest", resp="DeviceDto", status=201,
       errors=["1001", "1002", "1112"],
       idem="(tenant_id, user_id, device_id) 唯一索引", rate="user.write", tags=["设备"]),
    _e(C, "GET", "/api/v1/devices", "设备列表",
       "返回未吊销设备，按 last_active_at 倒序。",
       "USER", resp="DeviceList", errors=["1002"], rate="user.read", tags=["设备"]),
    _e(C, "DELETE", "/api/v1/devices/{id}", "解绑设备",
       "吊销该设备的全部会话并把设备置 revoked（push token 一并清除）。",
       "USER", resp=None, errors=["1112", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["设备"]),
)

# =========================================================================== #
# 4. Agent 管理
# =========================================================================== #
C = 4
add(
    _e(C, "GET", "/api/v1/agents", "Agent 列表",
       "个人租户（tenant.type=PERSONAL）下 V1 最多 1 个 ACTIVE Agent；组织租户可多个，故仍用列表结构。"
       "status 不传则返回全部非 DELETED 的。",
       "USER", resp="AgentList", errors=["1002"],
       query=[F("status", "string", "按状态过滤", req=False, enum=["ACTIVE", "ARCHIVED"])],
       rate="user.read", tags=["Agent"]),
    _e(C, "POST", "/api/v1/agents", "创建 Agent",
       "套餐 agent_limit（V1=1）已满时返回 1201。**创建时人格已由客户端生成好并一并提交**"
       "（草稿不落服务端，见 D-035 与阶段 3 决定），本接口在一个事务内写 agent / agent_persona / "
       "agent_persona_version(v1, source=GUIDED) / agent_growth_profile / agent_setting(默认值)。",
       "USER", body="AgentCreateRequest", resp="AgentDto", status=201,
       errors=["1201", "1205", "1206", "1001", "1002", "1604"],
       idem="同一租户 ACTIVE Agent 唯一部分索引（双保险，防并发重复创建）",
       rate="user.write", tags=["Agent"]),
    _e(C, "GET", "/api/v1/agents/{id}", "Agent 详情",
       "含当前人格摘要、当前模型、成长摘要。",
       "USER", resp="AgentDto", errors=["1202", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["Agent"]),
    _e(C, "PATCH", "/api/v1/agents/{id}", "更新 Agent",
       "改名/换头像/改简介。人格内容走 PUT /persona。",
       "USER", body="AgentUpdateRequest", resp="AgentDto",
       errors=["1202", "1205", "1001", "1003", "1002"], path_params=[P_ID],
       rate="user.write", tags=["Agent"]),
    _e(C, "DELETE", "/api/v1/agents/{id}", "删除 Agent",
       "软删（status=DELETED, deleted_at=now()）。级联：会话与消息按软删处理，记忆与知识库进入删除任务。"
       "**不可恢复**；归档请用 archive。",
       "USER", resp=None, errors=["1202", "1003", "1002", "1006"],
       path_params=[P_ID], rate="user.write", tags=["Agent"]),
    _e(C, "POST", "/api/v1/agents/{id}/archive", "归档 Agent",
       "归档后禁止对话/改人格/换模型，但数据保留可恢复（FR-AGENT-05）。",
       "USER", resp="AgentDto", errors=["1202", "1203", "1003", "1002"],
       path_params=[P_ID], idem="已归档再归档返回成功（幂等）",
       rate="user.write", tags=["Agent"]),
    _e(C, "POST", "/api/v1/agents/{id}/restore", "恢复已归档 Agent",
       "ARCHIVED → ACTIVE。若此时已有其他 ACTIVE Agent 且超出套餐上限则返回 1201。",
       "USER", resp="AgentDto", errors=["1202", "1201", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["Agent"]),
    _e(C, "GET", "/api/v1/agents/{id}/settings", "获取 Agent 运行参数",
       "返回 agent_setting 的 7 个可调项：temperature / maxOutputTokens / "
       "historyMessageLimit / memoryEnabled / knowledgeEnabled / autoTtsEnabled / extraPrompt。"
       "创建 Agent 时已写入默认行，故这里不会返回 404。",
       "USER", resp="AgentSettingDto", errors=["1202", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["Agent 设置"]),
    _e(C, "PATCH", "/api/v1/agents/{id}/settings", "更新 Agent 运行参数",
       "**局部更新**：只提交要改的字段，未提交的保持不变。每个字段独立校验取值域，"
       "越界返回 1001 并在 error.details 里指出是哪个字段。"
       "**temperature 的优先级低于 agent_model_config.temperature**："
       "若某次模型绑定显式指定了温度，则以绑定值为准（见 PATCH /agents/{id}/model）。"
       "extraPrompt 显式传 null 表示清空，不传表示不变。",
       "USER", body="AgentSettingUpdateRequest", resp="AgentSettingDto",
       errors=["1202", "1203", "1001", "1003", "1002"],
       path_params=[P_ID], idem="局部更新语义（unset 字段不变），同一请求体重复提交结果一致",
       rate="user.write", tags=["Agent 设置"]),
)

# =========================================================================== #
# 5. Agent 人格
# =========================================================================== #
C = 5
add(
    _e(C, "GET", "/api/v1/agents/{id}/persona", "获取当前人格",
       "返回 agent_persona 当前版本。",
       "USER", resp="PersonaDto", errors=["1202", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["人格"]),
    _e(C, "PUT", "/api/v1/agents/{id}/persona", "保存人格（生成新版本）",
       "不覆盖历史：写一条 agent_persona_version(snapshot=旧值) 再更新 agent_persona，version_no+1。"
       "携带 versionNo 且与当前不一致时返回 1204（乐观锁）。",
       "USER", body="PersonaUpdateRequest", resp="PersonaDto",
       errors=["1202", "1204", "1206", "1001", "1003", "1002"],
       path_params=[P_ID], idem="versionNo 乐观锁", rate="user.write", tags=["人格"]),
    _e(C, "GET", "/api/v1/agents/{id}/persona/versions", "人格历史版本",
       "倒序游标分页。snapshot 为完整快照。",
       "USER", resp="PersonaVersionList", errors=["1202", "1003", "1002"],
       path_params=[P_ID], page="CURSOR", rate="user.read", tags=["人格"]),
    _e(C, "POST", "/api/v1/agents/{id}/persona/versions/{versionNo}/rollback", "回滚到指定版本",
       "把该版本快照写回 agent_persona，**并生成一个新版本**（version_no+1，change_type=ROLLBACK），"
       "历史不被截断。",
       "USER", resp="PersonaDto", errors=["1202", "1004", "1003", "1002"],
       path_params=[P_ID, F("versionNo", "int32", "目标版本号")],
       idem="同一目标版本的重复回滚会产生多个新版本，不幂等（客户端应确认后调用）",
       rate="user.write", tags=["人格"]),
    _e(C, "POST", "/api/v1/personas/generate", "引导式生成人格（SSE 流式）",
       "**无 Agent 依赖**：草稿只在客户端本地（阶段 3 决定不落库），本接口纯计算——接收问卷答案，"
       "流式返回结构化人格 JSON 片段。生成用独立 Prompt 模板，不经过 ContextBuilder（避免把记忆注入人格）。"
       "事件序列：meta → delta* → done（或 error）。**不扣用户模型额度**，计入平台成本。",
       "USER", body="PersonaGenerateRequest", resp=None,
       errors=["1603", "1604", "1606", "1607", "1611", "1702", "1310"],
       idem="非幂等（LLM 输出有随机性）；客户端重试即重新生成",
       rate="chat.stream", produces="text/event-stream", tags=["人格"]),
)

# =========================================================================== #
# 6. Agent 成长
# =========================================================================== #
C = 6
add(
    _e(C, "GET", "/api/v1/agents/{id}/growth", "获取成长档案",
       "返回互动轮次、记忆数、知识文档数、熟悉话题与自然语言成长摘要。"
       "**刻意不含等级/经验值/亲密度**（C6 品牌红线）。首次对话前返回 1207。",
       "USER", resp="GrowthDto", errors=["1202", "1207", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["成长"]),
)

# =========================================================================== #
# 7. 对话
# =========================================================================== #
C = 7
add(
    _e(C, "GET", "/api/v1/conversations", "会话列表",
       "游标分页，按 last_message_at DESC, id DESC 排序。**不返回总数**（避免 COUNT(*)）。"
       "默认只返回 status=ACTIVE；archived=true 时返回已归档。",
       "USER", resp="ConversationList", errors=["1002", "1202"],
       query=[F("agentId", "int64", "按 Agent 过滤", req=False),
              F("archived", "boolean", "是否查看已归档", req=False)],
       page="CURSOR", rate="user.read", tags=["对话"]),
    _e(C, "POST", "/api/v1/conversations", "新建会话",
       "同一 Agent 可有多个会话。不传 title 时用「新对话」，首条消息后异步生成标题。",
       "USER", body="ConversationCreateRequest", resp="ConversationDto", status=201,
       errors=["1202", "1203", "1001", "1003", "1002"], rate="user.write", tags=["对话"]),
    _e(C, "GET", "/api/v1/conversations/{id}", "会话详情",
       "含 messageCount / lastSeq / 最后一条消息摘要。",
       "USER", resp="ConversationDto", errors=["1301", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["对话"]),
    _e(C, "PATCH", "/api/v1/conversations/{id}", "更新会话（重命名）",
       "仅允许改 title；status 只接受 ACTIVE（用于取消归档）。",
       "USER", body="ConversationUpdateRequest", resp="ConversationDto",
       errors=["1301", "1309", "1001", "1003", "1002"], path_params=[P_ID],
       rate="user.write", tags=["对话"]),
    _e(C, "POST", "/api/v1/conversations/{id}/archive", "归档会话",
       "归档后禁止发消息（1309），历史仍可读。",
       "USER", resp="ConversationDto", errors=["1301", "1003", "1002"],
       path_params=[P_ID], idem="已归档再归档返回成功", rate="user.write", tags=["对话"]),
    _e(C, "POST", "/api/v1/conversations/{id}/unarchive", "取消归档",
       "ARCHIVED → ACTIVE。",
       "USER", resp="ConversationDto", errors=["1301", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["对话"]),
    _e(C, "DELETE", "/api/v1/conversations/{id}", "删除会话",
       "mode=soft（默认）：软删会话与消息，记忆**保留**（memory_source 快照保留，C5）。"
       "mode=hard：软删 + 投递异步清理任务（对象存储、向量），记忆仍保留。"
       "两种模式都**不删记忆**；要删记忆请用 DELETE /memories/{id}。",
       "USER", resp=None, errors=["1301", "1003", "1002", "1901"],
       path_params=[P_ID],
       query=[F("mode", "string", "删除模式", req=False, enum=["soft", "hard"])],
       rate="user.write", tags=["对话"]),
)

# =========================================================================== #
# 8. 消息
# =========================================================================== #
C = 8
add(
    _e(C, "GET", "/api/v1/conversations/{id}/messages", "消息列表",
       "游标分页。order=desc（默认，用于首屏最近 N 条）或 asc（用于向上翻历史）。"
       "游标为 seq 值，稳定且不受新消息影响。",
       "USER", resp="MessageList", errors=["1301", "1003", "1002"],
       path_params=[P_ID],
       query=[F("order", "string", "排序方向", req=False, enum=["asc", "desc"]),
              F("beforeSeq", "int32", "返回 seq < beforeSeq 的消息（desc 翻页）", req=False),
              F("afterSeq", "int32", "返回 seq > afterSeq 的消息（asc 增量同步）", req=False)],
       page="CURSOR", rate="user.read", tags=["消息"]),
    _e(C, "POST", "/api/v1/conversations/{id}/messages", "发送消息",
       "**核心链路**。单事务 T1：分配 seq（SELECT next_seq ... FOR UPDATE）→ 写 message(USER, COMPLETED) "
       "→ 写 message_part → 更新 conversation → 平台模型则预扣额度并写 quota_transaction(RESERVE)。"
       "事务提交后再写 Redis stream:ticket（TTL 300s）并返回 streamTicket。"
       "**额度不足则整个 T1 回滚，消息不落库**（避免产生无法回答的孤儿消息）。"
       "返回 200 后客户端用 streamTicket 建立 SSE（见第 9 类）。",
       "USER", body="SendMessageRequest", resp="SendMessageResponse",
       errors=["1301", "1307", "1308", "1309", "1311", "1702", "1703", "1604", "1605",
               "1801", "1805", "1501", "1001", "1002", "1003", "1011", "1012", "1013"],
       path_params=[P_ID],
       idem="**Idempotency-Key 必填**：Redis SETNX（24h）+ message.idempotency_key 唯一索引双保险。"
            "命中时返回首次的 messageId 与原 streamTicket",
       rate="chat.send", tags=["消息"]),
    _e(C, "GET", "/api/v1/messages/{id}", "消息详情",
       "含全部分段（parts）与用量。",
       "USER", resp="MessageDto", errors=["1302", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["消息"]),
    _e(C, "POST", "/api/v1/messages/{id}/cancel", "取消生成",
       "仅 PENDING/STREAMING 可取消（1303）。已生成内容**保留**并标记 CANCELLED，"
       "客户端展示「已停止」；额度按实际已产生 token 结算。",
       "USER", resp="MessageDto", errors=["1302", "1303", "1003", "1002"],
       path_params=[P_ID], idem="已取消再取消返回当前状态（幂等）",
       rate="user.write", tags=["消息"]),
    _e(C, "POST", "/api/v1/messages/{id}/regenerate", "重新生成助手回复",
       "对指定的**用户消息**重新生成回复，生成新的助手消息（不覆盖旧回复）。",
       "USER", body="RegenerateRequest", resp="SendMessageResponse",
       errors=["1302", "1702", "1604", "1001", "1003", "1002", "1011"],
       path_params=[P_ID], idem="Idempotency-Key 必填（同发送消息）",
       rate="chat.send", tags=["消息"]),
    _e(C, "DELETE", "/api/v1/messages/{id}", "删除单条消息",
       "软删消息与分段。**不影响记忆**（记忆的来源快照独立保存）。"
       "STREAMING 中禁止删除（1312）。",
       "USER", resp=None, errors=["1302", "1312", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["消息"]),
)

# =========================================================================== #
# 9. 流式响应
# =========================================================================== #
C = 9
add(
    _e(C, "GET", "/api/v1/conversations/{id}/messages/stream", "建立 SSE 流",
       "**一次性票据鉴权**：ticket 来自发送消息的响应，存在 Redis `stream:ticket:{ticket}`（TTL 300s），"
       "校验 tenant+user 归属后立即 DEL（一次性）。\n\n"
       "事件类型（`event:` 字段）：\n"
       "- `meta`：`{messageId, conversationId, seq, model}`\n"
       "- `delta`：`{text}` 增量文本\n"
       "- `usage`：`{inputTokens, outputTokens, estimated}`\n"
       "- `done`：`{finishReason, messageId}`，finishReason ∈ stop/length/cancelled/error\n"
       "- `error`：`{code, message}`（业务码见 ERROR_CODES.md）\n"
       "- 心跳：每 15 秒发注释行 `:keepalive`\n\n"
       "`id:` 为事件序号，支持 `Last-Event-ID` 头或 `resumeMessageId` 查询参数续传"
       "（Redis `stream:{messageId}` 保留 1 小时）。\n"
       "**连接最长 10 分钟**（SQ-06），超时后客户端带 resumeMessageId 重建。\n"
       "**SSE 阶段不持有数据库事务**（I-2）。",
       "USER", resp=None,
       errors=["1301", "1304", "1305", "1306", "1310", "1002", "1003"],
       path_params=[P_ID],
       query=[F("ticket", "string", "一次性流式票据（必填）"),
              F("resumeMessageId", "int64", "续传目标消息 ID", req=False),
              F("lastEventId", "string", "上次收到的事件序号（等价于 Last-Event-ID 头）", req=False)],
       rate="chat.stream", produces="text/event-stream", tags=["流式"]),
)

# =========================================================================== #
# 10. 记忆管理
# =========================================================================== #
C = 10
add(
    _e(C, "GET", "/api/v1/agents/{id}/memories", "记忆列表",
       "按类型/状态过滤，游标分页。is_sensitive=true 的记忆 memoryContent 返回占位符，需单独请求详情。",
       "USER", resp="MemoryList", errors=["1202", "1003", "1002"],
       path_params=[P_ID],
       query=[F("memoryType", "string", "按类型过滤", req=False,
                enum=["BASIC_PROFILE", "PREFERENCE", "IMPORTANT_FACT", "RELATIONSHIP",
                      "GOAL", "HABIT", "BOUNDARY", "EVENT"]),
              F("factStatus", "string", "按事实状态过滤", req=False,
                enum=["ACTIVE", "SUPERSEDED", "EXPIRED", "DELETED"]),
              F("layerType", "string", "按层次过滤", req=False,
                enum=["WORKING", "DAILY", "LONG_TERM", "CORE"])],
       page="CURSOR", rate="user.read", tags=["记忆"]),
    _e(C, "POST", "/api/v1/agents/{id}/memories", "手动新增记忆",
       "source_type=MANUAL，confirmation_status=CONFIRMED，confidence=1.0。"
       "同 (agent_id, memory_type, memory_key) 已存在有效记忆时返回 1406，应改用 PATCH。"
       "写入后异步生成向量（失败不影响记忆本体，见 VECTOR_DESIGN）。",
       "USER", body="MemoryCreateRequest", resp="MemoryDto", status=201,
       errors=["1202", "1406", "1001", "1003", "1002"],
       path_params=[P_ID], idem="(agent_id, memory_type, memory_key) 部分唯一索引",
       rate="user.write", tags=["记忆"]),
    _e(C, "GET", "/api/v1/memories/{id}", "记忆详情",
       "含来源片段（memory_source）与版本数。",
       "USER", resp="MemoryDto", errors=["1401", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["记忆"]),
    _e(C, "PATCH", "/api/v1/memories/{id}", "编辑记忆",
       "用户编辑：confidence 置 1.0，confirmation_status=CONFIRMED，并写一条 memory_version"
       "（change_type=USER_EDIT）。携带 versionNo 做乐观锁。",
       "USER", body="MemoryUpdateRequest", resp="MemoryDto",
       errors=["1401", "1404", "1001", "1006", "1003", "1002"],
       path_params=[P_ID], idem="versionNo 乐观锁", rate="user.write", tags=["记忆"]),
    _e(C, "DELETE", "/api/v1/memories/{id}", "删除单条记忆",
       "软删记忆 + 来源 + 向量，写 memory_deletion_task(SINGLE_MEMORY) 并投递异步任务。"
       "**原聊天记录不删**（粒度差异见 §13.1）。",
       "USER", resp="DeletionTaskDto", errors=["1401", "1407", "1003", "1002"],
       path_params=[P_ID], idem="同一目标已有进行中的删除任务时返回该任务（幂等）",
       rate="user.write", tags=["记忆"]),
    _e(C, "POST", "/api/v1/agents/{id}/memories/search", "语义检索记忆",
       "pgvector 相似检索（halfvec 1536，HNSW 索引），按租户 + Agent 过滤，"
       "只检索 fact_status=ACTIVE 且 confirmation_status≠PENDING_CONFIRM 的记忆。",
       "USER", body="MemorySearchRequest", page_items="MemorySearchHit", page="CURSOR",
       errors=["1202", "1509", "1001", "1003", "1002"],
       path_params=[P_ID], rate="memory.search", tags=["记忆"]),
    _e(C, "POST", "/api/v1/agents/{id}/memories/lock", "锁定/解锁记忆",
       "锁定后自动更新一律转为待确认建议（C14 / FR-MEM-10）。",
       "USER", body="MemoryLockRequest", resp="MemoryDto",
       errors=["1401", "1001", "1003", "1002"],
       path_params=[P_ID], idem="按目标状态设置（幂等）", rate="user.write", tags=["记忆"]),
)

# =========================================================================== #
# 11. 记忆确认与冲突
# =========================================================================== #
C = 11
add(
    _e(C, "GET", "/api/v1/agents/{id}/memories/pending", "待确认记忆列表",
       "返回 confirmation_status=PENDING_CONFIRM 的记忆，含「因为你说过这句话」的来源片段。"
       "**未确认的记忆不进入上下文**（FR-MEM-04）。",
       "USER", resp="PendingMemoryList", errors=["1202", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["记忆确认"]),
    _e(C, "POST", "/api/v1/memories/{id}/confirm", "确认记忆",
       "PENDING_CONFIRM → CONFIRMED / ACTIVE。可携带 editedContent 先修正再确认。"
       "成功后异步重建向量。",
       "USER", body="MemoryConfirmRequest", resp="MemoryDto",
       errors=["1401", "1405", "1001", "1003", "1002"],
       path_params=[P_ID], idem="已确认再确认返回当前状态（幂等）",
       rate="user.write", tags=["记忆确认"]),
    _e(C, "POST", "/api/v1/memories/{id}/reject", "拒绝记忆",
       "PENDING_CONFIRM → REJECTED，fact_status=DELETED，并删向量。被拒内容不再出现在任何上下文。",
       "USER", resp="MemoryDto", errors=["1401", "1003", "1002"],
       path_params=[P_ID], idem="已拒绝再拒绝返回当前状态（幂等）",
       rate="user.write", tags=["记忆确认"]),
    _e(C, "GET", "/api/v1/agents/{id}/memories/conflicts", "冲突列表",
       "默认只返回 resolution=PENDING 的冲突，两侧内容与来源一并给出。",
       "USER", resp="ConflictList", errors=["1202", "1003", "1002"],
       path_params=[P_ID],
       query=[F("includeResolved", "boolean", "是否包含已裁决的", req=False)],
       rate="user.read", tags=["记忆确认"]),
    _e(C, "POST", "/api/v1/memories/conflicts/{id}/resolve", "裁决冲突",
       "单事务：胜出方 CONFIRMED/ACTIVE/confidence=1.0；败方 SUPERSEDED；冲突置 USER_DECIDED；"
       "双方各写一条 memory_version。**用户裁决优先于任何自动置信度**（FR-MEM-05）。"
       "败方**保留**（SUPERSEDED）而非删除，保证可追溯。",
       "USER", body="ResolveConflictRequest", resp="ConflictDto",
       errors=["1402", "1403", "1401", "1001", "1003", "1002"],
       path_params=[P_ID], idem="已裁决再裁决返回 1403（不幂等，防覆盖）",
       rate="user.write", tags=["记忆确认"]),
)

# =========================================================================== #
# 12. 记忆删除（区间/批量）
# =========================================================================== #
C = 12
add(
    _e(C, "POST", "/api/v1/memory-deletion-tasks", "发起记忆删除任务",
       "支持按消息区间（MESSAGE_RANGE）批量删除由该区间消息提取的记忆。异步执行，返回任务 ID 供轮询。",
       "USER", body="DeletionTaskCreateRequest", resp="DeletionTaskDto", status=202,
       errors=["1202", "1407", "1001", "1003", "1002"],
       idem="同一目标已有进行中任务时返回该任务（幂等）",
       rate="user.write", tags=["记忆删除"]),
    _e(C, "GET", "/api/v1/memory-deletion-tasks/{id}", "查询删除任务",
       "返回进度计数（deletedMemoryCount / deletedMessageCount / deletedVectorCount）。",
       "USER", resp="DeletionTaskDto", errors=["1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["记忆删除"]),
    _e(C, "GET", "/api/v1/memory-deletion-tasks", "删除任务列表",
       "游标分页，倒序。",
       "USER", page_items="DeletionTaskDto", page="CURSOR",
       errors=["1002"],
       rate="user.read", tags=["记忆删除"]),
)

# =========================================================================== #
# 13. 知识库
# =========================================================================== #
C = 13
add(
    _e(C, "GET", "/api/v1/knowledge/spaces", "知识空间列表",
       "按 Agent 过滤。含文档数、切片数、占用字节。",
       "USER", resp="SpaceList", errors=["1002"],
       query=[F("agentId", "int64", "按 Agent 过滤", req=False)],
       rate="user.read", tags=["知识库"]),
    _e(C, "POST", "/api/v1/knowledge/spaces", "新建知识空间",
       "个人租户 V1 每 Agent 1 个空间。",
       "USER", body="SpaceCreateRequest", resp="SpaceDto", status=201,
       errors=["1202", "1001", "1003", "1002"], rate="user.write", tags=["知识库"]),
    _e(C, "GET", "/api/v1/knowledge/spaces/{id}", "空间详情",
       "含配额占用情况。",
       "USER", resp="SpaceDto", errors=["1501", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["知识库"]),
    _e(C, "DELETE", "/api/v1/knowledge/spaces/{id}", "删除空间",
       "级联删除文档、切片、向量与对象存储文件；不可恢复。",
       "USER", resp=None, errors=["1501", "1003", "1002", "1901"],
       path_params=[P_ID], rate="user.write", tags=["知识库"]),
    _e(C, "GET", "/api/v1/knowledge/spaces/{id}/documents", "文档列表",
       "游标分页。status 可过滤（如只看 PARSE_FAILED）。",
       "USER", resp="DocumentList", errors=["1501", "1003", "1002"],
       path_params=[P_ID],
       query=[F("status", "string", "按状态过滤", req=False,
                enum=["UPLOADING", "PENDING_PARSE", "PARSING", "INDEXING", "READY",
                      "PARSE_FAILED", "INDEX_FAILED"])],
       page="CURSOR", rate="user.read", tags=["知识库"]),
    _e(C, "POST", "/api/v1/knowledge/documents/presign", "申请文档上传预签名",
       "**文件不经过 API 中转**（避免占用应用内存与带宽）。服务端先校验配额（文档数、总字节）"
       "与格式白名单，再生成 5 分钟有效的预签名 PUT（限 content-length）。",
       "USER", body="PresignRequest", resp="PresignResponse",
       errors=["1501", "1503", "1504", "1505", "1506", "1001", "1003", "1002"],
       idem="(space_id, content_hash) 重复申请会复用未完成的 documentId",
       rate="knowledge.upload", tags=["知识库"]),
    _e(C, "POST", "/api/v1/knowledge/documents/{id}/complete", "上传完成确认",
       "HEAD 校验对象存在与大小一致 → status=PENDING_PARSE → 投递 DOC_PARSE 异步任务。",
       "USER", body="CompleteUploadRequest", resp="DocumentDto", status=202,
       errors=["1502", "1507", "1510", "1001", "1003", "1002"],
       path_params=[P_ID], idem="对已 complete 的文档重复调用返回当前状态（幂等）",
       rate="user.write", tags=["知识库"]),
    _e(C, "GET", "/api/v1/knowledge/documents/{id}", "文档详情",
       "含解析进度、切片数、token 数、失败原因（脱敏）。",
       "USER", resp="DocumentDto", errors=["1502", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["知识库"]),
    _e(C, "DELETE", "/api/v1/knowledge/documents/{id}", "删除文档",
       "级联删切片、向量与对象；空间统计随之更新。",
       "USER", resp=None, errors=["1502", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["知识库"]),
    _e(C, "POST", "/api/v1/knowledge/documents/{id}/reindex", "重建索引",
       "PARSE_FAILED / INDEX_FAILED 时可重试；READY 状态也可强制重建（如换 embedding 模型）。",
       "USER", resp="DocumentDto", status=202,
       errors=["1502", "1510", "1003", "1002"],
       path_params=[P_ID], idem="已有进行中的重建任务时返回该任务",
       rate="user.write", tags=["知识库"]),
    _e(C, "POST", "/api/v1/knowledge/search", "知识库检索",
       "混合检索：向量（pgvector HNSW）+ 关键词（tsvector）排序融合。"
       "**必须带 tenant_id + space_id**，否则跨租户泄露（AC-SEC-01）。",
       "USER", body="KnowledgeSearchRequest", page_items="KnowledgeSearchHit", page="CURSOR",
       errors=["1501", "1509", "1001", "1003", "1002"],
       rate="memory.search", tags=["知识库"]),
)

# =========================================================================== #
# 14. 文件/媒体上传
# =========================================================================== #
C = 14
add(
    _e(C, "POST", "/api/v1/media/presign", "申请媒体上传预签名",
       "按 type 校验 MIME 白名单与大小上限（图片 10 MiB / 音频 25 MiB / 音频时长 120s）。",
       "USER", body="MediaPresignRequest", resp="MediaPresignResponse",
       errors=["1802", "1803", "1001", "1003", "1002"],
       idem="同一用户同一 mime+size+分钟窗口内可复用（非强幂等）",
       rate="media.upload", tags=["媒体"]),
    _e(C, "POST", "/api/v1/media/{id}/complete", "媒体上传完成确认",
       "服务端回源 HEAD 校验大小与校验和、读取图片尺寸、剥离 EXIF GPS（隐私）→ "
       "status=READY，expires_at=+30d。请求体带客户端计算的大小与 sha256，用于对账。",
       "USER", body="MediaCompleteRequest", resp="MediaDto",
       errors=["1801", "1804", "1001", "1003", "1002"],
       path_params=[P_ID], idem="对已 READY 的媒体重复调用返回当前状态",
       rate="user.write", tags=["媒体"]),
    _e(C, "GET", "/api/v1/media/{id}", "媒体详情",
       "返回短期签名 URL（不返回对象存储的长期路径）。",
       "USER", resp="MediaDto", errors=["1801", "1805", "1004", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["媒体"]),
    _e(C, "DELETE", "/api/v1/media/{id}", "删除媒体",
       "ref_count > 0 时拒绝（1809）；否则置 DELETED 并投递清理任务。",
       "USER", resp=None, errors=["1801", "1809", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["媒体"]),
)

# =========================================================================== #
# 15. 图片分析
# =========================================================================== #
C = 15
add(
    _e(C, "POST", "/api/v1/media/{id}/analyze", "图片分析（同步）",
       "调用视觉模型分析图片，结果落 media_analysis。图片以**签名 URL** 传给上游，"
       "不塞 base64（减少 token 与内存）。同步返回，耗时受模型影响，网关超时 120s。",
       "USER", body="AnalyzeRequest", resp="AnalysisDto",
       errors=["1801", "1805", "1604", "1605", "1603", "1606", "1702", "1003", "1002"],
       path_params=[P_ID], idem="非幂等（每次调用都真实消耗上游 token）；Idempotency-Key 可选，30s 内去重",
       rate="chat.send", tags=["媒体"]),
    _e(C, "GET", "/api/v1/media/{id}/analysis", "查询图片分析历史",
       "按时间倒序返回该媒体的全部分析记录。",
       "USER", page_items="AnalysisDto", page="CURSOR",
       errors=["1801", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["媒体"]),
)

# =========================================================================== #
# 16. 音频转写
# =========================================================================== #
C = 16
add(
    _e(C, "POST", "/api/v1/media/{id}/transcribe", "提交音频转写任务",
       "异步：写 audio_processing_job(QUEUED) + async_job(ASR) + XADD stream:media:asr。"
       "**ASR 未配置时任务置 FAILED（1806），明确失败，不伪造文本**。",
       "USER", body="TranscribeRequest", resp="TranscribeResponse", status=202,
       errors=["1801", "1805", "1806", "1802", "1001", "1003", "1002"],
       path_params=[P_ID], idem="同一媒体已有进行中的转写任务时返回该任务（幂等）",
       rate="user.write", tags=["语音"]),
    _e(C, "GET", "/api/v1/media/{id}/transcription", "查询转写状态与结果",
       "状态 QUEUED/RUNNING/SUCCESS/FAILED，成功后同时返回 transcript 全文与分段。",
       "USER", resp="TranscriptDto", errors=["1801", "1808", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["语音"]),
)

# =========================================================================== #
# 17. 语音生成
# =========================================================================== #
C = 17
add(
    _e(C, "POST", "/api/v1/messages/{id}/speech", "为助手消息生成语音",
       "写 speech_generation(QUEUED) + XADD stream:media:tts。音色由 agent_persona 决定。"
       "**TTS 未配置时返回 1807，文本仍可见**（AC-MM-04）。",
       "USER", body="SpeechRequest", resp="SpeechDto", status=202,
       errors=["1302", "1807", "1707", "1001", "1003", "1002"],
       path_params=[P_ID], idem="同一消息已有 READY 语音时直接返回（幂等）",
       rate="user.write", tags=["语音"]),
    _e(C, "GET", "/api/v1/messages/{id}/speech", "查询语音生成结果",
       "READY → 返回签名 URL；PROCESSING → 202 + retryAfter；FAILED → 200 + reason（文本仍可读）。",
       "USER", resp="SpeechDto",
       errors=["1302", "1807", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["语音"]),
)

# =========================================================================== #
# 18. 模型管理（用户端）
# =========================================================================== #
C = 18
add(
    _e(C, "GET", "/api/v1/models", "可用模型列表",
       "返回 status=ACTIVE 且用户有权使用的模型（平台模型 + 已配置 BYOK 的供应商模型）。"
       "含能力矩阵与价格，供客户端展示与切换。",
       "USER", resp="ModelList", errors=["1002"],
       query=[F("modelType", "string", "按类型过滤", req=False,
                enum=["CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE"])],
       rate="user.read", tags=["模型"]),
    _e(C, "GET", "/api/v1/agents/{id}/model-configs", "Agent 模型绑定列表",
       "返回 CHAT/EMBEDDING/SUMMARY/MEMORY_EXTRACT/ASR/TTS 各用途的绑定与凭证模式。",
       "USER", resp="ModelConfigList", errors=["1202", "1003", "1002"],
       path_params=[P_ID], rate="user.read", tags=["模型"]),
    _e(C, "PATCH", "/api/v1/agents/{id}/model-configs/{purpose}", "更新指定用途的模型绑定",
       "CHAT 用途请用 PATCH /agents/{id}/model（会做能力校验）。本接口用于辅助用途"
       "（EMBEDDING / SUMMARY / MEMORY_EXTRACT / ASR / TTS）。",
       "USER", body="ModelSwitchRequest", resp="ModelConfigDto",
       errors=["1202", "1604", "1601", "1001", "1003", "1002"],
       path_params=[P_ID, F("purpose", "string", "用途", enum=["EMBEDDING", "SUMMARY",
                                                             "MEMORY_EXTRACT", "ASR", "TTS"])],
       rate="user.write", tags=["模型"]),
)

# =========================================================================== #
# 19. API Key 管理（BYOK）
# =========================================================================== #
C = 19
add(
    _e(C, "GET", "/api/v1/api-keys", "API Key 列表",
       "**永不返回明文**，只返回 masked（如 sk-***abcd）与状态。",
       "USER", resp="ApiKeyList", errors=["1002"], rate="user.read", tags=["BYOK"]),
    _e(C, "POST", "/api/v1/api-keys", "添加 API Key",
       "格式预校验 → AES-GCM 加密（主密钥来自环境变量 AES_MASTER_KEY，不落库）→ "
       "存 cipher_text + key_last4，status=UNVERIFIED。**明文只在内存中出现一次**；"
       "审计只记 key_hint。套餐不含 BYOK 时返回 1612。"
       "**baseUrl 非空**时按「自定义 OpenAI 兼容服务」保存（供应商 custom-byok），"
       "provider 可省略；此后用户自建模型的调用都走这个地址与这把钥匙（D-168）。",
       "USER", body="ApiKeyCreateRequest", resp="ApiKeyDto", status=201,
       errors=["1612", "1608", "1610", "1001", "1003", "1002"],
       idem="同 provider 下 key 指纹唯一（1608）", rate="user.write", tags=["BYOK"]),
    _e(C, "DELETE", "/api/v1/api-keys/{id}", "删除 API Key",
       "软删 + 把所有引用该 key 的 agent_model_config 置为不可用 + 提示用户切换模型（FR-MODEL-07）。",
       "USER", resp=None, errors=["1609", "1003", "1002"],
       path_params=[P_ID], rate="user.write", tags=["BYOK"]),
    _e(C, "POST", "/api/v1/api-keys/{id}/test", "测试 API Key 连通性",
       "解密 → 发最小请求（1 token，非流式，10s 超时）。"
       "成功 → VERIFIED；401/403 → INVALID（1601）；402/429 → 1602；"
       "**网络/超时 → 1603 且不改 status**（可重试）。",
       "USER", resp="ApiKeyTestResult",
       errors=["1609", "1601", "1602", "1603", "1611", "1003", "1002"],
       path_params=[P_ID], idem="无副作用地重复测试（只改 status 与 verified_at）",
       rate="admin.model_test", tags=["BYOK"]),
)

# =========================================================================== #
# 20. 模型切换
# =========================================================================== #
C = 20
add(
    _e(C, "PATCH", "/api/v1/agents/{id}/model", "切换 Agent 对话模型",
       "校验模型可用性与能力（会话含图片但模型无视觉 → 1605；模型不可用 → 1604），"
       "BYOK 模式需校验 user_api_key 归属与状态。**下一条消息生效**，不重算历史"
       "（历史内容不变，变的只有后续请求的预算与注入策略）。",
       "USER", body="ModelSwitchRequest", resp="ModelSwitchResponse",
       errors=["1202", "1203", "1604", "1605", "1601", "1609", "1001", "1003", "1002"],
       path_params=[P_ID], idem="设置目标状态（幂等）", rate="user.write", tags=["模型"]),
)

# =========================================================================== #
# 21. 额度
# =========================================================================== #
C = 21
add(
    _e(C, "GET", "/api/v1/quota", "我的额度",
       "返回 TOKEN / STORAGE 两类账户。availableAmount = totalGranted - usedAmount - reservedAmount。",
       "USER", resp="QuotaSummaryDto", errors=["1002", "1701"],
       rate="user.read", tags=["额度"]),
    _e(C, "GET", "/api/v1/quota/transactions", "额度流水",
       "游标分页倒序。**不返回管理员备注原文**（仅给 remark 的脱敏版）。",
       "USER", resp="QuotaTransactionList", errors=["1002", "1701"],
       query=[F("quotaType", "string", "按类型过滤", req=False, enum=["TOKEN", "STORAGE", "CALL"])],
       page="CURSOR", rate="user.read", tags=["额度"]),
    _e(C, "GET", "/api/v1/admin/quota/accounts", "后台额度账户列表",
       "按用户/套餐/余额区间筛选。含 reserved 与 used 便于对账。",
       "ADMIN", perm="quota:read", page_items="AdminQuotaAccountDto", page="OFFSET",
       errors=["2001", "2002"],
       query=[F("userId", "int64", "按用户过滤", req=False),
              F("quotaType", "string", "按类型过滤", req=False, enum=["TOKEN", "STORAGE", "CALL"]),
              F("lowBalance", "boolean", "只看余额低于阈值的", req=False)],
       rate="admin.read", tags=["额度"]),
    _e(C, "GET", "/api/v1/admin/quota/transactions", "后台额度流水",
       "可按用户、时间区间、流水类型筛选；用于对账。",
       "ADMIN", perm="quota:read", page_items="QuotaTransactionDto", page="OFFSET",
       errors=["2001", "2002"],
       query=[F("userId", "int64", "按用户过滤", req=False),
              F("txType", "string", "按流水类型过滤", req=False,
                enum=["GRANT", "RESERVE", "SETTLE", "RELEASE", "REFUND", "EXPIRE", "ADMIN_ADJUST"]),
              F("from", "string", "开始日期（含）", req=False, fmt="date"),
              F("to", "string", "结束日期（含）", req=False, fmt="date")],
       rate="admin.read", tags=["额度"]),
    _e(C, "GET", "/api/v1/admin/quota/rules", "额度与计费规则",
       "返回 billing_rule 与 credit_rule 全量配置。",
       "ADMIN", perm="quota:read", resp="QuotaRuleList", errors=["2001", "2002"],
       rate="admin.read", tags=["额度"]),
    _e(C, "PUT", "/api/v1/admin/quota/rules", "更新计费/赠送规则",
       "按 code upsert。变更写 audit_log 并记录 reason。",
       "ADMIN", perm="quota:write", body="QuotaRuleUpsertRequest", resp="QuotaRuleList",
       errors=["2001", "2002", "2012", "1001"],
       idem="按 code upsert（幂等）", rate="admin.write", tags=["额度"]),
    _e(C, "GET", "/api/v1/admin/quota/anomalies", "额度异常记录",
       "列出负余额、超发、结算差异超过阈值的账户与流水，供财务核查。",
       "ADMIN", perm="quota:read", page_items="QuotaAnomalyDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["额度"]),
)

# =========================================================================== #
# 22. 资源使用
# =========================================================================== #
C = 22
add(
    _e(C, "GET", "/api/v1/usage/summary", "我的用量汇总",
       "按日聚合 model_usage（token、成本、调用次数、失败率）。"
       "**不返回消息内容**，只给计量。",
       "USER", resp="UsageSummaryDto", errors=["1002", "1001"],
       query=[F("from", "string", "开始日期（含），默认 30 天前", req=False, fmt="date"),
              F("to", "string", "结束日期（含），默认今天", req=False, fmt="date")],
       rate="usage.read", tags=["用量"]),
    _e(C, "GET", "/api/v1/usage/by-model", "我的用量（按模型）",
       "按模型聚合，倒序。",
       "USER", resp="UsageByModelList", errors=["1002", "1001"],
       query=[F("from", "string", "开始日期", req=False, fmt="date"),
              F("to", "string", "结束日期", req=False, fmt="date")],
       rate="usage.read", tags=["用量"]),
    _e(C, "GET", "/api/v1/admin/model-usage", "后台用量统计（按模型/按日）",
       "聚合 model_usage。**仅计量与成本，无任何内容字段**。",
       "ADMIN", perm="model:read", page_items="UsageAggregateDto", page="OFFSET",
       errors=["2001", "2002", "1001"],
       query=[F("from", "string", "开始日期", req=False, fmt="date"),
              F("to", "string", "结束日期", req=False, fmt="date"),
              F("modelCode", "string", "按模型过滤", req=False),
              F("groupBy", "string", "聚合维度", req=False, enum=["DAY", "MODEL", "USER"])],
       rate="admin.read", tags=["用量"]),
)

# =========================================================================== #
# 23. 订阅
# =========================================================================== #
C = 23
add(
    _e(C, "GET", "/api/v1/plans", "套餐列表",
       "公开接口（无需登录），供落地页与 App 内套餐页使用。",
       "NONE", resp="PlanList", errors=["1005"], rate="user.read", tags=["订阅"]),
    _e(C, "GET", "/api/v1/subscription", "我的订阅",
       "含当前周期、自动续费状态与生效权益（entitlement）。无订阅时 data 为 null。",
       "USER", resp="SubscriptionDto", errors=["1002", "1705"],
       rate="user.read", tags=["订阅"]),
    _e(C, "POST", "/api/v1/subscription/change", "变更订阅",
       "升级即时生效并按比例折算；降级在周期末生效。**支付未接入前该接口只记录意向**（V1 由后台人工处理）。",
       "USER", body="SubscriptionChangeRequest", resp="SubscriptionDto",
       errors=["1704", "1706", "1001", "1002", "1011", "1012"],
       idem="Idempotency-Key 必填（Redis 1h）：变更订阅会真实扣费/折算，重复提交不得产生两笔", 
       rate="user.write", tags=["订阅"]),
    _e(C, "POST", "/api/v1/subscription/cancel", "取消自动续费",
       "当前周期结束前仍可用，到期后 status=EXPIRED。",
       "USER", resp="SubscriptionDto", errors=["1705", "1706", "1002"],
       idem="重复取消返回当前状态（幂等）", rate="user.write", tags=["订阅"]),
    _e(C, "POST", "/api/v1/subscription/orders", "创建支付订单",
       "按套餐价生成微信/支付宝支付订单（金额由服务端计算，客户端不能传金额）。"
       "返回 payPayload（微信 code_url / 支付宝 qr_code）供前端出示二维码。"
       "渠道未配置或上游下单失败一律返回 1709，**绝不伪造已支付**。",
       "USER", body="PaymentCreateRequest", resp="PaymentOrderDto",
       errors=["1704", "1709", "1001", "1002", "1011", "1012"],
       idem="Idempotency-Key 必填（唯一索引 (tenant_id,user_id,idempotency_key)，24h 内重复返回同一单）",
       rate="user.write", tags=["支付"]),
    _e(C, "GET", "/api/v1/subscription/orders", "我的支付订单",
       "倒序分页。",
       "USER", page_items="PaymentOrderDto", page="OFFSET",
       errors=["1001", "1002"], rate="user.read", tags=["支付"]),
    _e(C, "GET", "/api/v1/subscription/orders/{orderNo}", "支付订单详情",
       "含订单状态与支付参数。不存在或不属于当前用户返回 1710。",
       "USER", resp="PaymentOrderDto", errors=["1710", "1001", "1002"],
       path_params=[P_ORDER_NO],
       rate="user.read", tags=["支付"]),
    _e(C, "POST", "/api/v1/payments/notify/wechat", "微信支付回调",
       "渠道服务器回调，验签 + AES-GCM 解密后激活订阅。成功返回 {\"code\":\"SUCCESS\"}；失败非 2xx 触发渠道重试。",
       "NONE", errors=["1005"], rate="user.write", tags=["支付"]),
    _e(C, "POST", "/api/v1/payments/notify/alipay", "支付宝回调",
       "渠道服务器回调，RSA2 验签后激活订阅。成功返回文本 success；失败返回 failure。",
       "NONE", errors=["1005"], rate="user.write", tags=["支付"]),
    _e(C, "GET", "/api/v1/admin/payments/orders", "后台支付订单列表",
       "按渠道/状态/单号筛选，用于资金排障。只读，后台不可改订单状态。",
       "ADMIN", perm="subscription:read", page_items="AdminPaymentOrderDto", page="OFFSET",
       errors=["2001", "2002"],
       query=[F("channel", "string", "按渠道过滤", req=False, enum=["WECHAT", "ALIPAY"]),
              F("status", "string", "按状态过滤", req=False,
                enum=["CREATED", "PAID", "CLOSED", "FAILED"]),
              F("orderNo", "string", "按订单号模糊过滤", req=False)],
       rate="admin.read", tags=["支付"]),
    _e(C, "GET", "/api/v1/admin/payments/orders/{orderNo}", "后台支付订单详情",
       "不存在返回 1710。",
       "ADMIN", perm="subscription:read", resp="AdminPaymentOrderDto",
       errors=["1710", "2001", "2002"],
       path_params=[P_ORDER_NO],
       rate="admin.read", tags=["支付"]),
    _e(C, "GET", "/api/v1/admin/subscription-plans", "后台套餐列表",
       "含上下架状态与排序。",
       "ADMIN", perm="subscription:read", resp="AdminPlanList", errors=["2001", "2002"],
       rate="admin.read", tags=["订阅"]),
    _e(C, "POST", "/api/v1/admin/subscription-plans", "新建套餐",
       "code 全局唯一且创建后不可改。",
       "ADMIN", perm="subscription:write", body="PlanUpsertRequest", resp="AdminPlanDto", status=201,
       errors=["2001", "2002", "1006", "1001", "2012"],
       idem="code 唯一索引", rate="admin.write", tags=["订阅"]),
    _e(C, "PATCH", "/api/v1/admin/subscription-plans/{id}", "更新套餐",
       "已下架套餐不可再被新订阅；已在用的用户不受影响（保留原价与原额度）。",
       "ADMIN", perm="subscription:write", body="PlanUpsertRequest", resp="AdminPlanDto",
       errors=["2001", "2002", "1004", "1001", "2012"],
       path_params=[P_ID], rate="admin.write", tags=["订阅"]),
    _e(C, "GET", "/api/v1/admin/subscriptions", "后台订阅用户列表",
       "按套餐/状态/到期时间筛选。",
       "ADMIN", perm="subscription:read", page_items="SubscriptionDto", page="OFFSET",
       errors=["2001", "2002"],
       query=[F("planCode", "string", "按套餐过滤", req=False),
              F("status", "string", "按状态过滤", req=False,
                enum=["ACTIVE", "PAST_DUE", "CANCELLED", "EXPIRED"])],
       rate="admin.read", tags=["订阅"]),
    _e(C, "GET", "/api/v1/admin/subscriptions/expiring", "即将到期订阅",
       "默认未来 7 天内到期且 autoRenew=false 的订阅。",
       "ADMIN", perm="subscription:read", page_items="SubscriptionDto", page="OFFSET",
       errors=["2001", "2002"],
       query=[F("days", "int32", "未来多少天内（默认 7）", req=False)],
       rate="admin.read", tags=["订阅"]),
)

# =========================================================================== #
# 24. 管理员认证与权限
# =========================================================================== #
C = 24
add(
    _e(C, "POST", "/api/v1/admin/auth/login", "管理员登录",
       "校验 admin_account + TOTP（若启用）→ 签发 **aud=ADMIN 的 JWT（独立密钥 jwt.admin.secret）**。"
       "端用户 token 无法用于本域。失败 5 次锁定 15 分钟。",
       "NONE", body="AdminLoginRequest", resp="AdminLoginResponse",
       errors=["2001", "2003", "2004", "2005", "1005", "1001"],
       rate="admin.login", tags=["后台认证"]),
    _e(C, "POST", "/api/v1/admin/auth/refresh", "管理员刷新令牌",
       "轮换 refresh token；后台会话有效期 8 小时（短于端用户）。",
       "NONE", body="RefreshRequest", resp="TokenPair",
       errors=["1106", "1107", "2001", "1005"], rate="auth.refresh", tags=["后台认证"]),
    _e(C, "POST", "/api/v1/admin/auth/logout", "管理员登出",
       "吊销当前后台会话。",
       "ADMIN", resp=None, errors=["2001"], rate="admin.write", tags=["后台认证"]),
    _e(C, "GET", "/api/v1/admin/me", "当前管理员信息",
       "返回角色与**全部权限码**，前端据此做按钮级守卫（`v-permission`）。",
       "ADMIN", resp="AdminMeDto", errors=["2001", "2002"],
       rate="admin.read", tags=["后台认证"]),
    _e(C, "PUT", "/api/v1/admin/me/password", "修改管理员密码",
       "需旧密码 + TOTP（若启用）。密码策略更严：≥12 位且含大小写、数字、符号中的三类。",
       "ADMIN", body="AdminPasswordChangeRequest", resp=None,
       errors=["1907", "1102", "2004", "2005", "2001", "1005"],
       rate="admin.write", tags=["后台认证"]),
    _e(C, "GET", "/api/v1/admin/admins", "管理员账号列表",
       "含角色、状态、最后登录。",
       "ADMIN", perm="admin:read", page_items="AdminAccountDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["后台认证"]),
    _e(C, "POST", "/api/v1/admin/admins", "新建管理员账号",
       "**必须指定角色**；初始密码通过邮件发送（不在此接口返回）。**邮件通道未接入时 sendInvite=true 报 2014**"
       "（改用 sendInvite=false 建号后再调『重置初始口令』接口）。",
       "ADMIN", perm="admin:write", body="AdminCreateRequest", resp="AdminAccountDto", status=201,
       errors=["2001", "2002", "1006", "1001", "2012", "2014"],
       rate="admin.write", tags=["后台认证"]),
    _e(C, "PATCH", "/api/v1/admin/admins/{id}", "更新管理员账号",
       "可改角色/启停。**禁止自我停用或自我降权**（2006）；**禁止删除最后一个 SUPER_ADMIN**（2007）。",
       "ADMIN", perm="admin:write", body="AdminUpdateRequest", resp="AdminAccountDto",
       errors=["2001", "2002", "2006", "2007", "1004", "2012"],
       path_params=[P_ID], rate="admin.write", tags=["后台认证"]),
    _e(C, "POST", "/api/v1/admin/admins/{id}/reset-password", "重置管理员初始口令",
       "超级管理员为下属生成一次性初始口令并**在响应中返回**（仅此端点；新建接口仍不返回）。"
       "重置后该管理员全部会话被吊销。需 reason 进审计。",
       "ADMIN", perm="admin:write", body="AdminPasswordResetRequest", resp="AdminPasswordResetResponse",
       errors=["2001", "2002", "1004", "2012"],
       path_params=[P_ID], rate="admin.write", tags=["后台认证"]),
    _e(C, "GET", "/api/v1/admin/roles", "角色列表",
       "含每个角色的权限码集合。",
       "ADMIN", perm="admin:read", page_items="RoleDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["后台认证"]),
    _e(C, "GET", "/api/v1/admin/permissions", "权限码字典",
       "返回全部 21 个权限码及其所属模块与动作，供角色编辑页渲染。",
       "ADMIN", perm="admin:read", page_items="PermissionDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["后台认证"]),
)

# =========================================================================== #
# 25. 后台用户管理
# =========================================================================== #
C = 25
add(
    _e(C, "GET", "/api/v1/admin/users", "用户列表",
       "服务端分页（后台允许 COUNT，需配合索引）。"
       "**仅返回元数据：无聊天内容、无记忆内容**（C7/D-011）。邮箱与 IP 按权限脱敏。",
       "ADMIN", perm="user:read", resp="AdminUserList", errors=["2001", "2002", "1001"],
       query=[F("keyword", "string", "按邮箱/昵称模糊搜索", req=False),
              F("status", "string", "按状态过滤", req=False,
                enum=["ACTIVE", "LOCKED", "DISABLED", "PENDING_DELETION"]),
              F("planCode", "string", "按套餐过滤", req=False)],
       page="OFFSET", rate="admin.read", tags=["后台用户"]),
    _e(C, "GET", "/api/v1/admin/users/{id}", "用户详情",
       "用户 + 订阅 + 额度 + 设备数 + Agent 数 + 最近错误码统计。**无任何正文**。",
       "ADMIN", perm="user:read", resp="AdminUserDto",
       errors=["2010", "2001", "2002", "1004"],
       path_params=[P_ID], rate="admin.read", tags=["后台用户"]),
    _e(C, "PATCH", "/api/v1/admin/users/{id}/status", "封禁/解封用户",
       "**封禁必须同时吊销 token**（revokeSessions=true 时立即生效，否则最长 15 分钟仍可访问）。"
       "reason 必填并进审计。",
       "ADMIN", perm="user:write", body="UserStatusUpdateRequest", resp="AdminUserDto",
       errors=["2010", "2011", "2012", "2001", "2002", "1004"],
       path_params=[P_ID], idem="设置目标状态（幂等）", rate="admin.write", tags=["后台用户"]),
    _e(C, "GET", "/api/v1/admin/users/{id}/devices", "用户设备列表",
       "含最近 IP（脱敏）与吊销状态。",
       "ADMIN", perm="user:read", resp="AdminDeviceList",
       errors=["2010", "2001", "2002", "1004"],
       path_params=[P_ID], rate="admin.read", tags=["后台用户"]),
    _e(C, "DELETE", "/api/v1/admin/users/{id}/devices/{did}", "强制解绑设备",
       "吊销该设备全部会话并清 push token。",
       "ADMIN", perm="user:write", resp=None,
       errors=["2010", "1112", "2001", "2002", "1004"],
       path_params=[P_ID, F("did", "int64", "设备记录 ID")],
       rate="admin.write", tags=["后台用户"]),
    _e(C, "GET", "/api/v1/admin/users/{id}/quota", "用户额度详情",
       "返回全部额度账户与最近 20 条流水。",
       "ADMIN", perm="quota:read", resp="QuotaSummaryDto",
       errors=["2010", "2001", "2002", "1004"],
       path_params=[P_ID], rate="admin.read", tags=["后台用户"]),
    _e(C, "POST", "/api/v1/admin/users/{id}/quota/adjust", "调整用户额度",
       "单事务：写 quota_transaction(ADMIN_ADJUST) → 更新 quota_account → 写 audit_log"
       "（含 before/after）。**reason 必填 ≥5 字**。amount 不可为 0（1708）。",
       "ADMIN", perm="quota:write", body="QuotaAdjustRequest", resp="QuotaAdjustResponse",
       errors=["2010", "2012", "1708", "1701", "2001", "2002", "1011", "1012"],
       path_params=[P_ID],
       idem="**Idempotency-Key 必填**（Redis 1h），防重复点击导致重复发放",
       rate="admin.quota_adjust", tags=["后台用户"]),
    _e(C, "GET", "/api/v1/admin/users/{id}/usage", "用户用量统计",
       "按日聚合该用户的 model_usage。",
       "ADMIN", perm="user:read", resp="UsageSummaryDto",
       errors=["2010", "2001", "2002", "1001"],
       path_params=[P_ID],
       query=[F("from", "string", "开始日期", req=False, fmt="date"),
              F("to", "string", "结束日期", req=False, fmt="date")],
       rate="admin.read", tags=["后台用户"]),
)

# =========================================================================== #
# 26. 后台模型管理
# =========================================================================== #
C = 26
add(
    _e(C, "GET", "/api/v1/admin/model-providers", "供应商列表",
       "**不返回任何密钥字段**（密钥走环境变量，见 §4.2）。",
       "ADMIN", perm="model:read", resp="ProviderList", errors=["2001", "2002"],
       rate="admin.read", tags=["后台模型"]),
    _e(C, "POST", "/api/v1/admin/model-providers", "新建供应商",
       "code 唯一且创建后不可改。",
       "ADMIN", perm="model:write", body="ProviderUpsertRequest", resp="ProviderDto", status=201,
       errors=["2001", "2002", "1006", "1001", "2012"],
       idem="code 唯一索引", rate="admin.write", tags=["后台模型"]),
    _e(C, "PATCH", "/api/v1/admin/model-providers/{id}", "更新供应商",
       "可改 baseUrl/超时/重试/启停。改 baseUrl 后建议立即跑一次连通性测试。",
       "ADMIN", perm="model:write", body="ProviderUpsertRequest", resp="ProviderDto",
       errors=["2001", "2002", "1610", "1001", "2012"],
       path_params=[P_ID], rate="admin.write", tags=["后台模型"]),
    _e(C, "GET", "/api/v1/admin/models", "模型列表",
       "含价格、能力矩阵、上下架状态。",
       "ADMIN", perm="model:read", resp="AdminModelList", errors=["2001", "2002"],
       query=[F("providerCode", "string", "按供应商过滤", req=False),
              F("modelType", "string", "按类型过滤", req=False,
                enum=["CHAT", "EMBEDDING", "ASR", "TTS", "IMAGE"]),
              F("status", "string", "按状态过滤", req=False,
                enum=["ACTIVE", "DISABLED", "DEPRECATED"])],
       rate="admin.read", tags=["后台模型"]),
    _e(C, "GET", "/api/v1/admin/models/{id}", "模型详情",
       "按 id 取单个模型（含价格、能力矩阵、上下架状态）。",
       "ADMIN", perm="model:read", resp="AdminModelDto", errors=["2001", "2002", "1004"],
       path_params=[P_ID], rate="admin.read", tags=["后台模型"]),
    _e(C, "POST", "/api/v1/admin/models", "新建模型",
       "code 唯一且创建后不可改；能力矩阵随请求全量写入 model_capability。",
       "ADMIN", perm="model:write", body="AdminModelUpsertRequest", resp="AdminModelDto", status=201,
       errors=["2001", "2002", "1610", "1006", "1001", "2012"],
       idem="code 唯一索引", rate="admin.write", tags=["后台模型"]),
    _e(C, "PATCH", "/api/v1/admin/models/{id}", "更新模型",
       "改价格只影响后续计量，不回算历史 model_usage。",
       "ADMIN", perm="model:write", body="AdminModelUpsertRequest", resp="AdminModelDto",
       errors=["2001", "2002", "1004", "1001", "2012"],
       path_params=[P_ID], rate="admin.write", tags=["后台模型"]),
    _e(C, "POST", "/api/v1/admin/models/{id}/test", "模型连通性测试",
       "发起最小真实请求（默认 prompt='ping'）。返回耗时、HTTP 状态、归一化结果与"
       "**脱敏后的原始错误**（折叠展示，不含密钥）。",
       "ADMIN", perm="model:write", body="ModelTestRequest", resp="ModelTestResult",
       errors=["2001", "2002", "1004", "1601", "1602", "1603", "1607", "1611", "1005"],
       path_params=[P_ID], rate="admin.model_test", tags=["后台模型"]),
    _e(C, "GET", "/api/v1/admin/model-failures", "调用失败记录",
       "来自 model_usage 中 status=FAILED 的记录。**不含 prompt 与回复内容**。",
       "ADMIN", perm="model:read", resp="ModelFailureList", errors=["2001", "2002"],
       query=[F("modelCode", "string", "按模型过滤", req=False),
              F("errorCode", "string", "按错误码过滤", req=False),
              F("from", "string", "开始时间", req=False, fmt="date-time"),
              F("to", "string", "结束时间", req=False, fmt="date-time")],
       page="OFFSET", rate="admin.read", tags=["后台模型"]),
)

# =========================================================================== #
# 27. 系统配置
# =========================================================================== #
C = 27
add(
    _e(C, "GET", "/api/v1/admin/dashboard/overview", "数据总览",
       "首页指标卡：用户数、今日活跃、Agent 数、今日消息数、今日 token、错误率、失败任务数、待执行注销数。",
       "ADMIN", perm="dashboard:read", resp="DashboardOverviewDto",
       errors=["2001", "2002"], rate="admin.read", tags=["系统配置"]),
    _e(C, "GET", "/api/v1/admin/dashboard/health", "系统运行状态",
       "探测 postgres / redis / object-storage / model-gateway 四类依赖。",
       "ADMIN", perm="system:read", resp="HealthDto", errors=["2001", "2002"],
       rate="admin.read", tags=["系统配置"]),
    _e(C, "GET", "/api/v1/admin/system-config", "系统配置列表",
       "按 group 分组返回。**is_secret=true 的值永远返回 '***'**。",
       "ADMIN", perm="config:read", resp="ConfigList", errors=["2001", "2002"],
       query=[F("groupName", "string", "按分组过滤", req=False)],
       rate="admin.read", tags=["系统配置"]),
    _e(C, "PUT", "/api/v1/admin/system-config", "批量更新配置",
       "只允许改 editable=true 的项（2008）。类型必须匹配 value_type（2009）。"
       "每次变更写 system_config_history（含 reason 与 requestId）并刷新缓存。",
       "ADMIN", perm="config:write", body="ConfigUpdateRequest", resp="ConfigList",
       errors=["2001", "2002", "2008", "2009", "2012", "1001"],
       idem="按 configKey 覆盖（幂等）", rate="admin.write", tags=["系统配置"]),
    _e(C, "GET", "/api/v1/admin/system-config/history", "配置变更历史",
       "服务端分页倒序，可按 configKey 过滤。",
       "ADMIN", perm="config:read", resp="ConfigHistoryList", errors=["2001", "2002"],
       query=[F("configKey", "string", "按配置键过滤", req=False)],
       page="OFFSET", rate="admin.read", tags=["系统配置"]),
    _e(C, "GET", "/api/v1/admin/security-policy", "安全策略",
       "聚合 system_config.security.* 若干键，便于一屏编辑。",
       "ADMIN", perm="config:read", resp="SecurityPolicyDto", errors=["2001", "2002"],
       rate="admin.read", tags=["系统配置"]),
    _e(C, "PUT", "/api/v1/admin/security-policy", "更新安全策略",
       "改 token TTL / 锁定阈值 / IP 白名单。**改动立即生效**（配置缓存刷新）。",
       "ADMIN", perm="config:write", body="SecurityPolicyUpdateRequest", resp="SecurityPolicyDto",
       errors=["2001", "2002", "2009", "2012", "1001"],
       rate="admin.write", tags=["系统配置"]),
)

# =========================================================================== #
# 28. 异步任务
# =========================================================================== #
C = 28
add(
    _e(C, "GET", "/api/v1/admin/jobs", "任务列表",
       "按类型/状态/用户/时间筛选。**payload 只给键名，不给值**；错误信息已脱敏。",
       "ADMIN", perm="job:read", resp="JobList", errors=["2001", "2002"],
       query=[F("jobType", "string", "按类型过滤", req=False),
              F("status", "string", "按状态过滤", req=False,
                enum=["PENDING", "RUNNING", "SUCCESS", "FAILED", "DEAD", "CANCELLED"]),
              F("userId", "int64", "按用户过滤", req=False),
              F("from", "string", "创建时间起", req=False, fmt="date-time"),
              F("to", "string", "创建时间止", req=False, fmt="date-time")],
       page="OFFSET", rate="admin.read", tags=["任务"]),
    _e(C, "GET", "/api/v1/admin/jobs/{id}", "任务详情",
       "含各次执行日志（job_execution_log）。**不返回堆栈原文**，只给 stackDigest。",
       "ADMIN", perm="job:read", resp="JobDetailDto",
       errors=["1901", "2001", "2002", "1004"],
       path_params=[P_ID], rate="admin.read", tags=["任务"]),
    _e(C, "POST", "/api/v1/admin/jobs/{id}/retry", "重试任务",
       "仅 FAILED/DEAD 可重试（1902）；attempts 重置为 0 并重新入队。",
       "ADMIN", perm="job:write", body="JobRetryRequest", resp="JobDto",
       errors=["1901", "1902", "1903", "2001", "2002", "2012"],
       path_params=[P_ID], idem="重试会新增一次执行记录，不幂等（按钮需二次确认）",
       rate="admin.write", tags=["任务"]),
    _e(C, "GET", "/api/v1/admin/knowledge/jobs", "文档处理任务",
       "知识库解析/向量化任务视图（async_job 中 DOC_PARSE / DOC_EMBED 的子集）。",
       "ADMIN", perm="content:read", resp="JobList", errors=["2001", "2002"],
       page="OFFSET", rate="admin.read", tags=["任务"]),
    _e(C, "GET", "/api/v1/admin/knowledge/storage", "知识库存储统计",
       "按空间聚合文档数、切片数、占用字节。**不含文档正文**。",
       "ADMIN", perm="content:read", page_items="KnowledgeStorageDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["任务"]),
    _e(C, "GET", "/api/v1/admin/cleanup-tasks", "媒体清理任务",
       "media_cleanup_task 列表，含 before_count / after_count（SQ-07）。",
       "ADMIN", perm="content:read", page_items="CleanupTaskDto", page="OFFSET",
       errors=["2001", "2002"],
       rate="admin.read", tags=["任务"]),
)

# =========================================================================== #
# 29. 审计日志
# =========================================================================== #
C = 29
add(
    _e(C, "GET", "/api/v1/admin/audit-logs", "审计日志列表",
       "按操作者/动作/资源/时间筛选。**detail 字段按白名单裁剪后返回**，"
       "任何情况下不得含聊天、记忆、文档正文（C7/D-011）。",
       "ADMIN", perm="audit:read", resp="AuditLogList", errors=["2001", "2002"],
       query=[F("actorType", "string", "按操作者类型过滤", req=False,
                enum=["USER", "ADMIN", "SYSTEM"]),
              F("actorId", "int64", "按操作者 ID 过滤", req=False),
              F("action", "string", "按动作过滤，如 QUOTA_ADJUST", req=False),
              F("resourceType", "string", "按资源类型过滤", req=False),
              F("from", "string", "时间起", req=False, fmt="date-time"),
              F("to", "string", "时间止", req=False, fmt="date-time")],
       page="OFFSET", rate="admin.read", tags=["审计"]),
    _e(C, "GET", "/api/v1/admin/audit-logs/{id}", "审计详情",
       "返回完整 detail（已脱敏）与 UA。",
       "ADMIN", perm="audit:read", resp="AuditLogDetailDto",
       errors=["1004", "2001", "2002"],
       path_params=[P_ID], rate="admin.read", tags=["审计"]),
)

# =========================================================================== #
# 30. 数据删除
# =========================================================================== #
C = 30
add(
    _e(C, "POST", "/api/v1/account/deletion-request", "提交账号注销申请",
       "校验密码 → 写 data_deletion_request(scope=ACCOUNT, status=COOLING, execute_at=now()+7d) "
       "→ app_user.status=PENDING_DELETION → 吊销全部会话。**7 天冷静期内可撤销**。"
       "到期由每日 DeletionSweepJob 执行：业务数据物理删除，三张事实表脱敏保留 3 年（D-041）。",
       "USER", body="AccountDeletionRequest", resp="AccountDeletionResponse", status=202,
       errors=["1907", "1906", "1102", "1001", "1002"],
       idem="已有 COOLING 申请时返回 1906（不重复创建）",
       rate="auth.password", tags=["数据删除"]),
    _e(C, "GET", "/api/v1/account/deletion-request", "查询注销申请状态",
       "PENDING_DELETION 状态下仍可调用（1103 例外），用于展示冷静期剩余时间。",
       "USER", resp="AccountDeletionResponse",
       errors=["1904", "1004", "1002"], rate="user.read", tags=["数据删除"]),
    _e(C, "POST", "/api/v1/account/deletion-request/cancel", "撤销注销申请",
       "仅在 COOLING 阶段可撤销（1905 表示已开始执行，不可逆）。"
       "撤销后 data_deletion_request.status=CANCELLED，app_user.status=ACTIVE。",
       "USER", resp="AccountDeletionResponse",
       errors=["1904", "1905", "1002"], idem="已撤销再撤销返回当前状态（幂等）",
       rate="user.write", tags=["数据删除"]),
    _e(C, "POST", "/api/v1/account/export-request", "发起数据导出",
       "异步生成用户数据导出包（资料/设置/Agent/记忆/会话与消息/知识文档清单/媒体清单），"
       "写入对象存储后由 GET 提供预签名下载链接。包内**不含密码哈希与 TOTP 密钥**，"
       "也不含其它用户数据；媒体与知识文档只导出元信息清单。产物保留 7 天。",
       "USER", resp="ExportRequestView", status=202,
       errors=["1002", "1001"],
       idem="已有进行中（PROCESSING）的导出任务时返回该任务，不重复创建",
       rate="user.write", tags=["数据删除"]),
    _e(C, "GET", "/api/v1/account/export-request", "查询数据导出状态",
       "返回最近一次导出的状态；从未发起过时 data 为 null。status=READY 时带 downloadUrl"
       "（每次现签、有效期 10 分钟）；超过保留期（7 天）回 status=EXPIRED 且无下载链接。",
       "USER", resp="ExportRequestView",
       errors=["1002"], rate="user.read", tags=["数据删除"]),
    _e(C, "GET", "/api/v1/admin/deletion-requests", "注销申请列表",
       "按状态筛选，含分步执行进度（stepStatus）。**用户邮箱脱敏**。",
       "ADMIN", perm="deletion:read", resp="DeletionRequestList",
       errors=["2001", "2002"], page="OFFSET", rate="admin.read", tags=["数据删除"]),
    _e(C, "POST", "/api/v1/admin/deletion-requests/{id}/execute", "立即执行注销",
       "跳过冷静期强制执行（仅 SUPER_ADMIN）。执行前二次确认 + reason。"
       "执行内容见 database/scripts/anonymize_and_purge_account.sql。",
       "ADMIN", perm="deletion:write", body="DeletionExecuteRequest", resp="DeletionRequestDto", status=202,
       errors=["1904", "1905", "2012", "2001", "2002", "2006"],
       path_params=[P_ID], idem="已有 RUNNING/SUCCEEDED 时返回 1905",
       rate="admin.write", tags=["数据删除"]),
)

# =========================================================================== #
# 幂等语义补全
#
# 每个写接口都必须在 API_SPEC 里说清「重复调用会怎样」。这里统一补齐：既包括
# 真正需要 Idempotency-Key 的强幂等接口（已在定义处标注），也包括「天然幂等」
# 「靠唯一索引兜底」「确实非幂等」三类。集中在这里而不是散落在每条定义里，
# 是为了让审阅者一眼看完所有写接口的幂等口径。
# =========================================================================== #
_IDEM = {
    ("POST", "/api/v1/auth/resend-verification"):
        "同一邮箱 60 秒内重复提交只投递一封（Redis 节流）；响应恒为成功",
    ("POST", "/api/v1/auth/login"):
        "非幂等：每次成功登录新建一条 user_session（同一 deviceId 复用设备记录，但会话独立）",
    ("POST", "/api/v1/auth/forgot-password"):
        "同一邮箱 60 秒内只投递一封（Redis 节流）；响应恒为成功",
    ("POST", "/api/v1/auth/reset-password"):
        "reset token 一次性消费：重复提交返回 1110",
    ("PUT", "/api/v1/auth/password"):
        "重复提交同一请求会因旧密码已失效返回 1907（客户端应视为已成功）",
    ("DELETE", "/api/v1/auth/sessions/{id}"):
        "幂等：会话已吊销时返回成功",
    ("DELETE", "/api/v1/auth/sessions"):
        "幂等：全部吊销后重复调用返回成功",
    ("PATCH", "/api/v1/me/profile"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("PATCH", "/api/v1/me/settings"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("DELETE", "/api/v1/devices/{id}"):
        "幂等：设备已解绑时返回成功",
    ("PATCH", "/api/v1/agents/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("DELETE", "/api/v1/agents/{id}"):
        "幂等：已归档/已删除再删返回成功（软删，不物理删除）",
    ("POST", "/api/v1/agents/{id}/restore"):
        "幂等：已恢复再恢复返回成功",
    ("POST", "/api/v1/conversations"):
        "非幂等：每次调用新建一个会话，客户端须自行防重复点击",
    ("PATCH", "/api/v1/conversations/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("POST", "/api/v1/conversations/{id}/unarchive"):
        "幂等：未归档时返回成功",
    ("DELETE", "/api/v1/conversations/{id}"):
        "幂等：已删除再删返回成功",
    ("DELETE", "/api/v1/messages/{id}"):
        "幂等：已删除再删返回成功",
    ("POST", "/api/v1/agents/{id}/memories/search"):
        "天然幂等（只读检索，不写入 retrieval_log 之外的状态）",
    ("POST", "/api/v1/knowledge/spaces"):
        "非幂等：每次调用新建一个空间（同名允许，以 id 区分）",
    ("DELETE", "/api/v1/knowledge/spaces/{id}"):
        "幂等：已删除再删返回成功",
    ("DELETE", "/api/v1/knowledge/documents/{id}"):
        "幂等：已删除再删返回成功",
    ("POST", "/api/v1/knowledge/search"):
        "天然幂等（只读检索）",
    ("DELETE", "/api/v1/media/{id}"):
        "幂等：已删除再删返回成功",
    ("PATCH", "/api/v1/agents/{id}/model-configs/{purpose}"):
        "幂等：按 (agentId, purpose) upsert，同一请求体重复提交结果一致",
    ("DELETE", "/api/v1/api-keys/{id}"):
        "幂等：已删除再删返回成功",
    ("PATCH", "/api/v1/admin/subscription-plans/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("POST", "/api/v1/admin/auth/login"):
        "非幂等：每次成功登录新建一条管理员会话",
    ("POST", "/api/v1/admin/auth/refresh"):
        "refresh token 一次性消费：重放返回 1107 并吊销该管理员会话",
    ("POST", "/api/v1/admin/auth/logout"):
        "幂等：已吊销时返回成功",
    ("PUT", "/api/v1/admin/me/password"):
        "重复提交同一请求会因旧密码已失效返回 1907",
    ("POST", "/api/v1/admin/admins"):
        "非幂等：username 唯一索引兜底，重复提交返回 1006",
    ("PATCH", "/api/v1/admin/admins/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("DELETE", "/api/v1/admin/users/{id}/devices/{did}"):
        "幂等：已解绑再解绑返回成功",
    ("PATCH", "/api/v1/admin/model-providers/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("PATCH", "/api/v1/admin/models/{id}"):
        "幂等：部分字段覆盖，同一请求体重复提交结果一致",
    ("POST", "/api/v1/admin/models/{id}/test"):
        "非幂等：每次都真实调用一次上游（消耗供应商额度），客户端须防抖",
    ("PUT", "/api/v1/admin/security-policy"):
        "幂等：全量覆盖语义，同一请求体重复提交结果一致",
}

_applied = 0
for _ep in ENDPOINTS:
    _key = (_ep["method"], _ep["path"])
    if _key in _IDEM and not _ep["idem"]:
        _ep["idem"] = _IDEM[_key]
        _applied += 1

# 只读接口不必逐条写 idem（API_SPEC 里 GET 默认渲染为「天然幂等（只读）」），
# 但下面这些 POST 语义上是只读的，已在 _IDEM 里显式写明。
assert _applied == len(_IDEM), "以下幂等补全没命中接口：%s" % (
    sorted(set(_IDEM) - {(_ep["method"], _ep["path"]) for _ep in ENDPOINTS}),)
