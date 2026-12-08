#!/usr/bin/env python3
"""找出 MyBatis 注解里以 `<script>` 开头、但正文含未转义 `<` 的 SQL 字符串。

MyBatis 只对「字符串以 `<script>` 开头」的注解值走 XML 解析（MybatisMapperAnnotationBuilder.buildSqlSourceFromStrings），
所以只有这类才会在**运行期启动时**炸 `SAXParseException: The content of elements must consist of well-formed character data`。
编译期完全看不出来，`mvn test` 也不覆盖（Mapper 在 test 里不会被 MyBatis 解析）。

用法: python3 database/scripts/gate_sql_xml.py [根目录]
退出码 0=干净, 1=有问题。
"""
import re
import sys
from pathlib import Path

ROOT = Path(sys.argv[1] if len(sys.argv) > 1 else "diewei-server")

# XML 里合法的标签
LEGAL_TAG = re.compile(r"</?[a-zA-Z][^<>]*?>")
LEGAL_ENTITY = re.compile(r"&(lt|gt|amp|quot|apos|#\d+|#x[0-9a-fA-F]+);")

problems = []


def check(fragment, path, lineno):
    """fragment 是 <script> 之后的 SQL 正文（已剥离合法标签与实体）。"""
    rest = LEGAL_TAG.sub("", fragment)
    rest = LEGAL_ENTITY.sub("", rest)
    if "<" in rest:
        pos = rest.index("<")
        problems.append(f"{path}:{lineno}: 未转义 '<' 附近 → ...{rest[max(0, pos - 40):pos + 40]}...")


for path in sorted(ROOT.rglob("*.java")):
    if "/target/" in path.as_posix():
        continue
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    for idx, line in enumerate(lines, 1):
        if "<script>" not in line:
            continue
        # 单行形式：@Select("<script>...</script>")
        # 多行形式：`"""` 文本块，<script> 在第一行，后续行是 SQL
        start = line.index("<script>") + len("<script>")
        check(line[start:], path, idx)
        for j in range(idx, min(idx + 80, len(lines))):
            nxt = lines[j]
            if j > idx - 1:
                if j != idx - 1:
                    if "</script>" in nxt:
                        check(nxt[: nxt.index("</script>")], path, j + 1)
                        break
                    if '"""' in nxt and j != idx - 1:
                        check(nxt[: nxt.index('"""')], path, j + 1)
                        break
                    check(nxt, path, j + 1)
            if "</script>" in nxt:
                break

for p in problems:
    print(p)
print(f"\nSQL_XML_PROBLEMS={len(problems)}")
sys.exit(1 if problems else 0)
