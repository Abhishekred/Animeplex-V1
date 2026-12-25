const engine=new URL(location.href).searchParams.get("engine");
const model=new URL("./model/",location.href).href;
const bridge=globalThis.YukiVoice;
let synth;
function wav(parts,rate=24000){
  const total=parts.reduce((n,p)=>n+p.length,0);
  if(!total||total>rate*45||rate!==24000)throw Error("Invalid audio length");
  let peak=0;
  for(const p of parts)for(const v of p){if(!Number.isFinite(v))throw Error("Invalid audio");peak=Math.max(peak,Math.abs(v));}
  if(peak<1e-6)throw Error("Silent audio");
  const b=new Uint8Array(44+total*2),d=new DataView(b.buffer);
  for(const [at,s] of [[0,"RIFF"],[8,"WAVEfmt "],[36,"data"]])b.set(new TextEncoder().encode(s),at);
  d.setUint32(4,b.length-8,true);d.setUint32(16,16,true);d.setUint16(20,1,true);d.setUint16(22,1,true);
  d.setUint32(24,rate,true);d.setUint32(28,rate*2,true);d.setUint16(32,2,true);d.setUint16(34,16,true);d.setUint32(40,total*2,true);
  let at=44;const gain=Math.min(1,.98/peak);
  for(const part of parts)for(const v of part){d.setInt16(at,Math.round(Math.max(-1,Math.min(1,v*gain))*32767),true);at+=2}
  return b;
}
function mithi(){
  const w=new Worker(new URL("./mithi/worker.mjs",import.meta.url),{type:"module"});
  let wait,request;
  w.onerror=e=>{const err=Error(e.message||"Mithi worker error");wait?.reject(err);request?.reject(err)};
  w.onmessage=({data:m})=>{
    if(m.type==="ready")wait.resolve();
    if(m.type==="error"){const er=Error(m.message);if(request)request.reject(er);else wait.reject(er)}
    if(m.type==="chunk"&&request?.id===m.id)request.parts.push(m.audio);
    if(m.type==="done"&&request?.id===m.id){const r=request;request=null;r.resolve(r.parts)}
  };
  return new Promise((resolve,reject)=>{wait={reject,resolve:()=>resolve((text,mood,voice)=>new Promise((res,rej)=>{
    const id=Date.now();request={id,parts:[],resolve:res,reject:rej};
    // Prosody presets, not trained emotion labels.
    const speed=["sad","sleep","caring"].includes(mood)?.90:["happy","excited"].includes(mood)?1.06:1;
    w.postMessage({type:"synth",id,text,lang:"hi",voice:["vaidehi","charvi","ahana","jahnavi","malini"].includes(String(voice).toLowerCase())?String(voice).toLowerCase():"vaidehi",opts:{speed,pitch_shift:0}})
  }))};w.postMessage({type:"init",base:model,threads:2})});
}
async function init(){
  if(engine==="phonon"){
    const {PhononTTS}=await import("./vendor/phonon/index.js");
    const tts=await PhononTTS.load({lang:"hi",model:{weights:{q8:model+"model.q8.gguf"},tokenizer:model+"tokenizer.json",config:model+"config.json",voices:{Neha:new URL("./vendor/phonon-voices/neha.safetensors",location.href).href,Shreya:new URL("./vendor/phonon-voices/shreya.safetensors",location.href).href},defaultVoice:"Neha"},quant:"q8",cache:false,threads:2,device:"cpu"});
    if(tts.sampleRate!==24000)throw Error("Unexpected sample rate");
    return async(text,mood,voice)=>[await tts.synth(text,{voice:voice==="Shreya"?"Shreya":"Neha"})];
  }
  if(engine==="mithi")return await mithi();
  if(engine==="laghu"){
    const {Laghu}=await import("./laghu.mjs");
    const tts=await Laghu.load(model+"model_int8full/");
    return async text=>await tts.synth(text);
  }
  throw Error("Unknown voice");
}
window.yukiSpeak=async(id,text,mood,voice)=>{
  try{
    const pcm=await synth(text,mood,voice),b=wav(pcm);
    for(let i=0;i<b.length;i+=30000)bridge.part(id,btoa(String.fromCharCode(...b.subarray(i,i+30000))));
    bridge.finished(id);
  }catch(e){console.error(e);bridge.error(id)}
};
try{synth=await init();bridge.ready()}catch(e){console.error(e);bridge.error("init")}
