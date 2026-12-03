import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
import gen_openapi as g

doc = g.build_document()
schemas = doc["components"]["schemas"]
print("emitted schemas", len(schemas))
synthed = [n for n in schemas if n.startswith("CursorPageOf") or n.startswith("OffsetPageOf")]
print("synthesized", len(synthed))
print("from SCHEMAS", len(schemas) - len(synthed))
print("doc_only", sum(1 for s in g.SCHEMAS if s.get("extra", {}).get("doc_only")))

# operations / params
ops = 0
idem = 0
for p, v in doc["paths"].items():
    for m, o in v.items():
        ops += 1
        for prm in o.get("parameters", []):
            ref = prm.get("$ref", "")
            if "Idempotency" in ref:
                idem += 1
print("ops", ops, "with idem header", idem)
