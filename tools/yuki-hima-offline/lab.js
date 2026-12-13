"use strict";
const $=id=>document.getElementById(id);
let worker=null,timer=null,busy=false,installed=false,url=null;
const voices={Aarohi:"Meera",Ira:"Sneha",Kavya:"Nandini",Meera:"Meera",Sneha:"Sneha"};
function controls(){
 $("download").disabled=busy||installed;$("use").disabled=busy||!installed||!window.YukiVoiceChoice;$("go").disabled=busy||!installed;
 $("pack").textContent=installed?"Voice pack installed · 5 voice choices":"Voice pack not downloaded";
}
function reset(message){
 clearTimeout(timer);if(worker)worker.terminate();worker=null;busy=false;
 $("status").textContent=message;$("audio").pause();$("audio").removeAttribute("src");$("audio").load();$("audio").hidden=true;if(url)URL.revokeObjectURL(url);url=null;controls();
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

function start(){
 if(worker)return worker;
 worker=new Worker("worker.js");worker.onerror=e=>reset("Worker failed: "+e.message);
 worker.onmessage=e=>{
 const m=e.data;
 if(m.type==="progress")$("status").textContent=m.text+(m.total?" ("+Math.min(100,Math.round(100*m.done/m.total))+"%)":"");
 else if(m.type==="error"){if(/Download voice pack first/.test(m.text))installed=false;reset(m.text);}
 else if(m.type==="pack-status"){clearTimeout(timer);busy=false;installed=m.installed;controls();$("status").textContent=installed?"Ready. Select voice and generate.":"Tap Download voice pack.";}
 else if(m.type==="audio"){clearTimeout(timer);busy=false;controls();if(url)URL.revokeObjectURL(url);url=URL.createObjectURL(wav(m.samples));$("audio").src=url;$("audio").hidden=false;$("status").textContent="Generated "+m.info.seconds.toFixed(2)+" s. Tap play.";}
 };return worker;
}
function request(msg,timeout){
 if(busy)return;busy=true;controls();
 try{timer=setTimeout(()=>reset("Timed out. Try again."),timeout);start().postMessage(msg);}catch(e){reset(String(e));}
}
$("stop").onclick=()=>{reset("Cancelled.");request({type:"pack-status"},15000);};
$("download").onclick=()=>{if(!installed){$("status").textContent="Downloading…";request({type:"download-pack"},900000);}};
$("go").onclick=()=>{
 const text=$("text").value.trim(),voice=voices[$("voice").value];
 if(!installed||!text||!voice)return;
 $("audio").pause();$("status").textContent="Generating locally…";request({type:"speak",text,voice,seed:42},300000);
};
window.addEventListener("pagehide",()=>reset("Closed"));
request({type:"pack-status"},15000);

if(window.YukiVoiceChoice){
 const current=YukiVoiceChoice.selected();
 if(voices[current])$("voice").value=current;
 $("activevoice").textContent="Yuki chat voice: "+current;
 $("use").onclick=()=>{if(installed){const v=$("voice").value;YukiVoiceChoice.select(v);$("activevoice").textContent="Yuki chat voice: "+v;$("status").textContent="Selected for automatic replies."; }};
 $("phone").onclick=()=>{YukiVoiceChoice.select("Phone TTS");$("activevoice").textContent="Yuki chat voice: Phone TTS";};
}else{$("phone").disabled=true;}
