"use strict";
const test=require("node:test"),assert=require("node:assert/strict"),fs=require("node:fs"),vm=require("node:vm");
function harness(){
 let w,ready=0,parts=[],chunks=[],errors=[],messages=[];
 class Worker{constructor(){w=this;}postMessage(q){messages.push(q);}terminate(){this.dead=true;}}
 const box={window:{},Worker,Uint8Array,DataView,Float32Array,Math,String,btoa,YukiAudio:{ready:()=>ready++,chunk:(id,c)=>chunks.push(Buffer.from(c,"base64")),partReady:(id,last)=>parts.push({id,last}),error:(...e)=>errors.push(e)}};
 vm.runInNewContext(fs.readFileSync(__dirname+"/auto.js","utf8"),box);
 return {box,messages,parts,chunks,errors,get worker(){return w;},audio(){w.onmessage({data:{type:"audio",samples:new Float32Array([0,.5,-.5])}});}};
}
test("preload overlaps chat; first phrase is delivered before remaining speech",()=>{
 const h=harness();h.box.window.warmLocal();assert.equal(h.messages[0].type,"warm");
 h.box.window.speakLocal({id:"1",text:"नमस्ते! आज तुम्हारा दिन कैसा था? मुझे बताओ कि आज तुमने क्या किया।",voice:"Sneha"});
 assert.equal(h.messages.length,1);
 h.worker.onmessage({data:{type:"ready"}});
 assert.equal(h.messages[1].voice,"Sneha");assert.equal(h.messages[1].type,"speak");
 h.audio();assert.deepEqual(h.parts,[{id:"1",last:false}]);
 assert.equal(h.messages[2].type,"speak");
 const wav=Buffer.concat(h.chunks);assert.equal(wav.toString("ascii",0,4),"RIFF");assert.equal(wav.readUInt32LE(24),24000);
 for(let i=0;i<10&&!h.parts.at(-1).last;i++)h.audio();
 assert.equal(h.parts.at(-1).last,true);assert.equal(h.errors.length,0);
 const w=h.worker;h.box.window.speakLocal({id:"2",text:"हैलो",voice:"Sneha"});assert.equal(h.worker,w);h.audio();assert.deepEqual(h.parts.at(-1),{id:"2",last:true});
});
test("failed prewarm retries actual request and cancellation suppresses stale audio",()=>{
 const h=harness();h.box.window.warmLocal();const old=h.worker;
 h.box.window.speakLocal({id:"3",text:"नमस्ते",voice:"Meera"});
 old.onmessage({data:{type:"error",text:"cold"}});assert.equal(old.dead,true);assert.notEqual(h.worker,old);
 assert.equal(h.messages.at(-1).voice,"Meera");const w=h.worker;
 h.box.window.cancelLocal();assert.equal(w.dead,true);
 w.onmessage({data:{type:"audio",samples:new Float32Array([0])}});
 assert.equal(h.parts.length,0);
});
