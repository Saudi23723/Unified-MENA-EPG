from tl import *
now=int(time.time()*1000)
R=[{"k":"m501","t":"The Long Road","p":"","u":"http://x/movie/u/p/501.mp4","pos":90000,"dur":155000,"n":[],"at":now},{"k":"e90104","t":"S \u00b7 S1 E5","p":"","u":"","pos":80000,"dur":140000,"s":3000,"n":[],"at":now-1000}]
w=W({"resume_dream4k":R,"pos_dream4k_m501":"90000","pos_dream4k_e90104":"80000","done_dream4k_m7":"1","done_dream4k_e8":"1","ng_origin_dream4k":{"o":"http://127.0.0.1:8099","f":B+"/r/dream4k","t":now}}).home(); w.js("SX.openSet()"); w.wait(300)
def rows(): return w.js("SX.Z.a.map(function(s){return [s[0],s[1].map(function(r){return [r[0],r[1],r[2]?1:0,r[3]==null?null:!!r[3]]})]})")
a=rows(); n={s[0]:{r[0]:r for r in s[1]} for s in a}; print("   ",[(s[0],len(s[1])) for s in a])
for sec,t in (("Live TV","The app opens on"),("Live TV","How channels are opened"),("Live TV","Loaded before it starts"),("Movies and Series","Play the next episode by itself"),("Movies and Series","Ask before resuming"),("Picture","Subtitle size"),("Picture","Subtitle color"),("Picture","Subtitle background"),("Picture","Motion"),("General","Test the connection"),("General","Clock")): T(sec+": "+t,t in n[sec],list(n[sec]))
T("nothing is changed for those who have it already",n["Live TV"]["The app opens on"][1]=="Home" and n["Movies and Series"]["Play the next episode by itself"][3] is True and n["Movies and Series"]["Ask before resuming"][3] is True and n["Picture"]["Subtitle size"][1]=="Normal" and n["General"]["Clock"][1]=="12 hours")
def go(sec,row):
    w.js("(function(){SX.Z.zone='rows';var i=SX.Z.a.map(function(s){return s[0]}).indexOf(%s);SX.Z.nav.sel=i;SX.Z.nav.fit();})()"%json.dumps(sec)); w.key("back"); 
    if w.js("SX.cur()")!="set": w.js("SX.openSet()"); w.js("(function(){var i=SX.Z.a.map(function(s){return s[0]}).indexOf(%s);SX.Z.nav.sel=i;SX.Z.nav.fit()})()"%json.dumps(sec))
    i=w.js("SX.Z.a.map(function(s){return s[0]}).indexOf(%s)"%json.dumps(sec)); 
    for _ in range(12):
        c=w.js("SX.Z.nav.sel"); 
        if c==0: break
        w.key("up",wait=20)
    for _ in range(i): w.key("down",wait=20)
    w.key("right",wait=40); w.js("SX.Z.list.sel=0;SX.Z.list.fit()"); k=w.js("SX.Z.list.items.map(function(r){return r[0]}).indexOf(%s)"%json.dumps(row))
    for _ in range(k): w.key("down",wait=20)
    assert w.js("SX.Z.list.at()[0]")==row,(w.js("SX.Z.list.at()[0]"),row)
def pick(k):
    w.wait(80); c=w.js("SX.M.list.sel"); 
    for _ in range(abs(k-c)): w.key("down" if k>c else "up",wait=20)
    w.key("ok",wait=80)

go("Picture","Night mode"); w.key("ok"); w.wait(100); i=w.js("SX.M.list.items.map(function(x){return x.t}).indexOf('50 %')"); pick(i); T("night mode darkens the page",w.js("document.getElementById('dim').style.opacity")=="0.5",w.js("document.getElementById('dim').style.opacity")); go("Picture","Night mode"); w.key("ok"); pick(0); T("and off",w.js("document.getElementById('dim').style.visibility")=="hidden")
go("Picture","Picture size"); w.key("ok"); pick(1); T("picture size kept",w.js("localStorage.getItem('resize')")=="1"); go("Picture","Picture size"); w.key("ok"); pick(0)
go("Movies and Series","Clear Continue watching"); T("counts what was started",w.js("SX.Z.list.at()[1]")=="1 movies  \u00b7  1 series",w.js("SX.Z.list.at()[1]")); w.key("ok"); w.wait(100); T("the menu stands on Cancel",w.js("SX.M.list.at().t")=="Cancel"); pick(1); T("series cleared, movies stay",w.js("SX.places().map(function(x){return x.k}).join()")=="m501",w.js("SX.places()"))
go("Movies and Series","Clear watched movies"); w.key("ok"); w.wait(80); pick(0); T("watched movies cleared",w.js("localStorage.getItem('done_dream4k_m7')") is None and w.js("localStorage.getItem('done_dream4k_e8')")=="1")
go("Live TV","Where the clock stands"); w.key("ok"); pick(3); T("the clock in another corner",w.js("localStorage.getItem('set_clock_at')")=="tl"); go("App","The remote"); w.key("ok"); w.wait(100); w.shot("s9_remote"); T("the keys, with the new one",any("Hold OK on Home" in (x or "") for x in w.js("SX.M.list.items.map(function(x){return x.h})"))); w.key("back")
go("General","Back up now"); w.key("ok"); w.wait(600); T("the backup leaves the measurements out",w.js("(function(){localStorage.setItem('zap_dream4k','{}');var o=JSON.parse(SX.Keep.dump()).v;return !('zap_dream4k' in o)&&('resume_dream4k' in o)})()"))
done(w)
