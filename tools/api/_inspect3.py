import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS

idem_req = [(e["method"], e["path"]) for e in ENDPOINTS
            if e["idem"] and "必填" in e["idem"]]
print("Idempotency-Key 必填：", len(idem_req))
for m, p in idem_req:
    print("  %-6s %s" % (m, p))

print()
print("=== 变更订阅的幂等描述 ===")
for e in ENDPOINTS:
    if "subscription/change" in e["path"]:
        print(e["method"], e["path"], "->", e["idem"])

print()
print("=== 无 errors 的接口 ===")
for e in ENDPOINTS:
    if not e["errors"]:
        print("  %-6s %s" % (e["method"], e["path"]))
