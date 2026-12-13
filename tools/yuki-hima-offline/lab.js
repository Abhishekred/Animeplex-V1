"use strict";
const $=id=>document.getElementById(id);
const allowed=new Set(["Meera","Sneha","Nandini"]);
let worker=null, timer=null, busy=false, url=null;
function reset(message) {
  clearTimeout(timer); timer=null; if(worker)worker.terminate(); worker=null; busy=false;
  $("go").disabled=false; $("status").textContent=message; $("audio").pause();
  $("audio").removeAttribute("src"); $("audio").load(); $("audio").hidden=true;
  if(url)URL.revokeObjectURL(url); url=null;
}
function wav(samples) {
  const b=new ArrayBuffer(44+samples.length*2),v=new DataView(b);
  function str(at,s){for(let i=0;i<s.length;i++)v.setUint8(at+i,s.charCodeAt(i));}
  str(0,"RIFF");v.setUint32(4,b.byteLength-8,true);str(8,"WAVEfmt ");v.setUint32(16,16,true);
  v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,24000,true);v.setUint32(28,48000,true);
  v.setUint16(32,2,true);v.setUint16(34,16,true);str(36,"data");v.setUint32(40,samples.length*2,true);
  for(let i=0;i<samples.length;i++)v.setInt16(44+i*2,Math.max(-1,Math.min(1,samples[i]))*32767,true);
  return new Blob([b],{type:"audio/wav"});
}
$("stop").onclick=()=>reset("Cancelled. Model cache retained if supported.");
$("go").onclick=()=>{
  if(busy)return;
  if(!crossOriginIsolated||typeof SharedArrayBuffer==="undefined"){reset("This browser does not support the required isolated WASM runtime.");return;}
  const text=$("text").value.trim(),voice=$("voice").value;
  if(!text||!allowed.has(voice))return;
  $("audio").pause(); busy=true; $("go").disabled=true; $("status").textContent="Starting local inference...";
  try {
    if(!worker) {
      worker=new Worker("worker.js");
      worker.onerror=e=>reset("Worker failed: "+e.message);
      worker.onmessage=e=>{
        const m=e.data;
        if(m.type==="progress"){$("status").textContent=m.text+(m.total?" ("+Math.round(100*m.done/m.total)+"%)":"");}
        else if(m.type==="error"){reset(m.text);}
        else if(m.type==="audio"){
          clearTimeout(timer);timer=null;busy=false;$("go").disabled=false;
          if(url)URL.revokeObjectURL(url);url=URL.createObjectURL(wav(m.samples));
          $("audio").src=url;$("audio").hidden=false;
          $("status").textContent="Generated "+m.info.seconds.toFixed(2)+" s in "+(m.info.ms/1000).toFixed(2)+" s. Tap play.";
        }
      };
    }
    timer=setTimeout(()=>reset("Timed out. Try a shorter reply or another browser."),180000);
    worker.postMessage({type:"speak",text,voice,seed:42});
  } catch(e){reset(String(e));}
};
window.addEventListener("pagehide",()=>reset("Closed"));
