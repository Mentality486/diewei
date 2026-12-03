import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS

writes = [e for e in ENDPOINTS if e["method"] in ("POST", "PUT", "PATCH", "DELETE")]
print("write ops", len(writes))
print("with idem text", sum(1 for e in writes if e["idem"]))
print("idem required", sum(1 for e in writes if e["idem"] and "必填" in e["idem"]))
print("with body", sum(1 for e in writes if e["body"]))
print("body None:", [e["method"] + " " + e["path"] for e in writes if not e["body"]])
