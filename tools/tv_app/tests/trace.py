# what the long tasks of the start are made of
import sys,json,collections; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
code=open(sys.argv[1]).read(); pl=sys.argv[2]; slow=float(sys.argv[3])
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','%s');"%pl
w=TV(wel=True); w.g.add_init_script(EX)
def give(r): r.fulfill(status=200,content_type="text/javascript",body=code)
w.g.route("**/samsung.js*",give); w.g.route("**/app.js*",give)
w.open(); w.until("window.SX&&SX.st.lists.length",30000); w.wait(5000); w.g.goto("about:blank")
c=w.c.new_cdp_session(w.g); c.send("Emulation.setCPUThrottlingRate",{"rate":slow})
ev=[]; c.on("Tracing.dataCollected",lambda d:ev.extend(d["value"])); done=[]; c.on("Tracing.tracingComplete",lambda d:done.append(1))
c.send("Tracing.start",{"transferMode":"ReportEvents","traceConfig":{"includedCategories":["devtools.timeline","v8","blink","loading","disabled-by-default-v8.gc"]}})
w.g.goto(B+"/",wait_until="commit"); w.wait(int(sys.argv[4]) if len(sys.argv)>4 else 6000); c.send("Tracing.end")
for _ in range(100):
    if done: break
    w.wait(100)
main=collections.Counter((e["pid"],e["tid"]) for e in ev if e["name"]=="FunctionCall").most_common(1)[0][0]
x=[e for e in ev if (e["pid"],e["tid"])==main and e.get("ph")=="X" and e.get("dur",0)>30000]; t0=min(e["ts"] for e in ev if e.get("ts"))
for e in sorted(x,key=lambda e:e["ts"]):
    d=e.get("args",{}); a=d.get("data") or {}; print("%6d ms  %5d ms  %-34s %s"%((e["ts"]-t0)/1000,e["dur"]/1000,e["name"],json.dumps({k:a[k] for k in a if k in("functionName","lineNumber","url","type","resourceId","encodedDataLength","decodedBodyLength")})[:150]))
w.end()
