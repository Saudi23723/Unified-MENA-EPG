# typing from the phone: the code beside the box, the phone's page, and what is written there in the box
from tl import *
now=int(time.time()*1000)
w=W({}).home(); w.wait(400); w.js("SX.openFind()"); w.wait(200); T("the box is open",w.js("document.getElementById('ask').classList.contains('on')")); w.until("document.getElementById('ask').classList.contains('qr')",9000); w.wait(200); w.shot("ty_tv"); u=w.js("document.querySelector('#askqr i').textContent"); T("the code beside it",u.startswith("saudi1tv.uk/t/") and len(u)==20,u)
import cv2; im=cv2.imread("/tmp/w17t/shots/ty_tv.png"); d=cv2.QRCodeDetector().detectAndDecode(im)[0]; T("a phone's camera reads it",d=="https://"+u,d)
k=u[-6:]; ph=w.b.new_context(viewport={"width":390,"height":780},device_scale_factor=2,locale="ar-JO").new_page(); er=[]; ph.on("pageerror",lambda e:er.append(str(e))); ph.goto("http://127.0.0.1:8107/t/"+k); ph.wait_for_timeout(500); ph.screenshot(path="/tmp/w17t/shots/ty_ph.png"); T("the phone's page in Arabic","اكتب هنا" in ph.inner_text("body"),ph.inner_text("body"))
ph.fill("#i","قطر"); w.until("document.querySelector('#ask input').value==='قطر'",5000); T("what is written there stands in the TV's box",True); ph.fill("#i","bbc"); w.until("document.querySelector('#ask input').value==='bbc'",5000); w.shot("ty_tv2"); T("it follows",True)
ph.click("#go"); w.until("!document.getElementById('ask').classList.contains('on')",5000); T("Done on the phone is Done on the TV",w.js("SX.FD.q")=="bbc",w.js("SX.FD.q")); w.wait(2500); w.shot("ty_found"); T("it searches",w.js("SX.FD.rows.length")>0)
r=ph.evaluate("fetch('/t/%s',{method:'POST',body:'{}'}).then(r=>r.status)"%k); T("the code has ended with the box",r==404,r); ph.goto("http://127.0.0.1:8107/t/"+k); ph.wait_for_timeout(300); ph.screenshot(path="/tmp/w17t/shots/ty_end.png"); T("the page says so","انتهى هذا الرمز" in ph.inner_text("body"),ph.inner_text("body"))
en=w.b.new_context(viewport={"width":390,"height":780},locale="en-US").new_page(); en.goto("http://127.0.0.1:8107/t/zzzzzz"); T("in English for an English phone","This code has ended" in en.inner_text("body"),en.inner_text("body"))
# typed on the TV as before: Back closes the box
w.js("SX.ask('The name','Omar',function(v){window.GOT=v})"); w.wait(900); w.g.keyboard.type("x"); w.g.keyboard.press("Enter"); w.wait(300); T("typed on the TV as before",w.js("window.GOT")=="Omarx",w.js("window.GOT")); T("nothing is asked any more",w.js("SX.Phone.my") is None)
# no site: the box as it always was
w.g.route("**/api/type*",lambda r:r.abort()); w.js("SX.ask('The name','',function(v){window.GOT=v})"); w.wait(900); T("without the site there is no code, and the box works",not w.js("document.getElementById('ask').classList.contains('qr')")); w.shot("ty_none"); w.g.keyboard.type("ok"); w.g.keyboard.press("Enter"); w.wait(200); T("  … it works",w.js("window.GOT")=="ok")
T("no error on the phone",not er,er); done(w)
