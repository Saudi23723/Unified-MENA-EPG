# the lists kept on the TV: at once, checked behind, and what happens when something is missing
import sys,json,time,urllib.request,ssl; sys.path.insert(0,'/tmp/msx')
import run; from run import B,ctl,log
from playwright.sync_api import sync_playwright
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
C=ssl.create_default_context(); C.check_hostname=False; C.verify_mode=ssl.CERT_NONE
def tm(p): return urllib.request.urlopen('https://127.0.0.1:8097'+p,context=C).read()
class T2(run.TV):
    def __init__(s,like=None):
        if like: s.p,s.b=like.p,like.b
        else: s.p=sync_playwright().start(); s.b=s.p.chromium.launch(executable_path="/usr/bin/google-chrome",args=["--autoplay-policy=no-user-gesture-required","--no-sandbox","--no-proxy-server","--host-resolver-rules=MAP image.tmdb.org 127.0.0.1:8097,MAP * ~NOTFOUND,EXCLUDE 127.0.0.1","--ignore-certificate-errors"])
        s.c=s.b.new_context(viewport={"width":1920,"height":1080},timezone_id="America/Chicago"); s.g=s.c.new_page(); s.err=[]; s.g.on("pageerror",lambda e:s.err.append(str(e)))
        s.g.add_init_script(open("/tmp/msx/node_modules/hls.js/dist/hls.min.js").read()); s.g.add_init_script(open("/tmp/msx/mock.js").read()); s.g.add_init_script("window.SAUDI_TEST.nowel=1")
urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log(); urllib.request.urlopen(B+'/real?on=1&lag=200').read(); tm('/log?clear')
w=T2(); w.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')")
w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); n0="Object.keys(JSON.parse(localStorage.getItem('vt_dream4k_m')||'{}')).length+Object.keys(JSON.parse(localStorage.getItem('vt_dream4k_s')||'{}')).length"
w.wait(3500); T("nothing is read while the hand was just there",w.js(n0)==0,w.js(n0)); w.until(n0.replace("Object.keys(","(Object.keys(",1)+")>=59",70000); T("every group of both sides is on the TV",w.js(n0)==59,w.js(n0)); a=[x[0] for x in log() if 'get_vod_streams' in x[0] or 'get_series&' in x[0]]; T("each asked for once",len(a)==len(set(a))==57,(len(a),len(set(a)))); T("nothing kept in memory for it",len(w.js("Object.keys(SX.V.items)"))==0,w.js("Object.keys(SX.V.items)"))
# the provider is gone: the lists are there
urllib.request.urlopen(B+'/real?on=1&lag=200000').read(); w.js("SX.openVod(false)"); w.until("SX.V.grid.length>5",3000); T("Movies opens with no answer from the provider",True); w.wait(500); w.shot("l1_movies"); w.key("down","down"); w.wait(500); T("another group too",w.js("SX.V.grid.length")>3 and not w.js("document.getElementById('vmsg').textContent"),w.js("SX.V.cat.name")); w.shot("l2_group")
q=w.js("[SX.V.grid[0].id,SX.V.grid[0].n,SX.V.grid[0].ext,SX.V.grid[0].at,SX.V.grid[0].r]"); d=[x for x in json.load(open('/tmp/s7/lp/dream4k/vod/%s.json'%w.js("SX.V.cat.id"))) if x['stream_id']==q[0]][0]; T("the copy is the provider's",q[1]==d['name'].strip() or q[1]==d['name'],(q,d['name'])); T("newest first",q[3]==max(int(x.get('added') or 0) for x in json.load(open('/tmp/s7/lp/dream4k/vod/%s.json'%w.js("SX.V.cat.id")))),q); T("with its file type",q[2]==d['container_extension'],q)
w.key("right"); w.wait(150)
for _ in range(5): w.key("down",wait=120)
w.wait(700); w.shot("l3_scrolled"); T("the lit poster is where it should be",w.js("(function(){var e=document.querySelector('.po.sel'),r=e.getBoundingClientRect(),x=SX.V.grid[SX.V.sel];return e.pt.textContent.length>0&&r.top>60&&r.top<900})()"))
o=w.js("SX.V.cells.map(function(e){return [e._x&&e._x.split('|')[0],parseInt(e.style.left),parseInt(e.style.top),getComputedStyle(e).visibility]})"); top=w.js("SX.V.top"); want={}
for i in range(18): want[(12+i%6*224,12+i//6*392)]=str(w.js("(SX.V.grid[%d]||{}).id"%(top*6+i)))
T("every poster in its place",all(want.get((c[1],c[2]))==c[0] for c in o if c[3]!='hidden'),(o[:3],list(want.items())[:3]))
w.key("back"); w.wait(200)
# search over the TV's own copies
w.js("SX.Lib.all(false,function(a){window.ALL=a.length},function(e){window.ALL=e})"); w.until("window.ALL",9000); n=len({x['stream_id'] for f in __import__('glob').glob('/tmp/s7/lp/dream4k/vod/*.json') for x in json.load(open(f))}); T("the search has every film without asking",w.js("ALL")==n,(w.js("ALL"),n))
# the provider is back with a changed group: checked behind it
urllib.request.urlopen(B+'/real?on=1&lag=200').read(); c=w.js("SX.V.cat.id"); w.js("(function(){var o=JSON.parse(localStorage.getItem('vt_dream4k_m'));for(var k in o)o[k]-=3600000;localStorage.setItem('vt_dream4k_m',JSON.stringify(o));SX.V.items={}})()"); f='/tmp/s7/lp/dream4k/vod/%s.json'%w.js("SX.V.cl.items[SX.V.cl.sel+1].id"); old=open(f).read(); j=json.loads(old); j.append(dict(j[0],stream_id=99999999,name="EN - A Brand New Film (2026)",added="1999999999")); open(f,'w').write(json.dumps(j))
try:
    w.key("down"); w.wait(450); T("the copy first",w.js("SX.V.grid.length")==len(j)-1,(w.js("SX.V.grid.length"),len(j))); w.until("SX.V.grid.length===%d"%len(j),9000); T("then what is new",w.js("SX.V.grid[0].id")==99999999); w.shot("l4_new")
finally: open(f,'w').write(old)
# another playlist: nothing of the first one shows
w.key("back"); w.wait(300); w.js("(function(){localStorage.setItem('pl','strong')})()")
# a picture server without the small size
tm('/nosmall?1'); tm('/log?clear'); w.js("localStorage.setItem('pl','dream4k')"); w.c.clear_cookies(); w.g.route("**/none",lambda r:r.abort()); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); w.js("SX.Pix.asked={}"); c=w.c.new_cdp_session(w.g); c.send("Network.clearBrowserCache"); w.js("SX.openVod(false)"); w.until("SX.V.grid.length>5",9000); w.wait(2500); a=json.loads(tm('/log')); w.shot("l5_nosmall"); vis=w.js("SX.V.cells.filter(function(e){return getComputedStyle(e).visibility!=='hidden'&&getComputedStyle(e.im).visibility!=='hidden'}).length"); T("no small size there: the provider's own pictures",a["n"].get("w600_and_h900_bestv2",0)>5 and vis>=10,(a,vis)); w.key("down"); w.wait(900); w.key("down"); w.wait(900); b=json.loads(tm('/log')); T("and the small ones are not asked for again",b["n"]["w220_and_h330_face"]-a["n"]["w220_and_h330_face"]<=14,(a["n"],b["n"])); tm('/nosmall?0')
# no place to keep anything
w2=T2(w); w2.g.add_init_script("Object.defineProperty(window,'indexedDB',{get:function(){return undefined}});window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"); w2.open(); w2.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); w2.js("SX.openVod(true)"); w2.until("SX.V.grid.length>5",9000); w2.key("down"); w2.wait(1500); T("without the TV's storage: from the provider, as before",w2.js("SX.V.grid.length")>3 and not w2.err,w2.err); w2.key("up"); w2.wait(900); T("and back",w2.js("SX.V.grid.length")>3); w2.c.close()
print("errors",w.err); urllib.request.urlopen(B+'/real?on=0').read(); print("ALL OK" if ok and not w.err else "SOME FAILED"); w.end()
