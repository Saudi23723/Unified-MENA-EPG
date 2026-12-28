import sys; sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "",flush=True)
import urllib.request; urllib.request.urlopen(B+'/kv?clear=1&off=0').read(); ctl(status="active",m3u8=0,all=0,empty=0); log()
w=TV(); w.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','dream4k')"); w.open(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(300); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",15000); w.wait(400); w.key("down","down","down","ok"); w.wait(700)
P=w.js("[SX.L.playing.id,SX.L.playing.name,SX.L.g.name]"); print("playing",P)
S=lambda: w.js("[SX.L.mode,SX.L.g&&SX.L.g.id,SX.L.list.at()&&SX.L.list.at().id,SX.L.playing&&SX.L.playing.id]")
def back_ok(n): w.key("back"); w.wait(300); s=S(); T(n,s[0]=="chans" and s[2]==P[0]==s[3],s)
w.key("down","down","down","down","down"); back_ok("moved in the list, Back: on the channel that plays")
w.key("left","down","down","ok"); w.wait(300); print(S()); back_ok("in another group, Back: on the channel that plays")
def find(q):
    w.key("F2") if False else w.raw(10225); w.wait(200); w.js("(q)=>0") ; w.g.keyboard.type(q); w.wait(100); w.g.keyboard.press("Enter"); w.wait(900)
find("bein"); s=S(); print("found",s, w.js("SX.L.list.items.length")); T("the search shows its results",s[1]=="found"); w.key("down","down"); w.wait(200); T("the picture goes on playing",w.js("SX.L.playing.id")==P[0]); back_ok("after a search, Back: on the channel that plays")
find("sky"); w.key("down","ok"); w.wait(900); N=w.js("[SX.L.playing.id,SX.L.playing.name]"); T("a result opens",N[0]!=P[0],N); w.key("ok"); w.wait(500); T("full screen",w.js("SX.L.full")); w.key("back"); w.wait(400); s=S(); T("out of full screen: on the channel that plays",s[2]==N[0]==s[3],s)
w.key("ok"); w.wait(300); w.key("left"); w.wait(400); s=S(); T("the list over the picture: on the channel that plays",s[2]==N[0]==s[3],s)
w.key("back"); w.wait(200); w.key("back"); w.wait(300)
# looked for another one, went back to the picture, and out of it
def play_at(n):
    w.key("left","left"); w.wait(150); w.key("down","down","down","down","ok"); w.wait(300)
    for _ in range(n): w.key("down")
    w.key("ok"); w.wait(700)
play_at(4); P=w.js("[SX.L.playing.id,SX.L.playing.name,SX.L.g.name]"); print("playing",P)
def on_it(n):
    s=S(); T(n,s[0]=="chans" and s[2]==P[0]==s[3] and w.js("SX.L.g.name")==P[2],(s,w.js("SX.L.g.name"),P))
w.key("left","down","down","down","ok"); w.wait(250); w.key("down","down","down"); w.wait(100); w.key("right"); w.wait(500); T("right: the picture full screen",w.js("SX.L.full")); w.key("back"); w.wait(400); on_it("looked in another group, full screen, Back: on the channel that plays, in its group")
w.key("left","down","down","ok"); w.wait(250); w.key("down","down"); w.key("right"); w.wait(500); g=w.js("SX.L.g.ch.map(c=>c.id)"); w.key("up"); w.wait(600); T("up in full screen: the one after it",w.js("SX.L.playing.id")==g[(g.index(P[0])+1)%len(g)],(P,w.js("SX.L.playing.id"))); w.key("down"); w.wait(600); T("down: back on it",w.js("SX.L.playing.id")==P[0])
w.key("left"); w.wait(300); w.key("left","down","down","ok"); w.wait(300); w.key("down","down","down"); w.key("back"); w.wait(300); w.key("up"); w.wait(600); T("the list over the picture closed after a search in it: up goes from the one that played",w.js("SX.L.playing.id")==g[(g.index(P[0])+1)%len(g)]); w.key("down"); w.wait(600); w.key("back"); w.wait(300); on_it("and out: on it")
# home and back
w.key("left","down","down","ok"); w.wait(250); w.key("down","down"); w.key("back"); w.wait(250); w.key("back"); w.wait(400); T("Home",w.js("SX.cur()")=="home"); w.js("SX.H&&0"); w.key("up","up","up"); 
def live():
    for _ in range(3): w.key("up")
    for _ in range(3): w.key("left")
    w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(500)
live(); on_it("Home and Live TV again: the same channel, in its group")
w.key("left","down","down","down","ok"); w.wait(250); w.key("down"); w.wait(100); w.raw(10182); w.wait(400); live(); on_it("left while looking elsewhere, opened again: the same channel")
# from a search
find("sky sports"); w.key("down","ok"); w.wait(800); c=w.js("[SX.L.playing.id,SX.L.playing.name]"); w.key("ok"); w.wait(400); w.key("back"); w.wait(400); s=S(); print(c,s,w.js("SX.L.g.name")); T("from a search: its own group, on it",s[1]!="found" and s[2]==c[0]==s[3],s); w.key("back"); w.wait(400); T("Back: Home",w.js("SX.cur()")=="home"); live(); s=S(); T("opened again: on the one found",s[2]==c[0]==s[3],s)
find("bbc"); w.wait(200); w.key("back"); w.wait(300); s=S(); T("a search left without choosing: on the one that plays",s[1]!="found" and s[2]==c[0],s)
w.g.reload(); w.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); w.wait(400); w.key("ok"); w.until("SX.cur()==='live'&&SX.L.playing",9000); w.wait(400); s=S(); T("the app opened again: on it",s[2]==c[0]==s[3],s)
print("errors",w.err); print("ALL OK" if ok else "SOME FAILED"); w.end()
