# the showcase: nobody touches the remote on Home, and the titles of the playlist go by
from tl import *
TR={"updated":"x","lists":[
 {"name":"Trending this week","items":[
  {"kind":"movie","title":"The Long Road Home 11-1","original":"","ar":"","year":"2025","rating":8.1,"poster":"","backdrop":"https://image.tmdb.org/t/p/w1280/one.jpg"},
  {"kind":"movie","title":"The Long Road Home 11-2","original":"","ar":"","year":"1999","rating":8.1,"poster":"","backdrop":""},
  {"kind":"movie","title":"Nobody Has This One","original":"","ar":"","year":"2026","rating":9,"poster":"","backdrop":""},
  {"kind":"series","title":"Uzak Sehir 4","original":"Uzak Şehir 4","ar":"","year":"","rating":7.7,"poster":"","backdrop":"https://image.tmdb.org/t/p/w1280/two.jpg"}]},
 {"name":"Arabic series · trending","items":[{"kind":"series","title":"Lost Village 1","original":"ضيعة ضايعة 1","ar":"ضيعة ضايعة 1","year":"","rating":0,"poster":"","backdrop":""}]}]}
SAVER="window.webapis.appcommon={AppCommonScreenSaverState:{SCREEN_SAVER_OFF:'off',SCREEN_SAVER_ON:'on'},setScreenSaver:function(v){window.SAV=v}};"
asked=[0]; posters=[""]
def tv(ls=None,init="",**k):
    w=W(ls or {},init=SAVER+init,**k)
    def tr(r): asked[0]+=1; r.fulfill(status=200,content_type="application/json",headers={"Access-Control-Allow-Origin":"*"},body=json.dumps(TR))
    w.c.route("**/raw/trending.json*",tr)
    def po(r):
        n=int(r.request.url.split("/poster/")[1].split(".")[0])
        if posters[0]=="all" or posters[0]=="odd" and n%2: r.fulfill(status=404,body="no")
        else: r.continue_()
    w.c.route("**/poster/*",po); return w
def quick(w,ms=4000,each=2500): w.js("SX.Reel.WAIT=%d;SX.Reel.EACH=%d"%(ms,each))
def seen(w): return w.js("(function(){var e=SX.Reel.two[SX.Reel.k];return e?[e.lb.textContent,e.nm.textContent,e.mt.textContent,e.po.naturalWidth,getComputedStyle(e).opacity,e.classList.contains('on')]:null})()")
cur=lambda w: w.js("SX.cur()")
G(B+"/real?on=0"); w=tv(); w.home(); T("not before the minute is up",w.js("SX.Reel.WAIT===60000&&SX.Reel.EACH===9000")); w.key("down","right"); quick(w); at=w.js("[SX.H?SX.H.r:-9,SX.H?SX.H.c:-9]"); t0=time.time()
w.until("SX.cur()==='reel'",60000); took=time.time()-t0; T("Home untouched: it comes by itself",took>=3.5,took); w.wait(1300); x=seen(w); w.shot("b2_1")
T("a poster, a title, what it is",x and x[3]>0 and x[5] and len(x[1])>2 and x[0] and ("Movie" in x[2] or "Series" in x[2]),x)
T("the TV's own screen saver waits meanwhile",w.js("window.SAV")=="off")
o=w.js("SX.Reel.o"); l=o["l"]; n=[y["n"] for y in l]; lab=lambda s: [y for y in l if y["l"]==s]
T("the trending ones this playlist has",sorted(y["n"] for y in lab("Trending this week"))==["The Long Road Home 11-1","Uzak Sehir 4"],lab("Trending this week"))
T("… with their wide picture and rating",all(y["w"] for y in lab("Trending this week")) and sorted(y["r"] for y in lab("Trending this week"))==["7.7","8.1"],lab("Trending this week"))
T("by the Arabic name too",[y["n"] for y in lab("Arabic series · trending")]==["ضيعة ضايعة 1"],lab("Arabic series · trending"))
T("one of another year is not taken for it, one it has not is not shown","Nobody Has This One" not in n and not any(y["w"]=="" and y["l"]=="Trending this week" for y in l))
T("the newest of both sides",len(lab("New in movies"))==14 and len(lab("New in series"))==14,(len(lab("New in movies")),len(lab("New in series"))))
T("names without codes and years",not [y for y in n if y[:3] in ("EN ","AR ","TR ") or "(20" in y],[y for y in n if "(20" in y][:4]); T("no title twice",len(set(n))==len(n),len(n)-len(set(n)))
ti=[seen(w)[1]]
for i in range(16):
    w.wait(700); y=seen(w)[1]
    if y!=ti[-1]: ti.append(y)
T("one after the other",len(ti)>=4 and len(set(ti))==len(ti),ti); y=seen(w); T("only one of them is seen",w.js("document.querySelectorAll('.rl.on').length")==1)
for k,name in (("down","an arrow"),("ok","OK"),("back","Back"),("chup","CH +"),("5","a number")):
    if cur(w)!="reel": w.until("SX.cur()==='reel'",30000); w.wait(400)
    w.key(k); w.wait(150); T("%s: Home, as it was, and nothing else happens"%name,cur(w)=="home" and w.js("[SX.H?SX.H.r:-9,SX.H?SX.H.c:-9]")==at and not w.js("document.getElementById('menu').classList.contains('on')") and w.js("window.SAV")=="on",(cur(w),w.js("window.SAV")))
w.wait(1500); T("and not at once again",cur(w)=="home"); w.shot("b2_home")
w.until("SX.cur()==='reel'",30000); w.wait(300); w.hold(); T("a held OK: Home, nothing opens",cur(w)=="home" and not w.js("document.getElementById('menu').classList.contains('on')"))
w.until("SX.cur()==='reel'",30000); w.wait(300); w.g.mouse.click(1000,500); w.wait(200); T("the pointer: Home",cur(w)=="home")
# a menu, another page, a child: never
w.key("ok"); w.wait(300); c0=cur(w); w.wait(6500); T("not over another page",cur(w)==c0,(c0,cur(w)))
w.js("SX.openSet()"); w.wait(300); q=w.js("SX.Z?0:0"); w.wait(5500); T("not over Settings",cur(w)=="set")
w.key("back"); w.wait(200)
while cur(w)!="home": w.key("back"); w.wait(200)
w.js("SX.Who.kid0=SX.Who.kid;SX.Who.kid=function(){return true}"); w.wait(7000); T("never for a child",cur(w)=="home"); w.js("SX.Who.kid=SX.Who.kid0"); w.until("SX.cur()==='reel'",30000); T("for the others again",True)
# a reminder comes over it
w.js("(function(){var c=SX.st.all.filter(function(x){return x.id>0})[0];SX.LS.set('reminders',JSON.stringify([{c:c.id,s:Math.floor(Date.now()/1000)+30,t:'A match',n:c.name,pl:'dream4k'}]))})()"); w.until("!!SX.Rem.on",9000); w.wait(300); w.shot("b2_rem"); T("a reminder stands over it",cur(w)=="reel" and w.js("getComputedStyle(document.getElementById('rem')).visibility")=="visible")
w.key("right","ok"); w.wait(300); T("Cancel: the titles go on",cur(w)=="reel" and not w.js("!!SX.Rem.on")); w.key("up"); w.wait(200); T("then a key: Home",cur(w)=="home")
# the TV shows something else for a while
w.until("SX.cur()==='reel'",30000); w.js("Object.defineProperty(document,'hidden',{value:true,configurable:true});document.dispatchEvent(new Event('visibilitychange'))"); w.wait(200); T("the TV leaves the app: it stops",cur(w)=="home"); w.wait(6000); T("… and does not start while away",cur(w)=="home"); w.js("Object.defineProperty(document,'hidden',{value:false,configurable:true});document.dispatchEvent(new Event('visibilitychange'))"); w.wait(500)
# off in Settings
w.js("SX.openSet()"); w.wait(200); r=w.js("(function(){var s=document.getElementById('nbox');return s.textContent})()")
def rows(): return w.js("Array.prototype.map.call(document.querySelectorAll('#zbox .row'),function(e){return e.style.visibility==='hidden'?'':e.querySelector('.nm').textContent+'|'+(e.querySelector('.sw')&&e.querySelector('.sw').style.display!=='none'?e.querySelector('.sw').classList.contains('on'):'-')+'|'+e.classList.contains('sel')})")
for i in range(9):
    if any("Showcase on Home" in y for y in rows()) or i==8: break
    w.key("down"); w.wait(120)
a=[y for y in rows() if "Showcase" in y]; T("Settings has its switch, on",a and "|true|" in a[0],rows()); w.key("ok"); w.wait(100)
for i in range(9):
    if any("Showcase on Home" in y and y.endswith("|true") for y in rows()): break
    w.key("down"); w.wait(100)
w.shot("b2_set"); w.key("ok"); w.wait(150); a=[y for y in rows() if "Showcase" in y]; T("OK turns it off",a and "|false|" in a[0] and w.js("SX.LS.get('set_showcase')")=="0",a)
w.key("back","back"); w.wait(200)
while cur(w)!="home": w.key("back"); w.wait(200)
w.wait(7500); T("off: it does not come",cur(w)=="home"); w.js("SX.LS.set('set_showcase','1')")
# the list is kept: opened again it does not ask for everything once more
k0=asked[0]; w.g.reload(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); quick(w); w.until("SX.cur()==='reel'",30000); T("opened again: from the list it has",asked[0]==k0,(k0,asked[0]))
# pictures that do not come
w.key("up"); posters[0]="odd"; w.js("SX.Reel.EACH=1500"); w.until("SX.cur()==='reel'",30000); bad=0
for i in range(20):
    w.wait(400); y=seen(w); bad+= (y[3]==0)
T("a poster that does not come is passed over",bad==0,bad); w.key("up")
done(w)
# the playlist's poster is dead: the world's for the same title
posters[0]="all"; TR["lists"][0]["items"][0]["poster"]="https://image.tmdb.org/t/p/w500/x1.jpg"; TR["lists"][0]["items"][3]["poster"]="https://image.tmdb.org/t/p/w500/x2.jpg"; TR["lists"].append({"name":"Popular movies","items":[{"kind":"movie","title":"The Long Road Home 11-%d"%i,"original":"","ar":"","year":"2025","rating":7,"poster":"https://image.tmdb.org/t/p/w500/y%d.jpg"%i,"backdrop":""} for i in (4,5,7,8,10,11)]})
w=tv(); w.home(); quick(w); w.until("SX.cur()==='reel'",60000); w.wait(1300); y=seen(w); T("the playlist's poster is dead: the world's poster for the same title",y[3]==600 and "11-" in y[1] or "Uzak" in y[1],y); w.b.close(); w.p.stop()
# none of the pictures comes: Home stays, no empty screen
TR["lists"]=TR["lists"][:2]; TR["lists"][0]["items"][0]["poster"]=TR["lists"][0]["items"][3]["poster"]=""
posters[0]="all"; w=tv(); w.home(); quick(w); w.js("window.SAWN=0;setInterval(function(){if(SX.cur()==='reel')window.SAWN=1},100)"); w.until("SX.Reel.no>Date.now()",60000); w.wait(3000); T("no picture comes at all: Home stays",cur(w)=="home" and not w.js("window.SAWN") and w.js("SX.Reel.no>Date.now()"),(cur(w),w.js("SX.Reel.no-Date.now()"),w.js("SX.Reel.o&&SX.Reel.o.l.length"))); posters[0]=""; w.b.close(); w.p.stop()
# in Arabic
w=tv(); w.home(); w.js("SX.AR.flip()"); w.wait(2500); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",40000); T("the app in Arabic",w.js("SX.AR.on")); quick(w); w.until("SX.cur()==='reel'",60000); w.wait(1300); y=[]
for i in range(5): y.append(seen(w)); w.wait(2300)
w.shot("b2_ar"); T("in Arabic: the lines over and under the title too",all(any("\u0600"<=c<="\u06ff" for c in q[0]) and ("فيلم" in q[2] or "مسلسل" in q[2]) for q in y),y); done(w)
