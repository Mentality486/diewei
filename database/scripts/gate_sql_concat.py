#!/usr/bin/env python3
"""SQL 拼接静态门禁：查三类只在运行期才炸、编译期完全无声的缺陷。

背景（第 9 批实测）：
  ① Java 文本块会**剥离每行尾随空格**，所以把「SELECT 」写在文本块末尾、
     再拼上列清单常量，实际拼出的是 `SELECTid, tenant_id, ...`。
     编译期正常、启动期正常，第一次真查库才由 PG 报
     `syntax error at or near "SELECTid"` 变成 500。
     更糟的是「500 也 != 200」，所以「用户 token 访问被拒」这类断言
     会把故障当成通过——第 7 批的 AsyncJobMapper.listPage 就这样进了 jar。
  ② 反方向：片段缺**前导空格**，拼出 `xxxFROM`、`billing_ruleWHERE`。
  ③ `#{name}` 写了但方法上没有对应的 @Param（MyBatis 运行期才报
     "Parameter 'xxx' not found"）。

用法：python3 gate_sql_concat.py <diewei-server 根目录>
"""
import re
import sys
import pathlib

MODULES = ["diewei-domain", "diewei-application", "diewei-security",
           "diewei-api", "diewei-admin", "diewei-common", "diewei-gateway"]
SQL_WORDS = ("SELECT", "FROM", "WHERE", "AND", "OR", "JOIN", "LEFT", "RIGHT",
             "INNER", "ORDER", "GROUP", "LIMIT", "OFFSET", "SET", "VALUES",
             "INTO", "UNION", "HAVING", "AS", "ON")

problems = []


def skip_string(src, i):
    if src.startswith('"""', i):
        return src.index('"""', i + 3) + 3
    i += 1
    while i < len(src):
        if src[i] == "\\":
            i += 2
            continue
        if src[i] == '"':
            return i + 1
        i += 1
    return i


def string_literals(expr):
    out = []
    i, n = 0, len(expr)
    while i < n:
        if expr.startswith('"""', i):
            end = expr.find('"""', i + 3)
            if end < 0:
                break
            out.append(("tb", expr[i + 3:end]))
            i = end + 3
            continue
        if expr[i] == '"':
            j = i + 1
            buf = []
            while j < n:
                if expr[j] == "\\":
                    buf.append(expr[j:j + 2])
                    j += 2
                    continue
                if expr[j] == '"':
                    break
                buf.append(expr[j])
                j += 1
            out.append(("str", "".join(buf)))
            i = j + 1
            continue
        i += 1
    return out


def strip_comments(src):
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def check_concat(f, src):
    """检查 ①②：拼接丢空格（尾随 + 前导两个方向）。"""
    for m in re.finditer(r"(?:String\s+\w+\s*=|@(?:Select|Insert|Update|Delete)\s*\()", src):
        start = m.end()
        depth = 1 if src[m.end() - 1] == "(" else 0
        i = start
        while i < len(src):
            c = src[i]
            if c == '"':
                i = skip_string(src, i)
                continue
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    break
            elif c == ";" and depth == 0:
                break
            i += 1
        expr = src[start:i]
        line = src[:start].count("\n") + 1
        lits = string_literals(expr)

        for idx in range(1, len(lits)):
            prev_kind, prev_text = lits[idx - 1]
            kind, text = lits[idx]
            if kind != "str" or not text or not prev_text:
                continue
            if prev_kind == "tb":
                continue  # 文本块自带换行，天然有分隔
            tail = prev_text[-1]
            # ① 尾随空格缺失：前一段以字母/下划线/逗号结尾，后一段以字母/下划线开头
            if re.match(r"[A-Za-z0-9_,]", tail) and re.match(r"[A-Za-z0-9_]", text[0]):
                problems.append(
                    f"{f}:{line}  拼接丢分隔空格：{prev_text[-30:]!r} + {text[:45]!r}")
                continue

        # ② 文本块以 SQL 关键字结尾后又拼接（文本块会吃掉尾随空格）
        # 直接在原始表达式上匹配 `<关键字> """ +`：中间那个 `+ 标识符 +` 是 COLUMNS 之类的
        # 列清单常量，不是字面量——若按「下一个字面量」去找，会跳到再下一个文本块，
        # 而它通常以换行开头，从而被误判为安全。这正是最初漏掉 AsyncJobMapper 的原因。
        for km in re.finditer(r"\b([A-Z][A-Z ]{2,})\s*\"\"\"\s*\+", expr):
            word = " ".join(km.group(1).split())
            if word in SQL_WORDS:
                problems.append(
                    f"{f}:{line}  文本块以关键字 {word!r} 结尾后拼接常量"
                    f"（文本块剥离尾随空格 → 拼出 {word}xxx）")

    # ③ 列常量末尾必须有空格/换行
    for mm in re.finditer(r"String\s+(COLUMNS|ADMIN_COLUMNS)\s*=\s*(.*?);\n", src, re.S):
        name, body = mm.group(1), mm.group(2)
        strs = re.findall(r'"((?:[^"\\]|\\.)*)"', body)
        if not strs:
            continue
        tail = strs[-1]
        if not (tail.endswith(" ") or tail.endswith("\n") or tail == ""):
            problems.append(
                f"{f}:{src[:mm.start()].count(chr(10)) + 1}  {name} 末尾缺空格/换行，"
                f"拼进 SQL 会把下一个词粘上（...{tail[-20:]!r}）")


def check_params(f, src):
    """检查 ③：SQL 里的 #{name} 是否都有 @Param 或形参兜底。"""
    for m in re.finditer(r"@(Select|Insert|Update|Delete)\s*\(", src):
        start = m.end()
        depth = 1
        i = start
        while i < len(src):
            c = src[i]
            if c == '"':
                i = skip_string(src, i)
                continue
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
                if depth == 0:
                    break
            i += 1
        ann = src[start:i].replace('\\"', '"')

        rest = src[i + 1:]
        rest = re.sub(r"^\s*(\n\s*@\w+(\([^)]*\))?\s*)+", "\n", rest, count=1)
        sig = re.match(r"\s*\n\s*(?:[\w<>\[\], .?]+\s+)?(\w+)\s*\(([^;{]*?)\)\s*[;{]", rest, re.S)
        if not sig:
            continue
        method_name, params_src = sig.group(1), sig.group(2)

        used = {mm.group(1).split(".")[0]
                for mm in re.finditer(r"#\{\s*([\w.]+)\s*(?:,\s*jdbcType\s*=\s*\w+\s*)?\}", ann)}
        for tag, attr in (("foreach", "item"), ("foreach", "index"), ("bind", "name")):
            for fm in re.finditer(rf'<{tag}[^>]*\b{attr}\s*=\s*"(\w+)"', ann):
                used.discard(fm.group(1))

        available = set(re.findall(r'@Param\(\s*"([^"]+)"\s*\)', params_src))
        has_ann = bool(available)
        cleaned = re.sub(r"@Param\([^)]*\)", "", params_src)
        segs = [s for s in cleaned.split(",") if s.strip()]
        for seg in segs:
            idents = re.findall(r"[A-Za-z_]\w*", seg)
            if idents:
                available.add(idents[-1])
        # 单对象入参且无 @Param：#{xxx} 取对象属性，静态无法枚举 → 跳过
        if not has_ann and len(segs) == 1:
            continue

        builtin = {"list", "array", "collection", "ew"} | {f"param{k}" for k in range(1, 10)}
        missing = used - available - builtin
        if missing:
            problems.append(
                f"{f}: 方法 {method_name} 的 SQL 用了未提供的参数 {sorted(missing)}"
                f"（可用：{sorted(available)}）")


def main():
    root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else
                        "/home/wangchong/projects/diewei/diewei-server")
    checked = 0
    for mod in MODULES:
        base = root / mod
        if not base.exists():
            continue
        for f in sorted(base.rglob("*.java")):
            src = strip_comments(f.read_text(encoding="utf-8", errors="replace"))
            if "#{" not in src and '"""' not in src:
                continue
            checked += 1
            rel = f.relative_to(root)
            check_concat(str(rel), src)
            check_params(str(rel), src)

    if problems:
        for p in problems:
            print("FAIL " + p)
        print(f"\n共 {len(problems)} 条问题（已检查 {checked} 个文件）")
        return 1
    print(f"PASS 检查 {checked} 个文件：SQL 拼接无丢空格、#{'{}'} 参数全部有来源")
    return 0


if __name__ == "__main__":
    sys.exit(main())
