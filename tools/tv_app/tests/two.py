# Multiview: two channels at the same time (1.15)
import sys,json; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request,urllib.parse
ok=True; PV="http://127.0.0.1:8099"; UA7="Mozilla/5.0 (SMART-TV; LINUX; Tizen 7.0) AppleWebKit/537.36 (KHTML, like Gecko) 94.0.4606.31/7.0 TV Safari/537.36"
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
def U(u): return urllib.request.urlopen(u).read()
def acct(ui=None): U(PV+"/acct?"+urllib.parse.urlencode({"ui":json.dumps(ui or {"auth":1})}))
def net(vod=""): ctl(status="active",m3u8=0,all=0,empty=0,vod=vod)
U(B+'/kv?clear=1&off=0'); log(); net(); acct()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def tv(ua=UA7,more=""):
    w=TV(ua=ua); w.g.add_init_script(EX+";"+more); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300); w.js("SX.home()"); w.wait(300)
    w.key("ok"); w.until("SX.cur()==='live'&&SX.L.ok",20000); w.wait(300); w.key("right"); w.until("SX.L.full",5000); w.wait(300); return w
items=lambda w: w.js("Array.prototype.map.call(document.querySelectorAll('#menu .row'),function(e){return e.style.visibility==='hidden'?'':e.querySelector('.nm').textContent}).filter(Boolean)")
menu=lambda w: w.js("document.getElementById('menu').classList.contains('on')"); head=lambda w: w.js("document.querySelector('#menu h2').textContent")
def choose(w,t):
    for _ in range(40):
        if w.js("(function(){var e=document.querySelector('#menu .row.sel .nm');return e&&e.textContent})()").startswith(t): break
        w.key("down",wait=25)
    w.key("ok"); w.wait(250)
eye=lambda w,k: w.js("(function(){var y=SX.MV.eye[%d],a=y.av;return {st:y.st,ok:!!y.ok,s:a?a.getState():'',r:a&&a.r,loud:a&&a.loud,path:a&&a.path,u:a&&a.u,n:y.c&&y.c.name,p:y.p&&y.p.name,x:y.x.textContent,cls:y.e.className}})()"%k)
both="SX.MV.eye[0].ok&&SX.MV.eye[1].ok"
# a TV before Tizen 7
w=tv(ua=UA7.replace("7.0","6.0")); w.hold(); w.wait(300); T("before Tizen 7: not in the list",menu(w) and "Multiview" not in items(w) and "Search" in items(w),items(w)); w.end()
# a TV of 2023
w=tv(); w.hold(); w.wait(300); T("Tizen 7: in the options, after Search",items(w)[2:4]==["Search","Multiview"],items(w)); w.shot("t1_options")
first=w.js("SX.L.playing.name"); choose(w,"Multiview"); w.until("SX.cur()==='two'&&SX.MV.eye[0].ok",15000); w.until("document.getElementById('menu').classList.contains('on')",20000); w.wait(500); w.shot("t2_pick")
a=eye(w,0); T("the channel plays on in the left half",a["s"]=="PLAYING" and a["r"]==[0,270,960,540] and a["path"]=="main" and a["n"]==first and a["loud"],a); T("the TV's own player is closed",w.js("webapis.avplay.getState()")=="NONE")
b=eye(w,1); T("the other screen waits, with another playlist",b["p"]=="strong" and b["st"]=="" and "Add a channel" in b["x"],b); T("its groups are open","strong" in head(w) and len(items(w))>=9,(head(w),items(w)))
w.key("down","down","ok"); w.wait(400); g=head(w); n=items(w); T("a group opens its channels",menu(w) and len(n)>0 and "strong" not in g,(g,n[:3])); w.key("back"); w.wait(250); T("back goes to the groups","strong" in head(w),head(w)); w.key("ok"); w.wait(300); w.key("ok"); w.until(both,15000); w.wait(400); w.shot("t3_two")
a,b=eye(w,0),eye(w,1); T("two pictures at the same time",a["s"]==b["s"]=="PLAYING" and a["r"]==[0,270,960,540] and b["r"]==[960,270,960,540],(a,b)); T("the second one on the second path",a["path"]=="main" and b["path"]=="sub",(a["path"],b["path"])); T("from two playlists","/dream4k/" in a["u"] and "/strong/" in b["u"],(a["u"],b["u"])); T("the chosen one is heard, only that one",b["loud"] and not a["loud"],(a["loud"],b["loud"]))
w.key("left"); w.wait(150); a,b=eye(w,0),eye(w,1); T("left: the sound goes there",a["loud"] and not b["loud"] and "sel" in a["cls"] and "sel" not in b["cls"],(a,b)); w.key("left"); w.wait(100); T("left again: stays",w.js("SX.MV.sel")==0)
w.key("ok"); w.wait(200); a,b=eye(w,0),eye(w,1); T("OK: big",a["r"]==[0,162,1344,756] and b["r"]==[1344,378,576,324] and a["s"]==b["s"]=="PLAYING",(a["r"],b["r"])); w.shot("t4_big"); w.key("right","ok"); w.wait(200); a,b=eye(w,0),eye(w,1); T("OK on the small one: it is the big one",a["r"]==[0,378,576,324] and b["r"]==[576,162,1344,756],(a["r"],b["r"])); w.key("ok"); w.wait(150); a,b=eye(w,0),eye(w,1); T("again: the same size",a["r"][2]==b["r"][2]==960)
u=eye(w,1)["n"]; w.key("up"); w.until("SX.MV.eye[1].ok&&SX.MV.eye[1].c.name!==%s"%json.dumps(u),9000); w.wait(200); a,b=eye(w,0),eye(w,1); T("up: the next channel, the other screen goes on",b["n"]!=u and a["s"]=="PLAYING" and b["loud"] and not a["loud"] and b["path"]=="sub",(a,b)); w.key("down"); w.until("SX.MV.eye[1].ok&&SX.MV.eye[1].c.name===%s"%json.dumps(u),9000); T("down: back to the one before",True)
w.wait(6500); w.shot("t5_quiet"); T("after a while only the two pictures",not w.js("document.getElementById('s-two').classList.contains('lit')")); w.hold(); w.wait(300); T("hold OK: the options of this screen",items(w)==["Change channel","Full screen","Make this screen big","Change playlist","Remove channel","Close Multiview"],items(w)); w.shot("t6_menu")
choose(w,"Change playlist"); T("the playlists",set(["strong","argon","aroma","dream4k","family4k"])<=set(items(w)),items(w)); choose(w,"aroma"); w.until("document.getElementById('menu').classList.contains('on')&&/aroma/.test(document.querySelector('#menu h2').textContent)",15000); w.wait(300); w.key("down","ok"); w.wait(300); w.key("ok"); w.until(both,15000); T("a channel of the new playlist","/aroma/" in eye(w,1)["u"],eye(w,1)["u"])
w.hold(); w.wait(250); choose(w,"Remove channel"); a,b=eye(w,0),eye(w,1); T("removed: an empty screen, the sound with the other",b["st"]=="" and "Add a channel" in b["x"] and a["loud"] and a["s"]=="PLAYING",(a,b)); w.key("ok"); w.wait(400); T("OK on it: choose",menu(w)); w.key("back"); w.wait(200); T("back closes the list only",w.js("SX.cur()")=="two" and not menu(w))
# hidden for a moment and back
w.js("Object.defineProperty(document,'hidden',{configurable:true,get:function(){return window.HID}});window.HID=true;document.dispatchEvent(new Event('visibilitychange'))"); w.wait(300); T("hidden: nothing plays",eye(w,0)["s"]=="NONE"); w.js("window.HID=false;document.dispatchEvent(new Event('visibilitychange'))"); w.until("SX.cur()==='two'&&SX.MV.eye[0].ok",9000); T("back at once: it goes on",eye(w,0)["s"]=="PLAYING")
w.key("back"); w.until("SX.cur()==='live'&&SX.L.full&&SX.L.ok",15000); w.wait(200); T("Back: full screen, the channel from before",w.js("SX.L.playing.name")==first and w.js("webapis.avplay.getState()")=="PLAYING",w.js("SX.L.playing.name")); T("the two players are closed",w.js("AVS.slice(1).every(function(a){return a.getState()==='NONE'})")); T("no call in a wrong state",not w.js("AVLOG.filter(function(x){return x.indexOf('!!')===0})"),w.js("AVLOG.filter(function(x){return x.indexOf('!!')===0})"))
# full screen from the second screen: the same channel in the playlist in use
w.hold(); w.wait(250); choose(w,"Multiview"); w.until("document.getElementById('menu').classList.contains('on')",15000); w.wait(300); w.key("down","down","ok"); w.wait(300); w.key("ok"); w.until(both,15000); n=eye(w,1)["n"]; T("opened again: no third player",w.js("AVS.length")==3,w.js("AVS.length")); w.hold(); w.wait(250); choose(w,"Full screen"); w.until("SX.cur()==='live'&&SX.L.full&&SX.L.ok",25000); T("full screen: that channel",w.js("SX.L.full"),(n,w.js("SX.L.playing.name"),w.js("SX.st.pl.name"))); print("    ",n,"->",w.js("SX.L.playing.name"),"on",w.js("SX.st.pl.name"))
# a reminder changes the channel
w.js("SX.st.pl.name"); w.hold(); w.wait(250); choose(w,"Multiview"); w.until("SX.cur()==='two'&&SX.MV.eye[0].ok",15000); w.js("SX.tune(SX.st.all[5].id)"); w.until("SX.cur()==='live'&&SX.L.ok",15000); T("a reminder leaves Multiview",w.js("SX.L.playing.id===SX.st.all[5].id") and w.js("AVS.slice(1).every(function(a){return a.getState()==='NONE'})"))
E=[e for e in w.err if "Failed to load" not in e]; T("no errors",not E,E[:3]); w.end()
# a TV without the second path
for flag in ("NO_SUB","ONE_PATH"):
    w=tv(more="window.%s=1"%flag); w.hold(); w.wait(250); choose(w,"Multiview"); w.until("document.getElementById('menu').classList.contains('on')&&SX.MV.eye[0].ok",15000); w.wait(300); w.key("down","down","ok"); w.wait(300); w.key("ok"); w.until("SX.MV.eye[1].bad===2",9000); w.wait(900); a,b=eye(w,0),eye(w,1); print("    ",flag,"->",b["x"]); T(flag+": it says so, and the first channel plays on","one channel at a time" in b["x"] and a["s"]=="PLAYING" and b["s"]=="NONE" and a["loud"],(a,b)); w.shot("t7_"+flag); w.key("back"); w.until("SX.cur()==='live'&&SX.L.full&&SX.L.ok",15000); T(flag+": Back is full screen",True); w.end()
# one playlist, and a provider that allows one screen
w=tv(); w.js("SX.st.lists=[SX.st.pl]"); w.hold(); w.wait(250); choose(w,"Multiview"); w.until("document.getElementById('menu').classList.contains('on')&&SX.MV.eye[0].ok",15000); T("one playlist: the same for both","dream4k" in head(w),head(w)); acct({"auth":1,"status":"Active","active_cons":"1","max_connections":"1"}); net("403"); choose(w,items(w)[-1]); w.wait(200); w.key("ok"); w.until("SX.MV.eye[1].bad===1&&/login/.test(SX.MV.eye[1].x.textContent)",30000); print("     one screen ->",eye(w,1)["x"]); T("the login allows one screen","allows one screen at a time" in eye(w,1)["x"] and eye(w,0)["s"]=="PLAYING",eye(w,1)["x"]); w.shot("t8_login"); net(); acct(); w.key("ok"); w.until(both,12000); T("OK tries again",True); w.end()
print("ALL OK" if ok else "SOME FAILED")
