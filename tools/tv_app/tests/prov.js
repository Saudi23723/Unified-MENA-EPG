// the pretend provider itself (the relay sends unknown questions on to it): what the playlist has, and new groups
const http=require("http"),fs=require("fs"),url=require("url"); const R="/tmp/m2/xtream/"; let extra=0,LV=null,KEEP=0,TS="ok",NOG=0; let ui={auth:1},down="",VOD="404",ask=[];
const rd=f=>{try{return JSON.parse(fs.readFileSync(f))}catch(e){return null}};
http.createServer((q,r)=>{const u=url.parse(q.url,true),a=u.query; r.setHeader("Access-Control-Allow-Origin","*"); r.setHeader("Content-Type","application/json");
 if(u.pathname==="/way"){LV={ts:a.ts||"404",hls:a.hls||"404",d:Number(a.d)||0};return r.end("ok");}
 if(/^\/live\//.test(u.pathname)&&LV){const m=/\.ts$/.test(u.pathname)?LV.ts:LV.hls;ask.push([Date.now(),u.pathname,m,""]);if(m==="hang")return;const go=()=>{if(m==="ok"){r.writeHead(302,{Location:"http://127.0.0.1:8098/t/"+(/\.ts$/.test(u.pathname)?"film.mp4":"live.m3u8"),"Access-Control-Allow-Origin":"*"});return r.end();}r.statusCode=Number(m);r.end();};return LV.d?void setTimeout(go,LV.d):go();}
 if(u.pathname==="/keep"){KEEP=Number(a.d)||0;TS=a.ts||"ok";NOG=Number(a.nog)||0;return r.end("ok");}
 if(/^\/timeshift\//.test(u.pathname)){ask.push([Date.now(),u.pathname,"",""]);if(TS==="404"||TS==="ts"&&/m3u8$/.test(u.pathname)){r.statusCode=404;return r.end();}r.writeHead(302,{Location:"http://127.0.0.1:8098/t/"+(/m3u8$/.test(u.pathname)?"live.m3u8":"film.mp4"),"Access-Control-Allow-Origin":"*"});return r.end();}
 if(u.pathname==="/acct"){ui=JSON.parse(a.ui||"{\"auth\":1}");down=a.down||"";VOD=a.vod||"404";ask=[];return r.end("ok");}
 if(u.pathname==="/asked"){const z=ask;ask=[];return r.end(JSON.stringify(z));}
 ask.push([Date.now(),u.pathname,a.action||"",q.headers.range||""]);
 if(down){r.statusCode=Number(down);return r.end();}
 if(/^\/(series|movie|live)\//.test(u.pathname)){if(VOD==="ok"){r.writeHead(302,{Location:"http://127.0.0.1:8098/t/film.mp4","Access-Control-Allow-Origin":"*"});return r.end();}r.statusCode=Number(VOD);return r.end();}
 if(u.pathname==="/extra"){extra=Number(a.n);return r.end("ok");}
 if(u.pathname!=="/player_api.php"){r.statusCode=404;return r.end("{}");}
 const pl="dream4k",m=rd(R+pl+"/live_streams.json"),mc=rd(R+pl+"/live_categories.json"),h=rd(R+pl+"/hidden_live.json")||{cats:[],streams:[]};
 const nc=[["7001","USA: FUBO [PPV EVENTS]"],["7002","JORDAN SPORT [HD]"],["7003","XXX FOR ADULTS"],["7005","AR: QURAN"]].concat(extra?[["7004","UK| DARTS LIVE"]]:[]);
 const ns=[]; for(let i=0;i<5;i++)ns.push({stream_id:9990000+i,name:`FUBO ${i+1} ⓧ [1080p]`,category_id:"7001",stream_icon:""}); ns.push({stream_id:9990100,name:"###### JORDAN ######",category_id:"7002"}); for(let i=0;i<3;i++)ns.push({stream_id:9990101+i,name:"Jordan Sport "+(i+1)+" [HD]",category_id:"7002",stream_icon:"http://x/y.png"}); ns.push({stream_id:9990200,name:"no",category_id:"7003"}); ["AR: QURAN ABDULBASIT TV","AR: QURAN ALAFASI TV","AR: QURAN ALMOAIQLY TV","AR: QURAN YASER ALDOUSRI TV","AR: QURAN LIVE TV"].forEach((n,i)=>ns.push({stream_id:9990400+i,name:n,category_id:"7005",stream_icon:"http://photo-tmdb.com/stalker_portal/misc/logos/320/7773.jpg"})); if(extra)ns.push({stream_id:9990300,name:"Darts 1",category_id:"7004"});
 if(a.action==="get_live_categories")return r.end(JSON.stringify(mc.concat(h.cats,nc.map(c=>({category_id:c[0],category_name:c[1]})))));
 if(a.action==="get_live_streams")return r.end(JSON.stringify(m.concat(h.streams,ns).map((x,i)=>KEEP&&i%2===0?Object.assign({},x,{tv_archive:1,tv_archive_duration:String(KEEP)}):x)));
 if(a.action==="get_simple_data_table"){ask.push([Date.now(),"/table",String(a.stream_id),""]);const h=Math.floor(Date.now()/3600000)*3600,l=[];if(NOG)return r.end("{\"epg_listings\":[]}");for(let i=-60;i<5;i++)l.push({title:Buffer.from("Old show "+i).toString("base64"),description:Buffer.from("What it was").toString("base64"),start_timestamp:String(h+i*3600),stop_timestamp:String(h+i*3600+3600)});return r.end(JSON.stringify({epg_listings:l}));}
 r.end(JSON.stringify({user_info:ui,server_info:{timezone:"Asia/Amman",timestamp_now:Math.floor(Date.now()/1000),time_now:new Date(Date.now()+3*3600000).toISOString().slice(0,19).replace("T"," ")}}));
}).listen(8099,()=>console.log("provider up"));
