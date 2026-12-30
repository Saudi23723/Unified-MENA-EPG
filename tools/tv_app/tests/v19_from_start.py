# a programme from its start: only where the provider keeps the channel
from tl import *
w=W({}); prov("/keep?d=0"); prov("/asked"); w.home(); w.wait(400)
def asked(): return [x for x in json.loads(prov("/asked")) if x[1].startswith("/timeshift")]
def menu(): return w.js("SX.M.list.items.map(function(x){return x.t})")
def pick(t):
    a=menu(); k=[i for i,y in enumerate(a) if y==t]; assert k,(t,a); c=w.js("SX.M.list.sel")
    for _ in range(abs(k[0]-c)): w.key("down" if k[0]>c else "up",wait=20)
    w.key("ok",wait=150)
g=w.js("(function(){var g=SX.st.groups.filter(function(g){return g.id!=='sports'&&g.id!=='fav'&&g.id!=='all'&&g.ch.length>12})[0];return [g.id,g.ch.map(function(c){return c.id})]})()"); ids=g[1]
def live(i): w.js("SX.tune(%d)"%i); w.until("SX.cur()==='live'&&SX.L.playing&&SX.L.playing.id===%d&&SX.L.full"%i,15000); w.until("(SX.G.got['dream4k/%d']||{}).list"%i,15000); w.wait(300)
# the provider keeps nothing: nothing is offered anywhere
w.js("SX.Fresh.check(true)"); w.until("SX.st.kept&&SX.st.kept.pl==='dream4k'",60000); T("it was asked, and nothing is kept",w.js("Object.keys(SX.st.kept.d).length")==0)
a=[i for i in ids if i%11][0]; live(a); w.hold(); w.wait(200); T("no 'From the start' in the options","From the start" not in menu(),menu()); w.key("back")
w.key("right",wait=400); T("the channel's guide begins with what is on now",w.js("(function(){var e=SX.E.l.items[0];return e.s<=Date.now()/1000&&e.e>Date.now()/1000&&!e.p&&SX.E.now===0&&SX.E.l.sel===0})()")); w.key("ok",wait=200); T("OK there closes it, as before",not w.js("document.getElementById('egp').classList.contains('on')")); T("nothing was asked for",asked()==[])
# now it keeps every second channel for two days
prov("/keep?d=2"); w.js("SX.Fresh.check(true)"); w.until("Object.keys(SX.st.kept.d).length>100",60000); n=w.js("Object.keys(SX.st.kept.d).length"); T("the channels it keeps are known",n>100,n)
kept=set(int(k) for k in w.js("Object.keys(SX.st.kept.d)")); c=[i for i in ids if i in kept and i%11][0]; d=[i for i in ids if i not in kept and i%11][0]
w.js("SX.G.got={};SX.G.n=0"); live(d); w.hold(); w.wait(200); T("a channel it does not keep: nothing new","From the start" not in menu()); w.key("back")
live(c); w.hold(); w.wait(200); m=menu(); T("one it keeps: From the start, after Search",m[3]=="From the start",m[:6]); w.shot("old_menu"); 
now=time.time(); p=w.js("SX.Old.now(SX.L.playing).s"); pick("From the start"); w.until("SX.cur()==='film'",15000); w.until("SX.F.ok",15000); w.wait(300); q=asked(); T("the player opens it",len(q)==1,q)
u=q[0][1].split("/"); want=time.strftime("%Y-%m-%d:%H-%M",time.gmtime(p+3*3600)); T("from the programme's start in the provider's own clock (+3 h)",u[5]==want,(u,want)); T("this channel, HLS first",u[6]=="%d.m3u8"%c,u); T("long enough, until now and a little",int(u[4])>=(now-p)/60,(u[4],(now-p)/60))
w.shot("old_play"); T("the small clock of the channel is gone",w.js("getComputedStyle(document.getElementById('pclock')).visibility")=="hidden"); T("its name stands in the bar",w.js("document.getElementById('fname').textContent").find("·")>0,w.js("document.getElementById('fname').textContent")); w.key("down",wait=200); m=menu(); T("the list there: Watch live, no Favorites",m[0]=="Watch live" and "Add to Favorites" not in m and "In Favorites" not in m,m); w.shot("old_list"); w.key("back",wait=150)
w.wait(6000); T("no place is kept for it",not w.js("Object.keys(localStorage).some(function(k){return /pos_dream4k_a/.test(k)})") and w.js("(localStorage.getItem('resume_dream4k')||'[]')")=="[]",w.js("localStorage.getItem('resume_dream4k')"))
for _ in range(3):
    if w.js("SX.cur()")=="film": w.key("back",wait=400)
w.until("SX.cur()==='live'&&SX.L.full&&SX.L.playing.id===%d"%c,15000); T("Back: the channel, live and full",w.js("SX.Player.state()")!="none")
# from the channel's guide: the ones of the last hours stand above what is on
w.key("right",wait=900); k=w.js("SX.E.now"); T("the last hours stand above it",k>=1 and w.js("SX.E.l.sel")==k,(k,w.js("SX.E.l.sel"))); w.key("up",wait=150); w.shot("old_egp"); T("it says what OK does","OK: watch it from the start" in w.js("document.getElementById('ed').textContent"),w.js("document.getElementById('ed').textContent")); s=w.js("SX.E.l.at().s"); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); u=asked()[0][1].split("/"); T("the one before, from its start",u[5]==time.strftime("%Y-%m-%d:%H-%M",time.gmtime(s+3*3600)),u)
# the days before: from the provider's own guide of the channel
w.js("SX.tune(%d)"%c); w.until("SX.cur()==='live'&&SX.L.full&&SX.L.playing&&SX.L.playing.id===%d"%c,15000); w.wait(300); prov("/asked"); w.key("right"); w.until("SX.E.l.items.length>40",15000); w.wait(100); i=w.js("[SX.E.now,SX.E.l.sel,SX.E.l.items.length]"); T("the days before stand above, the light stays on what is on",i[0]==i[1] and i[0]>35,i); w.shot("old_days")
its=w.js("SX.E.l.items.map(function(p){return [p.s,p.e,p.t,p.p?1:0]})"); srt=[x[0] for x in its]; T("in their order, none twice",srt==sorted(set(srt)) and all(its[j][1]<=its[j+1][0]+60 for j in range(i[0])),its[:3]); T("not older than the two days it keeps",its[0][0]>time.time()-2*86400-3600,its[0])
w.key("chup",wait=60); w.key("chup",wait=60); w.key("chup",wait=60); w.key("up",wait=150); w.shot("old_yesterday"); x=w.js("(function(){var p=SX.E.l.at();return [p.s,p.e,p.w,p.t]})()"); T("one of yesterday: its day stands beside the hour",len(x[2].split())==3,x); prov("/asked"); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); u=[y for y in json.loads(prov("/asked")) if y[1].startswith("/timeshift")][0][1].split("/"); T("it plays from its start, to its end and ten minutes more",u[5]==time.strftime("%Y-%m-%d:%H-%M",time.gmtime(x[0]+3*3600)) and u[4]=="%d"%((x[1]-x[0])/60+10),(u,x))
w.js("SX.tune(%d)"%c); w.until("SX.cur()==='live'&&SX.L.full&&SX.L.playing&&SX.L.playing.id===%d"%c,15000); prov("/keep?d=2&nog=1"); w.js("SX.Old.pt=0"); w.wait(300); w.key("right"); w.until("SX.E.l.items.length>40",15000); w.key("chup",wait=60); w.key("chup",wait=150); w.shot("old_hours"); x=w.js("(function(){var p=SX.E.l.at();return [p.s,p.e,p.t]})()"); T("no guide there: a line for each hour",x[1]-x[0]==3600 and "–" in x[2],x); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); u=asked()[-1][1].split("/"); T("  … and it plays that hour",u[5]==time.strftime("%Y-%m-%d:%H-%M",time.gmtime(x[0]+3*3600)) and u[4]=="70",u); prov("/keep?d=2"); w.js("SX.Old.pt=0")
# 'Watch live' in the player's list; and a reminder's channel does not open two
w.key("down",wait=200); pick("Watch live"); w.until("SX.cur()==='live'&&SX.L.playing&&SX.L.playing.id===%d"%c,15000); T("Watch live",True)
# HLS refused: TS
prov("/keep?d=2&ts=ts"); w.key("right",wait=900); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",20000); q=asked(); T("without HLS it is tried as TS",[x[1][-5:] for x in q][:2]==[".m3u8"[-5:],"%d.ts"%c][:1]+[("%d.ts"%c)[-5:]],[x[1] for x in q]); w.js("SX.tune(%d)"%d); w.until("SX.cur()==='live'&&SX.L.playing&&SX.L.playing.id===%d"%d,15000); w.wait(500); T("another channel in between: that one, once",w.js("SX.L.playing.id")==d)
# the TV Guide: one that has ended
prov("/keep?d=2"); live(c); w.js("SX.openGuide()"); w.until("SX.cur()==='gd'",15000); w.wait(600); w.key("left",wait=300); 
for _ in range(4):
    if w.js("(function(){var c=SX.GD.g.ch[SX.GD.r],l=(SX.G.got['dream4k/'+c.id]||{}).list||[];var p=l.filter(function(p){return SX.GD.aim>=p.s&&SX.GD.aim<p.e})[0];return p&&p.e<=Date.now()/1000})()"): break
    w.key("left",wait=250)
w.shot("old_gd"); T("nothing of the channel stands over the guide",w.js("getComputedStyle(document.getElementById('pclock')).visibility")=="hidden" and not w.js("document.getElementById('osd').classList.contains('on')")); w.key("ok",wait=250); m=menu() if w.js("SX.menuOn?SX.menuOn():document.getElementById('menu')&&document.getElementById('menu').classList.contains('on')") else []; T("an ended programme asks: from the start, or the channel",m==["Watch it from the start","Watch the channel now"],m); w.shot("old_gdm"); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); T("it plays",len(asked())==1)
for _ in range(3):
    if w.js("SX.cur()")=="film": w.key("back",wait=400)
T("Back: the TV Guide again, at its place",w.js("SX.cur()")=="gd",w.js("SX.cur()"))
# all refused: it says why and OK / Back work
prov("/keep?d=2&ts=404"); w.wait(400); w.key("ok",wait=400); w.key("ok"); w.until("SX.cur()==='film'",15000); w.wait(9000); w.shot("old_no"); T("nothing to play: told on the screen",len(w.js("document.getElementById('fmsg').textContent"))>5,w.js("document.getElementById('fmsg').textContent"))
for _ in range(3):
    if w.js("SX.cur()")=="film": w.key("back",wait=400)
T("Back from there too",w.js("SX.cur()")=="gd")
# after a new start of the app it is still known, without asking
w.c.storage_state(); prov("/keep?d=0"); prov("/asked"); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); w.until("SX.st.kept&&Object.keys(SX.st.kept.d).length>100",9000); T("known again after a restart",True)
done(w)
