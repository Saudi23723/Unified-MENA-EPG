// the same measure with nothing attached that keeps the page's answers (a debugger decodes every one of them, a TV does not)
const {spawn}=require("child_process"),fs=require("fs"); const pl=process.argv[2]||"dream4k",slow=Number(process.argv[3]||10),at=(process.argv[4]||"0.3,1,2,3,5").split(",").map(Number);
const P=9333,dir=fs.mkdtempSync("/tmp/msx/prof-"); const ch=spawn("/usr/bin/google-chrome",["--headless=new","--no-sandbox","--remote-debugging-port="+P,"--user-data-dir="+dir,"--window-size=1920,1080","--autoplay-policy=no-user-gesture-required","--no-first-run","--no-proxy-server","--host-resolver-rules=MAP * ~NOTFOUND,EXCLUDE 127.0.0.1","about:blank"],{stdio:"ignore"});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
(async()=>{
  let t; for(let i=0;i<60;i++){try{t=(await (await fetch(`http://127.0.0.1:${P}/json`)).json()).find(x=>x.type==="page");if(t)break;}catch(e){}await sleep(200);}
  const ws=new WebSocket(t.webSocketDebuggerUrl); await new Promise(r=>ws.onopen=r); let id=0; const wait={}; ws.onmessage=m=>{const d=JSON.parse(m.data);if(d.id&&wait[d.id]){wait[d.id](d);delete wait[d.id];}}; const c=(method,params={})=>new Promise(r=>{wait[++id]=r;ws.send(JSON.stringify({id,method,params}));});
  const js=async e=>{const r=await c("Runtime.evaluate",{expression:e,awaitPromise:true,returnByValue:true}); if(r.result.exceptionDetails)throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0,300)); return r.result.result.value;};
  await c("Page.enable"); await c("Page.addScriptToEvaluateOnNewDocument",{source:fs.readFileSync("/tmp/msx/node_modules/hls.js/dist/hls.min.js","utf8")}); await c("Page.addScriptToEvaluateOnNewDocument",{source:fs.readFileSync("/tmp/msx/mock.js","utf8")});
  await c("Page.addScriptToEvaluateOnNewDocument",{source:`window.SAUDI_TEST.expose=function(o){window.SX=o}; if(!localStorage.getItem('pl'))localStorage.setItem('pl','${pl}'); window.LT=[]; new PerformanceObserver(function(l){l.getEntries().forEach(function(e){LT.push([Math.round(e.startTime),Math.round(e.duration)])})}).observe({entryTypes:['longtask']});`});
  const go=async()=>{await c("Page.navigate",{url:"http://127.0.0.1:8098/"});for(let i=0;i<400;i++){try{if(await js("!!(window.SX&&SX.WL&&SX.WL.on)"))return;}catch(e){}await sleep(25);}throw new Error("no welcome");};
  await go(); await sleep(6000); await c("Emulation.setCPUThrottlingRate",{rate:slow});
  for(const s of at){ await c("Page.navigate",{url:"about:blank"}); await sleep(300); await go();
    const r=await js(`new Promise(function(ok){var t0=performance.now(),want=t0+${s*1000};(function wait(){var n=performance.now();if(n<want){setTimeout(wait,Math.min(20,want-n));return}
      var late=n-want,p=performance.now();var e=new Event('keydown',{bubbles:true,cancelable:true});e.keyCode=13;document.dispatchEvent(e);var u=new Event('keyup',{bubbles:true});u.keyCode=13;document.dispatchEvent(u);
      requestAnimationFrame(function(){requestAnimationFrame(function(){var seen=performance.now()-p,last=performance.now(),worst=0,end=last+5000;(function beat(){var m=performance.now();worst=Math.max(worst,m-last);last=m;if(m<end)setTimeout(beat,8);else ok([Math.round(late),Math.round(seen),Math.round(worst)])})();})})})()})`);
    console.log(`OK at ${s} s: page busy ${r[0]} ms, screen changed after ${r[1]} ms, longest stop in the next 5 s ${r[2]} ms; tasks ${(await js("LT.map(function(x){return x[0]+':'+x[1]}).join(' ')")).slice(0,200)}; own meter: ${await js("SX.Stall?SX.Stall.text():''")}`); }
  ws.close(); ch.kill(); setTimeout(()=>process.exit(0),300);
})().catch(e=>{console.log("ERR",e.message);ch.kill();process.exit(1)});
