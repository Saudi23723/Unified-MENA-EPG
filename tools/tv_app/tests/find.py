import sys,time,json; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def vis(w,i): return w.g.evaluate("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}",i)
def txt(w,i): return w.g.evaluate("(i)=>document.getElementById(i).textContent",i)
def write(w,t): w.g.evaluate("t=>{var i=document.querySelector('input');i.value=t;i.dispatchEvent(new Event('input'))}",t); w.wait(80); w.raw(65376); w.wait(80)
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
# the search, from Home
w.key("down","down"); w.wait(60); 
while w.js("SX.st&&document.querySelector('.tile.sel .t').textContent")!="Search": w.key("left")
w.key("ok"); w.wait(500); T("Search opens and asks",w.js("SX.cur()")=="find" and w.js("!!document.querySelector('input')")); w.shot("s0_ask"); inp=w.js("(function(){var i=document.querySelector('input');return i?[i.id,getComputedStyle(i).visibility]:null})()"); print(inp)
write(w,"bbc"); w.wait(900); w.shot("s1_find"); r=w.js("SX.FD.rows.map(function(r){return [r.k,r.l.length]})"); print(r,txt(w,"fdinfo")); T("channels with that name",r and r[0][0]=="live" and r[0][1]>3 and all('bbc' in n.lower() for n in w.js("SX.FD.rows[0].l.map(function(c){return SX.flat(c.name)})")))
w.key("right"); w.wait(80); c=w.js("SX.FD.rows[0].l[1].id"); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(300); T("OK plays it, full screen",w.js("SX.L.playing.id")==c and w.js("SX.L.full"))
w.key("back"); w.wait(300)
while w.js("SX.cur()")!="home": w.key("back"); w.wait(250)
# words in the middle: films, series and programmes
w.js("SX.openFind('long road')"); w.until("SX.FD.rows.length",9000); w.wait(900); w.shot("s2_films"); r={k:n for k,n in w.js("SX.FD.rows.map(function(r){return [r.k,r.l.length]})")}; T("films are found",r.get('m',0)>5,r)
while w.js("SX.FD.rows[SX.FD.r].k")!="m": w.key("down")
w.key("right","right"); w.wait(100); x=w.js("(function(){var r=SX.FD.rows[SX.FD.r];return [r.l[r.sel].id,r.l[r.sel].n]})()"); w.key("ok"); w.wait(900); w.shot("s3_page"); T("OK opens its page",w.js("SX.cur()")=="info" and w.js("SX.I.x.id")==x[0],(w.js("SX.cur()"),x)); w.key("back"); w.wait(300); T("Back: the search, on the same film",w.js("SX.cur()")=="find" and w.js("(function(){var r=SX.FD.rows[SX.FD.r];return r&&r.l[r.sel].id})()")==x[0]); w.shot("s4_back")
w.js("SX.openFind('match of the')"); w.wait(1500); w.shot("s5_prog"); r={k:n for k,n in w.js("SX.FD.rows.map(function(r){return [r.k,r.l.length]})")}; T("programmes by name",r.get('prog',0)>0,r)
w.key("back"); w.wait(100); T("first Back: the box",w.js("SX.cur()")=="find" and w.js("SX.FD.r")==-1); w.key("back"); w.wait(200); T("second: Home",w.js("SX.cur()")=="home")
# the PIN
def row(w,t):
    w.js("SX.openSet?SX.openSet():0"); 
w.js("(function(){localStorage.setItem('pin','2468');localStorage.setItem('locked_groups',JSON.stringify([String(SX.st.groups[2].id)]))})()"); g=w.js("[SX.st.groups[2].id,SX.st.groups[2].name,SX.st.groups[2].ch.length,SX.st.groups[2].ch[0].id]"); print(g)
w.key("up","up","left","left"); w.wait(60); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(400); w.key("left"); w.wait(300); w.shot("p1_groups")
i=w.js("(function(){var l=SX.L.list.items;for(var i=0;i<l.length;i++)if(String(l[i].id)===%s)return i;return -1})()"%json.dumps(str(g[0]))); w.js("(function(){SX.L.list.sel=%d;SX.L.list.fit(true)})()"%i); w.wait(150); w.shot("p1_groups"); T("a locked group says so",w.js("(function(){var a=[].slice.call(document.querySelectorAll('.row')).filter(function(e){return e.textContent.indexOf('Locked')>=0});return a.length})()")>=1)
w.key("ok"); w.wait(300); T("OK asks for the PIN",vis(w,"pin")); w.shot("p2_pin")
for n in (1,1,1,1): w.raw(48+n); w.wait(60)
w.wait(400); T("a wrong one: no",vis(w,"pin") and "Wrong" in txt(w,"pin")); w.shot("p3_wrong")
for n in (2,4,6,8): w.raw(48+n); w.wait(60)
w.wait(500); T("the right one opens it",not vis(w,"pin") and w.js("SX.L.g.id")==g[0],w.js("SX.L.g&&SX.L.g.name")); w.shot("p4_open")
while w.js("SX.cur()")!="home": w.key("back"); w.wait(250)
w.js("SX.Pin.open=false"); w.js("SX.openFind(%s)"%json.dumps(w.js("SX.flat(SX.st.byId[%d].name)"%g[3]))); w.wait(900); T("a locked group's channels are not in the search",g[3] not in (w.js("(SX.FD.rows[0]&&SX.FD.rows[0].k==='live')?SX.FD.rows[0].l.map(function(c){return c.id}):[]"))); w.key("back","back"); w.wait(200)
# settings
w.js("SX.openSet()"); w.wait(400); w.shot("p5_settings"); print(w.js("SX.Z.a.map(function(g){return g[0]+': '+g[1].map(function(r){return r[0]+' = '+String(r[1]).slice(0,60)}).join(' | ')}).join('\\n')"))
k=[i for i,n in enumerate(w.js("SX.Z.a.map(function(g){return g[0]})")) if n=="General"][0]
for _ in range(k): w.key("down")
w.key("right"); w.wait(300); w.shot("p6_general")
# backup and restore
log(); w.js("SX.Keep.save(function(e){window.KS=e})"); w.wait(400); T("the backup is sent",w.js("window.KS") is None); d=[x for x in log() if x[0]=='/api/backup']; T("once",len(d)==1,d); v=json.loads(w.js("SX.Keep.dump()"))["v"]; T("no logins, no PIN, no lists in it",not [k for k in v if k in('code','lists','pin') or k.startswith(('vt_','vc_'))],list(v)[:40]); w.js("localStorage.setItem('favorites','[]');localStorage.removeItem('locked_groups')"); w.js("SX.Keep.load(function(e,t){window.KL=[e,t]})"); w.wait(400); T("and put back",w.js("localStorage.getItem('locked_groups')")==json.dumps([str(g[0])]).replace(", ",","),w.js("[KL,localStorage.getItem('locked_groups')]"))
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:6]); print("ALL OK" if ok and not w.err else "SOME FAILED"); w.end()
