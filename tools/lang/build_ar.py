# -*- coding: utf-8 -*-
"""ios/ar.json: the Arabic words of SAUDI.TV for the Samsung TVs and the Android app (which carries a copy of its own).
Run after a change in ar_more.py or ar_base.json:  python3 tools/lang/build_ar.py"""
import json, os, re, sys
here = os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0, here)
import ar_more
base = json.load(open(os.path.join(here, "ar_base.json"), encoding="utf-8"))
m = dict(base); m.update(ar_more.MAP)
for p in ar_more.PAT: re.compile(p[0])   # a rule that cannot be read stops here, not on a TV
out = os.path.join(here, "..", "..", "ios", "ar.json")
json.dump({"v": 1, "map": dict(sorted(m.items())), "pat": ar_more.PAT}, open(out, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
open(os.path.join(here, "..", "..", "saudi1", "app", "src", "main", "res", "raw", "ar.json"), "w", encoding="utf-8").write(open(out, encoding="utf-8").read())
print(len(m), "texts,", len(ar_more.PAT), "rules,", os.path.getsize(out), "bytes")
