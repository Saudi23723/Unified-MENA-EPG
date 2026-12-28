import sys; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def vis(w,i): return w.js("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}") if False else w.g.evaluate("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}",i)
def txt(w,i): return w.g.evaluate("(i)=>document.getElementById(i).textContent",i)
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
w.key("right","right","ok"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(300); w.key("right"); w.wait(150); w.key("ok"); w.until("SX.cur()==='info'&&SX.I.seas.length",15000); w.wait(900); w.shot("v1_series")
T("the first button",w.js("SX.I.btns[0][1]").endswith("Play  S1 E1"),w.js("SX.I.btns")); T("three seasons",w.js("SX.I.seas")==["1","2","3"])
w.key("down"); w.wait(300); w.shot("v2_eps"); T("down: on the episodes",w.js("[SX.I.zone,SX.I.s]")==["eps",0]); w.key("right","right","right","right","right"); w.wait(500); w.shot("v3_eps5"); T("the count",w.js("document.querySelector('.sn').textContent")=="6 / 12",w.js("document.querySelector('.sn').textContent"))
w.key("down"); w.wait(400); w.shot("v4_s2"); T("season 2",w.js("SX.I.s")==1); w.key("up","up"); w.wait(100); T("up: back to the buttons",w.js("SX.I.zone")=="btn")
# play it (the player itself is tested in player.py)
w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); w.wait(700); w.shot("v5_bar"); T("the bar is up",vis(w,"fb") and "S1 E1" in txt(w,"fname"),txt(w,"fname"))
w.g.keyboard.down("ArrowRight"); [ (w.g.wait_for_timeout(60), w.g.keyboard.down("ArrowRight")) for _ in range(6) ]; w.g.keyboard.up("ArrowRight"); w.wait(100); a=txt(w,"fseek"); w.wait(900); q3=w.js("SX.Player.pos()"); T("held: faster",q3>90000,(q3,a)); w.wait(700); T("the time under the line goes",not vis(w,"fseek"))
# leave it, come back
w.wait(5200); w.key("back"); w.wait(100)
if w.js("SX.cur()")=="film": w.key("back"); w.wait(200)
w.wait(400); w.shot("vd_after"); T("out: Resume",w.js("SX.I.btns[0][1]").endswith("Resume  S1 E1"),w.js("SX.I.btns")); t=w.js("document.querySelector('.ec .et').textContent"); T("how much is left on its picture","left" in t and " / " in t,t); T("the line under it",w.js("parseFloat(document.querySelector('.ec .el').style.width)")>20)
w.key("ok"); w.until("SX.cur()==='film'",5000); w.wait(400); w.shot("ve_ask"); T("asks: Resume or Start over",vis(w,"fask") and "Resume from" in txt(w,"fask"),txt(w,"fask")); w.wait(1500); T("and waits",w.js("SX.Player.state()")=="wait",w.js("SX.Player.state()")); w.key("ok"); w.until("SX.F.ok",8000); w.wait(300); T("resumes where it was",abs(w.js("SX.Player.pos()")-q3)<9000,(q3,w.js("SX.Player.pos()"))); w.key("back"); w.wait(100); w.key("back"); w.wait(500)
w.key("down","ok"); w.wait(300); w.shot("vf_epmenu"); T("OK on a started episode: three choices",w.js("document.getElementById('menu').classList.contains('on')")); w.key("down","ok"); w.until("SX.cur()==='film'&&SX.F.ok",9000); w.wait(300); T("from the beginning, no question",w.js("SX.Player.pos()")<4000 and not w.js("SX.F.ask"))
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:6]); print("ALL OK" if ok else "SOME FAILED"); w.end()
