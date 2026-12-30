# what an Android device wrote for its people (taken from the emulator's own exchange) comes in right here, and goes out unchanged
from tl import *
import urllib.request
KV=json.load(open("/tmp/s9/sync_kv.json",encoding="utf-8")); now=int(time.time()*1000)
w=W({}); G("http://127.0.0.1:8098/kv?clear=1") if "G" in globals() else None; w.home(); w.wait(300)
ids=w.js("SX.st.groups.filter(function(g){return g.id!=='sports'&&g.id!=='fav'&&g.id!=='all'&&g.ch.length>12})[0].ch.map(function(c){return c.id})")
old=sorted({k.split("#")[1] for k in KV if "favorites#" in k}); m={o:str(ids[i+2]) for i,o in enumerate(old)}; print("ids",m)
def conv(k):
    k=k.replace("71eb5687","dream4k")
    for a,b in m.items(): k=k.replace("#"+a,"#"+b)
    return k
items=[{"k":conv(o["k"]),"t":now-50000 if o["t"]>1 else 1,"v":o["v"]} for o in KV.values()]
urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8098/api/sync2",data=json.dumps({"code":"99999999","since":0,"items":items}).encode(),headers={"Content-Type":"application/json"})).read()
G("http://127.0.0.1:8098/log"); w.js("SX.Sync.soon(10)"); w.until("(localStorage.getItem('profiles')||'').indexOf('Omar')>0",15000); w.wait(600)
P=json.loads(w.js("localStorage.getItem('profiles')")); T("the people of the Android device are here",sorted((p["n"],p["kid"]) for p in P)==[("Omar",0),("ليلى",1)],P)
oid=[p["id"] for p in P if p["n"]=="Omar"][0]; want={k.split("#")[1] for k in map(conv,KV) if k.startswith("u%s.favorites#"%oid)}; first={k.split("#")[1] for k in map(conv,KV) if k.startswith("favorites#")}
T("Omar's favorites are Omar's",set(map(str,json.loads(w.js("localStorage.getItem('u%s.favorites')"%oid) or "[]")))==want and want,(w.js("localStorage.getItem('u%s.favorites')"%oid),want)); T("the first one's are the first one's",first<=set(map(str,json.loads(w.js("localStorage.getItem('favorites')") or "[]"))),(w.js("localStorage.getItem('favorites')"),first))
r=json.loads(w.js("localStorage.getItem('u%s.resume_dream4k')"%oid) or "[]"); T("and his film, at its place",len(r)==1 and r[0]["t"]=="The Long Road" and w.js("localStorage.getItem('u%s.pos_dream4k_m100005')"%oid)=="61000",r)
# nothing that came is sent back as a change of this TV
w.wait(3500); G("http://127.0.0.1:8098/log"); w.js("SX.Sync.soon(10)"); w.wait(3600); sent=[json.loads(x[1])["items"] for x in json.loads(G("http://127.0.0.1:8098/log")) if x[0]=="/api/sync2"]; back=[i["k"] for s in sent for i in s if conv(i["k"]) in [j["k"] for j in items]]; T("nothing of it goes back as this TV's own change",sent and not back,(len(sent),back))
# he is chosen here: his things, and a new favorite goes out under his name in Android's own words
w.js("SX.Who.use(SX.Who.all().filter(function(p){return p.id==='%s'})[0])"%oid); w.wait(300); T("he watches here",w.js("SX.Who.me().n")=="Omar",w.js("SX.Who.me().n")); w.js("(function(){var c=SX.st.byId[%d];SX.flip(c)})()"%ids[9]) if w.js("typeof SX.flip")=="function" else None; w.wait(3500); w.js("SX.Sync.soon(10)"); w.wait(1500); kv=json.loads(G("http://127.0.0.1:8098/kv")); k="u%s.favorites#%d"%(oid,ids[9]); T("his new favorite goes out under his name only",kv.get(k,{}).get("v")=="1" and "favorites#%d"%ids[9] not in kv,[x for x in kv if "favorites" in x])
done(w)
