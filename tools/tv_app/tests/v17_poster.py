from tl import *
w=W().home(); w.js("SX.openVod(false)"); w.until("SX.V.grid.length>5",20000); w.wait(1500); w.key("right"); w.wait(900)
T("on a poster",w.js("SX.V.focus")=="grid"); 
F="(function(){var m=document.getElementById('fly'),r=m.getBoundingClientRect();return [Math.round(r.left),Math.round(r.top),Math.round(r.width),getComputedStyle(m).visibility,getComputedStyle(m).opacity,m.className]})()"
card=w.js("(function(){var r=document.querySelector('.po.sel .pi img').getBoundingClientRect();return [Math.round(r.left),Math.round(r.top),Math.round(r.width)]})()")
w.js("window.TR=[];(function f(){TR.push(%s);if(TR.length<90)requestAnimationFrame(f)})()"%F); w.key("ok",wait=10); w.wait(120); w.shot("f1_way"); w.wait(300); w.shot("f2_there"); w.wait(1600); w.shot("f3_wide")
tr=w.js("TR"); on=[x for x in tr if x[3]!="hidden"]; T("it starts on its card",on and abs(on[0][0]-card[0])<200 and on[0][2]<card[2]+90,(card,on[:3])); T("it grows to its place on the page",any(x[0]==1340 and x[2]==430 for x in tr),tr[-3:]); xs=[x[0] for x in on]; T("without a jump",len(set(xs))>=4,xs[:20])
T("the wide picture came and the poster made room",w.js("document.getElementById('iart').className")=="on" and float(w.js(F)[4])<.05,(w.js("document.getElementById('iart').className"),w.js(F))); T("no grey lines left",w.js("document.querySelectorAll('#s-info .sk').length")==0,w.js("document.querySelectorAll('#s-info .sk').length"))
w.js("window.TR=[];(function f(){TR.push(%s);if(TR.length<40)requestAnimationFrame(f)})()"%F); w.key("back",wait=10); w.wait(100); w.shot("f4_back"); w.wait(700); tr=[x for x in w.js("TR") if x[3]!="hidden"]; T("Back: it goes into its card again",tr and tr[-1][2]<card[2]+60 and w.js("SX.cur()")=="vod",tr[-3:]); T("and nothing of it is left",w.js(F)[3]=="hidden",w.js(F))
# a key in the middle of the way back
w.key("ok",wait=10); w.wait(1500); w.key("back",wait=10); w.key("right",wait=10); T("a key on the way back: it is gone at once",w.js(F)[3]=="hidden",w.js(F)); w.wait(400)
# a series: the poster smaller, the rows below
w.js("SX.openVod(true)"); w.until("SX.V.grid.length>5",20000); w.wait(800); w.key("right"); w.wait(300); w.key("ok",wait=10); w.wait(60); w.shot("f5_series_grey"); w.wait(420); w.shot("f6_series"); w.wait(2000); w.shot("f7_series_all"); T("its seasons are there",w.js("SX.I.seas.length")>0 and w.js("document.querySelectorAll('#itrack .ec').length")>0); T("no grey places left",w.js("document.querySelectorAll('#s-info .sk').length")==0)
# play and come back
w.key("ok"); w.wait(1500); T("the film page has no poster over it",w.js("SX.cur()")=="film" and w.js(F)[3]=="hidden",(w.js("SX.cur()"),w.js(F))); w.key("back"); w.wait(300)
if w.js("SX.cur()")=="film": w.key("back"); w.wait(300)
w.shot("f8_after"); T("back on its page",w.js("SX.cur()")=="info"); w.key("back"); w.wait(500); T("and among the posters",w.js("SX.cur()")=="vod")
# grey places in the grid of a slow provider
G(B+"/real?on=1&lag=2500"); w.js("SX.Lib.old()"); w.js("(function(){var o={};for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);if(/^v[tc]_/.test(k))o[k]=1}Object.keys(o).forEach(function(k){localStorage.removeItem(k)});indexedDB.deleteDatabase('saudi')})()"); w.js("SX.V.items={};SX.V.cats={};SX.openVod(false)"); w.wait(500); w.shot("f9_grey"); T("a slow provider: grey places instead of a word",w.js("document.getElementById('gsk').className").endswith("on") and w.js("document.getElementById('csk').className").endswith("on") and w.js("document.getElementById('vmsg').textContent")=="",w.js("document.getElementById('gsk').className"))
w.until("SX.V.grid.length>5",20000); w.wait(200); T("they go when the posters come",not w.js("document.getElementById('gsk').className").endswith(" on") and not w.js("document.getElementById('csk').className").endswith(" on"),w.js("document.getElementById('gsk').className")); G(B+"/real?on=1&lag=60")
# motion light
w.js("localStorage.setItem('set_motion','light');document.body.classList.add('lite')"); w.key("right"); w.wait(300); w.js("window.TR=[];(function f(){TR.push(%s);if(TR.length<40)requestAnimationFrame(f)})()"%F); w.key("ok",wait=10); w.wait(900); tr=[x for x in w.js("TR") if x[3]!="hidden"]; T("light: the poster stands there at once, nothing flies",tr and all(x[0]==1340 for x in tr),tr[:4]); w.wait(1000); w.key("back"); w.wait(300); T("light: nothing flies back",w.js(F)[3]=="hidden")
w.js("localStorage.removeItem('set_motion');document.body.classList.remove('lite')")
# from the search
w.js("SX.openFind('the')"); w.wait(2500); w.shot("f10_find"); done(w)
