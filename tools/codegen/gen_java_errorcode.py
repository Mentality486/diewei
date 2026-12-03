"""从阶段 4 的单一事实源 tools/api/api_errors.py 生成 Java 枚举 ErrorCode。

为什么生成而不是手写：阶段 4 已经用「源数据 -> 生成 -> --check」消灭了文档与接口的漂移，
Java 侧如果再手抄一份 111 个错误码，就是把刚消灭的漂移重新引入（D-042 明文要求：
阶段 5 生成 Java ErrorCode 必须从 api_errors.py 导出）。

用法：
    python3 tools/codegen/gen_java_errorcode.py           # 生成
    python3 tools/codegen/gen_java_errorcode.py --check   # 只校验是否一致（CI 用）
"""

import argparse
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tools", "api"))

import api_errors  # noqa: E402

TARGET = os.path.join(
    ROOT, "diewei-server", "diewei-common", "src", "main", "java",
    "com", "diewei", "common", "api", "ErrorCode.java",
)

# HTTP 状态码 -> Spring HttpStatus 常量名。只列出本项目实际用到的状态码，
# 出现未登记的码直接报错（宁可生成失败，也不要静默产出 valueOf 运行时异常）。
HTTP_CONST = {
    200: "OK",
    201: "CREATED",
    202: "ACCEPTED",
    204: "NO_CONTENT",
    400: "BAD_REQUEST",
    401: "UNAUTHORIZED",
    402: "PAYMENT_REQUIRED",
    403: "FORBIDDEN",
    404: "NOT_FOUND",
    405: "METHOD_NOT_ALLOWED",
    409: "CONFLICT",
    410: "GONE",
    413: "PAYLOAD_TOO_LARGE",
    415: "UNSUPPORTED_MEDIA_TYPE",
    422: "UNPROCESSABLE_ENTITY",
    423: "LOCKED",
    429: "TOO_MANY_REQUESTS",
    500: "INTERNAL_SERVER_ERROR",
    501: "NOT_IMPLEMENTED",
    502: "BAD_GATEWAY",
    503: "SERVICE_UNAVAILABLE",
    504: "GATEWAY_TIMEOUT",
}

# 错误码分段说明，写进 javadoc，便于人读。
# 键是「业务码前缀」：通用码是 1001~1013，前缀只到 10；其余按两位领域前缀。
SEGMENT_DOC = [
    ("0", "成功"),
    ("10", "通用"),
    ("11", "认证与账号"),
    ("12", "Agent"),
    ("13", "会话与消息"),
    ("14", "记忆"),
    ("15", "知识库"),
    ("16", "模型与 API Key"),
    ("17", "额度与订阅"),
    ("18", "媒体与语音"),
    ("19", "异步任务与数据删除"),
    ("20", "管理后台"),
]

# 前缀 -> 分段名，供 segment_of() 查表
_SEG_BY_PREFIX = dict(SEGMENT_DOC)


def java_str(s: str) -> str:
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def segment_of(code: str) -> str:
    """业务码 -> 分段中文名。1001 归「通用」，1101 归「认证与账号」，依此类推。"""
    if code == "0":
        return "成功"
    if len(code) == 4:
        return _SEG_BY_PREFIX.get(code[:2], "未分段")
    return "未分段"


def build() -> str:
    lines = []
    w = lines.append

    w("package com.diewei.common.api;")
    w("")
    w("import org.springframework.http.HttpStatus;")
    w("")
    w("/**")
    w(" * 平台错误码。")
    w(" *")
    w(" * <p>本文件由 {@code tools/codegen/gen_java_errorcode.py} 从阶段 4 的单一事实源")
    w(" * {@code tools/api/api_errors.py} 生成，<b>请勿手工编辑</b>。")
    w(" * 需要新增或修改错误码时，改源文件后重新执行：")
    w(" * <pre>python3 tools/codegen/gen_java_errorcode.py</pre>")
    w(" * 并用 {@code --check} 断言产物与源数据一致（CI 门禁）。")
    w(" *")
    w(" * <p>分段约定：")
    w(" * <ul>")
    for prefix, name in SEGMENT_DOC:
        if prefix == "0":
            w(" *   <li>{@code 0} —— 成功</li>")
        elif prefix == "10":
            w(" *   <li>{@code 1xxx} —— " + name + "（1001~1013）</li>")
        else:
            w(" *   <li>{@code " + prefix + "xx} —— " + name + "</li>")
    w(" * </ul>")
    w(" *")
    w(" * <p>约定（与 {@code docs/04-api/ERROR_CODES.md} 一致）：")
    w(" * <ul>")
    w(" *   <li>业务码给客户端判分支，HTTP 状态码给网关与监控，两者同时设置。</li>")
    w(" *   <li>越权一律 {@link #NOT_FOUND}（不泄露资源存在性）；已认证但缺权限码用 {@link #FORBIDDEN}。</li>")
    w(" *   <li>{@code retryable} 表示客户端可在不改请求的前提下原样重试。</li>")
    w(" * </ul>")
    w(" */")
    w("public enum ErrorCode {")
    w("")

    exempt = set(api_errors.EXEMPT_CODES)
    for idx, item in enumerate(api_errors.ERRORS):
        code, name, http, message, retryable, detail = item
        status = HTTP_CONST.get(http)
        if status is None:
            raise SystemExit(f"未登记的 HTTP 状态码 {http}（错误码 {code}），请补到 HTTP_CONST")
        if idx > 0:
            w("")
        w("    /**")
        w(f"     * {detail}")
        seg = segment_of(code)
        w(f"     * <p>分段：{seg}；{('框架级，由全局异常处理器统一产出' if code in exempt else '接口级，需在接口 errors 中登记')}。")
        w("     */")
        w(
            f"    {name}({java_str(code)}, HttpStatus.{status}, {java_str(message)}, "
            f"{'true' if retryable else 'false'})"
            + (";" if idx == len(api_errors.ERRORS) - 1 else ",")
        )

    w("")
    w("    private final String code;")
    w("    private final HttpStatus httpStatus;")
    w("    private final String message;")
    w("    private final boolean retryable;")
    w("")
    w("    ErrorCode(String code, HttpStatus httpStatus, String message, boolean retryable) {")
    w("        this.code = code;")
    w("        this.httpStatus = httpStatus;")
    w("        this.message = message;")
    w("        this.retryable = retryable;")
    w("    }")
    w("")
    w("    /** 业务码字符串，如 {@code \"1603\"}。响应体 {@code code} 字段即取自此处。 */")
    w("    public String code() {")
    w("        return code;")
    w("    }")
    w("")
    w("    /** 对应的 HTTP 状态码。 */")
    w("    public HttpStatus httpStatus() {")
    w("        return httpStatus;")
    w("    }")
    w("")
    w("    /** 面向用户的默认中文提示，不含内部细节。 */")
    w("    public String message() {")
    w("        return message;")
    w("    }")
    w("")
    w("    /** 客户端是否可原样重试（不含修改请求体）。 */")
    w("    public boolean retryable() {")
    w("        return retryable;")
    w("    }")
    w("")
    w("    /** HTTP 状态码数值，便于写入日志与指标。 */")
    w("    public int httpStatusValue() {")
    w("        return httpStatus.value();")
    w("    }")
    w("")
    w("    /**")
    w("     * 按业务码查枚举。")
    w("     *")
    w("     * @param code 业务码字符串")
    w("     * @return 对应枚举，未登记返回 {@link #INTERNAL_ERROR}（绝不返回 null，避免 NPE 掩盖真实问题）")
    w("     */")
    w("    public static ErrorCode fromCode(String code) {")
    w("        if (code != null) {")
    w("            for (ErrorCode e : values()) {")
    w("                if (e.code.equals(code)) {")
    w("                    return e;")
    w("                }")
    w("            }")
    w("        }")
    w("        return INTERNAL_ERROR;")
    w("    }")
    w("")
    w("    /** 按枚举常量名查，供配置与测试使用；找不到返回 {@link #INTERNAL_ERROR}。 */")
    w("    public static ErrorCode fromName(String name) {")
    w("        if (name != null) {")
    w("            for (ErrorCode e : values()) {")
    w("                if (e.name().equals(name)) {")
    w("                    return e;")
    w("                }")
    w("            }")
    w("        }")
    w("        return INTERNAL_ERROR;")
    w("    }")
    w("")
    w("    @Override")
    w("    public String toString() {")
    w("        return code + \" \" + name();")
    w("    }")
    w("}")
    w("")

    return "\n".join(lines)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只校验产物与源数据是否一致")
    args = ap.parse_args()

    content = build()

    if args.check:
        if not os.path.exists(TARGET):
            print(f"[FAIL] 目标文件不存在：{TARGET}", file=sys.stderr)
            raise SystemExit(1)
        with open(TARGET, encoding="utf-8") as f:
            current = f.read()
        if current != content:
            print("[FAIL] ErrorCode.java 与 api_errors.py 不一致，请重新生成", file=sys.stderr)
            raise SystemExit(1)
        print(f"[OK] ErrorCode.java 与源数据一致（{len(api_errors.ERRORS)} 个码）")
        return

    os.makedirs(os.path.dirname(TARGET), exist_ok=True)
    with open(TARGET, "w", encoding="utf-8") as f:
        f.write(content)
    print(f"[OK] 已生成 {os.path.relpath(TARGET, ROOT)}（{len(api_errors.ERRORS)} 个码）")


if __name__ == "__main__":
    main()
