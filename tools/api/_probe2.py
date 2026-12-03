import sys
from collections import defaultdict
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_schemas import SCHEMAS

g = defaultdict(list)
for s in SCHEMAS:
    if s["kind"] == "enum":
        g[tuple(v for v, _ in s["values"])].append(s["name"])
for k, v in g.items():
    if len(v) > 1:
        print("COLLISION", k, v)
