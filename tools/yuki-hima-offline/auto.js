"use strict";
let worker=null, active=null, warming=false;
function clear(kill) {
 active=null;
 if(kill&&worker){worker.terminate();worker=null;warming=false;}
}
window.cancelLocal=()=>{if(active)clear(true);};
function splitText(value) {
 const text=String(value).trim();
 if(!text)return [];
 const words=text.replace(/([।!?])(?=\S)/gu,"$1 ").match(/\S+\s*/gu)||[];
 const parts=[];let current="";
 for(const word of words){
  const limit=parts.length===0?64:120;
  if(current.trim()&&(current.length+word.trim().length>limit)){
   parts.push(current.trim());current="";
  }
  current+=word;
  if(/[।.!?…]["'”’)]?\s*$/u.test(current)&&current.trim().length>=16){
   parts.push(current.trim());current="";
  }
 }
 if(current.trim())parts.push(current.trim());
 return parts;
}
function wav(s) {
 const a=new Uint8Array(44+s.length*2),v=new DataView(a.buffer);
 const str=(o,t)=>{for(let i=0;i<t.length;i++)a[o+i]=t.charCodeAt(i);};
 str(0,"RIFF");v.setUint32(4,a.length-8,true);str(8,"WAVEfmt ");v.setUint32(16,16,true);
 v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,24000,true);v.setUint32(28,48000,true);
 v.setUint16(32,2,true);v.setUint16(34,16,true);str(36,"data");v.setUint32(40,s.length*2,true);
 for(let i=0;i<s.length;i++)v.setInt16(44+i*2,Math.max(-1,Math.min(1,s[i]))*32767,true);
 return a;
}
function error(text) {
 const q=active;clear(true);
 if(q)YukiAudio.error(q.id,String(text).slice(0,140));
}
function next(){
 const q=active;if(!q||warming)return;
 try {ensureWorker().postMessage({type:"speak",text:q.parts[q.index],voice:q.voice,seed:Math.floor(Math.random()*1e9)});}
 catch(e){error(e.message);}
}
function warmEnded(ok){
 warming=false;
 if(!ok&&worker){worker.terminate();worker=null;}
 if(active)next();
}
function ensureWorker(){
 if(worker)return worker;
 const w=new Worker("worker.js");worker=w;
 w.onerror=e=>{
  if(worker!==w)return;
  if(warming){warmEnded(false);return;}
  error(e.message||"Voice worker failed");
 };
 w.onmessage=e=>{
  if(worker!==w)return;
  const m=e.data;
  if(warming){
   if(m.type==="ready")warmEnded(true);
   else if(m.type==="error")warmEnded(false);
   return;
  }
  const q=active;if(!q)return;
  if(m.type==="error"){error(m.text);return;}
  if(m.type!=="audio")return;
  try {
   const a=wav(m.samples);
   q.bytes+=a.length;
   if(q.bytes>12*1024*1024)throw Error("Voice reply too long");
   for(let i=0;i<a.length;i+=24576){
    YukiAudio.chunk(q.id,btoa(String.fromCharCode(...a.subarray(i,i+24576))));
   }
   const last=q.index+1===q.parts.length;
   YukiAudio.partReady(q.id,last);
   if(last){active=null;return;}
   q.index++;next();
  }catch(e){error(e.message);}
 };
 return w;
}
window.warmLocal=()=>{
 if(worker||active||warming)return;
 try {warming=true;ensureWorker().postMessage({type:"warm",file:"hi-voices.bin"});}
 catch(e){warmEnded(false);}
};
window.speakLocal=q=>{
 if(active)clear(true);
 const parts=splitText(q.text);
 if(!parts.length){YukiAudio.error(q.id,"Empty speech");return;}
 active={...q,parts,index:0,bytes:0};
 if(!warming)next();
};
YukiAudio.ready();

// One-time, local migration from the existing IndexedDB pack into a native mmap file.
let exportWorker=null;
window.exportNativePack=()=>{
 if(exportWorker)return;
 const w=new Worker("worker.js");exportWorker=w;
 const stop=()=>{w.terminate();if(exportWorker===w)exportWorker=null;};
 const fail=message=>{try{YukiAudio.packError(String(message));}finally{stop();}};
 w.onerror=e=>fail(e.message||"Native pack export failed");
 w.onmessage=e=>{
  const m=e.data;
  if(m.type==="error"){fail(m.text);return;}
  if(m.type!=="native-pack")return;
  try{
   const a=m.bytes;if(!YukiAudio.packBegin(a.length))throw Error("Cannot reserve native voice storage");
   for(let i=0;i<a.length;i+=196608){
    let b="";
    for(let j=i;j<Math.min(i+196608,a.length);j+=24576)b+=btoa(String.fromCharCode(...a.subarray(j,Math.min(j+24576,a.length))));
    if(!YukiAudio.packChunk(b))throw Error("Native voice storage write failed");
   }
   if(!YukiAudio.packFinish())throw Error("Native pack checksum or storage failed");
   stop();
  }catch(err){fail(err.message);}
 };
 w.postMessage({type:"export-pack"});
};
