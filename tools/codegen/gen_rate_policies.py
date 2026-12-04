#!/usr/bin/env python3
"""从 tools/api/api_endpoints.py 的 RATE_LIMITS 生成 Java 限流策略表。

为什么生成而不是手写：限流阈值是契约的一部分（`docs/04-api/API_SPEC.md` 的
「0.1 限流策略」表格直接渲染自 `RATE_POLICIES`）。如果 Java 侧再手抄一份
阈值，改契约时必然漏改一边——而限流阈值漂移的后果是「文档说 10 次/分钟，
实际允许 100 次」，属于静默的安全退化，没有测试会喊。D-042 已经就错误码
定过同样的规矩，这里照做（D-064）。

用法：
    python3 tools/codegen/gen_rate_policies.py           # 生成
    python3 tools/codegen/gen_rate_policies.py --check   # 只校验（CI 门禁）
"""

import argparse
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tools", "api"))

import api_endpoints  # noqa: E402

TARGET = os.path.join(
    ROOT, "diewei-server", "diewei-security", "src", "main", "java",
    "com", "diewei", "security", "ratelimit", "RateLimitPolicies.java",
)


def java_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def ant_pattern(path):
    """把契约路径里的 `{id}` / `{versionNo}` 换成 Ant 风格 `*`。

    契约用 `{名字}` 表达路径变量，Spring 的 AntPathMatcher 用 `*`。
    两者一一对应，故只需替换占位符；`/` 不在占位符内（已核对 155 条路径，
    没有跨段的占位符），所以 `*` 不会误吞多段。
    """
    return re.sub(r"\{[^}]+\}", "*", path)


def render_routes():
    """渲染「方法 + Ant 模式 -> 策略键」的路由表。

    生成而不是手写：155 条路径、125 个不重复模式，手抄必漏。漏的后果是
    该端点回落到兜底策略——不是报错，是「以为限了其实没限」。
    """
    rows = {}
    for e in api_endpoints.ENDPOINTS:
        rows[(e["method"], ant_pattern(e["path"]))] = e["rate"]

    # 特异性排序：占位符少的优先。AntPathMatcher 遇到 `/a/{id}` 与 `/a/me`
    # 两条都能匹配 `/a/me` 时，必须先试字面量更具体的那条，否则 `/a/me`
    # 会被当成 id="me" 落到错误策略上。
    keys = sorted(rows.keys(), key=lambda k: (k[1].count("*"), k[1]))

    out = []
    a = out.append
    a("")
    a("    /** 方法 + Ant 模式 -> 策略键。按「占位符少者优先」排序，", )
    a("     * 保证 `/a/me` 不会被 `/a/{id}` 抢先匹配。 */")
    a("    private static final java.util.Map<String, String> ROUTES;")
    a("")
    a("    static {")
    a("        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();")
    for method, pattern in keys:
        a("        m.put(%s, %s);" % (java_str(method + " " + pattern), java_str(rows[(method, pattern)])))
    a("        ROUTES = java.util.Collections.unmodifiableMap(m);")
    a("    }")
    a("")
    a("    /** 全部路由（键为 `\"GET /api/v1/...\"`），供测试与自检。 */")
    a("    public static java.util.Map<String, String> routes() {")
    a("        return ROUTES;")
    a("    }")
    return out


def render():
    items = api_endpoints.RATE_LIMITS
    policies = api_endpoints.RATE_POLICIES
    # 键顺序沿用 RATE_POLICIES（即文档表格顺序），保证产物稳定、--check 不抖
    keys = list(policies.keys())

    out = []
    a = out.append
    a("package com.diewei.security.ratelimit;")
    a("")
    a("/**")
    a(" * 限流策略表。")
    a(" *")
    a(" * <p>本文件由 {@code tools/codegen/gen_rate_policies.py} 从阶段 4 的单一事实源")
    a(" * {@code tools/api/api_endpoints.py} 的 {@code RATE_LIMITS} 生成，<b>请勿手工编辑</b>。")
    a(" * 需要改阈值时，改源文件后重新执行：")
    a(" * <pre>python3 tools/codegen/gen_rate_policies.py</pre>")
    a(" * 并用 {@code --check} 断言产物与源数据一致（CI 门禁）。")
    a(" *")
    a(" * <p>为什么不手写：阈值同时出现在契约文档（{@code docs/04-api/API_SPEC.md} 的「0.1 限流策略」）")
    a(" * 与运行时代码里。手抄两份，改一边必漏另一边；而漏改的表现不是报错，")
    a(" * 而是「文档说 10 次/分钟、实际放行 100 次」这种静默的安全退化。")
    a(" */")
    a("public final class RateLimitPolicies {")
    a("")
    a("    private RateLimitPolicies() {")
    a("    }")
    a("")
    a("    /** 限流策略。")
    a("     *")
    a("     * @param key    契约里的策略键（与 {@code RATE_POLICIES} 同名）")
    a("     * @param kind   {@link Kind#BUCKET} 或 {@link Kind#CONCURRENCY}")
    a("     * @param limit  令牌桶为窗口内允许次数；并发闸门为并发数")
    a("     * @param window 窗口秒数；并发闸门为 0")
    a("     * @param scope  计数维度")
    a("     * @param label  面向用户与日志的中文展示串，与契约文档逐字一致")
    a("     */")
    a("    public record Policy(String key, Kind kind, int limit, long window, Scope scope, String label) {")
    a("")
    a("        /** 窗口毫秒数；并发闸门为 0。 */")
    a("        public long windowMillis() {")
    a("            return window * 1000L;")
    a("        }")
    a("")
    a("        /** 是否为按窗口计数的令牌桶（并发闸门不走这个分支）。 */")
    a("        public boolean isBucket() {")
    a("            return kind == Kind.BUCKET;")
    a("        }")
    a("    }")
    a("")
    a("    /** 限流类型。")
    a("     */")
    a("    public enum Kind {")
    a("        /** 窗口内允许 N 次，超出返回 1005。 */")
    a("        BUCKET,")
    a("        /** 同时存活 N 个，超出返回对应业务码（如 chat.stream 的 1310）。 */")
    a("        CONCURRENCY")
    a("    }")
    a("")
    a("    /** 计数维度。决定限流键里放什么，进而决定「谁在被限制」。")
    a("     */")
    a("    public enum Scope {")
    a("        /** 按客户端 IP。用于登录、注册、找回密码等未登录场景。 */")
    a("        IP,")
    a("        /** 按登录用户。用于已登录场景，避免 NAT 后的用户互相拖累。 */")
    a("        USER,")
    a("        /** 按管理员账号。 */")
    a("        ADMIN")
    a("    }")
    a("")
    a("    /** 全部策略，顺序与契约文档表格一致。 */")
    a("    public static final java.util.List<Policy> ALL = java.util.List.of(")
    entries = []
    for k in keys:
        d = items[k]
        kind = "Kind.BUCKET" if d["kind"] == "BUCKET" else "Kind.CONCURRENCY"
        window = d["window"] if d["window"] else 0
        entries.append(
            "            new Policy(\n"
            "                    %s,\n"
            "                    %s,\n"
            "                    %d,\n"
            "                    %dL,\n"
            "                    Scope.%s,\n"
            "                    %s)" % (java_str(k), kind, d["limit"], window, d["scope"], java_str(policies[k][0]))
        )
    # List.of 不接受尾随逗号：用 join 而不是逐行 append，避免最后一个元素带逗号
    a(",\n".join(entries))
    a("    );")
    out.extend(render_routes())
    a("")
    a("    /** 按策略键查；未知键返回 {@code null}。")
    a("     *")
    a("     * <p>返回 null 而不是抛异常：契约里每个端点都声明了 rate 键，")
    a("     * 但若有人新增端点却把键名写错，这里抛异常会让整个应用启动失败——")
    a("     * 调用方（{@code RateLimitFilter}）应当据此记一条 error 日志并**放行**：")
    a("     * 限流配置错误不该把业务打死，但它必须留下痕迹。")
    a("     */")
    a("    public static Policy of(String key) {")
    a("        for (Policy p : ALL) {")
    a("            if (p.key().equals(key)) {")
    a("                return p;")
    a("            }")
    a("        }")
    a("        return null;")
    a("    }")
    a("")
    a("    /** 策略总数，供测试与启动自检使用。 */")
    a("    public static int size() {")
    a("        return ALL.size();")
    a("    }")
    a("}")
    return "\n".join(out) + "\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只校验，不写文件")
    args = ap.parse_args()

    content = render()
    if args.check:
        if not os.path.exists(TARGET):
            print("[FAIL] 目标文件不存在：%s" % TARGET)
            return 1
        with open(TARGET, "r", encoding="utf-8") as f:
            current = f.read()
        if current != content:
            print("[FAIL] RateLimitPolicies.java 与源数据不一致")
            print("       源：tools/api/api_endpoints.py 的 RATE_LIMITS")
            print("       修：python3 tools/codegen/gen_rate_policies.py")
            return 1
        n = len(api_endpoints.RATE_LIMITS)
        print("[OK] RateLimitPolicies.java 与源数据一致（%d 条策略）" % n)
        return 0

    with open(TARGET, "w", encoding="utf-8") as f:
        f.write(content)
    print("[OK] 已生成 %s（%d 条策略）" % (TARGET, len(api_endpoints.RATE_LIMITS)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
