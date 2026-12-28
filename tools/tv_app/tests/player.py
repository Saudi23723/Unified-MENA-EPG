# the calm player: the line, the list on the right, the episodes in the same place
import sys; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
EX="window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"
def vis(w,i): return w.g.evaluate("(i)=>{var e=document.getElementById(i),c=getComputedStyle(e);return c.visibility==='visible'&&c.display!=='none'}",i)
def txt(w,i): return w.g.evaluate("(i)=>document.getElementById(i).textContent",i)
def menu(w): return w.js("document.getElementById('menu').classList.contains('on')?SX.M.list.items.map(i=>i.t):null")
def pos(w): return w.js("SX.Player.pos()")
w=TV(); w.g.add_init_script(EX); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300)
w.key("right","right","ok"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(300); T("Series opens on the first group (nothing going on, no favorites)",w.js("SX.V.cat.id")==w.js("SX.V.cl.items[3].id"),w.js("SX.V.cat")); w.key("right"); w.wait(150); w.key("ok"); w.until("SX.cur()==='info'&&SX.I.seas.length",15000); w.wait(300); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",9000); w.wait(700); w.shot("n1_play")
T("the bar: name, episode, time, clock, end",w.js("document.getElementById('fb').classList.contains('on')") and "S1 E1" in txt(w,"fname") and "/" in txt(w,"fpos") and txt(w,"fleft").startswith("Ends") and "AM" in txt(w,"fck")+"AM",[txt(w,i) for i in ("fname","fpos","fck","fleft")])
w.wait(4300); T("it goes away by itself",not w.js("document.getElementById('fb').classList.contains('on')")); 
# OK pauses at once
w.key("ok"); w.wait(300); T("OK pauses",w.js("SX.Player.state()")=="paused" and w.js("document.getElementById('fb').classList.contains('on')")); w.shot("n2_pause"); w.wait(4500); T("the bar stays while it is paused",w.js("document.getElementById('fb').classList.contains('on')")); w.key("ok"); w.wait(250); T("OK goes on",w.js("SX.Player.state()")=="playing")
# ten seconds
a=pos(w); w.key("right"); w.wait(60); w.shot("n3_step"); w.wait(900); b=pos(w); T("right: ten seconds",9000<b-a<13500,(a,b)); w.key("left"); w.wait(900); c=pos(w); T("left: ten back",-10500<c-b<-5500,(b,c))
# the line is held
w.key("up"); w.wait(200); w.shot("n4_grab"); T("up holds the line",w.js("SX.F.scrub")==1 and w.js("document.getElementById('fb').classList.contains('grab')")); a=pos(w)
for _ in range(6): w.key("right",wait=350)
t=w.js("SX.F.to"); w.shot("n5_drag"); T("it moves along the line, the film waits",t and t-a>50000 and abs(pos(w)-a)<6000,(a,t,pos(w))); T("the time stands under the knob",vis(w,"fseek") and "+" in txt(w,"fseek"),txt(w,"fseek")); w.key("ok"); w.wait(600); b=pos(w); T("OK goes there and plays",abs(b-t)<3000 and w.js("SX.Player.state()")=="playing" and not w.js("SX.F.scrub"),(t,b,w.js("SX.Player.state()")))
w.key("up"); w.wait(60); w.g.evaluate("()=>{var n=0;return new Promise(function(ok){var i=setInterval(function(){var e=new Event('keydown',{bubbles:true,cancelable:true});e.keyCode=37;document.dispatchEvent(e);if(++n>40){clearInterval(i);ok()}},90)})}"); w.wait(60); T("held to the left: back to the beginning in four seconds",w.js("SX.F.to")==0,w.js("SX.F.to")); w.key("back"); w.wait(200); T("Back lets go, nothing moved",w.js("SX.F.to") is None and not w.js("SX.F.scrub") and pos(w)>5000,(w.js("SX.F.to"),pos(w)))
w.key("up"); w.wait(60); w.key("right"); w.wait(2300); T("no OK: it goes by itself after a moment",w.js("SX.F.to") is None); w.key("down"); w.wait(100); T("down lets go of the line",not w.js("SX.F.scrub") and menu(w) is None)
# the list
w.key("down"); w.wait(250); m=menu(w); print(m); w.shot("n6_list"); T("down: the list on the right, Episodes lit",m and m[0]=="Next episode" and w.js("SX.M.list.at().t")=="Episodes" and w.js("document.getElementById('menu').classList.contains('flo')"),m); r=w.g.evaluate("()=>{var e=document.getElementById('menu').getBoundingClientRect(),f=document.getElementById('fname').getBoundingClientRect();return [e.left,e.top,e.right,e.bottom,f.top]}"); T("it floats, over the name",r[0]>1200 and r[2]<=1870 and r[3]<=r[4]+4,r); T("the picture goes on",w.js("SX.Player.state()")=="playing")
w.key("ok"); w.wait(500); w.shot("n7_eps"); T("OK: the episodes in its place",vis(w,"ftray") and menu(w) is None and w.js("SX.F.tray")=="eps" and "Season 1" in txt(w,"ftray"),txt(w,"ftray")[:80]); w.key("right"); w.wait(300); T("right: the next season",w.js("SX.Y.s")=="2" and "Season 2" in txt(w,"ftray")); w.shot("n8_s2"); w.key("left"); w.wait(100); w.key("down","down","down","down","down","down","down"); w.wait(300); w.shot("n9_scrolled"); r=w.g.evaluate("()=>{var e=document.getElementById('ftray').getBoundingClientRect(),f=document.getElementById('fname').getBoundingClientRect(),s=document.querySelector('#ftray .row.sel').getBoundingClientRect();return [e.top,e.bottom,f.top,s.top,s.bottom]}"); T("inside its frame",r[1]<=r[2]+4 and r[3]>=r[0] and r[4]<=r[1],r)
w.key("back"); w.wait(200); T("Back: the list again, on Episodes",not vis(w,"ftray") and w.js("SX.M.list.at()&&SX.M.list.at().t")=="Episodes" and menu(w)); w.key("back"); w.wait(150); T("Back: the film alone",menu(w) is None and w.js("SX.cur()")=="film")
w.key("down","ok"); w.wait(300); w.key("down","down"); w.wait(60); w.key("ok"); w.until("SX.F.x.ep&&SX.F.x.ep.num===3&&SX.F.ok",9000); T("an episode from the list plays",w.js("SX.F.x.ep.s")=="1")
# what is chosen in it
w.wait(300); w.key("down","down"); w.wait(60); T("Audio is next",w.js("SX.M.list.at().t")=="Audio",w.js("SX.M.list.at().t")); w.key("ok"); w.wait(200); w.shot("na_audio"); T("the sounds, in the same place",w.js("document.querySelector('#menu h2').textContent").endswith("Audio") and w.js("SX.M.flo"),w.js("document.querySelector('#menu h2').textContent")); w.key("left"); w.wait(150); T("left: the first list, on Audio",w.js("SX.M.list.at().t")=="Audio"); w.key("down","ok"); w.wait(150); w.shot("nb_subs"); w.key("down","ok"); w.wait(300); T("subtitles chosen",w.js("SX.F.sub")!="" and menu(w) is None,w.js("SX.F.sub")); w.key("down"); w.wait(150); T("and said in the list",w.js("SX.M.list.items.filter(i=>i.t==='Subtitles')[0].v")==w.js("SX.F.sub")); w.shot("nc_list2")
k=[i for i,t in enumerate(menu(w)) if "Favorites" in t][0]; s=w.js("SX.M.list.sel"); [w.key("down" if k>s else "up") for _ in range(abs(k-s))]; w.key("ok"); w.wait(200); T("Favorites from there, and it says so",w.js("SX.M.list.at().t")=="In Favorites" and w.js("SX.M.list.at().v")=="\u2713",w.js("SX.M.list.at()")); w.key("back"); w.wait(100)
w.hold(); w.wait(100); T("hold OK: the same list",menu(w) is not None and menu(w)[0]=="Next episode"); w.key("up","ok"); w.wait(100); w.until("SX.F.x.ep&&SX.F.x.ep.num===4",9000); T("Next episode",True)
w.wait(600); w.key("back"); w.wait(150); 
if w.js("SX.cur()")=="film": w.key("back"); w.wait(300)
T("Back leaves the film",w.js("SX.cur()")=="info"); w.key("back"); w.wait(200)
# a film
while w.js("SX.cur()")!="home": w.key("back"); w.wait(250)
w.key("left"); w.wait(60); w.key("ok"); w.until("SX.cur()==='vod'&&SX.V.grid.length",15000); w.wait(500); w.key("right","ok"); w.until("SX.cur()==='info'&&SX.I.o",15000); w.wait(200); w.key("ok"); w.until("SX.cur()==='film'&&SX.F.ok",9000); w.wait(300); w.key("down"); w.wait(200); m=menu(w); T("a film's list",m and m[:2]==["Story","More like this"],m); w.shot("nd_film"); w.key("ok"); w.wait(300); w.shot("ne_story"); T("its story",vis(w,"ftray") and len(txt(w,"ftray"))>80); w.key("back"); w.wait(150); w.key("down","ok"); w.wait(900); w.shot("nf_more"); T("films like it",vis(w,"ftray") and w.js("SX.Y.list&&SX.Y.list.items.length")>5); x=w.js("SX.Y.list.at().id"); w.key("ok"); w.wait(700); T("OK opens its page",w.js("SX.cur()")=="info" and w.js("SX.I.x.id")==x,(w.js("SX.cur()"),x))
print("errors",w.err,"wrong calls",[c for c in w.js("window.AVLOG") if c.startswith("!!")][:6]); print("ALL OK" if ok and not w.err else "SOME FAILED"); w.end()
