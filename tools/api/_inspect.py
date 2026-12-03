import yaml

d = yaml.safe_load(open("/home/wangchong/projects/diewei/docs/04-api/OPENAPI.yaml"))
ops = [(m, p) for p, v in d["paths"].items() for m in v]
print("paths", len(d["paths"]))
print("operations", len(ops))
print("schemas", len(d["components"]["schemas"]))
print("parameters", len(d["components"]["parameters"]))
print("responses", len(d["components"]["responses"]))
print("securitySchemes", list(d["components"]["securitySchemes"]))
print("openapi", d["openapi"])
print("tags", len(d.get("tags", [])))
sec = sum(1 for _, v in d["paths"].items() for m, o in v.items() if o.get("security"))
print("secured ops", sec)
sse = [(m, p) for p, v in d["paths"].items() for m, o in v.items()
       if "text/event-stream" in str(o.get("responses", {}))]
print("sse ops", sse)
