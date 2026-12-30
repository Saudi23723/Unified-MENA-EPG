from tl import *
now=int(time.time()*1000)
R=[{"k":"m501","t":"EN - The Long Road (2025)","p":"https://image.tmdb.org/t/p/w600_and_h900_bestv2/a.jpg","u":"http://x/movie/u/p/501.mp4","pos":3900000,"dur":6730000,"n":[],"at":now},{"k":"e90104","t":"AR - ضيعة ضايعة · S1 E5","p":"","u":"http://x/series/u/p/90104.mp4","pos":80000,"dur":140000,"s":3000,"n":[],"at":now-1000}]
w=W({"resume_dream4k":R,"pos_dream4k_m501":"3900000","pos_dream4k_e90104":"80000"}).home(); w.wait(500)
T("English until somebody changes it",w.js("document.querySelector('#tiles .t').textContent")=="Live TV")
w.js("SX.AR.flip()"); w.until("window.SX&&SX.AR&&SX.AR.on&&SX.cur()==='home'&&SX.st.groups",40000); w.wait(800); w.js("SX.AR.miss={}")
t=w.js("[].map.call(document.querySelectorAll('#tiles .t'),function(e){return e.textContent})"); T("Home in Arabic",t[:6]==["البث المباشر","أفلام","مسلسلات","المفضلة","دليل البرامج","مباريات اليوم"],t); ids=w.js("SX.st.all.filter(function(c){return c.id%11&&c.id>0&&c.id<500000}).slice(5,12).map(function(c){return c.id})"); w.js("localStorage.setItem('favorites',JSON.stringify(%s));localStorage.setItem('last_dream4k','%s');localStorage.setItem('last_dream4k_n','AL Jazeera UHD');localStorage.setItem('hist_dream4k',JSON.stringify(%s));SX.home()"%(json.dumps([str(x) for x in ids[:4]]),ids[0],json.dumps(ids))); w.wait(5000); w.shot("ar_home")
print("   ",w.js("[].map.call(document.querySelectorAll('#tiles .tile'),function(e){return e.innerText.replace(/\\n/g,' | ')})"))
def snap(n): w.wait(250); w.shot("ar_"+n)
w.js("SX.H.r=0;SX.H.c=1"); w.key("left"); w.key("ok"); w.until("SX.L.ok",20000); w.wait(1800); snap("live"); w.key("left"); w.wait(300); snap("groups"); w.key("back"); w.wait(200); w.key("ok"); w.wait(900); snap("full"); w.key("ok"); w.wait(500); snap("strip"); w.key("down"); w.wait(300); snap("options"); 
for i in range(4,16):
    n=w.js("SX.M.list.items.length"); 
    if i>=n: break
    d=w.js("SX.M.list.items[%d].d"%i)
    if d not in ("mode","AUDIO","TEXT","q","sleep","night","info"): continue
    w.js("SX.M.list.sel=%d;SX.M.list.draw()"%i); w.key("ok"); snap("opt_"+d); w.key("back"); w.wait(200)
    if not w.js("document.getElementById('menu').classList.contains('on')"): w.key("ok"); w.key("down"); w.wait(200)
w.key("back"); w.key("right"); w.wait(900); snap("egp"); w.key("back"); w.wait(200); w.key("back"); w.wait(300); w.key("back"); w.wait(300)
if w.js("SX.cur()")!="home": w.key("back"); w.wait(300)
w.js("SX.openVod(false)"); w.until("SX.V.grid.length",20000); w.wait(700); snap("vod_go"); w.key("down"); w.key("down"); w.wait(1500); snap("vod"); w.key("right"); w.key("ok"); w.wait(1500); snap("movie"); w.key("ok"); w.wait(2500); snap("film"); w.key("down"); w.wait(300); snap("film_menu"); w.key("back"); w.wait(100); w.key("back"); w.wait(200)
if w.js("SX.cur()")=="film": w.key("back")
w.wait(300); w.js("SX.openVod(true)"); w.until("SX.V.grid.length",20000); w.wait(900); snap("ser_go"); w.key("down"); w.key("down"); w.wait(1500); w.key("right"); w.key("ok"); w.until("SX.I.seas.length",9000); w.wait(1200); snap("series"); w.key("right"); w.key("ok"); snap("seasons"); w.key("back"); w.key("back"); w.wait(300)
w.js("SX.openSet()"); 
for i in range(6): snap("set%d"%i); w.key("down")
w.js("SX.Z.nav.sel=4"); w.key("back"); w.wait(200)
import re
w.js("SX.home()"); w.js("SX.H.r=1;SX.H.c=0"); w.key("right"); w.key("ok"); w.wait(2500); snap("guide"); w.key("hold") if False else w.hold(); snap("guide_groups"); w.key("back"); w.key("back"); w.wait(200)
w.js("SX.home();SX.H.r=1;SX.H.c=1"); w.key("right"); w.key("ok"); w.until("SX.cur()==='sp'",20000); w.wait(500); snap("matches"); w.key("back")
w.js("SX.openFind('the')"); w.wait(6000); snap("find"); w.key("back"); w.key("back"); w.wait(200)
m=sorted(w.js("Object.keys(SX.AR.miss)")); print(len(m)); print("\n".join(m)[:7000]); print(w.err[:4]); w.b.close(); w.p.stop()
