import io, os, re, sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_errors import BY_CODE

ROOT = "/home/wangchong/projects/diewei"

# 1) 收集所有文档里出现的 4 位错误码
docs = []
for base, _, files in os.walk(os.path.join(ROOT, "docs")):
    for f in files:
        if f.endswith(".md"):
            docs.append(os.path.join(base, f))
docs.sort()

# 形如 `1002`、`1603`、代码里 1002 UNAUTHENTICATED
pat = re.compile(r"(?<![\dA-Za-z])(1[0-9]{3}|20[0-9]{2})(?![\dA-Za-z])")
seen = {}
for p in docs:
    txt = io.open(p, encoding="utf-8").read()
    for m in pat.finditer(txt):
        code = m.group(1)
        if code == "1000":     # 常见于「1000 次」这类数量，跳过
            continue
        seen.setdefault(code, set()).add(os.path.relpath(p, ROOT))

print("文档中出现的 4 位码：%d 个" % len(seen))
missing = sorted(c for c in seen if c not in BY_CODE)
print("其中未定义的：", missing)
for c in missing:
    print("   ", c, sorted(seen[c])[:4])

# 2) 常量名核对：文档里「code 常量名」成对出现时，名字必须与定义一致
name_pat = re.compile(r"\b(1[0-9]{3}|20[0-9]{2})\s+([A-Z][A-Z0-9_]{3,})\b")
bad = []
for p in docs:
    txt = io.open(p, encoding="utf-8").read()
    for m in name_pat.finditer(txt):
        code, name = m.group(1), m.group(2)
        if code in BY_CODE and BY_CODE[code][1] != name:
            bad.append((os.path.relpath(p, ROOT), code, name, BY_CODE[code][1]))
print()
print("名字不匹配：%d 处" % len(bad))
for b in bad[:40]:
    print("   ", b)

# 3) 反向：已定义但文档从未提及的码
never = sorted(c for c in BY_CODE if c != "0" and c not in seen)
print()
print("已定义但所有文档都未提及：%d 个" % len(never))
print("   ", never)
