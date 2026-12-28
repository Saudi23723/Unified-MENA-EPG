// the pretend provider itself (the relay sends unknown questions on to it): what the playlist has, and new groups
const http=require("http"),fs=require("fs"),url=require("url"); const R="/tmp/m2/xtream/"; let extra=0;
const rd=f=>{try{return JSON.parse(fs.readFileSync(f))}catch(e){return null}};
http.createServer((q,r)=>{const u=url.parse(q.url,true),a=u.query; r.setHeader("Access-Control-Allow-Origin","*"); r.setHeader("Content-Type","application/json");
 if(u.pathname==="/extra"){extra=Number(a.n);return r.end("ok");}
 if(u.pathname!=="/player_api.php"){r.statusCode=404;return r.end("{}");}
 const pl="dream4k",m=rd(R+pl+"/live_streams.json"),mc=rd(R+pl+"/live_categories.json"),h=rd(R+pl+"/hidden_live.json")||{cats:[],streams:[]};
 const nc=[["7001","USA: FUBO [PPV EVENTS]"],["7002","JORDAN SPORT [HD]"],["7003","XXX FOR ADULTS"],["7005","AR: QURAN"]].concat(extra?[["7004","UK| DARTS LIVE"]]:[]);
 const ns=[]; for(let i=0;i<5;i++)ns.push({stream_id:9990000+i,name:`FUBO ${i+1} ⓧ [1080p]`,category_id:"7001",stream_icon:""}); ns.push({stream_id:9990100,name:"###### JORDAN ######",category_id:"7002"}); for(let i=0;i<3;i++)ns.push({stream_id:9990101+i,name:"Jordan Sport "+(i+1)+" [HD]",category_id:"7002",stream_icon:"http://x/y.png"}); ns.push({stream_id:9990200,name:"no",category_id:"7003"}); ["AR: QURAN ABDULBASIT TV","AR: QURAN ALAFASI TV","AR: QURAN ALMOAIQLY TV","AR: QURAN YASER ALDOUSRI TV","AR: QURAN LIVE TV"].forEach((n,i)=>ns.push({stream_id:9990400+i,name:n,category_id:"7005",stream_icon:"http://photo-tmdb.com/stalker_portal/misc/logos/320/7773.jpg"})); if(extra)ns.push({stream_id:9990300,name:"Darts 1",category_id:"7004"});
 if(a.action==="get_live_categories")return r.end(JSON.stringify(mc.concat(h.cats,nc.map(c=>({category_id:c[0],category_name:c[1]})))));
 if(a.action==="get_live_streams")return r.end(JSON.stringify(m.concat(h.streams,ns)));
 r.end('{"user_info":{"auth":1}}');
}).listen(8099,()=>console.log("provider up"));
