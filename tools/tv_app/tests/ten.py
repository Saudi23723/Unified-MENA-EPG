import sys,json
sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
import urllib.request
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "")
urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
# ---- the welcome
# ---- the match screens in Favorites, on any playlist
a=TV(); a.g.add_init_script(EX); a.open(); a.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); a.wait(300)
a.key("down","right","right","ok"); a.until("SX.cur()==='sp'",20000); a.wait(200); a.key(*["up"]*a.js("SX.SP.list.sel")); a.key("ok"); a.until("SX.cur()==='live'&&SX.L.g&&SX.L.g.id==='sports'",15000); a.wait(400); names=a.js("SX.L.g.ch.map(c=>c.name)"); a.hold(); a.wait(80); T("a star on the screen's row",a.js("SX.L.fav[-1]")==1); a.key("down","down"); a.wait(100); a.hold(); a.shot("t5_star")
T("kept",a.js("SX.favs()")==["-1","-3"],a.js("SX.favs()")); 
while a.js("SX.cur()")!="home": a.key("back"); a.wait(250)
a.key("up","left","left","ok"); a.until("SX.cur()==='live'",5000); a.wait(500); a.key("left","left"); a.wait(100); a.key("ok"); a.wait(300); T("Favorites of Dream4K has them",a.js("SX.L.g.id")=="fav" and a.js("SX.L.g.ch.map(c=>c.name)")==[names[0],names[2]],a.js("[SX.L.g.id,SX.L.g.ch.map(c=>c.name)]")); a.shot("t6_fav")
a.key("ok"); a.until("SX.L.playing&&SX.L.playing.id===-1",5000); a.wait(1200); T("it opens from there, drawn in this TV's clock",a.js("getComputedStyle(document.getElementById('board')).visibility")=="visible" or "Football" not in names[0],names[0]); a.shot("t7_fav_play")
# ---- the last channels
if a.js("SX.L.full"): a.key("back"); a.wait(200)
a.key("left"); a.key("down","down","down","down","ok"); a.wait(300); print("group",a.js("SX.L.g.name"))
for i in range(4): a.key("down","ok"); a.wait(250)
h=a.js("SX.hist()"); T("the last channels are kept, newest first",len(h)>=5 and h[0]==a.js("SX.L.playing.id"),h); a.key("ok"); a.wait(400); T("full screen",a.js("SX.L.full")); a.key("ok"); a.wait(700); a.shot("t8_strip"); T("OK: what is on and the last channels",a.js("SX.O.on")==1 and a.js("SX.O.a.map(c=>c.id)")==h[1:8],(a.js("SX.O.a.map(c=>c.id)"),h))
a.key("right"); a.wait(80); T("right: the next one lit",a.js("document.querySelector('#osd .rt.sel').getAttribute('data-k')")=="1"); want=a.js("SX.O.a[1].id"); a.key("ok"); a.wait(400); T("OK opens it",a.js("SX.L.playing.id")==want and a.js("SX.L.full") and not a.js("SX.O.on")); was=h[0]; a.raw(10190); a.wait(300); T("the remote's previous-channel key",a.js("SX.L.playing.id")==was,(a.js("SX.L.playing.id"),was))
a.key("ok"); a.wait(200); a.key("down"); a.wait(200); T("down: the options",a.js("document.getElementById('menu').classList.contains('on')") and not a.js("SX.O.on")); a.shot("t9_options"); a.key("back"); a.wait(150); T("still full screen",a.js("SX.L.full")); a.hold(); a.wait(100); T("hold OK: the options too",a.js("document.getElementById('menu').classList.contains('on')")); a.key("back")
# ---- the channel's guide
a.key("right"); a.wait(900); a.shot("ta_guide"); T("right: the channel's guide",a.js("document.getElementById('egp').classList.contains('on')")); a.key("down","down"); a.wait(80); a.shot("tb_guide2"); a.key("back"); a.wait(100); T("Back closes it, still full",not a.js("document.getElementById('egp').classList.contains('on')") and a.js("SX.L.full")); a.key("ok"); a.wait(100); a.key("back"); a.wait(100); T("Back closes the last channels, still full",a.js("SX.L.full") and not a.js("SX.O.on")); a.key("back"); a.wait(200); T("Back again: the list",not a.js("SX.L.full"))
# ---- another playlist: the same screens in its Favorites
a.key("back"); a.wait(200)
while a.js("SX.cur()")!="home": a.key("back"); a.wait(250)
a.js("localStorage.setItem('pl','argon')"); a.open(); a.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); a.wait(300); a.key("ok"); a.until("SX.cur()==='live'&&SX.L.g",8000); a.wait(400); a.key("left","left","ok"); a.wait(300); T("Argon's Favorites has them too",a.js("SX.L.g.id")=="fav" and a.js("SX.L.g.ch.map(c=>c.id)")==[-1,-3],a.js("[SX.L.g.id,SX.L.g.ch.map(c=>c.id)]"))
# ---- the daily clearing
a.js("localStorage.setItem('err_x','1');localStorage.setItem('hist_oldlist','[1]');SX.DB.set('fresh_oldlist',{a:1});SX.DB.set('fresh_dream4k',{cats:[],streams:[]})"); a.wait(300); fav=a.js("localStorage.getItem('favorites')"); a.js("SX.tidyUp()"); a.wait(400); T("what belongs to a playlist that is gone is let go, the rest stays",a.js("localStorage.getItem('err_x')===null&&localStorage.getItem('hist_oldlist')===null") and a.js("localStorage.getItem('favorites')")==fav and a.js("!!localStorage.getItem('hist_dream4k')"))
a.js("window.KS=null;SX.DB.keys(function(k){window.KS=k})"); a.until("window.KS",4000); T("in the big store too","fresh_oldlist" not in a.js("KS") and "fresh_dream4k" in a.js("KS"),a.js("KS"))
print("errors",a.err,"wrong calls",[c for c in a.js("window.AVLOG") if c.startswith("!!")][:5]); a.end(); print("ALL OK" if ok else "SOMETHING FAILED")
