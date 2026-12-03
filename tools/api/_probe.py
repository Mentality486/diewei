import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_schemas import SCHEMAS
import gen_openapi as g

print("ENUM_BY_VALUES keys:")
for k, v in g.ENUM_BY_VALUES.items():
    print("  ", v, k)

print()
for s in SCHEMAS:
    if s["kind"] != "object":
        continue
    for f in s["fields"]:
        if f.enum:
            shared = g.ENUM_BY_VALUES.get(tuple(f.enum))
            if not shared:
                print("NO-MATCH", s["name"] + "." + f.name, f.enum)
