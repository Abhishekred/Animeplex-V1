"use strict";
let worker=null, active=null;
function clear(kill) { active=null; if(kill&&worker){worker.terminate();worker=null;} }
window.cancelLocal=()=>clear(true);
function wav(s) {
 const a=new Uint8Array(44+s.length*2),v=new DataView(a.buffer);
 const str=(o,t)=>{for(let i=0;i<t.length;i++)a[o+i]=t.charCodeAt(i);};
 str(0,"RIFF");v.setUint32(4,a.length-8,true);str(8,"WAVEfmt ");v.setUint32(16,16,true);
 v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,24000,true);v.setUint32(28,48000,true);
 v.setUint16(32,2,true);v.setUint16(34,16,true);str(36,"data");v.setUint32(40,s.length*2,true);
 for(let i=0;i<s.length;i++)v.setInt16(44+i*2,Math.max(-1,Math.min(1,s[i]))*32767,true);
 return a;
}
function error(text) {const q=active;if(!q)return;clear(true);YukiAudio.error(q.id,String(text).slice(0,140));}
window.speakLocal=q=>{
 if(active)clear(true);
 active=q;
 try {
  if(!worker) {
   worker=new Worker("worker.js");
   worker.onerror=e=>error(e.message||"Voice worker failed");
   worker.onmessage=e=>{
    const m=e.data,r=active;if(!r)return;
    if(m.type==="error"){error(m.text);return;}
    if(m.type!=="audio")return;
    try {
     const a=wav(m.samples);
     if(a.length>12*1024*1024)throw Error("Voice reply too long");
     for(let i=0;i<a.length;i+=24576){
      const part=a.subarray(i,i+24576);
      YukiAudio.chunk(r.id,btoa(String.fromCharCode(...part)));
     }
     clear(false);YukiAudio.complete(r.id);
    }catch(e){error(e.message);}
   };
  }
  worker.postMessage({type:"speak",text:q.text,voice:q.voice,seed:Math.floor(Math.random()*1e9)});
 }catch(e){error(e.message);}
};
YukiAudio.ready();
