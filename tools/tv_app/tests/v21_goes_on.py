# a programme opened from its start while it is on: where its copy ends, the rest goes on by itself
from tl import *
w=W({},init="(function(){var r=Date.now;window.OFF=0;Date.now=function(){return r.call(Date)+window.OFF*1000}})();"); prov("/keep?d=2&list=1"); prov("/asked"); w.home(); w.wait(400)
def asked(): return [x[1] for x in json.loads(prov("/asked")) if x[1].startswith("/timeshift")]
def ahead(n,ts="ok"): prov("/keep?d=2&list=1&ts=%s&ahead=%d"%(ts,n)); w.js("window.OFF=%d"%n)
w.js("SX.Fresh.check(true)"); w.until("SX.st.kept&&Object.keys(SX.st.kept.d).length>100",60000)
kept=set(int(k) for k in w.js("Object.keys(SX.st.kept.d)")); ids=w.js("SX.st.groups.filter(function(g){return g.id!=='sports'&&g.id!=='fav'&&g.id!=='all'&&g.ch.length>12})[0].ch.map(function(c){return c.id})"); c=[i for i in ids if i in kept and i%11][0]
def live(): w.js("SX.tune(%d)"%c); w.until("SX.cur()==='live'&&SX.L.playing&&SX.L.playing.id===%d&&SX.L.full"%c,15000); w.wait(300)
def start(ago,left):
    """a programme that began `ago` minutes ago and has `left` more to go, from its start"""
    w.js("(function(){var t=Date.now()/1000;SX.Old.play(SX.L.playing,{s:Math.floor(t/60)*60-%d*60,e:Math.floor(t/60)*60+%d*60,at:'The match',bt:''},'live')})()"%(ago,left)); w.until("SX.cur()==='film'&&SX.F.ok",20000); w.wait(300)
def dur(): return round(w.js("SX.Player.dur()")/60000,1)
def pos(): return w.js("SX.Player.pos()")/1000
def toend(back=4): w.js("SX.Player.seek?SX.Player.seek(SX.Player.dur()-%d):webapis.avplay.seekTo(SX.Player.dur()-%d)"%(back*1000,back*1000))
live(); t0=time.time(); start(35,70); q=asked(); T("35 minutes late: the copy is 35 minutes long",len(q)==1 and dur()==35,(q,dur()))
# 30 minutes later the end of the copy comes
ahead(1800); toend(); w.until("SX.F.ok&&SX.Player.dur()>36*60000",20000); w.wait(400); q=asked(); T("where it ends the rest goes on: asked for again from the same start",len(q)==1 and dur()==65,(q,dur()))
p=pos(); T("… at the same second, nothing is missed",2085<=p<=2110,p); T("still the programme",w.js("SX.cur()")=="film" and "The match" in w.js("document.getElementById('fname').textContent")); w.shot("more_on")
# after the programme's end: to its end and ten minutes more, then the channel itself
ahead(1800+3*3600); toend(); w.until("SX.F.ok&&SX.Player.dur()>66*60000",20000); w.wait(400); q=asked(); T("after its end: to the end and ten minutes",len(q)==1 and dur()==115,(q,dur()))
toend(3); w.until("SX.cur()==='live'",20000); w.wait(300); T("then the channel itself, live",w.js("SX.L.full&&SX.L.playing.id===%d"%c) and not asked())
# less than two minutes behind: the channel itself
ahead(0); live(); start(35,70); asked(); ahead(20); toend(3); w.until("SX.cur()==='live'",20000); T("caught up with: the channel itself, live",not asked())
# a provider that gives TS only: a new piece from the minute the last one ended
prov("/keep?d=2&list=1&ts=ts"); w.js("window.OFF=0"); live(); start(35,70); q=asked(); T("TS: asked for as a list, then as TS",len(q)==2 and q[1].endswith(".ts"),q); m0=q[1].split("/")
ahead(1800,"ts"); toend(3); w.until("SX.F.u[0].slice(-3)==='.ts'&&SX.F.ok",20000); w.wait(300); q=[x for x in asked() if x!="/".join(m0)]; T("  … the next piece as TS at once",len(q)==1 and q[0].endswith(".ts"),q); m1=q[0].split("/")   # (the browser asks for the same file again when it jumps in it)
import datetime as D
f=lambda z: D.datetime.strptime(z,"%Y-%m-%d:%H-%M"); gap=(f(m1[5])-f(m0[5])).total_seconds()/60; T("  … from the minute the last one had reached",33<=gap<=35,(m0[5],m1[5])); T("  … until now",30<=int(m1[4])<=38,m1)
# a copy that does not grow does not go round and round
w.js("SX.F.x.old.r=1e12"); toend(3); w.until("SX.cur()==='live'",20000); T("a copy that does not grow: the channel itself",not [x for x in asked() if x!="/".join(m1)])
prov("/keep?d=0"); done(w)
