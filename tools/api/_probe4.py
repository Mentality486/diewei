import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS, RATE_POLICIES
from api_errors import BY_CODE

print("接口总数", len(ENDPOINTS))
print()
print("=== 要求 Idempotency-Key 的接口 ===")
for ep in ENDPOINTS:
    if ep["idem"] and "必填" in ep["idem"]:
        print(" ", ep["method"], ep["path"], "|", ep["idem"])
print()
print("=== 写接口但 idem 为空（需确认是否真的不需要幂等） ===")
for ep in ENDPOINTS:
    if ep["method"] in ("POST", "PUT", "PATCH", "DELETE") and not ep["idem"]:
        print(" ", ep["method"], ep["path"])
print()
print("=== rate 为空 ===")
for ep in ENDPOINTS:
    if not ep["rate"]:
        print(" ", ep["method"], ep["path"])
print()
print("=== 未使用的限流策略键 ===")
used = {ep["rate"] for ep in ENDPOINTS}
for k in RATE_POLICIES:
    if k not in used:
        print(" ", k)
print()
print("=== 错误码未被任何接口登记（应只剩豁免项） ===")
declared = {c for ep in ENDPOINTS for c in ep["errors"]}
print(" ", sorted(c for c in BY_CODE if c != "0" and c not in declared))
