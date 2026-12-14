// Durable 1 MiB checkpoints. Keys include the pinned model revision.
const BLOCK=1024*1024;
const pieceKey=(p,i)=>"piece:"+HF_REV+":"+p.file+":"+i;
function blockSize(p,i){return Math.min(BLOCK,p.gz-i*BLOCK);}
async function savedBlocks(p){
 const result=[];
 for(let i=0;i<Math.ceil(p.gz/BLOCK);i++){
  const b=await op("readonly",s=>s.get(pieceKey(p,i)));
  if(!b||b.byteLength!==blockSize(p,i))break;
  result.push(new Uint8Array(b));
 }
 return result;
}
async function clearPiece(p){
 await op("readwrite",s=>{
  let r;for(let i=0;i<Math.ceil(p.gz/BLOCK);i++)r=s.delete(pieceKey(p,i));
  return r;
 });
}
async function resumePiece(p,onBytes){
 const blocks=await savedBlocks(p);
 let offset=blocks.reduce((n,b)=>n+b.length,0);
 const out=new Uint8Array(p.gz);let at=0;
 for(const b of blocks){out.set(b,at);at+=b.length;}
 if(offset===p.gz)return out;
 let response;
 if(offset){
  try{response=await fetch(MODELS+p.file,{headers:{Range:"bytes="+offset+"-"},cache:"no-store"});}catch(e){}
 }
 if(!response||!(response.status===200||response.status===206)){
  response=await fetch(MODELS+p.file,{cache:"no-store"});
 }
 if(!response.ok||!response.body)throw Error("Download failed: "+p.file);
 const range=response.headers.get("Content-Range");
 if(response.status===206&&(!offset||(range&&!range.startsWith("bytes "+offset+"-"))))throw Error("Unexpected download range");
 let skip=response.status===200?offset:0;
 const reader=response.body.getReader();
 try {
  while(true){
   const {done,value}=await reader.read();if(done)break;
   let i=0;
   if(skip){const n=Math.min(skip,value.length);skip-=n;i+=n;}
   while(i<value.length){
    if(at>=out.length)throw Error("Oversized model piece");
    const block=Math.floor(at/BLOCK),end=Math.min((block+1)*BLOCK,out.length);
    const n=Math.min(end-at,value.length-i);
    out.set(value.subarray(i,i+n),at);at+=n;i+=n;
    if(at===end){
     const bytes=out.slice(block*BLOCK,end);
     await op("readwrite",s=>s.put(bytes.buffer,pieceKey(p,block)));
     onBytes(bytes.length);
    }
   }
  }
 } finally {try{await reader.cancel();}catch(e){}}
 if(skip||at!==out.length)throw Error("Download paused; tap Resume voice pack");
 return out;
}
async function savedBytes(f,m){
 let saved=0,total=0;
 for(const name of f.streams)for(const p of m.streams[name].pieces){
  total+=p.gz;const blocks=await savedBlocks(p);saved+=blocks.reduce((n,b)=>n+b.length,0);
 }
 return {saved,total};
}
async function deleteCheckpoints(f,m){
 for(const name of f.streams)for(const p of m.streams[name].pieces)await clearPiece(p);
}
async function fetchStreams(names,m,onBytes){
 const out={};
 // Sequential pieces cap memory/network pressure and commit each block before advancing.
 for(const name of names){
  const s=m.streams[name],buf=new Uint8Array(s.size);let at=0;
  for(const p of s.pieces){
   const compressed=await resumePiece(p,onBytes);
   const reader=new Blob([compressed]).stream().pipeThrough(new DecompressionStream("gzip")).getReader();
   const start=at;
   try{
    while(true){
     const {done,value}=await reader.read();if(done)break;
     if(at+value.length>start+p.size)throw Error("Damaged piece");
     buf.set(value,at);at+=value.length;
    }
    if(at-start!==p.size)throw Error("Damaged piece");
   }catch(e){await clearPiece(p);throw Error("Damaged piece "+p.file+"; resume to retry");}
   finally{try{await reader.cancel();}catch(e){}}
  }
  if(at!==s.size)throw Error("Damaged stream");out[name]=buf;
 }
 return out;
}
