import sys,json,time,urllib.request; sys.path.insert(0,'/tmp/msx'); import run; from run import B,ctl,log
from playwright.sync_api import sync_playwright
run.OUT="/tmp/w17t/shots"; import os; os.makedirs(run.OUT,exist_ok=True); OK=[0,0]
urllib.request.urlopen(B+"/kv?clear=1&off=0").read()
def T(n,c,x=""):
    OK[0 if c else 1]+=1; print(("PASS " if c else "FAIL ")+n,"" if c else x,flush=True)
def G(u): return urllib.request.urlopen(u).read()
def prov(p): return G("http://127.0.0.1:8099"+p)
class W(run.TV):
    def __init__(s,ls=None,pl="dream4k",like=None,init="",tz="America/Chicago",wel=False):
        if like: s.p,s.b=like.p,like.b
        else: s.p=sync_playwright().start(); s.b=s.p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--autoplay-policy=no-user-gesture-required","--no-sandbox","--no-proxy-server","--host-resolver-rules=MAP image.tmdb.org 127.0.0.1:8097,MAP * ~NOTFOUND,EXCLUDE 127.0.0.1","--ignore-certificate-errors"])
        s.c=s.b.new_context(viewport={"width":1920,"height":1080},timezone_id=tz); s.g=s.c.new_page(); s.err=[]; s.g.on("pageerror",lambda e:s.err.append(str(e)))
        s.g.add_init_script(open("/tmp/msx/node_modules/hls.js/dist/hls.min.js").read()); s.g.add_init_script(open("/tmp/msx/mock.js").read())
        s.g.add_init_script(("" if wel else "window.SAUDI_TEST.nowel=1;")+"window.SAUDI_TEST.words='http://127.0.0.1:8098/ar.json';window.SAUDI_TEST.speed='http://127.0.0.1:8098/t/film.mp4';window.SAUDI_TEST.expose=function(o){window.SX=o};if(!localStorage.getItem('pl')){localStorage.setItem('pl','"+pl+"');var o="+json.dumps(ls or {})+";for(var k in o)localStorage.setItem(k,typeof o[k]==='string'?o[k]:JSON.stringify(o[k]));}"+init)
    def home(s): s.open(); s.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); return s
def done(*w):
    for x in w:
        T("no error on the page",not x.err,x.err[:3])
    w[0].b.close(); w[0].p.stop(); print("good %d, bad %d"%tuple(OK))
