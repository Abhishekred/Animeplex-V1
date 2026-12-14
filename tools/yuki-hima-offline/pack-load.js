async function downloadPack(file){
 const m=await getManifest(),f=m.files[file];if(!f||f.sha256!==PINNED[file])throw new Error("Unexpected pack");
 if(await readPack(f))return;
 const {saved,total}=await savedBytes(f,m);
 let got=saved;post({type:"progress",text:"Downloading voice pack",done:got,total});
 const streams=await fetchStreams(f.streams,m,n=>{got+=n;post({type:"progress",text:"Downloading voice pack",done:got,total});});
 post({type:"progress",text:"Unpacking and verifying voice pack"});
 const bytes=new Uint8Array(f.size);rebuild(f,streams,bytes);
 if(hex(await crypto.subtle.digest("SHA-256",bytes))!==f.sha256){await deleteCheckpoints(f,m);throw new Error("Checksum mismatch; retry voice pack");}
 post({type:"progress",text:"Saving voice pack on phone"});
 await savePack(f,bytes);
 await deleteCheckpoints(f,m);
}
async function ensure(file){
 if(loaded.has(file))return;
 if(file!=="hi-voices.bin")throw new Error("Select a Hindi built-in voice");
 const m=await getManifest(),f=m.files[file];if(!f||f.sha256!==PINNED[file])throw new Error("Unexpected pack");
 let bytes=await readPack(f);if(!bytes)throw new Error("Download voice pack first");
 const M=await engine();post({type:"progress",text:"Loading installed voice pack"});
 const ptr=M._malloc(bytes.length);if(!ptr)throw new Error("Not enough memory");
 M.HEAPU8.set(bytes,ptr);bytes=null;
 M.ccall("hima_register",null,["string","number","number"],["/models/"+file,ptr,f.size]);
 if(M.ccall("hima_load","number",["string"],[file])!==0)throw new Error("Model load failed");
 loaded.add(file);
}
