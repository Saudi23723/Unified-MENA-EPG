import sys; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def vis(w,i): return w.g.evaluate("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}",i)
def txt(w,i): return w.g.evaluate("(i)=>document.getElementById(i).textContent",i)
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
w.key("right","right","ok"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(300); w.key("right"); w.wait(150); w.key("ok"); w.until("SX.cur()==='info'&&SX.I.seas.length",15000); w.wait(300)
def ep(k): # opens episode k (0..) of season 1 from its beginning
    w.js("(function(){var I=SX.I;I.zone='eps';I.s=0;I.k['1']=%d;})()"%k); w.js("SX.rowsDraw()"); w.key("ok"); w.wait(250)
    if w.js("document.getElementById('menu').classList.contains('on')"): w.key("down","ok")
    w.until("SX.cur()==='film'&&SX.F.ok&&SX.Player.pos()>0",9000)
def goto(ms): w.js("SX.Player.seek(%d)"%ms); w.wait(700)
def jump(n): # n presses of ff (one minute each)
    for _ in range(n): w.key("F9") if False else w.raw(417)
    w.wait(1300)
def out():
    for _ in range(4):
        if w.js("SX.cur()")!="film": break
        w.key("back"); w.wait(150)
    w.wait(300)
# nothing is learnt from the viewer's jumps
for k in (0,1,2):
    ep(k); goto(21000); jump(1); w.wait(300); T("E%d: a jump teaches nothing, no button"%(k+1),w.js("SX.F.card")=="" and "Skip" not in txt(w,"fcard") and not w.js("Object.keys(localStorage).some(k=>k.indexOf('skip_')===0)")); out() if k<2 else None
# the last minute
d=w.js("SX.Player.dur()"); goto(d-64500); w.wait(900); T("more than a minute before the end: nothing yet",w.js("SX.F.card")=="" and not vis(w,"fcard"))
goto(d-59500); w.until("SX.F.card==='next'",3000); w.wait(600); T("it counts from a minute",55<=int(w.js("document.querySelector('#fcard text').textContent"))<=59,w.js("document.querySelector('#fcard text').textContent")); w.shot("x3_next"); T("the next episode is offered","Next episode" in txt(w,"fcard") and "S1 E4" in txt(w,"fcard"),txt(w,"fcard"))
def box(): return w.js("(function(){var r=document.getElementById('fcard').getBoundingClientRect();return [r.left,r.top,r.right,r.bottom]})()")
b=box(); T("small, in the top corner, far from the subtitles",b[2]-b[0]<460 and b[3]-b[1]<90 and b[3]<160 and b[2]<1880,b)
w.key("down"); w.wait(60); T("the list is open: the offer is gone",w.js("document.getElementById('menu').classList.contains('on')") and not vis(w,"fcard")); w.shot("x3_menu"); w.key("back"); w.until("SX.F.card==='next'",3000); T("and back after it",vis(w,"fcard"))
w.key("up"); w.wait(60); T("the line is held: the offer is gone",w.js("!!SX.F.scrub") and not vis(w,"fcard")); w.key("back"); w.until("SX.F.card==='next'",3000); w.wait(100); T("and back after it",vis(w,"fcard") and w.js("SX.cur()")=="film")
b=box(); T("the bar does not move it",b[3]<160,b); w.key("back"); w.wait(700); T("Back takes it away, the film goes on",not vis(w,"fcard") and w.js("SX.cur()")=="film"); w.wait(700); T("and it stays away",not vis(w,"fcard"))
goto(d-1500); w.until("SX.F.card==='auto'",8000); w.wait(500); w.shot("x4_auto"); T("the end: it counts ten seconds",vis(w,"fcard")); T("E3 is watched",w.js("SX.done('e90102')")); w.until("SX.F.x.ep.num===4&&SX.F.ok",15000); T("and the next one plays by itself",True); w.wait(300); T("Continue watching has the next one",w.js("SX.places()[0].k")=="e90103",w.js("SX.places()[0].k"))
d=w.js("SX.Player.dur()"); goto(d-24000); w.until("SX.F.card==='next'",3000); w.key("ok"); w.until("SX.F.x.ep.num===5&&SX.F.ok",9000); T("OK on the card: the next one",True)
goto(d-24000); w.until("SX.F.card==='next'",3000); w.key("ok"); w.until("SX.F.x.ep.num===6&&SX.F.ok",9000); goto(d-23000); w.wait(900); T("no episode is cut short: the card waits, it plays on",w.js("SX.F.card")=="next" and w.js("SX.Player.state()")=="playing"); w.key("back"); w.wait(300)
# the options, the subtitles
w.hold(); w.wait(200); w.shot("x5_options"); a=w.js("SX.M.list.items.map(x=>x.t)"); print(a); T("the options",any("Sleep timer" in x for x in a) and any("Next episode" in x for x in a)); i=[k for k,x in enumerate(a) if x.startswith("Subtitles")][0]
for _ in range(i-w.js("SX.M.list.sel")): w.key("down")
w.key("ok"); w.wait(150); T("Off and the languages",w.js("SX.M.list.items.map(x=>x.t)")==["Off","Arabic"],w.js("SX.M.list.items.map(x=>x.t)")); w.key("down","ok"); w.wait(1200); w.shot("x6_subs"); T("subtitles are written on the picture","subtitles" in txt(w,"fsub"),txt(w,"fsub"))
out(); T("no subtitles outside the film",txt(w,"fsub")==""); w.shot("x7_page"); T("watched ones are counted","\u2713 " in w.js("document.querySelector('.sh').textContent"),w.js("document.querySelector('.sh').textContent"))
# the next film takes the same subtitles by itself
ep(7); w.wait(1300); T("the next one takes them by itself","subtitles" in txt(w,"fsub")); w.js("SX.sleepTest&&0"); out()
# mark up to here
w.js("(function(){var I=SX.I;I.zone='eps';I.s=0;I.k['1']=9;})()"); w.js("SX.rowsDraw()"); w.hold(); w.wait(200); T("hold: watched / up to here",w.js("SX.M.list.items.map(x=>x.d)")==["seen","upto"],w.js("SX.M.list.items.map(x=>x.t)")); w.key("down","ok"); w.wait(300); T("all of them are marked",w.js("[0,3,9].every(i=>SX.done('e'+(90100+i)))") and "10 / 12" in w.js("document.querySelector('.sh').textContent"),w.js("document.querySelector('.sh').textContent")); w.shot("x8_upto")
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:6])
# a movie
w.key("back","back","back","back"); w.wait(200); w.js("SX.home&&SX.home()"); w.wait(300); w.js("SX.openVod(false)"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(300); w.key("down"); w.wait(900); w.key("right"); w.wait(150); w.key("ok"); w.until("SX.cur()==='info'&&SX.I.o",15000); w.wait(500); w.shot("y1_movie"); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",9000); w.wait(300); w.key("down","ok"); w.until("SX.F.tray==='story'",8000); w.wait(500); w.shot("y2_story"); T("the story","Omar Sharif" in txt(w,"ftray")); w.key("back"); w.wait(100); w.key("down","ok"); w.until("SX.F.tray==='more'&&SX.Y.list",8000); w.key("down","down"); w.wait(200); n=w.js("SX.Y.list.at().id"); w.key("ok"); w.until("SX.cur()==='info'",5000); T("OK opens that one",w.js("SX.I.x.id")==n)
print("errors",w.err); print("ALL OK" if ok else "SOME FAILED"); w.end()
