import sys,json
sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "")
urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); urllib.request.urlopen('http://127.0.0.1:8099/extra?n=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
a=TV(); a.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl')){localStorage.setItem('pl','dream4k');localStorage.setItem('gs_dream4k','[\"pv7005\"]')}"); a.open(); a.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); a.until("SX.st.raw.f&&SX.st.raw.f.cats.length",30000); a.wait(400)
q=a.js("SX.st.groups.filter(g=>g.id==='pv7005').map(g=>[g.name,g.ch.map(c=>[c.name,c.logo.split('/logos/')[1]])])"); print(q)
T("the Quran group found by the TV: no AR:, each reciter's logo",q and q[0][1]==[["QURAN ABDULBASIT TV","quran/abdulbasit.webp"],["QURAN ALAFASI TV","quran/afasy.webp"],["QURAN ALMOAIQLY TV","quran/muaiqly.webp"],["QURAN YASER ALDOUSRI TV","quran/dosari.webp"],["QURAN LIVE TV","quran/quran.webp"]],q)
T("no AR: left on any hidden group's channel",a.js("SX.Arr.raw.filter(g=>!g.ch).slice(0,600).every(g=>SX.Arr.chans(g).every(c=>!/^\\s*\\|?\\s*AR\\s*[|:]/.test(c.name)))"))
a.key("ok"); a.until("SX.cur()==='live'&&SX.L.playing",8000); a.wait(300); a.key("left"); n=a.js("SX.L.list.sel"); want=a.js("SX.L.list.items.map(g=>g.id).indexOf('pv7005')"); [a.key("down" if want>n else "up",wait=12) for _ in range(abs(want-n))]; a.key("ok"); a.wait(900); a.shot("q1_quran")
# favorites: five of them, then put in order
for _ in range(3): a.hold(); a.key("down")
a.wait(200); f=a.js("SX.favs()"); a.key("left","left"); a.key("ok"); a.wait(400); T("Favorites opens",a.js("SX.L.g.id")=="fav" and len(f)==3,(a.js("SX.L.g.id"),f)); names=a.js("SX.L.g.ch.map(c=>c.name)"); a.shot("q2_fav")
if a.js("SX.L.list.sel")!=0: a.key("up","up","up")
a.key("down","down"); a.hold(); a.wait(100); a.shot("q3_menu"); a.key("ok"); a.wait(80); T("picked up",a.js("SX.L.mv")==1); a.key("up"); a.wait(60); a.shot("q4_carry"); a.key("up","ok"); a.wait(100); want=[names[2],names[0],names[1]]; T("the third is first now",a.js("SX.L.g.ch.map(c=>c.name)")==want and not a.js("SX.L.mv"),a.js("SX.L.g.ch.map(c=>c.name)")); T("the lit row is the one that was moved",a.js("SX.L.list.at().name")==names[2])
a.key("left"); a.wait(80); a.key("right"); a.wait(100); T("kept in the list",a.js("SX.L.g.ch.map(c=>c.name)")==want,a.js("SX.L.g.ch.map(c=>c.name)"))
a.open(); a.until("window.SX&&SX.st.groups",30000); a.wait(300); T("kept after opening again",a.js("SX.favs()")==[f[2],f[0],f[1]],a.js("SX.favs()"))
a.key("ok"); a.until("SX.cur()==='live'&&SX.L.g",8000); a.wait(500); print("opens on",a.js("SX.L.g.id")); (a.key("left","left"), a.key("ok"), a.wait(400)) if a.js("SX.L.g.id")!="fav" else None; k=a.js("SX.L.list.sel"); a.key(*(["up"]*k)) if k else None; a.key("down"); a.hold(); a.key("down","down","ok"); a.wait(100); T("to the end",a.js("SX.L.g.ch.map(c=>c.name)")==[names[2],names[1],names[0]],a.js("SX.L.g.ch.map(c=>c.name)")); a.hold(); a.key("down","down","down","ok"); a.wait(200); T("removed from there",a.js("SX.L.g.ch.map(c=>c.name)")==[names[2],names[1]] and len(a.js("SX.favs()"))==2,a.js("SX.favs()"))
# the clock: at the bottom, away while the band is up, and where Settings puts it
R="(function(){var r=document.getElementById('pclock').getBoundingClientRect(),v=getComputedStyle(document.getElementById('pclock')).visibility;return [Math.round(r.left),Math.round(r.top),Math.round(r.right),Math.round(r.bottom),v]})()"
a.key("ok"); a.wait(500)
if not a.js("SX.L.full"): a.key("ok"); a.wait(400)
T("away while the band is up",a.js(R)[4]=="hidden",a.js(R)); a.wait(5300); r=a.js(R); T("the clock at the bottom right",r[4]=="visible" and r[1]>950 and r[2]>1840 and r[3]<1060,r); a.shot("q5_clock"); a.key("left"); a.wait(200); T("still there beside the list",a.js(R)[4]=="visible"); a.key("back"); a.wait(200); a.key("back"); a.wait(200)
while a.js("SX.cur()")!="home": a.key("back"); a.wait(200)
a.key("down","down","right","right","right","right","ok"); a.wait(200); a.key("down","right","down","down","down"); a.wait(100); a.shot("q6_set"); a.key("ok"); a.wait(100); a.key("down","ok"); a.wait(100); T("moved from Settings",a.js("localStorage.getItem('set_clock_at')")=="bl"); a.key("left","back"); a.wait(200); a.key("up","up","left","left","ok"); a.until("SX.cur()==='live'&&SX.L.playing",8000); a.wait(900); a.key("ok"); a.wait(5600); r=a.js(R); T("it stands at the bottom left",r[4]=="visible" and r[0]==56 and r[1]>950,r); a.key("left"); a.wait(200); T("and leaves it to the list",a.js(R)[4]=="hidden",a.js(R))
print("errors",a.err); a.end(); print("ALL OK" if ok else "SOMETHING FAILED")
