# who is watching: each with his own things, and children
from tl import *
now=int(time.time()*1000)
R=[{"k":"m501","t":"The Long Road","p":"","u":"http://x/movie/u/p/501.mp4","pos":90000,"dur":155000,"n":[],"at":now}]
w=W({"resume_dream4k":R,"pos_dream4k_m501":"90000"}).home(); w.wait(400)
def ls(k): return w.js("localStorage.getItem(%s)"%json.dumps(k))
def tiles(x=None): return (x or w).js("SX.H.rows.map(function(r){return r.map(function(t){return t[0]}).join(',')})")
def typ(t,x=None): x=x or w; x.wait(120); x.g.keyboard.type(t); x.wait(80); x.g.keyboard.press("Enter"); x.wait(250)
def sec(name,row=None,x=None):
    x=x or w; x.js("SX.openSet()"); x.wait(60); i=x.js("SX.Z.a.map(function(s){return s[0]}).indexOf(%s)"%json.dumps(name)); assert i>=0,name
    for _ in range(12):
        if x.js("SX.Z.nav.sel")==0: break
        x.key("up",wait=20)
    for _ in range(i): x.key("down",wait=20)
    x.key("right",wait=40)
    if row:
        k=x.js("SX.Z.list.items.map(function(r){return r[0]}).indexOf(%s)"%json.dumps(row)); assert k>=0,(row,x.js("SX.Z.list.items.map(function(r){return r[0]})"))
        for _ in range(k): x.key("down",wait=20)
def pick(t,x=None):
    x=x or w; x.wait(80); a=x.js("SX.M.list.items.map(function(x){return x.t})"); k=[i for i,y in enumerate(a) if y==t or y.startswith(t)]; assert k,(t,a); c=x.js("SX.M.list.sel")
    for _ in range(abs(k[0]-c)): x.key("down" if k[0]>c else "up",wait=20)
    x.key("ok",wait=120)
def pin(v,x=None):
    x=x or w
    for d in v: x.g.keyboard.press(d); x.wait(40)
    x.wait(260)
face="document.getElementById('hme')"
# ---- nothing shows until there is a second person
T("no face and the Home of before",not w.js(face+".classList.contains('on')") and tiles()==["live,movies,series","star,guide,sports","search,list,reload,epg,gear"],tiles())
w.key("up"); T("Up on Home stays where it is",w.js("SX.H.r")==0)
ids=w.js("SX.st.all.filter(function(c){return c.id>0}).slice(5,9).map(function(c){return String(c.id)})"); w.js("localStorage.setItem('favorites',JSON.stringify(%s))"%json.dumps(ids)); w.js("SX.home()"); w.wait(100)
sec("Profiles"); r=w.js("SX.Z.list.items.map(function(r){return r[0]+' | '+r[1]})"); print("   ",r); T("Settings: one person and a place to add one",len(r)==2 and r[0].startswith("Family") and "Add a profile" in r[1],r); w.shot("p_set1")
# ---- a grown-up
sec("Profiles","\uff0b  Add a profile"); w.key("ok"); pick("For a grown-up"); typ("Omar"); P=json.loads(ls("profiles")); T("a second person",len(P)==1 and P[0]["n"]=="Omar" and P[0]["kid"]==0 and P[0]["c"]==1,P); o=P[0]["id"]
r=w.js("SX.Z.list.items.map(function(r){return r[0]+' | '+r[1]})"); print("   ",r); T("now one can change who is watching",any(x.startswith("Change who is watching") for x in r) and any(x.startswith("Ask who is watching") for x in r),r); w.shot("p_set2")
w.js("SX.home()"); w.wait(150); T("the face on Home",w.js(face+".classList.contains('on')")); w.shot("p_home1"); w.key("up"); T("Up: the face is chosen",w.js("SX.H.r")==-1 and w.js(face+".classList.contains('sel')")); w.key("down"); T("Down: back on the tiles",w.js("SX.H.r")==0); w.key("up","ok"); T("OK opens the page",w.js("SX.cur()")=="who" and w.js("SX.Who.k")==0); w.shot("p_who")
w.key("right"); T("Omar is chosen",w.js("SX.Who.k")==1); w.key("ok"); w.wait(200); T("Omar's Home",w.js("SX.cur()")=="home" and w.js("SX.LS.me")==o and "Omar" in w.js("document.getElementById('hello').textContent"),w.js("document.getElementById('hello').textContent")); w.shot("p_home2")
T("his own things: none yet",w.js("SX.LS.get('favorites')") is None and w.js("SX.places().length")==0 and w.js("document.querySelectorAll('#tiles .tile')[3].querySelector('.sub').textContent")=="",w.js("SX.LS.get('favorites')"))
w.js("SX.H.r=0;SX.H.c=0"); w.key("ok"); w.until("SX.L.ok",20000); w.wait(300); w.key("down","down","down"); w.wait(100); w.hold(); a=json.loads(ls("u%s.favorites"%o) or "[]"); T("a favorite of Omar is Omar's",len(a)==1 and json.loads(ls("favorites"))==ids,(a,ls("favorites"))); T("his last channel too",ls("u%s.last_dream4k"%o) is not None and ls("last_dream4k") is None,(ls("u%s.last_dream4k"%o),ls("last_dream4k")))
w.key("back","back"); w.wait(200)
if w.js("SX.cur()")!="home": w.key("back")
w.js("SX.openVod(false)"); w.until("SX.V.grid.length",20000); w.wait(600); T("no Continue watching for Omar",w.js("SX.V.cat&&SX.V.cat.id")!="go" or w.js("SX.V.grid.length")>1,w.js("SX.V.cat")); w.js("SX.home()")
# ---- back to the first one
w.js("SX.H.r=0;SX.H.c=0"); w.key("up","ok","left","ok"); w.wait(200); T("the first one has everything as before",w.js("SX.LS.me")=="" and w.js("SX.places().length")==1 and json.loads(w.js("SX.LS.get('favorites')"))==ids and "4 channels" in w.js("document.querySelectorAll('#tiles .tile')[3].textContent"),w.js("document.querySelectorAll('#tiles .tile')[3].textContent"))
# ---- a child: a PIN first
w.key("up","ok"); w.key("right","right"); T("the plus at the end",w.js("SX.Who.k")==2); w.key("ok"); pick("For children"); w.wait(150); T("a PIN is asked for first",w.js("SX.Pin.up")==1 and "New PIN" in w.js("document.getElementById('pin').textContent")); w.shot("p_pin"); pin("1234"); pin("1234"); typ("ليلى"); P=json.loads(ls("profiles")); k=[p for p in P if p["kid"]]; T("a child",len(k)==1 and k[0]["n"]=="ليلى" and ls("pin")=="1234",P); kid=k[0]["id"]
T("and the page stands on her",w.js("SX.cur()")=="who" and w.js("SX.Who.k")==2,w.js("SX.Who.k")); w.wait(300); w.shot("p_who3"); w.key("ok"); w.wait(300); T("no PIN to go to the child",w.js("SX.LS.me")==kid and w.js("SX.cur()")=="home")
T("a child's Home",tiles()==["live,movies,series","star,guide,who","search,reload,gear"],tiles()); w.shot("p_kidhome")
w.js("SX.H.r=0;SX.H.c=0"); w.key("ok"); w.until("SX.L.ok",20000); w.wait(500); g=w.js("SX.groupsNow().map(function(g){return g.id+'|'+g.name+'|'+(g.ch?g.ch.length:'-')})"); print("   ",g); T("only children's groups",len(g)>=4 and all(x.split("|")[0] in ("fav","all","find","kids") or w.js("SX.kidGroup(%s)"%json.dumps(x.split("|",1)[1].rsplit("|",1)[0])) for x in g),g)
names=w.js("SX.groupsNow()[3].ch.map(function(c){return c.name})"); print("   ",names); T("children's channels of the whole playlist",len(names)>=10 and not [n for n in names if "FLO" in n.upper() or "STAN" in n.upper()],names); w.shot("p_kidlive"); w.key("left"); w.wait(200); w.shot("p_kidgroups"); w.key("back")
T("it plays one of them",w.js("SX.kidChan(SX.L.playing.name)"),w.js("SX.L.playing.name"))
other=w.js("(function(){var c=SX.st.all.filter(function(c){return c.id>0&&!SX.Who.has[c.id]})[30];return [c.num,c.id,c.name]})()"); now_=w.js("SX.L.playing.id")
for d in str(other[0]): w.g.keyboard.press(d); w.wait(60)
w.wait(1900); T("a number of another channel does not open it",w.js("SX.L.playing.id")==now_,(other,w.js("SX.L.playing.name")))
w.key("ok"); w.wait(300); w.hold(); T("no Multiview for a child","Multiview" not in w.js("SX.M.list.items.map(function(x){return x.t})"),w.js("SX.M.list.items.map(function(x){return x.t})")); w.key("back"); w.wait(100); w.key("back"); w.wait(100); w.js("SX.home()")
w.js("SX.openVod(false)"); w.wait(2500); c=w.js("SX.V.cl.items.map(function(c){return c.name})"); print("   ",c); T("films: only children's groups",len(c)>=4 and all(w.js("SX.kidGroup(%s)"%json.dumps(x)) for x in c[3:]),c); w.shot("p_kidfilms"); w.js("SX.home()")
w.js("SX.openVod(true)"); w.wait(2500); c=w.js("SX.V.cl.items.map(function(c){return c.name})"); print("   ",c); T("series: only children's groups",all(w.js("SX.kidGroup(%s)"%json.dumps(x)) for x in c[3:]),c); w.js("SX.home()")
w.js("SX.openFind('the')"); w.wait(5000); f=w.js("SX.FD.rows?SX.FD.rows.length:-1"); T("the search has only children's channels",w.js("SX.openGroups().every(function(g){return g.id==='kids'||SX.kidGroup(g.name)})")); w.shot("p_kidfind"); w.js("SX.home()")
# ---- the way out
w.js("SX.H.r=2;SX.H.c=1"); w.key("right","ok"); w.wait(200); T("Settings ask for the PIN",w.js("SX.Pin.up")==1 and w.js("SX.cur()")=="home"); pin("9999"); T("a wrong one does not open",w.js("SX.cur()")=="home" and "Wrong PIN" in w.js("document.getElementById('pin').textContent")); w.shot("p_pinwrong"); pin("1234"); T("the right one opens them",w.js("SX.cur()")=="set")
sec("Profiles","What children may see"); w.key("ok"); pick("Live TV"); w.wait(400); n=w.js("SX.M.list.items.length"); t0=w.js("SX.M.list.items[0].t"); T("the groups to choose from",n>30,n); w.shot("p_choose"); w.key("ok"); w.wait(150); T("the first one is ticked now",w.js("SX.M.list.items[0].on") is True); w.key("back"); w.wait(100); w.js("SX.home()"); T("she sees it",w.js("SX.groupsNow().map(function(g){return g.name})").count(t0)==1,w.js("SX.groupsNow().map(function(g){return g.name})"))
w.key("up"); w.js("SX.H.r=1;SX.H.c=2"); w.key("ok"); T("Who is watching from her Home",w.js("SX.cur()")=="who"); w.key("left","left","ok"); w.wait(150); T("to a grown-up: the PIN",w.js("SX.Pin.up")==1 and w.js("SX.LS.me")==kid); pin("1234"); w.wait(200); T("and he is there",w.js("SX.LS.me")=="" and w.js("SX.cur()")=="home")
# ---- the app opens again
w.js("SX.H.r=0;SX.H.c=0"); w.key("up","ok","right","ok"); w.wait(150); T("Omar again",w.js("SX.LS.me")==o); w.open(); w.until("window.SX&&SX.cur()==='who'",30000); T("the app asks who is watching, on the last one",w.js("SX.Who.k")==1); w.until("SX.st.groups",30000); w.key("ok"); w.wait(200); T("Omar's Home",w.js("SX.cur()")=="home" and w.js("SX.LS.me")==o)
sec("Profiles","Ask who is watching"); w.key("ok"); T("not each time any more",ls("set_askwho")=="0" or w.js("SX.Z.list.at()[3]") is False,ls("set_askwho")); w.open(); w.until("window.SX&&SX.cur()==='home'",30000); T("it opens as the last one",w.js("SX.LS.me")==o); w.until("SX.st.groups",30000)
# ---- the backup
b=json.loads(w.js("SX.Keep.dump()"))["v"]; T("the backup has everybody's things","profiles" in b and ("u%s.favorites"%o) in b and "favorites" in b and "profile" not in b and "pin" not in b,sorted(b)); T("without the measurements of anybody",not [x for x in b if "hist_" in x],[x for x in b if "hist_" in x])
# ---- the other TV of the same customer
w.js("SX.Sync.again()"); w.wait(2500); x=W(like=w).home(); x.wait(500); x.js("SX.Sync.again()"); x.until("JSON.parse(localStorage.getItem('profiles')||'[]').length===2",15000); x.wait(500); T("the people are on the other TV",True); T("their favorites too",json.loads(x.js("localStorage.getItem('u%s.favorites')"%o) or "[]")==a and set(json.loads(x.js("localStorage.getItem('favorites')")))==set(ids),x.js("localStorage.getItem('favorites')")); T("the face came by itself",x.js(face+".classList.contains('on')"))
x.js("SX.Who.use(SX.Who.all()[1]);SX.home()"); T("Omar there",x.js("SX.LS.me")==o)
# ---- he is taken away here
w.js("SX.openWho(SX.home)"); w.wait(100); w.js("SX.Who.k=1"); w.hold(); pick("Remove"); w.wait(100); T("asked once more, on Cancel",w.js("SX.M.list.at().t")=="Cancel"); pick("Remove"); w.wait(200); T("gone with his things",len(json.loads(ls("profiles")))==1 and not w.js("Object.keys(localStorage).some(function(k){return k.indexOf('u%s.')===0})"%o) and w.js("SX.LS.me")=="",ls("profiles")); w.shot("p_gone")
w.wait(3500); w.js("SX.Sync.again()"); w.wait(1500); x.js("SX.Sync.again()"); x.until("JSON.parse(localStorage.getItem('profiles')||'[]').length===1",15000); x.wait(500); T("the other TV goes on as the first one",x.js("SX.LS.me")=="" and x.js("SX.cur()")=="home",x.js("SX.LS.me")); T("his favorites are gone there",x.js("localStorage.getItem('u%s.favorites')"%o) in (None,"[]"),x.js("localStorage.getItem('u%s.favorites')"%o))
T("the first one's favorites stayed on both",set(json.loads(ls("favorites")))==set(ids) and set(json.loads(x.js("localStorage.getItem('favorites')")))==set(ids))
done(w,x)
