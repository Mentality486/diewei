import sys
from collections import Counter

sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS, RATE_POLICIES
from api_errors import BY_CODE, SEGMENTS
from api_schemas import SCHEMAS

print("endpoints", len(ENDPOINTS))
c = Counter(e["cat"] for e in ENDPOINTS)
for k in sorted(c):
    print("  %-3s %-28s %d" % (k, k, c[k]))
print("errors", len(BY_CODE))
print("schemas", len(SCHEMAS))
print("enums", sum(1 for s in SCHEMAS if s["kind"] == "enum"))
print("objects", sum(1 for s in SCHEMAS if s["kind"] == "object"))
print("doc_only", sum(1 for s in SCHEMAS if s.get("extra", {}).get("doc_only")))
print("rate policies", len(RATE_POLICIES))
print("methods", dict(Counter(e["method"] for e in ENDPOINTS)))
print("paged", sum(1 for e in ENDPOINTS if e["page"]))
print("sse", sum(1 for e in ENDPOINTS if e["produces"] == "text/event-stream"))
print("admin", sum(1 for e in ENDPOINTS if e["path"].startswith("/api/v1/admin")))
print("public", sum(1 for e in ENDPOINTS if e["auth"] == "NONE"))
