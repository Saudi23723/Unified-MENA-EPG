import sys,time,json; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def vis(w,i): return w.g.evaluate("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}",i)
def txt(w,i): return w.g.evaluate("(i)=>document.getElementById(i).textContent",i)
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(300); w.key("down","down","ok"); w.wait(600); P=w.js("[SX.L.playing.id,SX.L.playing.name]"); w.key("back"); w.wait(300)
while w.js("SX.cur()")!="home": w.key("back"); w.wait(250)
w.wait(700); w.shot("g0_home"); T("Home: what is on now on the last channel",w.js("!!document.querySelector('.tile .s2')&&document.querySelector('.tile .s2').textContent.length>2"))
# the guide
w.key("down","right"); w.wait(60); w.key("ok"); w.until("SX.cur()==='gd'",9000); w.wait(1500); w.shot("g1_guide"); T("the TV Guide opens on that channel",w.js("SX.GD.g.ch[SX.GD.r].id")==P[0],(P,w.js("SX.GD.g.ch[SX.GD.r].name")))
a=w.js("SX.gdAt(SX.GD.g.ch[SX.GD.r])"); w.key("right"); w.wait(200); b=w.js("SX.gdAt(SX.GD.g.ch[SX.GD.r])"); T("right: the next programme",b["s"]>=a["e"]-1,(a["s"],b["s"])); w.key("down","down"); w.wait(900); c=w.js("SX.gdAt(SX.GD.g.ch[SX.GD.r])"); T("down: the same hour",c["s"]<=b["s"]<c["e"] or abs(c["s"]-b["s"])<7200,(b["s"],c["s"])); w.shot("g2_guide")
fr=w.js("SX.GD.from")
for _ in range(12): w.key("right")
w.wait(400); T("past the end: two hours on",w.js("SX.GD.from")>fr); w.raw(417); w.wait(600); T("the fast key: a day",w.js("SX.GD.from")-fr>80000,w.js("SX.GD.from")-fr); w.shot("g3_nextday"); w.raw(412); w.wait(500)

while w.js("!!SX.gdAt(SX.GD.g.ch[SX.GD.r]).none"): w.key("up")
while w.js("SX.gdAt(SX.GD.g.ch[SX.GD.r]).s<Date.now()/1000"): w.key("right"); w.wait(200)
x=w.js("SX.gdAt(SX.GD.g.ch[SX.GD.r])"); w.key("ok"); w.wait(200); T("a coming one: Remind me","Remind me" in w.js("SX.M.list.items[0].t"),w.js("SX.M.list.items.map(i=>i.t)")); w.shot("g4_plan"); w.key("ok"); w.wait(300); T("kept",len(w.js("SX.Rem.all()"))==1); w.shot("g5_marked"); T("a bell on it","\u23f0" in txt(w,"gdrows"))
w.hold(); w.wait(250); T("hold: the groups",w.js("SX.M.list.items.length")>10); w.key("down","down","ok"); w.wait(1200); w.shot("g6_group"); T("another group",vis(w,"gdname")); w.key("back"); w.wait(300); T("Back: Home",w.js("SX.cur()")=="home")
# a reminder that is due
r=w.js("SX.Rem.all()")[0]; tgt=w.js("(function(){var g=SX.st.groups[3];return [g.ch[2].id,g.ch[2].name]})()"); w.js("SX.Rem.save([{c:%d,s:Math.floor(Date.now()/1000)+30,t:'Match of the Day',n:%s,pl:'dream4k'}])"%(tgt[0],json.dumps(tgt[1]))); w.until("SX.Rem.on",9000); w.wait(300); w.shot("g7_due"); T("a minute before: it says so",vis(w,"rem") and "Switching in" in txt(w,"rem")); w.until("SX.cur()==='live'&&SX.L.playing&&SX.L.playing.id===%d"%tgt[0],16000); w.wait(400); T("and changes to it, full screen",w.js("SX.L.full")); T("the reminder is gone",w.js("SX.Rem.all().length")==0)
w.js("SX.Rem.save([{c:%d,s:Math.floor(Date.now()/1000)+30,t:'Second',n:'x',pl:'dream4k'}])"%P[0]); w.until("SX.Rem.on",9000); w.wait(200); w.key("right","ok"); w.wait(300); T("Cancel: it stays",not vis(w,"rem") and w.js("SX.L.playing.id")==tgt[0])
# quality, sleep, night from the options
q=w.js("(function(){var g=null;SX.st.all.some(function(c){if(c.id>0&&SX.qualities(c).length>2){g=c;return true}});return [g.id,g.name,SX.qualities(g).map(x=>x.name)]})()"); print(q); w.js("SX.tune(%d)"%q[0]); w.wait(900); w.hold(); w.wait(250); w.shot("g8_options"); a=w.js("SX.M.list.items.map(i=>i.t)"); print(a); T("Quality is in the options",any(t.startswith("Quality") for t in a)); k=[i for i,t in enumerate(a) if t.startswith("Quality")][0]
for _ in range(k): w.key("down")
w.key("ok"); w.wait(200); w.shot("g9_quality"); T("the same channel in its qualities",w.js("SX.M.list.items.length")==len(q[2])); w.key("back"); w.wait(100); T("Back: the first list, on Quality",w.js("SX.M.list.at().t")=="Quality"); w.key("back"); w.wait(100)
w.hold(); w.wait(200); k=[i for i,t in enumerate(a) if t.startswith("Sleep")][0]
for _ in range(k): w.key("down")
w.key("ok"); w.wait(150); w.key("down","ok"); w.wait(200); T("the sleep timer is set",w.js("Math.round((SX.Sleep.at-Date.now())/60000)")==15); w.hold(); w.wait(200); T("and says so",w.js("SX.M.list.items.filter(i=>i.t==='Sleep timer')[0].v")=="15 min"); w.key("back"); w.wait(100)
# a slow connection
top=w.js("(function(){var c=SX.qualities(SX.L.playing)[0];return [c.id,c.name]})()"); w.js("SX.tune(%d)"%top[0]); w.wait(1200); w.js("SX.L.heard=1;SX.Slow.wait();SX.Slow.wait();SX.Slow.wait()"); w.wait(900); n=w.js("[SX.L.playing.id,SX.L.playing.name]"); T("three waits: the lighter copy",n[0]!=top[0],(top,n)); w.shot("ga_slow"); w.js("SX.Slow.at=Date.now()-301000;SX.Slow.a=[];SX.Slow.tick()"); w.wait(700); T("five quiet minutes: back",w.js("SX.L.playing.id")==top[0],w.js("SX.L.playing.name"))
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:6]); print("ALL OK" if ok else "SOME FAILED"); w.end()
