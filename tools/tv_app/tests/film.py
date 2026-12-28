import sys; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
ctl(status="active",m3u8=0,all=0,empty=0); log()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
N="document.getElementById('%s')"
def shows(w,i): return w.js(f"(function(){{var e={N%i},c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'&&Number(c.opacity)>.9}})()")
w=TV(wel=True); w.g.add_init_script(EX); asked=[]; w.g.on("request",lambda r:asked.append(r.url) if "welcome" in r.url else None)
w.open(); w.until("window.SX&&SX.WL.on",20000); w.until("SX.WL.v&&SX.WL.v.currentTime>.3",8000); T("the film runs",True); print(asked)
T("with its sound",not w.js("SX.WL.v.muted")); T("no name before its moment",not w.js(N%'wn'+".className"))
w.until("SX.WL.v&&SX.WL.v.currentTime>2.95",9000); w.shot("f1_name_in"); w.until("SX.WL.v&&SX.WL.v.currentTime>4.5",9000); w.shot("f2_pen"); T("the name",w.js(N%'wn'+".textContent")=="WelcomeGuest",w.js(N%'wn'+".textContent"))
w.until("SX.WL.v&&SX.WL.v.currentTime>7",9000); T("the button asks for OK",w.js(N%'wo'+".className")=="on"); w.until("SX.WL.p===1",9000); w.wait(900); w.shot("f3_end"); T("the film itself stays, standing on its picture",w.js("SX.WL.v.paused&&SX.WL.v.currentTime>11&&SX.WL.v.currentTime<12") and not w.js(N%'wp'+".className") and shows(w,'wn'),w.js("[SX.WL.v&&SX.WL.v.currentTime,SX.WL.v&&SX.WL.v.paused]"))
w.wait(500); w.key("ok"); T("OK goes in",not w.js("SX.WL.on") and w.js("SX.cur()")=="home" and w.js("getComputedStyle(document.getElementById('s-home')).opacity")=="1"); w.wait(700); w.key("right"); w.wait(100)
# in the middle of the film
w.open(); w.until("window.SX&&SX.WL.v&&SX.WL.v.currentTime>1",20000); w.key("ok"); w.wait(60); T("OK in the middle: Home is in front at once",w.js("getComputedStyle(document.getElementById('s-home')).opacity")=="1" and w.js("!!document.elementFromPoint(400,430).closest('#s-home')")); T("and we are in",not w.js("SX.WL.on")); w.wait(150); T("the film is silent behind it",w.js("SX.WL.v&&SX.WL.v.muted")); w.wait(700); T("and still there: the TV has all the time to draw Home",w.js("document.querySelectorAll('#wel video').length")==1); w.wait(3000); T("it is closed later, when no key is pressed",not w.js("!!SX.WL.v") and w.js("document.querySelectorAll('#wel video').length")==0 and w.js("document.getElementById('wel').className")=="")
w.open(); w.until("window.SX&&SX.WL.v&&SX.WL.v.currentTime>1",20000); w.until("SX.st.groups",20000); w.key("ok"); w.wait(150); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(100); T("a channel closes it first",not w.js("!!SX.WL.v")); t0=w.js("performance.now()"); w.until("SX.L.ok",9000); print("the channel plays after",round(w.js("performance.now()")-t0),"ms"); T("and the channel plays",True)
# left while it runs, back at once and back later
HID="h=>{Object.defineProperty(document,'hidden',{configurable:true,get:()=>h});document.dispatchEvent(new Event('visibilitychange'))}"
w.open(); w.until("window.SX&&SX.WL.v&&SX.WL.v.currentTime>1",20000); w.g.evaluate(HID,True); w.wait(200); T("away: silent",not w.js("!!SX.WL.v") or w.js("SX.WL.v.paused")); w.g.evaluate(HID,False); w.wait(700); T("back at once: the welcome is whole",w.js("SX.WL.on") and shows(w,'wp') and shows(w,'wn')); w.shot("f4_back")
w.g.evaluate(HID,True); w.wait(1700); w.g.evaluate(HID,False); w.until("SX.WL.v&&SX.WL.v.currentTime>.5",9000); T("back later: the film again from its start",w.js("SX.WL.on") and not w.js(N%'wp'+".className")); w.key("ok"); w.wait(600)
# sound off
w.js("localStorage.setItem('set_wsnd','0')"); w.open(); w.until("window.SX&&SX.WL.v&&SX.WL.v.currentTime>.3",20000); T("without sound when turned off",w.js("SX.WL.v.muted")); w.key("ok"); w.wait(500); w.js("localStorage.removeItem('set_wsnd')")
# no film: the picture
w.g.route("**/welcome2.mp4*",lambda r:r.abort()); w.open(); w.until("window.SX&&SX.WL.on",20000); w.until("SX.WL.p===1",6000); w.wait(1300); T("no film: the picture with the name",shows(w,'wp') and shows(w,'wn') and w.js("SX.WL.f")==1); w.shot("f5_nofilm"); w.key("ok"); w.wait(600); T("OK goes in",not w.js("SX.WL.on"))
# neither: the plain one
w.g.route("**/welcome.jpg*",lambda r:r.abort()); w.open(); w.until("window.SX&&SX.WL.on",20000); w.until("SX.WL.f===0",8000); w.wait(2500); w.shot("f6_plain"); T("neither: the plain welcome",w.js(N%'wel'+".className")=="on s2" and "ready" in w.js(N%'w5'+".textContent")); w.key("ok"); w.wait(600); T("OK goes in",not w.js("SX.WL.on"))
# Home lies over the welcome from the beginning, all but invisible
w.g.unroute_all()
w.open(); w.until("window.SX&&SX.WL.on",20000); w.wait(1500); T("Home is drawn while the welcome is on",w.js("document.getElementById('s-home').className").endswith("pre") and 0<float(w.js("getComputedStyle(document.getElementById('s-home')).opacity"))<.02)
w.until("SX.WL.p",25000); w.wait(1500); w.shot("wy_pre"); w.js("document.getElementById('s-home').style.visibility='hidden'"); w.wait(250); w.shot("wy_without"); w.js("document.getElementById('s-home').style.visibility=''")
from PIL import Image,ImageChops
d=ImageChops.difference(Image.open('/tmp/msx/shots/wy_pre.png').convert('RGB').crop((0,0,1920,760)),Image.open('/tmp/msx/shots/wy_without.png').convert('RGB').crop((0,0,1920,760))); m=max(x[1] for x in d.getextrema()); print("levels of 255:",m); T("nobody can see it",m<=1,m)
# the picture instead of the film
w.js("localStorage.setItem('set_wkind','pic')"); w.open(); w.until("window.SX&&SX.WL.on",20000); w.wait(2600); w.shot("wz_picture"); T("Picture: no film, the name and the button",w.js("document.querySelectorAll('video').length")==0 and w.js("document.getElementById('wn').className")=="on" and w.js("document.getElementById('wo').className")=="on" and w.js("SX.WL.on")==1); w.key("ok"); T("OK: Home at once",w.js("getComputedStyle(document.getElementById('s-home')).opacity")=="1" and not w.js("SX.WL.on")); w.wait(2000); T("and the picture is put away",w.js("document.getElementById('wel').className")==""); w.js("localStorage.removeItem('set_wkind')")
print("errors",[e for e in w.err if "ERR_FAILED" not in e]); print("ALL OK" if ok else "SOME FAILED"); w.end()
