import sys
sys.path.insert(0,'/tmp/msx')
from run import TV,B,ctl,log
ok=True
def T(n,c,x=""):
    global ok; ok&=bool(c); print(("PASS " if c else "FAIL ")+n,x if not c else "")
a=TV(); a.g.add_init_script("window.SAUDI_TEST.expose=function(o){window.SX=o}; localStorage.setItem('pl','dream4k'); localStorage.setItem('gs_dream4k','[\"812362\"]')"); a.open(); a.until("window.SX&&SX.cur()==='home'&&SX.st.groups",30000); a.wait(300)
a.key("ok"); a.until("SX.cur()==='live'&&SX.L.playing",8000); a.wait(900); S=lambda: a.js("[SX.L.g.name,SX.L.playing.id,SX.L.list.at().id,SX.L.full,SX.L.mode]")
for name in ("the group that opens","a group that was hidden before"):
    if name!="the group that opens":
        k=a.js("SX.st.groups.map(g=>g.id).indexOf('812362')"); T("the shown group is in the list",k>=0,k); a.key("left"); n=a.js("SX.L.list.sel"); want=a.js("SX.L.list.items.map(g=>g.id).indexOf('812362')")
        for _ in range(abs(want-n)): a.key("down" if want>n else "up",wait=15)
        a.key("ok"); a.wait(400)
    for i in range(3):
        a.key("down"); a.wait(120); c=a.js("SX.L.list.at().id"); a.key("ok"); a.wait(900); T(f"{name}: first press plays it, the list stays",a.js("SX.L.playing.id")==c and not a.js("SX.L.full"),S())
    a.key("ok"); a.wait(500); T(f"{name}: second press, full screen",a.js("SX.L.full"),S()); a.key("back"); a.wait(400); T(f"{name}: Back to the list on that channel",not a.js("SX.L.full") and a.js("SX.L.list.at().id")==c,S())
# one press handed over twice by the TV
a.key("down"); a.wait(100); c=a.js("SX.L.list.at().id"); a.js("['keydown','keyup','keydown','keyup'].forEach(function(t){var e=new Event(t,{bubbles:true,cancelable:true});e.keyCode=13;document.dispatchEvent(e)})"); a.wait(700); T("one press that comes twice still stays on the list",a.js("SX.L.playing.id")==c and not a.js("SX.L.full"),S()); a.key("ok"); a.wait(400); T("the next one is full screen",a.js("SX.L.full"),S())
print("errors",a.err); a.end(); print("ALL OK" if ok else "SOMETHING FAILED")
