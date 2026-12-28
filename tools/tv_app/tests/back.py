import sys
sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "")
w=TV(wel=True); w.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; window.HID=false; Object.defineProperty(document,'hidden',{get:function(){return window.HID}});")
def away(ms): w.js("window.HID=true;document.dispatchEvent(new Event('visibilitychange'))"); w.wait(ms); w.js("window.HID=false;document.dispatchEvent(new Event('visibilitychange'))"); w.wait(300)
S=lambda: w.js("[SX.cur(),SX.WL.on,SX.Player.state(),SX.L.full]")
w.open(); w.until("window.SX&&SX.WL.on",20000); w.wait(400); w.key("ok"); w.wait(600); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",8000); w.wait(900); w.key("ok"); w.wait(500); T("a channel full screen",w.js("SX.L.full"),S())
away(600); T("a moment away: goes on where it was",w.js("SX.cur()==='live'&&!SX.WL.on"),S()); w.wait(600)
away(2000); T("left and opened again: the welcome",w.js("SX.WL.on===1&&SX.cur()==='home'"),S()); T("nothing plays behind it",w.js("SX.Player.state()") in ("none","idle"),S()); w.wait(400); w.key("ok"); w.wait(600); T("OK: Home",w.js("SX.cur()==='home'&&!SX.WL.on"),S()); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",8000); w.wait(500); T("and Live TV opens as usual",not w.js("SX.L.full"),S())
w.key("back"); w.wait(200)
while w.js("SX.cur()")!="home": w.key("back"); w.wait(200)
away(2000); T("from Home too",w.js("SX.WL.on===1"),S()); w.key("ok"); w.wait(600)
# in the middle of a film: its place is kept, then the welcome
w.key("right","ok"); w.wait(900); w.key("right","ok"); w.wait(600); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",15000); w.wait(1500); w.js("SX.Player.seek(90000)"); w.wait(1800); away(2000); T("from a film: the welcome, and its place is kept",w.js("SX.WL.on===1&&SX.cur()==='home'") and len(w.js("SX.places()"))==1,(S(),w.js("SX.places()"))); w.wait(300); w.key("ok"); w.wait(600)
w.js("localStorage.setItem('set_open_last','1')"); away(2000); w.wait(1200); T("with 'start on the last channel': straight to it",w.js("SX.cur()==='live'&&SX.L.full&&!SX.WL.on"),S())
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:5]); w.end(); print("ALL OK" if ok else "SOMETHING FAILED")
