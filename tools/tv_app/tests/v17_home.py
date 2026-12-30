from tl import *
import datetime
now=int(time.time()*1000)
R=[{"k":"m501","t":"EN - The Long Road (2025)","p":"https://image.tmdb.org/t/p/w600_and_h900_bestv2/a.jpg","u":"http://x/movie/u/p/501.mp4","pos":90000,"dur":155000,"n":[],"at":now},
   {"k":"e90104","t":"AR - ضيعة ضايعة · S1 E5","p":"https://image.tmdb.org/t/p/w600_and_h900_bestv2/b.jpg","u":"http://x/series/u/p/90104.mp4","pos":80000,"dur":140000,"s":3000,"n":[],"at":now-1000}]
# ---- nothing kept: the Home of before
w=W().home(); w.wait(900)
j="[].map.call(document.querySelectorAll('#tiles .tile'),function(e){return e.textContent})"
t=w.js(j); T("eleven tiles",len(t)==11,t); T("a new viewer sees only the names",t[1]=="Movies" and t[2]=="Series" and t[3]=="Favorites" and t[4]=="TV Guide",t); T("the icons stand where they stood",w.js("document.querySelector('#tiles .tile').firstChild.style.height")=="92px"); T("no tip",w.js("document.getElementById('htip').textContent")==""); w.shot("h0"); w.end_=0
# ---- with things kept
a=W({"resume_dream4k":R,"pos_dream4k_m501":"90000","pos_dream4k_e90104":"80000","favorites":["465433","1443","50232","1","2"]},like=w).home(); a.wait(700)
ids=a.js("SX.st.all.filter(function(c){return c.id%11&&c.id>0&&c.id<500000}).slice(5,9).map(function(c){return String(c.id)})"); a.js("localStorage.setItem('favorites',JSON.stringify(%s.concat(['99999991'])));localStorage.setItem('last_dream4k',%s);localStorage.setItem('last_dream4k_n','AL Jazeera UHD');SX.home()"%(json.dumps(ids),json.dumps(ids[0]))); a.wait(1500)
t=a.js(j); T("the film and what is left of it",t[1]=="MoviesThe Long Road (2025)1 min left",t[1]); T("the series, its episode and what is left",t[2]=="Seriesضيعة ضايعةS1 E5  ·  1 min left",t[2]); T("Live TV: the channel and what is on",t[0].startswith("Live TVAL Jazeera UHD") and len(t[0])>25,t[0]); T("favorites of this playlist only",t[3]=="Favorites4 channels",t[3]); T("the icons went up together",a.js("[].map.call(document.querySelectorAll('#tiles .tile'),function(e){return e.firstChild.style.height}).slice(0,3).join()")=="70px,70px,70px")
T("how far",a.js("[].map.call(document.querySelectorAll('#tiles .hb i'),function(e){return Math.round(parseFloat(e.style.width))})")[-2:]==[58,57],a.js("[].map.call(document.querySelectorAll('#tiles .hb i'),function(e){return e.style.width})")); T("the tip",a.js("document.getElementById('htip').textContent").startswith("Hold OK on Movies or Series"))
a.until("SX.H.day",12000); a.wait(100); t=a.js(j); T("the next match, in this TV's time",len(t[5])>len("Sports today"),t[5]); print("   ",t[5]); a.shot("h1")
o="(function(m){SX.H.day=m;SX.home()})"; s=int(time.time())
a.js(o+"([{s:%d,t:'Fulham - Arsenal',n:''},{s:%d,t:'A - B',n:''}])"%(s-1200,s+4000)); T("a match that is on",a.js(j)[5]=="Sports today● Fulham - Arsenal",a.js(j)[5]); a.shot("h2_live")
a.js(o+"([{s:%d,t:'Fulham - Arsenal',n:''},{s:%d,t:'A - B',n:''},{s:%d,t:'C - D',n:''}])"%(s-1200,s-60,s-7000)); T("two on at once (one is over)",a.js(j)[5]=="Sports today● 2 matches on now",a.js(j)[5])
a.js(o+"([{s:%d,t:'A - B',n:''}])"%(s-7000)); T("nothing left today",a.js(j)[5]=="Sports today",a.js(j)[5])
a.js(o+"([{s:%d,t:'A very long name of a team that nobody has - Another very long name of a team',n:''}])"%(s+3000)); a.wait(200); T("a long name stays in its tile",a.js("(function(){var e=document.querySelectorAll('#tiles .tile')[5],c=e.querySelector('.c2').getBoundingClientRect(),q=e.getBoundingClientRect();return c.right<=q.right-10&&c.left>=q.left+60})()")); a.shot("h3_long")
a.js("SX.Rem.save([{c:1,s:%d,t:'x',n:'y',pl:'dream4k'}]);SX.home()"%(s+3600)); T("the next reminder on the guide",a.js(j)[4].startswith("TV Guide⏰"),a.js(j)[4]); a.js("SX.Rem.save([])")
# ---- hold OK
a.js("SX.home();SX.H.r=0;SX.H.c=1"); a.key("left","right"); a.hold(); a.wait(1500); T("hold OK on Movies: the film goes on at once",a.js("SX.cur()")=="film" and a.js("SX.F.ask")==0 and a.js("Math.round(SX.F.from/1000)")==90,(a.js("SX.cur()"),a.js("SX.F.ask"),a.js("SX.F.from")))
a.wait(4500); a.key("back"); a.wait(300); 
if a.js("SX.cur()")=="film": a.key("back")
a.wait(400); T("Back: its page",a.js("SX.cur()")=="info",a.js("SX.cur()")); a.key("back"); a.wait(200); T("Back again: Home, not an empty list",a.js("SX.cur()")=="home",a.js("SX.cur()"))
a.js("SX.home();SX.H.r=0;SX.H.c=2"); a.key("left","right"); a.hold(); a.wait(2600); T("hold OK on Series: the episode goes on",a.js("SX.cur()")=="film" and a.js("SX.F.x.k")=="e90104" and a.js("SX.F.ask")==0,(a.js("SX.cur()"),a.js("SX.F.x&&SX.F.x.k"))); a.wait(4000); a.key("back"); a.wait(200)
if a.js("SX.cur()")=="film": a.key("back")
a.wait(300); a.key("back"); a.wait(200)
if a.js("SX.cur()")=="info": a.key("back"); a.wait(200)
T("and back to Home",a.js("SX.cur()")=="home",a.js("SX.cur()"))
a.js("localStorage.setItem('hist_dream4k',JSON.stringify(%s.map(Number)));SX.home();SX.H.r=0;SX.H.c=1"%json.dumps(ids)); a.key("left"); a.hold(); a.wait(300); T("hold OK on Live TV: the last channels",a.js("document.querySelector('#menu.on h2').textContent")=="Last channels" and a.js("SX.M.list.items.length")==4,a.js("SX.M.list&&SX.M.list.items.length")); a.shot("h4_last"); a.key("down","ok"); a.wait(1500); T("the chosen one plays full screen",a.js("SX.cur()")=="live" and a.js("SX.L.full") and a.js("String(SX.L.playing.id)")==ids[1],(a.js("SX.cur()"),a.js("SX.L.playing&&SX.L.playing.id")))
done(w,a)
