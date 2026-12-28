# what has to be drawn after OK on the welcome: the time the picture workers spend, and when the first new picture is shown
import sys,json,collections,time; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
code=open(sys.argv[1]).read(); at=float(sys.argv[2]) if len(sys.argv)>2 else 12.5; seed=sys.argv[3] if len(sys.argv)>3 else ""
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k');"+seed
w=TV(wel=True); w.g.add_init_script(EX)
def give(r): r.fulfill(status=200,content_type="text/javascript",body=code)
w.g.route("**/samsung.js*",give); w.g.route("**/app.js*",give)
w.open(); w.until("window.SX&&SX.st.lists.length",30000); w.wait(4000); w.g.goto("about:blank"); w.g.goto(B+"/",wait_until="commit"); w.until("window.SX&&SX.WL&&SX.WL.on",40000); w.wait(int(at*1000))
c=w.c.new_cdp_session(w.g); ev=[]; c.on("Tracing.dataCollected",lambda d:ev.extend(d["value"])); done=[]; c.on("Tracing.tracingComplete",lambda d:done.append(1))
c.send("Tracing.start",{"transferMode":"ReportEvents","traceConfig":{"includedCategories":["cc","devtools.timeline","disabled-by-default-cc.debug","viz","gpu","blink.user_timing"]}}); w.wait(400)
w.js("performance.mark('PRESS')"); w.key("ok"); w.wait(1500); c.send("Tracing.end")
for _ in range(120):
    if done: break
    w.wait(50)
t0=[e["ts"] for e in ev if e["name"]=="PRESS"][0]; r=[e for e in ev if e["name"] in("RasterTask","RasterBufferProvider::PlaybackToMemory") and e.get("ph")=="X"]
for nm in ("RasterTask",):
    b=[e for e in r if e["name"]==nm and e["ts"]<t0]; a=[e for e in r if e["name"]==nm and t0<=e["ts"]<t0+1.5e6]
    print(nm,"in the 0.4 s before:",len(b),"%.0f ms"%(sum(e["dur"] for e in b)/1000)," after the press:",len(a),"%.0f ms"%(sum(e["dur"] for e in a)/1000)," the last ends at %.0f ms"%((max([e["ts"]+e["dur"] for e in a] or [t0])-t0)/1000))
a=[e for e in r if e["name"]=="RasterTask" and t0<=e["ts"]<t0+1.5e6]
g=collections.defaultdict(list)
for e in a: g[str((e.get("args",{}).get("tileData") or {}).get("layerId"))].append(e)
for k,l in sorted(g.items(),key=lambda q:q[1][0]["ts"]): print("  layer",k,len(l),"tiles %.1f ms, from %.0f to %.0f ms"%(sum(e["dur"] for e in l)/1000,(min(e["ts"] for e in l)-t0)/1000,(max(e["ts"] for e in l)-t0)/1000),(l[0].get("args",{}).get("tileData") or {}).get("tileResolution"))
act=[(e["name"],(e["ts"]-t0)/1000) for e in ev if e["name"] in("ActivateLayerTree","CompositeLayers","Commit","DrawFrame") and t0-20000<e["ts"]<t0+500000]
print("  first pictures shown at",[round(x[1]) for x in act if x[0]=="DrawFrame"][:12],"activated at",[round(x[1]) for x in act if x[0]=="ActivateLayerTree"][:8])
print("state",w.js("[document.getElementById('s-home').className,getComputedStyle(document.getElementById('s-home')).opacity,document.getElementById('wel').className,document.querySelectorAll('video').length]")); w.shot("wx_after"); w.end()
