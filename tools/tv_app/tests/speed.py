# how long until a group's posters are all on the screen: real lists of Dream4k, a picture server with a home line's speed, a slow processor
import sys,json,time,urllib.request,ssl; sys.path.insert(0,'/tmp/msx')
import run; from run import B,ctl,log
from playwright.sync_api import sync_playwright
app=sys.argv[1]; slow=float(sys.argv[2]) if len(sys.argv)>2 else 6
code=open(app).read(); urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log(); urllib.request.urlopen(B+'/real?on=1&lag=600').read()
C=ssl.create_default_context(); C.check_hostname=False; C.verify_mode=ssl.CERT_NONE
def pics(clear=False): return json.loads(urllib.request.urlopen('https://127.0.0.1:8097/log'+('?clear' if clear else ''),context=C).read())
class T2(run.TV):
    def __init__(s):
        s.p=sync_playwright().start(); s.b=s.p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--autoplay-policy=no-user-gesture-required","--no-sandbox","--no-proxy-server","--host-resolver-rules=MAP image.tmdb.org 127.0.0.1:8097,MAP * ~NOTFOUND,EXCLUDE 127.0.0.1","--ignore-certificate-errors"])
        s.c=s.b.new_context(viewport={"width":1920,"height":1080},timezone_id="America/Chicago"); s.g=s.c.new_page(); s.err=[]; s.g.on("pageerror",lambda e:s.err.append(str(e)))
        s.g.add_init_script(open("/tmp/msx/node_modules/hls.js/dist/hls.min.js").read()); s.g.add_init_script(open("/tmp/msx/mock.js").read()); s.g.add_init_script("window.SAUDI_TEST.nowel=1")
w=T2(); w.g.route("**/samsung.js*",lambda r:r.fulfill(status=200,content_type="text/javascript",body=code)); w.g.route("**/app.js*",lambda r:r.fulfill(status=200,content_type="text/javascript",body=code))
w.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')")
w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); print(w.js("document.getElementById('hfoot').textContent"))
if len(sys.argv)>3: w.wait(int(sys.argv[3])*1000); print("groups on the TV:",w.js("Object.keys(JSON.parse(localStorage.getItem('vt_dream4k_m')||'{}')).length+' + '+Object.keys(JSON.parse(localStorage.getItem('vt_dream4k_s')||'{}')).length"))
c=w.c.new_cdp_session(w.g); c.send("Emulation.setCPUThrottlingRate",{"rate":slow})
# all the posters of the two full rows are there: loaded, and the place asked for
W="""()=>{window.READY=function(){var V=SX.V,n=0,want=0,c=V.cells,i,e;if(!V.grid.length)return false;for(i=0;i<c.length;i++){e=c[i];if(getComputedStyle(e).visibility==='hidden')continue;var y=e.getBoundingClientRect().top;if(y>1000)continue;if(!e._x)return false;var u=e.im.getAttribute('src');if(!u||u.indexOf('image.tmdb')<0)continue;want++;if(e.im.complete&&e.im.naturalWidth)n++}return want>0&&n===want};
window.TIMEIT=function(cat){return new Promise(function(ok){var t0=performance.now(),list=0;(function f(){if(String(SX.V.cat&&SX.V.cat.id)===String(cat)&&SX.V.grid.length){if(!list)list=performance.now()-t0;if(READY()){ok([Math.round(list),Math.round(performance.now()-t0)]);return}}if(performance.now()-t0>20000){ok([Math.round(list),-1]);return}requestAnimationFrame(f)})()})}}"""
w.js(W)
def visit(series,n):
    while w.js("SX.cur()")!="home": w.key("back",wait=300)
    w.js("SX.openVod(%s)"%("true" if series else "false")); w.until("SX.V.cl.items.length>5",20000); w.wait(300); ids=w.js("SX.V.cl.items.map(function(c){return c.id})"); out=[]
    # to the first group, then one group after another
    while w.js("SX.V.cl.sel")<2: w.key("down",wait=80)
    w.wait(400)
    for i in range(n):
        k=ids[w.js("SX.V.cl.sel")+1]; w.g.evaluate("k=>{window.P=null;TIMEIT(k).then(function(v){window.P=v})}",str(k)); w.g.keyboard.press("ArrowDown"); w.until("window.P",25000); out.append(w.js("window.P")); w.wait(700)
    return out
def say(t,a): print("%-34s list %5d ms   posters %5d ms   (each: %s)"%(t,sum(x[0] for x in a)/len(a),sum(x[1] for x in a)/len(a)," ".join(str(x[1]) for x in a)),flush=True)
pics(True); say("movies, first time",visit(False,7)); print("   pictures",pics(True)); say("series, first time",visit(True,7)); pics(True); say("movies, again",visit(False,7))
# down through the posters
w.key("right",wait=300); w.js("()=>{var l=[];window.SC=l;window.STEP=function(){return new Promise(function(ok){var t0=performance.now();(function f(){if(READY()){ok(Math.round(performance.now()-t0));return}if(performance.now()-t0>9000){ok(-1);return}requestAnimationFrame(f)})()})}}")
a=[]
for i in range(8):
    w.g.keyboard.press("ArrowDown"); a.append(w.js("STEP()")); w.wait(500)
print("one row down, posters all there after",a,"pictures",pics(True)); print("errors",w.err[:3]); urllib.request.urlopen(B+'/real?on=0').read(); w.end()
