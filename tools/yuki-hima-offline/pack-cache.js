const DB="yuki-hima-pack-v1";
async function op(mode, fn){
  const db=await new Promise((ok,no)=>{const r=indexedDB.open(DB,1);r.onupgradeneeded=()=>r.result.createObjectStore("packs");r.onsuccess=()=>ok(r.result);r.onerror=()=>no(r.error);});
  try{return await new Promise((ok,no)=>{const t=db.transaction("packs",mode),r=fn(t.objectStore("packs"));t.oncomplete=()=>ok(r.result);t.onerror=t.onabort=()=>no(t.error||r.error||new Error("Storage failed"));});}finally{db.close();}
}
async function hasPack(f){return (await op("readonly",s=>s.getKey(f.sha256)))!==undefined;}
async function readPack(f){
  const b=await op("readonly",s=>s.get(f.sha256));if(!b)return null;
  const bytes=new Uint8Array(b);
  if(bytes.length!==f.size||hex(await crypto.subtle.digest("SHA-256",bytes))!==f.sha256){await op("readwrite",s=>s.delete(f.sha256));return null;}
  return bytes;
}
async function savePack(f,b){await op("readwrite",s=>s.put(b.buffer,f.sha256));}
