# why a video does not start, and trying again by itself (1.14)
import sys,json; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request,urllib.parse
ok=True; PV="http://127.0.0.1:8099"
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
def U(u): return urllib.request.urlopen(u).read()
U(B+'/kv?clear=1&off=0'); log()
def acct(ui=None,down="",vod="404"): U(PV+"/acct?"+urllib.parse.urlencode({"ui":json.dumps(ui or {"auth":1}),"down":down,"vod":vod}))
def net(vod="",all=0): ctl(status="active",m3u8=0,all=all,empty=0,vod=vod)
net(); acct()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o;o.Why.WAIT=[3,3,3]}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
msg=lambda: w.js("document.getElementById('fmsg').textContent"); pm=lambda: w.js("document.getElementById('pmsg').textContent")
w.key("right","right","ok"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(300); w.key("right"); w.wait(150); w.key("ok"); w.until("SX.cur()==='info'&&SX.I.seas.length",15000); w.wait(300)
def ep(k):
    w.js("(function(){var I=SX.I;I.zone='eps';I.s=0;I.k['1']=%d;})()"%k); w.js("SX.rowsDraw()"); w.key("ok"); w.wait(250)
    if w.js("document.getElementById('menu').classList.contains('on')"): w.key("down","ok")
def why(n,ms=16000): w.until("SX.Why.o&&SX.Why.o.l",ms); w.wait(100); print("   ",n,"->",msg())
def out():
    for _ in range(4):
        if w.js("SX.cur()")!="film": break
        w.key("back"); w.wait(150)
    w.wait(300)
ep(0); w.until("SX.F.ok&&SX.Player.pos()>0",9000); T("a good episode plays",True); out()
# the provider's video server is down
net(vod="502"); acct(vod="502"); ep(1); w.until("SX.Why.o",9000); T("says it looks for the reason","Looking for the reason" in msg(),msg()); why("502"); w.shot("y1_502")
T("the provider's video server is down","provider’s video server is down  (502)" in msg() and "Trying again in" in msg() and "OK = now" in msg(),msg()); T("no length of another episode on the bar"," / " not in w.js("document.getElementById('fpos').textContent"),w.js("document.getElementById('fpos').textContent"))
net(); acct(); w.until("SX.F.ok&&SX.Player.pos()>0",12000); T("it comes back by itself when the server is back",w.js("SX.F.ok") and w.js("SX.Why.n")==0 and msg()=="",msg()); out()
# three times by itself, then it waits for OK
net(vod="503"); acct(vod="503"); ep(1); w.until("SX.Why.n===4&&SX.Why.o&&SX.Why.o.l",90000); w.wait(4500); T("three times by itself, then it waits",w.js("SX.Why.n")==4 and "OK = try again" in msg() and "Trying again" not in msg(),(w.js("SX.Why.n"),msg())); w.shot("y2_wait")
net(); w.key("ok"); w.until("SX.F.ok&&SX.Player.pos()>0",9000); T("OK tries at once and it plays",w.js("SX.Why.n")==0); out()
# OK while it counts
net(vod="502"); acct(vod="502"); w.js("SX.Why.WAIT=[60,60,60]"); ep(2); why("counting"); net(); w.key("ok"); w.until("SX.F.ok&&SX.Player.pos()>0",9000); T("OK while it counts: at once",True); out()
# the file is not there any more
net(vod="404"); acct(vod="404"); ep(1); why("404"); T("the video is gone at the provider","does not have this video any more" in msg() and "OK = try again" in msg(),msg()); w.key("left","right","up"); w.wait(200); T("the other keys do nothing there",w.js("!!SX.Why.o") and w.js("SX.cur()")=="film"); w.key("down"); w.wait(300); T("down still opens the list",w.js("document.getElementById('menu').classList.contains('on')")); w.key("back"); w.wait(200); w.key("back"); w.wait(300); T("back leaves",w.js("SX.cur()")=="info" and not w.js("!!SX.Why.o"),w.js("SX.cur()"))
# refused
net(vod="403"); acct(vod="403"); ep(1); why("403"); T("refused","refused this video  (403)" in msg(),msg()); out()
# the login is in use elsewhere / ended / blocked / wrong
for ui,tx,again in (({"auth":1,"status":"Active","active_cons":"1","max_connections":"1"},"in use on another device  (1 of 1)",True),({"auth":1,"status":"Expired"},"this login is expired",False),({"auth":1,"status":"Active","exp_date":"1600000000"},"this login is expired",False),({"auth":1,"status":"Banned"},"this login is banned",False),({"auth":0},"does not accept this login",False)):
    acct(ui=ui,vod="403"); ep(1); why(tx); T(tx,tx in msg() and (("Trying again in" in msg())==again),msg()); out()
net(vod="502"); acct(ui={"auth":1,"status":"Active","active_cons":"1","max_connections":"2"},vod="502"); ep(1); why("1 of 2"); T("one of two in use is no reason","server is down" in msg(),msg()); out()
# the provider is silent, our own site answers
acct(down="503"); net(vod="502"); ep(1); why("provider silent"); T("the provider is not answering","The provider is not answering" in msg() and "Trying again" in msg(),msg()); w.shot("y3_prov"); out()
# no internet at all
ep(1); w.until("SX.Why.o",9000); w.c.set_offline(True); w.until("SX.Why.o&&SX.Why.o.l",30000); T("no internet on this TV","No internet on this TV" in msg(),msg()); w.shot("y4_net"); w.c.set_offline(False); out()
# a film the TV cannot play although the server gives it
net(vod="200"); acct(vod="200"); w.js("SX.Why.WAIT=[2,2,2]"); ep(1); w.until("SX.Why.n===2&&SX.Why.o&&SX.Why.o.l",40000); w.wait(200); T("the file comes but does not play","cannot play this file" in msg() and "OK = try again" in msg(),msg()); out()
# live
net(); acct(); w.js("SX.Why.WAIT=[3,3,3]")
for _ in range(4):
    if w.js("SX.cur()")=="home": break
    w.key("back"); w.wait(300)
w.js("SX.home()"); w.wait(400); w.key("left","left","ok"); w.until("SX.cur()==='live'&&SX.L.ok",20000); w.wait(300)
net(vod="502"); acct(vod="502"); w.key("down"); w.wait(600); w.key("ok"); w.until("SX.Why.o&&SX.Why.o.l",20000); w.wait(100); print("    live ->",pm()); w.shot("y5_live"); T("live: the reason beside the list","is down  (502)" in pm() and "Trying again" in pm(),pm())
w.key("right"); w.wait(400); T("full screen: the reason there",w.js("SX.L.full") and "Trying again" in msg() or "Connecting" in msg() or "Loading" in msg(),(w.js("SX.L.full"),msg())); w.until("SX.Why.o&&SX.Why.o.l",20000); w.shot("y6_live_full"); w.until("SX.Why.n===4&&SX.Why.o&&SX.Why.o.l",60000); w.wait(7000); T("it stays on the screen","OK = try again" in msg(),msg())
net(); w.key("ok"); w.until("SX.L.ok",9000); T("full screen: OK tries again and it plays",w.js("SX.Why.n")==0 and msg()=="",msg())
net(vod="502"); w.key("up"); w.until("SX.Why.o",9000); net(); w.key("up"); w.until("SX.L.ok",12000); w.wait(300); T("another channel forgets the reason",not w.js("!!SX.Why.o") and w.js("SX.Why.n")==0)
E=[e for e in w.err if "Failed to load resource" not in e]; T("no errors",not E,E[:3]); print("ALL OK" if ok else "SOME FAILED"); net(); acct(); w.end()
