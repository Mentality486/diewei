import sys
sys.path.insert(0, "/home/wangchong/projects/diewei/tools/api")
import gen_openapi as g

doc = g.build_document()
schemas = doc["components"]["schemas"]
synth = sorted(n for n in schemas if n.startswith(("CursorPageOf", "OffsetPageOf")))
doc_only = sorted(s["name"] for s in g.SCHEMAS if s.get("extra", {}).get("doc_only"))
missing = sorted(n for n in doc_only if n in schemas)
print("SCHEMAS total:", len(g.SCHEMAS))
print("doc_only:", len(doc_only), doc_only)
print("doc_only still emitted:", missing)
print("emitted:", len(schemas))
print("synthesized:", len(synth))
print("SCHEMAS - doc_only =", len(g.SCHEMAS) - len(doc_only) + len(missing))
print()
print("synthesized names:", synth)
