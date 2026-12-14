"use strict";
const test=require("node:test"),assert=require("node:assert/strict"),fs=require("node:fs"),vm=require("node:vm");
const script=fs.readFileSync(__dirname+"/pack-resume.js","utf8");
function harness(store,fetcher){
 const box={HF_REV:"fixed",MODELS:"https://example.invalid/",op:async(mode,fn)=>fn({get:k=>store.get(k),put:(v,k)=>store.set(k,v),delete:k=>store.delete(k)}),fetch:fetcher,Uint8Array,Math,Error,Blob,DecompressionStream};
 vm.createContext(box);vm.runInContext(script,box);return box;
}
test("interrupt after one block and request only remaining bytes",async()=>{
 const b=1024*1024,p={file:"piece.gz",gz:b*2+8},store=new Map();
 let h=harness(store,async()=>new Response(new ReadableStream({start(c){c.enqueue(new Uint8Array(b).fill(4));c.close();}})));
 await assert.rejects(h.resumePiece(p,()=>{}),/paused/);assert.equal(store.size,1);
 h=harness(store,async(url,opt)=>{assert.equal(opt.headers.Range,"bytes="+b+"-");return new Response(new Uint8Array(b+8).fill(5),{status:206,headers:{"Content-Range":"bytes "+b+"-"+(p.gz-1)+"/"+p.gz}});});
 let got=0;const result=await h.resumePiece(p,n=>got+=n);assert.equal(result.length,p.gz);assert.equal(result[0],4);assert.equal(result[b],5);assert.equal(got,b+8);
});
test("range ignored: skip saved prefix and preserve checkpoints",async()=>{
 const b=1024*1024,p={file:"piece.gz",gz:b+4},store=new Map();
 store.set("piece:fixed:piece.gz:0",new Uint8Array(b).fill(7).buffer);
 const payload=new Uint8Array(b+4).fill(9);
 const h=harness(store,async()=>new Response(payload));
 const result=await h.resumePiece(p,()=>{});assert.equal(result[0],7);assert.equal(result[b],9);assert.equal(store.size,2);
});
