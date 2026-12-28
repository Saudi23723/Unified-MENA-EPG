// a stand-in for the picture server, with the delay and the speed of a home line
const https=require("https"),fs=require("fs"); const D="/tmp/msx/img/"; let n={},t0=Date.now(),bytes=0,off=0;
https.createServer({key:fs.readFileSync(D+"k.pem"),cert:fs.readFileSync(D+"c.pem")},(q,r)=>{
 if(q.url.startsWith("/log")){r.setHeader("Access-Control-Allow-Origin","*");r.end(JSON.stringify({n,bytes}));if(q.url.includes("clear")){n={};bytes=0;}return;}
 if(q.url.startsWith("/nosmall")){off=q.url.endsWith("1");return r.end("ok");}
 const m=/^\/t\/p\/([^\/]+)\//.exec(q.url); if(!m){r.writeHead(404);return r.end();} n[m[1]]=(n[m[1]]||0)+1;
 if(off&&m[1]==="w220_and_h330_face"){setTimeout(()=>{r.writeHead(400);r.end();},80);return;}
 const f=D+m[1]+".jpg"; if(!fs.existsSync(f)){r.writeHead(404);return r.end();} const b=fs.readFileSync(f); bytes+=b.length;
 setTimeout(()=>{r.writeHead(200,{"Content-Type":"image/jpeg","Cache-Control":"public, max-age=31536000"});r.end(b);},90+b.length/3000);
}).listen(8097);
