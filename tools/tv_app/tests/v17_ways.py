from tl import *
O={"ng_origin_dream4k":{"o":"http://127.0.0.1:8099","f":B+"/r/dream4k","t":int(time.time()*1000)}}
HOOK="document.addEventListener('DOMContentLoaded',function(){var a=webapis.avplay,f=a.setListener,o=a.open;window.OPENS=[];a.setListener=function(l){window.LL=l;return f.call(a,l)};a.open=function(u){window.OPENS.push([Date.now(),(u.indexOf(':8099')>0?'d':'r')+(/m3u8$/.test(u)?'h':'t')]);return o.call(a,u)}});"
def ways(w): return w.js("OPENS.map(function(x){return x[1]})")
def zap(w): return w.js("JSON.parse(JSON.stringify(SX.Zap.of()))")
def live(ls=None,like=None,**k):
    prov("/way?"+"&".join("%s=%s"%x for x in k.items())); prov("/asked"); w=W(dict(O,**(ls or {})),like=like,init=HOOK).home(); w.js("SX.H.r=0;SX.H.c=0"); w.key("ok"); w.until("SX.L.ok",20000); w.wait(300); return w
def nxt(w,ms=12000): w.js("OPENS.length=0;window.T0=Date.now()"); w.key("down"); w.key("ok"); w.wait(60); w.until("SX.L.ok",ms); w.wait(150); return ways(w)
a=live(ts="ok",hls="ok"); T("the first channel: the way that is known",ways(a)==["rh"],ways(a)); T("measured",len(zap(a)["t"].get("rh",[]))==1,zap(a))
s=[nxt(a) for _ in range(5)]; T("then the provider itself is tried, twice each way",s[:4]==[["dt"],["dt"],["dh"],["dh"]],s); z=zap(a); T("each is measured",len(z["t"]["dt"])==2 and len(z["t"]["dh"])==2,z); T("after that no more trying",len(s[4])==1,s); print("   ",a.js("SX.Zap.text()"),z["w"])
b=a.js("window.BUFS.slice(-2)"); T("two seconds are loaded first",b==[["PLAYER_BUFFER_FOR_PLAY","PLAYER_BUFFER_SIZE_IN_SECOND",2],["PLAYER_BUFFER_FOR_RESUME","PLAYER_BUFFER_SIZE_IN_SECOND",4]],b); T("asked for in the state Samsung wants",not a.js("AVLOG.filter(function(x){return /^!!/.test(x)})"),a.js("AVLOG.filter(function(x){return /^!!/.test(x)})"))
a.js("SX.L.heard=1;for(var i=0;i<3;i++)SX.Zap.stop()"); T("three stops: four seconds",a.js("SX.Zap.buf()")==4,a.js("SX.Zap.buf()")); a.js("for(var i=0;i<30;i++)SX.Zap.stop()"); T("never more than eight",a.js("SX.Zap.buf()")==8); a.js("localStorage.setItem('set_buf','15')"); T("the viewer's own choice stands",a.js("SX.Zap.buf()")==15); a.js("localStorage.removeItem('set_buf')")
u=a.js("SX.MV.urls(SX.L.playing,SX.st.pl)"); T("Multiview stays with HLS",len(u)>=2 and all(x.endswith(".m3u8") for x in u[:2]),u)
a.js("localStorage.setItem('set_fmt','ts')"); T("chosen by hand: TS first",a.js("SX.Zap.order(SX.st.pl,true)")[:3]==["dt","rt","pt"],a.js("SX.Zap.order(SX.st.pl,true)")); a.js("localStorage.setItem('set_fmt','hls')"); T("chosen by hand: HLS first",a.js("SX.Zap.order(SX.st.pl,true)")[:3]==["dh","rh","ph"],a.js("SX.Zap.order(SX.st.pl,true)")); a.js("localStorage.setItem('set_fmt','auto')")
# one that breaks off, said twice
a.wait(500); a.js("OPENS.length=0;LL.onerror('PLAYER_ERROR_CONNECTION_FAILED');setTimeout(function(){LL.onstreamcompleted()},120)"); a.wait(4000); T("a channel that broke off is opened once",len(ways(a))==1 and a.js("SX.L.ok"),ways(a))
a.js("OPENS.length=0;LL.onstreamcompleted();setTimeout(function(){LL.onerror('PLAYER_ERROR_CONNECTION_FAILED')},10)"); a.wait(400); a.key("down"); a.key("ok"); a.wait(3000); T("another channel chosen while it waits: only that one opens",len(ways(a))==1 and a.js("SX.L.ok"),ways(a))
# the provider refuses the direct ways
b=live(like=a,ts="404",hls="404"); s=[nxt(b) for _ in range(4)]; T("a way that is refused: the known one follows at once, and it is not tried again",s==[["dt","rh"],["dh","rh"],["rh"],["rh"]],s); z=zap(b); T("noted for a week",z["x"].get("dt") and z["x"].get("dh"),z)
# it hangs
c=live(like=a,ts="hang",hls="ok"); t0=time.time(); s=nxt(c,15000); dt=time.time()-t0; T("a way that hangs gets seven seconds",s==["dt","rh"] and 6.5<dt<10.5,(s,dt))
# a way that was the best dies
z={"t":{"dt":[300,300,300],"rh":[900,900]},"x":{},"w":"dt"}
d=live({"zap_dream4k":z},like=a,ts="ok",hls="ok"); T("the quickest is used from the first channel on",ways(d)[0]=="dt",ways(d)); prov("/way?ts=404&hls=404"); s=[nxt(d) for _ in range(5)]; T("it dies: every channel still opens, and after two it is left alone",s[0][:2]==["dt","rh"] and s[1][0]=="dt" and all(x==["rh"] for x in s[3:]),s); print("   ",s,zap(d))
# a channel that is off everywhere: no way is blamed
prov("/way?ts=404&hls=404"); ctl(m3u8=1,all=1); d.js("OPENS.length=0"); before=zap(d); d.key("down"); d.key("ok"); d.wait(5000); T("a dead channel blames no way",zap(d)["x"]==before["x"] and zap(d)["t"]==before["t"],(before,zap(d))); T("and says why","This channel" in d.js("document.getElementById('pmsg').textContent") or "provider" in d.js("document.getElementById('pmsg').textContent"),d.js("document.getElementById('pmsg').textContent")); ctl(m3u8=0,all=0)
prov("/acct"); done(a,b,c,d)
