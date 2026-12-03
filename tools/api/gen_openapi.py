#!/usr/bin/env python3
"""从 api_schemas.py + api_endpoints.py + api_errors.py 生成阶段 4 的四份交付物。

用法（仓库根目录）：
    python3 tools/api/gen_openapi.py            # 生成全部
    python3 tools/api/gen_openapi.py --check     # 只校验不写文件（CI 用）

产物：
    docs/04-api/OPENAPI.yaml
    docs/04-api/ERROR_CODES.md
    docs/04-api/API_SPEC.md
    docs/04-api/API_EXAMPLES.md

设计原则：**接口只在这里定义一次**。三份文档 + OpenAPI 全部由同一份源数据派生，
因此「路径 ↔ 规范 ↔ 错误码 ↔ 权限码」不可能互相漂移。任何手工改 docs/04-api/ 下
生成物的行为都会被 --check 检出。
"""

import json
import os
import sys
from collections import OrderedDict, defaultdict

import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from api_errors import (ERRORS, BY_CODE, SEGMENTS, segment_of,  # noqa: E402
                        EXEMPT_CODES, GLOBAL_CODES, JOB_RESULT_CODES,
                        DEFENSIVE_CODES)
from api_endpoints import ENDPOINTS, RATE_POLICIES  # noqa: E402
from api_schemas import SCHEMAS  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
OUT = os.path.join(ROOT, "docs", "04-api")

CAT_NAMES = {
    1: "用户认证", 2: "用户资料", 3: "用户设备", 4: "Agent 管理", 5: "Agent 人格",
    6: "Agent 成长", 7: "对话", 8: "消息", 9: "流式响应", 10: "记忆管理",
    11: "记忆确认", 12: "记忆删除", 13: "知识库", 14: "文件上传", 15: "图片分析",
    16: "音频转写", 17: "语音生成", 18: "模型管理", 19: "API Key 管理",
    20: "模型切换", 21: "额度", 22: "资源使用", 23: "订阅", 24: "管理员认证",
    25: "用户管理", 26: "模型管理后台", 27: "系统配置", 28: "异步任务",
    29: "审计日志", 30: "数据删除",
}

SCHEMA_BY_NAME = {s["name"]: s for s in SCHEMAS}

# 字段上的内联枚举若与某个共享枚举组件的取值集合完全一致，就改为 $ref 引用它，
# 这样「枚举只在 api_schemas.py 定义一次」，也避免组件被判定为未使用。
ENUM_BY_VALUES = {tuple(v for v, _ in s["values"]): s["name"]
                  for s in SCHEMAS if s["kind"] == "enum"}


# --------------------------------------------------------------------------- #
# JSON Schema 片段构造
# --------------------------------------------------------------------------- #
def f_schema(f):
    """把字段描述转成 OpenAPI 3.0 schema 片段。

    注意 OpenAPI 3.0 的两条硬约束（redocly 会报 error）：
    - `nullable` 必须与 `type` 同时出现（`allOf` + `nullable` 也不行）；
    - `$ref` 的兄弟属性会被静默丢弃，所以带说明的引用必须包成 `allOf`。
    """
    if f.type == "any":
        # any 天然可为 null，不写 nullable
        return {}
    if f.ref and f.type != "object":
        # 显式指定共享枚举/共享组件：即便字段声明成 string 也改走 $ref，
        # 用于取值集合与别的枚举撞车、无法靠 ENUM_BY_VALUES 自动匹配的场景。
        return {"allOf": [{"$ref": "#/components/schemas/" + f.ref}]}
    if f.type == "object":
        if f.ref:
            return {"$ref": "#/components/schemas/" + f.ref}
        s = {"type": "object"}
    elif f.type == "array":
        s = {"type": "array"}
        if f.items in SCHEMA_BY_NAME:
            s["items"] = {"$ref": "#/components/schemas/" + f.items}
        elif f.items in ("string", "int32", "int64", "number", "boolean"):
            s["items"] = {"type": {"int32": "integer", "int64": "integer"}.get(f.items, f.items)}
            if f.items == "int32":
                s["items"]["format"] = "int32"
            if f.items == "int64":
                s["items"]["format"] = "int64"
        else:
            s["items"] = {}
    else:
        s = {"type": {"int32": "integer", "int64": "integer"}.get(f.type, f.type)}
        if f.type == "int32":
            s["format"] = "int32"
        elif f.type == "int64":
            s["format"] = "int64"
        elif f.type == "number":
            s["format"] = "double"
        if f.fmt:
            s["format"] = f.fmt

    if f.enum:
        shared = ENUM_BY_VALUES.get(tuple(f.enum))
        if shared and s.get("type") == "string":
            return {"allOf": [{"$ref": "#/components/schemas/" + shared}]}
        s["enum"] = list(f.enum)
    if f.min is not None:
        s["minLength" if s.get("type") == "string" else "minimum"] = f.min
    if f.max is not None:
        s["maxLength" if s.get("type") == "string" else "maximum"] = f.max
    if f.example is not None:
        s["example"] = f.example
    if f.nullable:
        s["nullable"] = True
    return s


def object_schema(o):
    props = OrderedDict()
    required = []
    for f in o["fields"]:
        sc = f_schema(f)
        if "$ref" in sc:
            # 带说明的引用必须包成 allOf，否则 description 会被丢弃
            sc = {"allOf": [sc], "description": f.desc}
        else:
            sc["description"] = f.desc
        props[f.name] = sc
        if f.req:
            required.append(f.name)
    s = {"type": "object", "description": o["desc"], "properties": props}
    if required:
        s["required"] = required
    return s


def enum_schema(e):
    s = {"type": "string", "description": e["desc"],
         "enum": [v for v, _ in e["values"]]}
    s["x-enum-descriptions"] = {v: d for v, d in e["values"]}
    return s


def build_components():
    schemas = OrderedDict()
    for s in SCHEMAS:
        if s.get("extra", {}).get("doc_only"):
            continue  # 只进 API_SPEC 的数据模型章节，不做 OpenAPI component
        schemas[s["name"]] = object_schema(s) if s["kind"] == "object" else enum_schema(s)

    # 列表接口的分页包装：从 page_items 派生强类型包装，避免所有列表共用
    # 一个 items: any 的 CursorPage（那等于没有契约）。
    for ep in ENDPOINTS:
        name = ep["resp"]
        if not name or not name.startswith(("CursorPageOf", "OffsetPageOf")):
            continue
        if name in schemas:
            continue
        elem = ep["page_items"]
        kind = "游标分页（不返回总数）" if name.startswith("CursorPage") else "服务端分页"
        props = OrderedDict()
        props["items"] = {"type": "array", "description": "当前页数据",
                          "items": {"$ref": "#/components/schemas/" + elem}}
        if name.startswith("CursorPage"):
            props["nextCursor"] = {"type": "string", "nullable": True,
                                   "description": "下一页游标；null 表示已到末页"}
            props["hasMore"] = {"type": "boolean",
                                "description": "是否还有更多（不计算 total，避免 COUNT(*)）"}
            req = ["items", "hasMore"]
        else:
            props["total"] = {"type": "integer", "format": "int64",
                              "description": "符合条件的总条数（后台允许 COUNT，需配合索引）"}
            props["page"] = {"type": "integer", "format": "int32", "description": "当前页码，从 1 起"}
            props["size"] = {"type": "integer", "format": "int32", "description": "每页大小"}
            req = ["items", "total", "page", "size"]
        schemas[name] = {"type": "object",
                         "description": "%s 的%s包装" % (elem, kind),
                         "required": req, "properties": props}

    # 通用错误响应体
    schemas["ErrorResponse"] = {
        "type": "object",
        "description": "业务错误响应（与 ApiResponse 同构，data 为校验明细或 null）",
        "required": ["code", "message", "requestId", "timestamp"],
        "properties": {
            "code": {"type": "string", "description": "业务码（见 ERROR_CODES.md）", "example": "1001"},
            "message": {"type": "string", "description": "面向用户的中文提示"},
            "data": {"type": "object", "nullable": True,
                     "description": "校验明细（INVALID_PARAM 时为 ValidationDetail，其余为 null）"},
            "requestId": {"type": "string", "description": "请求追踪 ID"},
            "timestamp": {"type": "integer", "format": "int64"},
        },
    }

    parameters = OrderedDict()
    parameters["X-Request-Id"] = {
        "name": "X-Request-Id", "in": "header", "required": False,
        "description": "客户端可选传入的追踪 ID；不传则由服务端生成。响应头同名字段回显。",
        "schema": {"type": "string", "maxLength": 64},
    }
    parameters["Idempotency-Key"] = {
        "name": "Idempotency-Key", "in": "header", "required": True,
        "description": "幂等键（客户端生成的 UUID）。同一 key 在窗口期内重复提交返回首次结果；"
                       "携带不同请求体则返回 1012。",
        "schema": {"type": "string", "minLength": 8, "maxLength": 128},
    }
    parameters["Last-Event-ID"] = {
        "name": "Last-Event-ID", "in": "header", "required": False,
        "description": "SSE 断线续传：上次收到的事件序号。",
        "schema": {"type": "string"},
    }
    # 按 HTTP 状态码聚合错误响应：只输出真正被某个接口声明过的状态码，
    # 否则会出现「定义了但没人引用」的孤儿组件。
    used_statuses = {BY_CODE[c][2] for ep in ENDPOINTS for c in ep["errors"] if c in BY_CODE}
    responses = OrderedDict()
    by_status = defaultdict(list)
    for code, const, http, msg, retry, cond in ERRORS:
        if code == "0" or http not in used_statuses:
            continue
        by_status[http].append((code, const, msg))

    for http, items in sorted(by_status.items()):
        desc = "；".join("%s %s" % (c, n) for c, n, _ in items)
        responses["Error%d" % http] = {
            "description": desc,
            "headers": {
                "X-Request-Id": {"description": "请求追踪 ID", "schema": {"type": "string"}},
                "Retry-After": {"description": "建议重试间隔（秒），仅 429/503 返回",
                                "schema": {"type": "integer"}},
            },
            "content": {"application/json": {
                "schema": {"$ref": "#/components/schemas/ErrorResponse"}}},
        }

    security_schemes = OrderedDict()
    security_schemes["userAuth"] = {
        "type": "http", "scheme": "bearer", "bearerFormat": "JWT",
        "description": "端用户 token。JWT，aud=USER，有效期 900s，密钥 JWT_USER_SECRET。"
                       "**访问 /api/v1/admin/** 一律 401（2001）**。",
    }
    security_schemes["adminAuth"] = {
        "type": "http", "scheme": "bearer", "bearerFormat": "JWT",
        "description": "管理员 token。JWT，aud=ADMIN，有效期 900s，密钥 JWT_ADMIN_SECRET（与端用户不同）。"
                       "端用户 token 无法用于后台域。",
    }

    return {"schemas": schemas, "parameters": parameters,
            "responses": responses, "securitySchemes": security_schemes}


# --------------------------------------------------------------------------- #
# 路径
# --------------------------------------------------------------------------- #
def op_id(ep):
    raw = ep["method"].lower() + "_" + ep["path"].replace("/api/v1", "").strip("/")
    out = []
    for ch in raw:
        if ch.isalnum():
            out.append(ch)
        elif ch in "/-_{}":
            out.append("_" if ch in "/-{}" else ch)
    s = "".join(out)
    while "__" in s:
        s = s.replace("__", "_")
    return s.strip("_")


def build_operation(ep):
    op = OrderedDict()
    op["operationId"] = op_id(ep)
    op["tags"] = ep["tags"] or [CAT_NAMES[ep["cat"]]]
    op["summary"] = ep["summary"]
    op["description"] = ep["desc"]

    if ep["auth"] == "USER":
        op["security"] = [{"userAuth": []}]
    elif ep["auth"] == "ADMIN":
        op["security"] = [{"adminAuth": []}]
    else:
        op["security"] = []

    if ep["perm"]:
        op["description"] += "\n\n**权限要求**：`%s`" % ep["perm"]

    params = []
    for f in ep["path_params"]:
        params.append({
            "name": f.name, "in": "path", "required": True,
            "description": f.desc,
            "schema": f_schema(dict(f.__class__.__dict__ and {})) if False else _param_schema(f),
        })
    for f in ep["query"]:
        params.append({
            "name": f.name, "in": "query", "required": f.req,
            "description": f.desc, "schema": _param_schema(f),
        })
    params.append({"$ref": "#/components/parameters/X-Request-Id"})
    if ep["idem"] and "必填" in ep["idem"]:
        params.append({"$ref": "#/components/parameters/Idempotency-Key"})
    if ep["produces"] == "text/event-stream":
        params.append({"$ref": "#/components/parameters/Last-Event-ID"})
    op["parameters"] = params

    if ep["body"]:
        s = SCHEMA_BY_NAME.get(ep["body"])
        op["requestBody"] = {
            "required": True,
            "description": s["desc"] if s else ep["body"],
            "content": {"application/json": {
                "schema": {"$ref": "#/components/schemas/" + ep["body"]}}},
        }

    # 成功响应
    status = str(ep["status"])
    resp = OrderedDict()
    if ep["produces"] == "text/event-stream":
        resp[status] = {
            "description": "SSE 流。事件类型 meta / delta / usage / done / error，"
                           "每 15 秒一个 `:keepalive` 注释行。",
            "headers": {
                "X-Request-Id": {"description": "请求追踪 ID", "schema": {"type": "string"}},
                "Cache-Control": {"description": "固定 no-cache", "schema": {"type": "string"}},
                "Connection": {"description": "固定 keep-alive", "schema": {"type": "string"}},
            },
            "content": {"text/event-stream": {
                "schema": {"type": "string",
                           "description": "SSE 帧流；每条事件形如 `id: 12\\nevent: delta\\ndata: {\"text\":\"...\"}\\n\\n`"}}},
        }
    else:
        wrapper = {"code": {"type": "string", "example": "0"},
                   "message": {"type": "string", "example": "成功"},
                   "requestId": {"type": "string"},
                   "timestamp": {"type": "integer", "format": "int64"}}
        if ep["resp"]:
            if ep["resp"] in COMPONENTS["schemas"]:
                wrapper["data"] = {"$ref": "#/components/schemas/" + ep["resp"]}
            else:
                raise KeyError("接口 %s %s 的 resp=%r 既不在 SCHEMAS 也不是分页包装"
                               % (ep["method"], ep["path"], ep["resp"]))
        else:
            wrapper["data"] = {"type": "object", "nullable": True, "description": "无数据（恒为 null）"}
        props = OrderedDict()
        for k in ("code", "message", "data", "requestId", "timestamp"):
            if k in wrapper:
                props[k] = wrapper[k]
        schema = {"type": "object", "required": ["code", "message", "requestId", "timestamp"],
                  "properties": props}
        resp[status] = {
            "description": "成功",
            "headers": {"X-Request-Id": {"description": "请求追踪 ID", "schema": {"type": "string"}}},
            "content": {"application/json": {"schema": schema}},
        }

    # 错误响应
    statuses = sorted({BY_CODE[c][2] for c in ep["errors"] if c in BY_CODE})
    for st in statuses:
        key = "Error%d" % st
        if key in COMPONENTS["responses"]:
            resp[str(st)] = {"$ref": "#/components/responses/" + key}
    op["responses"] = resp
    return op


def _param_schema(f):
    """参数用的 schema（不带 description，description 放在参数上）。"""
    if f.type == "array":
        return {"type": "array", "items": {"type": "string"}}
    t = {"int32": ("integer", "int32"), "int64": ("integer", "int64"),
         "number": ("number", "double")}.get(f.type, (f.type, None))
    s = {"type": t[0]}
    if t[1]:
        s["format"] = t[1]
    if f.fmt:
        s["format"] = f.fmt
    if f.enum:
        s["enum"] = list(f.enum)
    if f.min is not None and t[0] in ("integer", "number"):
        s["minimum"] = f.min
    if f.max is not None and t[0] in ("integer", "number"):
        s["maximum"] = f.max
    return s


COMPONENTS = build_components()


def build_paths():
    paths = OrderedDict()
    for ep in ENDPOINTS:
        p = ep["path"]
        if p not in paths:
            paths[p] = OrderedDict()
        paths[p][ep["method"].lower()] = build_operation(ep)
    return paths


def build_document():
    paths = build_paths()
    tags = []
    seen = set()
    for ep in ENDPOINTS:
        for t in (ep["tags"] or [CAT_NAMES[ep["cat"]]]):
            if t not in seen:
                seen.add(t)
                tags.append({"name": t, "description": "覆盖 m00002 第七章第 %d 类接口：%s"
                             % (ep["cat"], CAT_NAMES[ep["cat"]])})
    doc = OrderedDict()
    doc["openapi"] = "3.0.3"
    doc["info"] = OrderedDict([
        ("title", "DIEWEI API"),
        ("version", "1.0.0"),
        ("description",
         "DIEWEI（AI 陪伴 Agent）对外 RESTful API。App 与 Web 管理后台**共用同一套契约**。\n\n"
         "## 通用约定\n\n"
         "- 统一前缀 `/api/v1`；App 走 `/api/v1/**`，后台走 `/api/v1/admin/**`。\n"
         "- 除 SSE 外，所有响应都是 `ApiResponse` 包装：`{code, message, data, requestId, timestamp}`。\n"
         "- `code=\"0\"` 表示成功；非 0 见 `ERROR_CODES.md`。HTTP 状态码同时正确设置。\n"
         "- 所有时间字段为 **UTC ISO-8601**（`2026-12-03T05:21:00Z`），服务端不返回本地时区。\n"
         "- 所有 ID 为 int64；客户端须用 64 位整数（JS 侧用 string 承载）。\n"
         "- 分页：用户端列表统一 **游标分页**（`nextCursor` + `hasMore`，不返回 total）；"
         "后台列表用 **服务端分页**（`page`/`size`/`total`）。\n"
         "- 幂等：写接口通过 `Idempotency-Key` 头实现（Redis SETNX + DB 唯一索引双保险）。\n"
         "- 租户隔离：`tenant_id` / `user_id` **一律由服务端从 token 解析**，绝不接受请求体传入。\n"
         "- 越权访问统一返回 `1004 NOT_FOUND`，不泄露资源存在性。\n"),
        ("contact", {"name": "DIEWEI 后端", "url": "https://example.invalid"}),
        ("license", {"name": "Proprietary", "url": "https://example.invalid/license"}),
    ])
    doc["servers"] = [
        {"url": "http://127.0.0.1:8080", "description": "本地开发"},
        {"url": "https://api.example.invalid", "description": "生产（占位域名，部署前替换）"},
    ]
    doc["tags"] = tags
    doc["paths"] = paths
    doc["components"] = COMPONENTS
    return doc


# --------------------------------------------------------------------------- #
# ERROR_CODES.md
# --------------------------------------------------------------------------- #
def gen_error_codes():
    lines = []
    a = lines.append
    a("# DIEWEI 错误码表")
    a("")
    a("> 本文件由 `tools/api/gen_openapi.py` 从 `tools/api/api_errors.py` 生成，**请勿手工编辑**。")
    a("> 修改错误码请改源文件后重新生成：`python3 tools/api/gen_openapi.py`。")
    a("")
    a("## 0. 约定")
    a("")
    a("1. **业务码与 HTTP 状态码同时设置**。客户端应优先读 `code`，`HTTP status` 只用于代理/网关层的快速判断。")
    a("2. 响应体固定为 `ApiResponse`：`{code, message, data, requestId, timestamp}`。")
    a("3. `message` 是**面向用户的中文文案**，客户端可直接展示；不得包含堆栈、SQL、内部路径。")
    a("4. `requestId` 贯穿日志、`model_usage.request_id`、`audit_log.request_id`，报障时提供它即可定位。")
    a("5. 新增错误码必须同时更新本文件与 `ErrorCode` 枚举（`docs/02-architecture/MODULE_DESIGN.md` §2.3），"
      "并在对应接口的 `errors` 中登记——`gen_openapi.py --check` 会做双向校验。")
    a("6. **越权一律 `1004`**（不是 1003）。`1003` 只用于「已认证但缺少该操作所需的能力/权限码」。")
    a("")
    a("## 1. 区段划分")
    a("")
    a("| 区段 | 含义 | 数量 |")
    a("| --- | --- | --- |")
    for key, title, lo, hi in SEGMENTS:
        n = sum(1 for e in ERRORS if e[0] != "0" and lo <= int(e[0]) <= hi)
        a("| `%s` | %s | %d |" % (key, title, n))
    a("")
    a("合计 **%d** 个错误码（不含成功码 `0`）。" % sum(1 for e in ERRORS if e[0] != "0"))
    a("")
    a("## 2. 全量错误码")
    a("")
    for key, title, lo, hi in SEGMENTS:
        items = [e for e in ERRORS if e[0] != "0" and lo <= int(e[0]) <= hi]
        if not items:
            continue
        a("### %s %s" % (key, title))
        a("")
        a("| 业务码 | 常量名 | HTTP | 用户可见文案 | 可重试 | 触发条件与处理建议 |")
        a("| --- | --- | --- | --- | --- | --- |")
        for code, const, http, msg, retry, cond in items:
            a("| `%s` | `%s` | %d | %s | %s | %s |"
              % (code, const, http, msg, "是" if retry else "否", cond))
        a("")
    a("## 3. 成功码")
    a("")
    a("| 业务码 | 常量名 | HTTP | 说明 |")
    a("| --- | --- | --- | --- |")
    for code, const, http, msg, retry, cond in ERRORS:
        if code == "0":
            a("| `%s` | `%s` | 按接口 | %s |" % (code, const, cond))
    a("")
    a("## 4. 框架级与特殊错误码")
    a("")
    a("以下三类**不在任何接口的 `errors` 中逐条登记**，但客户端必须能处理。")
    a("")
    a("### 4.1 框架级（任何接口都可能返回）")
    a("")
    a("由全局异常处理器、过滤器链与网关统一产出，不属于某个业务接口。")
    a("")
    a("| 业务码 | 常量名 | HTTP | 文案 | 说明 |")
    a("| --- | --- | --- | --- | --- |")
    for c in GLOBAL_CODES:
        e = BY_CODE[c]
        a("| `%s` | `%s` | %d | %s | %s |" % (e[0], e[1], e[2], e[3], _cell(e[5])))
    a("")
    a("### 4.2 异步任务结果码（不出现在 HTTP 响应里）")
    a("")
    a("写入 `async_job.result` 或 `error_message`，由任务/文档查询接口作为 `data` 字段返回。")
    a("")
    a("| 业务码 | 常量名 | 文案 | 说明 |")
    a("| --- | --- | --- | --- |")
    for c in JOB_RESULT_CODES:
        e = BY_CODE[c]
        a("| `%s` | `%s` | %s | %s |" % (e[0], e[1], e[3], _cell(e[5])))
    a("")
    a("### 4.3 防御性错误码")
    a("")
    a("正常流程不会触发，仅作越权/违规访问的兜底。若客户端收到，说明服务端存在代码违规，应报障。")
    a("")
    a("| 业务码 | 常量名 | HTTP | 文案 | 说明 |")
    a("| --- | --- | --- | --- | --- |")
    for c in DEFENSIVE_CODES:
        e = BY_CODE[c]
        a("| `%s` | `%s` | %d | %s | %s |" % (e[0], e[1], e[2], e[3], _cell(e[5])))
    a("")
    a("## 5. 按接口索引")
    a("")
    a("| # | 接口 | Method | Path | 可能返回的错误码 |")
    a("| --- | --- | --- | --- | --- |")
    for ep in ENDPOINTS:
        codes = ", ".join("`%s`" % c for c in ep["errors"]) or "—"
        a("| %d | %s | %s | `%s` | %s |"
          % (ep["cat"], ep["summary"], ep["method"], ep["path"], codes))
    a("")
    return "\n".join(lines)


# --------------------------------------------------------------------------- #
# API_SPEC.md
# --------------------------------------------------------------------------- #
def _cell(s):
    return (s or "—").replace("|", "\\|").replace("\n", " ")


def gen_api_spec():
    lines = []
    a = lines.append
    a("# DIEWEI API 接口规范")
    a("")
    a("> 本文件由 `tools/api/gen_openapi.py` 从 `tools/api/` 下的源数据生成，**请勿手工编辑**。")
    a("> 机器可读版本见同目录 `OPENAPI.yaml`；错误码见 `ERROR_CODES.md`；请求/响应示例见 `API_EXAMPLES.md`。")
    a("")
    a("## 0. 通用约定")
    a("")
    a("| 项 | 约定 |")
    a("| --- | --- |")
    a("| 基础路径 | `/api/v1` |")
    a("| 端用户域 | `/api/v1/**`（JWT `aud=USER`，密钥 `JWT_USER_SECRET`） |")
    a("| 管理后台域 | `/api/v1/admin/**`（JWT `aud=ADMIN`，密钥 `JWT_ADMIN_SECRET`，RBAC 到按钮级） |")
    a("| 响应包装 | `{code, message, data, requestId, timestamp}`；SSE 除外 |")
    a("| 时间格式 | UTC ISO-8601，如 `2026-12-03T05:21:00Z` |")
    a("| ID 类型 | int64（JS 客户端请用 string 承载，避免精度丢失） |")
    a("| 认证头 | `Authorization: Bearer <accessToken>` |")
    a("| 追踪头 | 请求可带 `X-Request-Id`；响应必回显 |")
    a("| 幂等头 | `Idempotency-Key: <uuid>`（标注为必填的写接口必须携带） |")
    a("| 分页（用户端） | 游标：`nextCursor` + `hasMore`，**不返回 total** |")
    a("| 分页（后台） | 服务端：`page` / `size` / `total` |")
    a("| 租户隔离 | `tenant_id`/`user_id` 由服务端从 token 解析，**不接受请求体传入** |")
    a("| 越权语义 | 统一 `1004 NOT_FOUND`，不泄露资源存在性 |")
    a("")
    a("### 0.1 限流策略")
    a("")
    a("| 策略键 | 阈值 | 说明 |")
    a("| --- | --- | --- |")
    for k, (v, d) in RATE_POLICIES.items():
        a("| `%s` | %s | %s |" % (k, v, d))
    a("")
    a("超限统一返回 `1005 RATE_LIMITED`（HTTP 429），并带 `Retry-After`。")
    a("")
    a("### 0.2 幂等机制")
    a("")
    a("写接口的幂等分两层（**双保险**）：")
    a("")
    a("1. **Redis SETNX**（快速失败，窗口期内命中直接返回首次结果）")
    a("2. **数据库唯一索引**（最终防线，Redis 挂掉也不会重复写入）")
    a("")
    a("| 场景 | 幂等键 | 窗口 |")
    a("| --- | --- | --- |")
    a("| 发送消息 / 重新生成 | `Idempotency-Key`（客户端 UUID） | 24 小时 |")
    a("| 后台调整额度 | `Idempotency-Key` | 1 小时 |")
    a("| 变更订阅 | `Idempotency-Key` | 1 小时 |")
    a("| 注册 | 邮箱唯一索引 | 永久 |")
    a("| 刷新令牌 | `token_family_id` + `refresh_token_hash`（一次性消费） | 永久 |")
    a("| 上传完成 | `document_id` + `etag` | 永久 |")
    a("| 任务提交 | `async_job.dedup_key` | 永久 |")
    a("")
    a("### 0.3 SSE 规范")
    a("")
    a("`GET /api/v1/conversations/{id}/messages/stream?ticket=...`，`Accept: text/event-stream`。")
    a("")
    a("| 事件 | data 结构 | 说明 |")
    a("| --- | --- | --- |")
    a("| `meta` | `{messageId, conversationId, seq, model}` | 首帧，告知助手消息已创建 |")
    a("| `delta` | `{text}` | 增量文本，可多次 |")
    a("| `usage` | `{inputTokens, outputTokens, estimated}` | 结算前发送 |")
    a("| `done` | `{finishReason, messageId}` | `finishReason` ∈ `stop`/`length`/`cancelled`/`error` |")
    a("| `error` | `{code, message}` | 生成失败；连接随后关闭 |")
    a("| （注释） | `:keepalive` | 每 15 秒一次，防中间层断连 |")
    a("")
    a("- `id:` 为事件序号，客户端可用 `Last-Event-ID` 或 `resumeMessageId` 续传（Redis 保留 1 小时）。")
    a("- **连接最长 10 分钟**，超时由客户端重建并带 `resumeMessageId`。")
    a("- SSE 阶段**不持有数据库事务**；chunk 双写 Redis 与 SSE，保证断线可回放。")
    a("- 单用户并发上限 3，实例信号量 150；超出返回 `1310`。")
    a("")
    a("---")
    a("")
    a("## 1. 接口总览")
    a("")
    a("| 类别 | 名称 | 接口数 |")
    a("| --- | --- | --- |")
    cnt = defaultdict(int)
    for ep in ENDPOINTS:
        cnt[ep["cat"]] += 1
    for c in sorted(cnt):
        a("| %d | %s | %d |" % (c, CAT_NAMES[c], cnt[c]))
    a("| | **合计** | **%d** |" % len(ENDPOINTS))
    a("")
    a("---")
    a("")

    for c in sorted(cnt):
        a("## %d. %s" % (c + 1, CAT_NAMES[c]))
        a("")
        for ep in [e for e in ENDPOINTS if e["cat"] == c]:
            auth = {"NONE": "无", "USER": "端用户 JWT", "ADMIN": "管理员 JWT"}[ep["auth"]]
            a("### %s `%s`" % (ep["method"], ep["path"]))
            a("")
            a("| 项 | 内容 |")
            a("| --- | --- |")
            a("| 功能 | %s |" % _cell(ep["summary"]))
            a("| 说明 | %s |" % _cell(ep["desc"]))
            a("| 认证 | %s |" % auth)
            if ep["perm"]:
                perm_txt = "`%s`" % ep["perm"]
            elif ep["auth"] == "ADMIN":
                perm_txt = "需管理员身份（`admin` audience）"
            elif ep["auth"] == "USER":
                perm_txt = "资源归属校验：`tenant_id` + `user_id` 必须与 token 一致，否则 `1004`"
            else:
                perm_txt = "公开接口（无需登录）"
            a("| 权限 | %s |" % perm_txt)
            if ep["path_params"]:
                a("| Path 参数 | %s |" % "；".join(
                    "`%s`（%s）" % (f.name, f.desc) for f in ep["path_params"]))
            else:
                a("| Path 参数 | 无 |")
            if ep["query"]:
                a("| Query 参数 | %s |" % "；".join(
                    "`%s`（%s%s）" % (f.name, f.desc, "" if f.req else "，可选") for f in ep["query"]))
            else:
                a("| Query 参数 | 无 |")
            a("| Request | %s |" % ("`%s`" % ep["body"] if ep["body"] else "无请求体"))
            a("| Response | %s |" % ("`%s`" % ep["resp"] if ep["resp"] else
                                      ("SSE 事件流" if ep["produces"] == "text/event-stream" else "无 data")))
            a("| 成功状态码 | %d |" % ep["status"])
            a("| 错误码 | %s |" % (", ".join("`%s`" % x for x in ep["errors"]) or "—"))
            if ep["idem"]:
                idem_txt = _cell(ep["idem"])
            elif ep["method"] == "GET":
                idem_txt = "天然幂等（只读）"
            else:
                idem_txt = "非幂等（重复调用会重复生效，客户端须自行防抖）"
            a("| 幂等要求 | %s |" % idem_txt)
            if ep["page"] == "CURSOR":
                page_txt = ("游标分页：`cursor`（上一页返回的 `nextCursor`）+ `limit`（默认 20，上限 100）；"
                            "返回 `items` / `nextCursor` / `hasMore`，**不返回总数**")
            elif ep["page"] == "OFFSET":
                page_txt = ("服务端分页：`page`（从 1 起）+ `size`（默认 20，上限 100）；"
                            "返回 `items` / `total` / `page` / `size`")
            else:
                page_txt = "无（不分页）"
            a("| 分页 | %s |" % page_txt)
            a("| 限流 | %s |" % (RATE_POLICIES[ep["rate"]][0] if ep["rate"] else "—"))
            a("")

    a("---")
    a("")
    a("## 32. 数据模型")
    a("")
    a("> 字段与 `docs/03-database/DATA_DICTIONARY.md` 对齐，但**不等于表结构**：Entity 不出 controller，"
      "这里只暴露必要字段（AGENTS §6）。")
    a("")
    for s in SCHEMAS:
        if s["kind"] == "enum":
            a("### %s" % s["name"])
            a("")
            a("%s" % s["desc"])
            a("")
            a("| 取值 | 含义 |")
            a("| --- | --- |")
            for v, d in s["values"]:
                a("| `%s` | %s |" % (v, d))
            a("")
    for s in SCHEMAS:
        if s["kind"] != "object":
            continue
        a("### %s" % s["name"])
        a("")
        a("%s" % s["desc"])
        a("")
        a("| 字段 | 类型 | 必填 | 说明 |")
        a("| --- | --- | --- | --- |")
        for f in s["fields"]:
            t = f.type
            if f.type == "array":
                t = "array<%s>" % (f.items or "any")
            if f.enum:
                t += " (" + "\\|".join(f.enum) + ")"
            if f.fmt:
                t += " `%s`" % f.fmt
            a("| `%s` | %s | %s | %s |"
              % (f.name, _cell(t), "是" if f.req else "否", _cell(f.desc)))
        a("")
    return "\n".join(lines)


# --------------------------------------------------------------------------- #
# API_EXAMPLES.md
# --------------------------------------------------------------------------- #
def _example_value(f):
    if f.example is not None:
        return f.example
    if f.enum:
        return f.enum[0]
    if f.type == "int64" or f.type == "int32":
        return 1
    if f.type == "number":
        return 1.0
    if f.type == "boolean":
        return True
    if f.type == "array":
        return []
    if f.type == "object":
        return {}
    if f.fmt == "date-time":
        return "2026-12-03T05:21:00Z"
    if f.fmt == "date":
        return "2026-12-03"
    if f.fmt == "email":
        return "user@example.com"
    if f.fmt == "password":
        return "********"
    return "string"


def example_body(schema_name):
    s = SCHEMA_BY_NAME.get(schema_name)
    if not s or s["kind"] != "object":
        return {}
    out = OrderedDict()
    for f in s["fields"]:
        if f.req:
            out[f.name] = _example_value(f)
    return out


def gen_examples():
    lines = []
    a = lines.append
    a("# DIEWEI API 调用示例")
    a("")
    a("> 本文件由 `tools/api/gen_openapi.py` 生成，**请勿手工编辑**。")
    a("> 示例中的 token / ID / 时间均为占位值，不对应真实数据。")
    a("")
    a("## 0. 公共约定")
    a("")
    a("### 成功响应")
    a("")
    a("```json")
    a(json.dumps({"code": "0", "message": "成功",
                  "data": {"messageId": 1024, "seq": 12,
                           "assistantMessageId": 1025,
                           "streamTicket": "st_9f1c2a7e4b8d",
                           "streamUrl": "/api/v1/conversations/88/messages/stream?ticket=st_9f1c2a7e4b8d"},
                  "requestId": "9f1c2a7e4b8d", "timestamp": 1764740000000},
                 ensure_ascii=False, indent=2))
    a("```")
    a("")
    a("### 参数校验失败（`1001`）")
    a("")
    a("```json")
    a(json.dumps({"code": "1001", "message": "参数不合法",
                  "data": {"fieldErrors": [
                      {"field": "email", "message": "邮箱格式不正确"},
                      {"field": "password", "message": "长度不能少于 10 位"}]},
                  "requestId": "9f1c2a7e4b8d", "timestamp": 1764740000000},
                 ensure_ascii=False, indent=2))
    a("```")
    a("")
    a("### 限流（`1005`，HTTP 429）")
    a("")
    a("```http")
    a("HTTP/1.1 429 Too Many Requests")
    a("Retry-After: 60")
    a("X-Request-Id: 9f1c2a7e4b8d")
    a("")
    a(json.dumps({"code": "1005", "message": "请求过于频繁，请稍后再试",
                  "data": {"retryAfterSeconds": 60, "scope": "USER"},
                  "requestId": "9f1c2a7e4b8d", "timestamp": 1764740000000},
                 ensure_ascii=False, indent=2))
    a("```")
    a("")
    a("### SSE 帧序列")
    a("")
    a("```text")
    a("id: 1")
    a("event: meta")
    a('data: {"messageId":1025,"conversationId":88,"seq":13,"model":"gpt-4o-mini"}')
    a("")
    a("id: 2")
    a("event: delta")
    a('data: {"text":"你"}')
    a("")
    a("id: 3")
    a("event: delta")
    a('data: {"text":"好呀"}')
    a("")
    a(":keepalive")
    a("")
    a("id: 4")
    a("event: usage")
    a('data: {"inputTokens":812,"outputTokens":46,"estimated":false}')
    a("")
    a("id: 5")
    a("event: done")
    a('data: {"finishReason":"stop","messageId":1025}')
    a("```")
    a("")
    a("---")
    a("")

    for ep in ENDPOINTS:
        if ep["produces"] == "text/event-stream":
            continue
        a("## %s `%s`" % (ep["method"], ep["path"]))
        a("")
        a(ep["summary"] + "。")
        a("")
        curl = ["curl -X %s 'http://127.0.0.1:8080%s'" % (ep["method"], ep["path"])]
        if ep["auth"] == "USER":
            curl.append("  -H 'Authorization: Bearer <USER_ACCESS_TOKEN>'")
        elif ep["auth"] == "ADMIN":
            curl.append("  -H 'Authorization: Bearer <ADMIN_ACCESS_TOKEN>'")
        curl.append("  -H 'X-Request-Id: 9f1c2a7e4b8d'")
        if ep["idem"] and "必填" in ep["idem"]:
            curl.append("  -H 'Idempotency-Key: 6f0a1d2c-3b4e-4f5a-8c9d-0e1f2a3b4c5d'")
        if ep["body"]:
            curl.append("  -H 'Content-Type: application/json'")
            curl.append("  -d '%s'" % json.dumps(example_body(ep["body"]), ensure_ascii=False))
        a("```bash")
        a(" \\\n".join(curl))
        a("```")
        a("")
        if ep["body"]:
            a("请求体（`%s`，仅列必填字段）：" % ep["body"])
            a("")
            a("```json")
            a(json.dumps(example_body(ep["body"]), ensure_ascii=False, indent=2))
            a("```")
            a("")
        if ep["resp"] and ep["resp"] in SCHEMA_BY_NAME:
            s = SCHEMA_BY_NAME[ep["resp"]]
            if s["kind"] == "object":
                a("成功响应 `data`（`%s`）：" % ep["resp"])
                a("")
                a("```json")
                a(json.dumps(example_body(ep["resp"]), ensure_ascii=False, indent=2))
                a("```")
                a("")
        a("常见错误：" + ("、".join("`%s %s`" % (c, BY_CODE[c][1]) for c in ep["errors"][:5])
                        or "无") + "。")
        a("")
    return "\n".join(lines)


# --------------------------------------------------------------------------- #
# 一致性自检（无外部依赖）
# --------------------------------------------------------------------------- #
def validate(doc):
    errs = []
    if doc.get("openapi") != "3.0.3":
        errs.append("openapi 版本必须为 3.0.3")
    if not doc.get("info", {}).get("title"):
        errs.append("info.title 缺失")
    paths = doc.get("paths", {})
    if not paths:
        errs.append("paths 为空")

    schemas = doc["components"]["schemas"]
    seen_ids = {}
    for p, item in paths.items():
        if not p.startswith("/api/v1"):
            errs.append("路径未以 /api/v1 开头：%s" % p)
        for method, op in item.items():
            where = "%s %s" % (method.upper(), p)
            oid = op.get("operationId")
            if oid in seen_ids:
                errs.append("operationId 重复：%s（%s 与 %s）" % (oid, seen_ids[oid], where))
            seen_ids[oid] = where
            if not op.get("responses"):
                errs.append("%s 缺少 responses" % where)
            # path 参数占位与声明一致
            import re
            placeholders = set(re.findall(r"\{([^}]+)\}", p))
            declared = {x["name"] for x in op.get("parameters", [])
                        if isinstance(x, dict) and x.get("in") == "path"}
            if placeholders != declared:
                errs.append("%s 路径占位 %s 与声明 %s 不一致"
                            % (where, sorted(placeholders), sorted(declared)))
            # $ref 必须存在
            def walk(node, path=""):
                if isinstance(node, dict):
                    for k, v in node.items():
                        if k == "$ref" and isinstance(v, str):
                            if v.startswith("#/components/schemas/"):
                                name = v.rsplit("/", 1)[-1]
                                if name not in schemas:
                                    errs.append("%s 引用了不存在的 schema：%s" % (where, name))
                            elif v.startswith("#/components/parameters/"):
                                name = v.rsplit("/", 1)[-1]
                                if name not in doc["components"]["parameters"]:
                                    errs.append("%s 引用了不存在的 parameter：%s" % (where, name))
                            elif v.startswith("#/components/responses/"):
                                name = v.rsplit("/", 1)[-1]
                                if name not in doc["components"]["responses"]:
                                    errs.append("%s 引用了不存在的 response：%s" % (where, name))
                        else:
                            walk(v, path + "/" + str(k))
                elif isinstance(node, list):
                    for i, v in enumerate(node):
                        walk(v, path + "/%d" % i)
            walk(op)
    # 错误码双向校验
    declared_codes = set()
    for ep in ENDPOINTS:
        for c in ep["errors"]:
            if c not in BY_CODE:
                errs.append("%s %s 声明了未定义的错误码 %s" % (ep["method"], ep["path"], c))
            declared_codes.add(c)
    unused = [c for c in BY_CODE if c != "0" and c not in declared_codes
              and c not in EXEMPT_CODES]
    if unused:
        errs.append("以下错误码已定义但未在任何接口的 errors 中登记：%s"
                    % ", ".join(sorted(unused)))
    return errs


def _plain(node):
    """OrderedDict → dict 递归转换（yaml.safe_dump 不认识 OrderedDict）。"""
    if isinstance(node, dict):
        return {k: _plain(v) for k, v in node.items()}
    if isinstance(node, (list, tuple)):
        return [_plain(v) for v in node]
    return node


def main():
    doc = build_document()
    errs = validate(doc)
    if errs:
        print("❌ 一致性校验失败（%d 项）：" % len(errs))
        for e in errs:
            print("   - " + e)
        return 1

    check_only = "--check" in sys.argv
    files = {
        "OPENAPI.yaml": yaml.safe_dump(_plain(doc), allow_unicode=True, sort_keys=False,
                                       default_flow_style=False, width=100000),
        "ERROR_CODES.md": gen_error_codes() + "\n",
        "API_SPEC.md": gen_api_spec() + "\n",
        "API_EXAMPLES.md": gen_examples() + "\n",
    }
    if check_only:
        bad = 0
        for name, content in files.items():
            p = os.path.join(OUT, name)
            if not os.path.exists(p):
                print("❌ 缺少 %s" % name)
                bad += 1
                continue
            with open(p, encoding="utf-8") as fh:
                if fh.read() != content:
                    print("❌ %s 与源数据不一致，请重新生成" % name)
                    bad += 1
        if bad:
            return 1
        print("✅ 校验通过：%d 个接口 / %d 个错误码 / %d 个 schema，四份产物与源数据一致"
              % (len(ENDPOINTS), len(ERRORS) - 1, len(SCHEMAS)))
        return 0

    os.makedirs(OUT, exist_ok=True)
    for name, content in files.items():
        p = os.path.join(OUT, name)
        with open(p, "w", encoding="utf-8") as fh:
            fh.write(content)
        print("写入 %-20s %7d 字节  %5d 行"
              % (name, len(content.encode("utf-8")), content.count("\n")))
    print("✅ 生成完成：%d 个接口 / %d 个错误码 / %d 个 schema"
          % (len(ENDPOINTS), len(ERRORS) - 1, len(SCHEMAS)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
