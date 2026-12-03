import yaml

d = yaml.safe_load(open("/home/wangchong/projects/diewei/docs/04-api/OPENAPI.yaml"))
print("tags:", [t["name"] for t in d["tags"]])

# 每个 tag 的操作数
from collections import Counter

c = Counter()
for p, v in d["paths"].items():
    for m, o in v.items():
        for t in o.get("tags", []):
            c[t] += 1
for k, n in sorted(c.items(), key=lambda x: -x[1]):
    print("  %-16s %d" % (k, n))

# 错误码 usage
errc = Counter()
for p, v in d["paths"].items():
    for m, o in v.items():
        for st, r in o.get("responses", {}).items():
            if st.startswith("4") or st.startswith("5"):
                errc[st] += 1
print("error responses by status:", dict(sorted(errc.items())))
