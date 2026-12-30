// a stand-in for our site, a playlist's relay and its provider: real lists from the repository, made-up films and guide
const http=require("http"),fs=require("fs"),path=require("path"),url=require("url");
const R=process.env.ROOT||"/tmp/m2/",P=8098,B=`http://127.0.0.1:${P}`; const J=(r,o,s=200)=>{r.writeHead(s,{"Content-Type":"application/json","Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"*"});r.end(typeof o==="string"?o:JSON.stringify(o));};
const F=(r,f,t)=>{if(!fs.existsSync(f)){r.writeHead(404,{"Access-Control-Allow-Origin":"*"});return r.end("no");}r.writeHead(200,{"Content-Type":t||"application/octet-stream","Access-Control-Allow-Origin":"*","Cache-Control":"no-store"});fs.createReadStream(f).pipe(r);};
const b=s=>Buffer.from(s).toString("base64"); const log=[]; const KV={},BK={};let syncOff=false;let REAL=false,LAG=0;let VOD="",HUNG=[];let status="active",deadM3u8=false,deadAll=false,emptyLists=false;
const TT=["نشرة الأخبار","Match of the Day","Liverpool - Manchester City","صباح الخير يا عرب","The Late Show","مسلسل الاختيار","World News Tonight","Premier League Review"];
http.createServer((q,r)=>{const u=url.parse(q.url,true),p=u.pathname,a=u.query;
 if(q.method==="OPTIONS"){r.writeHead(204,{"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"*"});return r.end();}
 if(p==="/real"){REAL=a.on==="1";LAG=Number(a.lag)||0;return J(r,{REAL,LAG});}
 if(p==="/ctl"){status=a.status||status;deadM3u8=a.m3u8==="1";deadAll=a.all==="1";emptyLists=a.empty==="1";VOD=a.vod||"";for(const h of HUNG.splice(0))h.destroy();return J(r,{ok:1});}
 if(p==="/log")return J(r,log.splice(0));
 if(p==="/api/type"){if(global.noType)return J(r,{error:"x"},500);const o=require("http").request({host:"127.0.0.1",port:8107,path:q.url,method:q.method},x=>{r.writeHead(x.statusCode,x.headers);x.pipe(r);});o.on("error",()=>J(r,{error:"off"},502));q.pipe(o);return;}
 if(p==="/api/sync2"&&q.method==="POST"){let s="";q.on("data",d=>s+=d);q.on("end",()=>{log.push([p,s]);if(syncOff)return J(r,{error:"no group"},404);const b=JSON.parse(s),now=Date.now();for(const it of b.items||[]){const o=KV[it.k];if(!o||it.t>o.t)KV[it.k]={k:it.k,t:it.t,v:it.v==null?null:String(it.v),at:now};}J(r,{now,rows:Object.values(KV).filter(o=>o.at>=(b.since||0)).map(o=>({k:o.k,t:o.t,v:o.v}))});});return;}
 if(p==="/kv"){if(a.clear)for(const k in KV)delete KV[k];if(a.off!=null)syncOff=a.off==="1";return J(r,KV);}
 if(p==="/raw/sports_boards.json")return F(r,"/tmp/msx/sports_boards.json","application/json");
 if(p==="/api/backup"){if(q.method==="POST"){let s="";q.on("data",d=>s+=d);q.on("end",()=>{const o=JSON.parse(s);BK[o.code]={t:Date.now(),data:o.data};log.push([p,s.length]);J(r,{ok:true});});return;}return BK[a.code]?J(r,BK[a.code]):J(r,{error:"no backup"},404);}
 if(q.method==="POST"){let s="";q.on("data",d=>s+=d);q.on("end",()=>{log.push([p,s]);J(r,{ok:true});});return;}
 log.push([p+(u.search||"")]);
 if(p==="/"||p==="/index.html")return F(r,R+"samsung/index.html","text/html; charset=utf-8");
 if(p==="/boot.js"||p==="/config.xml")return F(r,R+"samsung"+p,"text/javascript");
 if(p==="/app.js"||p==="/samsung.js")return F(r,R+"ios/samsung.js","text/javascript");
 if(p==="/ar.json")return F(r,R+"ios/ar.json","application/json");
 if(p==="/hls.js")return F(r,"/tmp/msx/node_modules/hls.js/dist/hls.min.js","text/javascript");
 if(p.startsWith("/emo/"))return F(r,"/tmp/msx/emo/package/dist/svg/"+path.basename(p),"image/svg+xml");
 if(p==="/api/device"){if(status!=="active")return J(r,{status});return J(r,{status:"active",expires:1830000000000,name:"Beckham",welcome:"",playlists:["strong","argon","aroma","dream4k","family4k"].map(n=>({name:n,server:B+"/r/"+n,user:"u",pass:"p"}))});}
 if(p==="/api/epg-ask")return J(r,{check:0});
 if(p.startsWith("/raw/"))return F(r,R+p.slice(5),"application/json");
 if(p.startsWith("/data/map/")){const n=Number(path.basename(p,".json")),o={};for(let k=0;k<2000;k++){const id=n+256*k;if(id%11)o[id]="g"+id%8;}return J(r,o);}
 if(p.startsWith("/data/epg/")){const g=Number(path.basename(p,".json").slice(1));const t=Math.floor(Date.now()/1800000)*1800-3600,l=[];for(let i=0;i<20;i++)l.push({title:b(TT[(g+i)%8]),description:b("Description of the programme number "+i),start_timestamp:String(t+i*2700),stop_timestamp:String(t+(i+1)*2700)});return J(r,{epg_listings:l});}
 const m=p.match(/^\/r\/([a-z0-9]+)\/(.*)$/);
 if(m){const pl=m[1],x=m[2];
  if(x==="player_api.php"){const c=a.action;
   if(REAL&&/^get_(vod_categories|series_categories|vod_streams|series)$/.test(c)){const k=/vod/.test(c)?"vod":"series",f="/tmp/s7/lp/dream4k/"+(/categories/.test(c)?k+"_categories.json":a.category_id?k+"/"+a.category_id+".json":"none");setTimeout(()=>{if(!fs.existsSync(f))return J(r,[]);const z=require("zlib").gzipSync(fs.readFileSync(f));setTimeout(()=>{r.writeHead(200,{"Content-Type":"application/json","Content-Encoding":"gzip","Access-Control-Allow-Origin":"*"});r.end(z);},z.length/4000);},LAG);return;}
   if(c==="get_live_categories")return emptyLists?J(r,[]):F(r,R+`xtream/${pl}/live_categories.json`,"application/json");
   if(c==="get_live_streams")return emptyLists?J(r,[]):F(r,R+`xtream/${pl}/live_streams.json`,"application/json");
   if(c==="get_vod_categories")return J(r,[["10","🎬 | أفلام عربية 2026"],["11","EN | ACTION ᴴᴰ"],["12","NETFLIX ᴍᴏᴠɪᴇѕ"],["13","TR | YEŞİLÇAM"]].concat([...Array(24)].map((_,i)=>[String(20+i),"Group "+(i+1)])).map(c=>({category_id:c[0],category_name:c[1]})));
   if(c==="get_series_categories")return J(r,[["30","مسلسلات سورية"],["31","TURKISH SERIES"]].map(c=>({category_id:c[0],category_name:c[1]})));
   if(c==="get_vod_streams"){const n=a.category_id?Number(a.category_id):0;return J(r,[...Array(n===13?0:n?47:300)].map((_,i)=>({stream_id:n*1000+i,name:i%3?`EN - The Long Road Home ${n}-${i} (2025)`:`AR - الفيلم الطويل رقم ${i}`,stream_icon:i%7===6?"":`${B}/poster/${n*1000+i}.svg`,added:String(1.76e9-i*1000),container_extension:i%2?"mkv":"mp4",rating:"7."+i%10})));}
   if(c==="get_series")return J(r,[...Array(a.category_id==="31"?9:33)].map((_,i)=>({series_id:Number(a.category_id||30)*100+i,name:i%2?"AR - ضيعة ضايعة "+i:"TR - Uzak Şehir "+i,cover:`${B}/poster/${500+i}.svg`,last_modified:String(1.76e9-i*999),plot:"قصة قرية صغيرة على البحر.",rating:"8.4",releaseDate:"2008-09-01"})));
   if(c==="get_vod_info")return J(r,{info:{plot:"A long story about a road, a home and the people who walk between them. ".repeat(9),releasedate:"2025-03-02",rating:"7.4",genre:"Drama, Family",duration:"01:52:10",duration_secs:6730,cast:"Omar Sharif, Faten Hamama, Rushdy Abaza",backdrop_path:[B+"/wide/"+a.vod_id+".svg"]},movie_data:{stream_id:Number(a.vod_id),category_id:"11",container_extension:"mp4"}});
   if(c==="get_series_info"){const e={};for(let s=1;s<=3;s++)e[s]=[...Array(s===3?4:12)].map((_,i)=>({id:String(90000+s*100+i),episode_num:i+1,title:i%3===2?`AR - ضيعة ضايعة - S0${s}E${i+1}`:`Episode ${i+1}`,container_extension:"mp4",info:i===4?[]:{duration:"00:42:00",duration_secs:2520,plot:"الحلقة "+(i+1)+": يصل زائر غريب إلى الضيعة فتنقلب حياة أهلها رأسًا على عقب.",movie_image:i%4===3?"":B+"/wide/"+(s*100+i)+".svg"}}));return J(r,{info:{plot:"قصة قرية صغيرة على الساحل السوري، يعيش أهلها مواقف يومية طريفة بعيدًا عن ضجيج المدينة. ".repeat(4),releaseDate:"2008-09-01",rating:"9.1",genre:"Comedy",cast:"نضال سيجري، باسم ياخور",backdrop_path:[B+"/wide/7.svg"]},episodes:e});}
   if(c==="where"){r.writeHead(302,{Location:"http://127.0.0.1:8099/player_api.php"+(u.search||""),"Access-Control-Allow-Origin":"*"});return r.end();}
   return J(r,{user_info:{auth:1}});}
  if(/^(movie|series|live)\//.test(x)&&VOD){if(VOD==="hang"){HUNG.push(r);return;}r.writeHead(Number(VOD),{"Access-Control-Allow-Origin":"*"});return r.end();}
  if(deadAll){r.writeHead(502,{"Access-Control-Allow-Origin":"*"});return r.end();}
  if(/^live\/.*\.m3u8$/.test(x)){if(deadM3u8){r.writeHead(502,{"Access-Control-Allow-Origin":"*"});return r.end();}r.writeHead(302,{Location:B+"/t/live.m3u8","Access-Control-Allow-Origin":"*"});return r.end();}
  if(/^live\/.*\.ts$/.test(x)){r.writeHead(302,{Location:B+"/t/film.mp4","Access-Control-Allow-Origin":"*"});return r.end();}
  if(/^(movie|series)\//.test(x)){if(/\.mkv$/.test(x)){r.writeHead(502);return r.end();}r.writeHead(302,{Location:B+"/t/film.mp4","Access-Control-Allow-Origin":"*"});return r.end();}
 }
 if(p.startsWith("/wide/")){const n=Number(path.basename(p,".svg")),h=n*61%360;r.writeHead(200,{"Content-Type":"image/svg+xml","Access-Control-Allow-Origin":"*"});return r.end(`<svg xmlns="http://www.w3.org/2000/svg" width="960" height="540"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="hsl(${h},55%,42%)"/><stop offset="1" stop-color="hsl(${(h+70)%360},60%,18%)"/></linearGradient></defs><rect width="960" height="540" fill="url(#g)"/><circle cx="700" cy="180" r="90" fill="hsl(${h},70%,68%)"/><path d="M0 540L260 260L430 420L620 230L960 540Z" fill="rgba(0,0,0,.35)"/></svg>`);}
 if(p.startsWith("/poster/")){const n=Number(path.basename(p,".svg")),h=n*47%360;r.writeHead(200,{"Content-Type":"image/svg+xml","Access-Control-Allow-Origin":"*"});return r.end(`<svg xmlns="http://www.w3.org/2000/svg" width="300" height="450"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="hsl(${h},60%,45%)"/><stop offset="1" stop-color="hsl(${(h+60)%360},60%,18%)"/></linearGradient></defs><rect width="300" height="450" fill="url(#g)"/><circle cx="${60+n%180}" cy="150" r="70" fill="hsla(${(h+180)%360},70%,70%,.5)"/></svg>`);}
 if(p.startsWith("/t/")){const f="/tmp/msx/t/"+path.basename(p);if(!fs.existsSync(f)){r.writeHead(404);return r.end();}const z=fs.statSync(f).size,g=/bytes=(\d+)-(\d*)/.exec(q.headers.range||""),H={"Access-Control-Allow-Origin":"*","Accept-Ranges":"bytes","Content-Type":f.endsWith("m3u8")?"application/vnd.apple.mpegurl":f.endsWith(".mp4")?"video/mp4":"video/mp2t"};if(g){const s=+g[1],e=g[2]?+g[2]:z-1;r.writeHead(206,{...H,"Content-Range":`bytes ${s}-${e}/${z}`,"Content-Length":e-s+1});return fs.createReadStream(f,{start:s,end:e}).pipe(r);}r.writeHead(200,{...H,"Content-Length":z});return fs.createReadStream(f).pipe(r);}
 r.writeHead(404,{"Access-Control-Allow-Origin":"*"});r.end("404 "+p);
}).listen(P,()=>console.log("up"));
