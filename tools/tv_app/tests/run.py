import sys,time,json,urllib.request,subprocess,os
from playwright.sync_api import sync_playwright
B="http://127.0.0.1:8098"; OUT="/tmp/msx/shots"; os.makedirs(OUT,exist_ok=True)
def ctl(**k): urllib.request.urlopen(B+"/ctl?"+"&".join(f"{a}={b}" for a,b in k.items())).read()
def log(): return json.loads(urllib.request.urlopen(B+"/log").read())
class TV:
    def __init__(s,noav=False,fresh=True,store=None,like=None,tz="America/Chicago",wel=False,ua=None):
        if like: s.p,s.b=like.p,like.b
        else: s.p=sync_playwright().start(); s.b=s.p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--autoplay-policy=no-user-gesture-required","--no-sandbox"])
        s.c=s.b.new_context(viewport={"width":1920,"height":1080},timezone_id=tz,storage_state=store,**({"user_agent":ua} if ua else {})); s.g=s.c.new_page(); s.err=[]
        s.g.on("pageerror",lambda e:s.err.append(str(e))); s.g.on("console",lambda m:s.err.append("console "+m.text) if m.type=="error" and "404" not in m.text and "502" not in m.text and "ERR_" not in m.text else None)
        if noav: s.g.add_init_script("window.NO_AV=1")
        s.g.add_init_script(open("/tmp/msx/node_modules/hls.js/dist/hls.min.js").read()); s.g.add_init_script(open("/tmp/msx/mock.js").read())
        if not wel: s.g.add_init_script("window.SAUDI_TEST.nowel=1")
    def open(s): s.g.goto(B+"/"); return s
    def key(s,*ks,wait=60):
        M={"ok":"Enter","up":"ArrowUp","down":"ArrowDown","left":"ArrowLeft","right":"ArrowRight","back":"Escape","chdown":"PageDown","chup":"PageUp"}
        for k in ks: s.g.keyboard.press(M.get(k,k)); s.g.wait_for_timeout(wait)
    def hold(s): s.g.keyboard.down("Enter"); s.g.wait_for_timeout(800); s.g.keyboard.up("Enter"); s.g.wait_for_timeout(80)
    def raw(s,code): s.g.evaluate("c=>{var e=new Event('keydown',{bubbles:true,cancelable:true});e.keyCode=c;document.dispatchEvent(e)}",code)
    def wait(s,ms): s.g.wait_for_timeout(ms)
    def shot(s,n): s.g.screenshot(path=f"{OUT}/{n}.png")
    def js(s,e): return s.g.evaluate(e)
    def until(s,e,ms=15000): s.g.wait_for_function(e,timeout=ms)
    def end(s): s.b.close(); s.p.stop()
