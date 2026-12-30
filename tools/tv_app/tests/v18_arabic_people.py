# the new pages in Arabic, looked at
from tl import *
P=[{"id":"o1","n":"Omar","c":1,"kid":0,"t":1},{"id":"k1","n":"ليلى","c":2,"kid":1,"t":2}]
w=W({"profiles":P,"pin":"1234","ui_lang":"ar","set_askwho":"0"}).home(); w.until("SX.AR.on",9000); w.wait(900); w.js("SX.AR.miss={}")
w.shot("q_home"); w.js("SX.openWho(SX.home)"); w.wait(300); w.shot("q_who"); w.js("SX.Who.k=1"); w.hold(); w.wait(200); w.shot("q_edit"); w.key("back"); w.wait(150)
w.js("SX.Who.use(SX.Who.all()[2]);SX.home()"); w.wait(400); w.shot("q_kid"); w.js("SX.H.r=0;SX.H.c=0"); w.key("ok"); w.until("SX.L.ok",20000); w.wait(700); w.key("left"); w.wait(250); w.shot("q_kidgroups"); w.js("SX.home()"); w.js("SX.H.r=2;SX.H.c=2"); w.key("ok"); w.wait(200); w.shot("q_pin")
for d in "1234": w.g.keyboard.press(d); w.wait(40)
w.wait(300); w.key("down"); w.wait(200); w.shot("q_set"); w.js("SX.Who.choose()"); w.wait(200); w.shot("q_may"); w.key("back"); w.js("SX.openVod(false)"); w.wait(2500); w.shot("q_films")
print("\n".join(sorted(w.js("Object.keys(SX.AR.miss)")))[:3000]); print(w.err[:3]); w.b.close(); w.p.stop()
