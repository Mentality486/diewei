import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
from api_endpoints import ENDPOINTS

print("=== 分页接口的 query 参数（检查是否有 cursor/limit 或 page/size） ===")
for ep in ENDPOINTS:
    if ep["page"]:
        names = [f.name for f in ep["query"]]
        need = ("cursor", "limit") if ep["page"] == "CURSOR" else ("page", "size")
        miss = [n for n in need if n not in names]
        flag = "MISSING " + str(miss) if miss else "ok"
        print(" %-6s %-8s %-55s %s" % (ep["page"], ep["method"], ep["path"], flag))

print()
print("=== 分页接口的 resp 元素类型 ===")
for ep in ENDPOINTS:
    if ep["page"]:
        print(" %-55s -> %s" % (ep["path"], ep["resp"]))
