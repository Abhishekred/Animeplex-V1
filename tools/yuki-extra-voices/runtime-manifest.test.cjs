const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const root=path.resolve(__dirname,'../..');
const data=fs.readFileSync(path.join(root,'android/app/src/main/assets/yuki_runtime_manifest.json'));
const m=JSON.parse(data);
test('runtime manifest is the exact verified private release manifest',()=>{
 assert.equal(crypto.createHash('sha256').update(data).digest('hex'),'824129c368b0da33b8dcb52eebcd5b2232b1e1719c28484c3319dd3f606b982f');
 assert.deepEqual(Object.keys(m).sort(),['hima','laghu','mithi','onnx-common','phonon']);
 for (const [id,p] of Object.entries(m)){
  assert.equal(p.name,id+'-runtime-v1.zip');assert.ok(p.bytes>0&&p.bytes<20_000_000);
  assert.match(p.sha256,/^[a-f0-9]{64}$/);
  for(const [name,e] of Object.entries(p.files)){
   assert(!name.split('/').some(s=>!s||s==='..'||s==='.'));assert(!name.includes('\\'));
   assert.match(e.sha256,/^[a-f0-9]{64}$/);assert.ok(e.bytes>0&&e.bytes<100_000_000);
   assert(!/\.(gguf|onnx|npz|npy|so|dex|apk)$/i.test(name));
  }
 }
});
test('each engine has required local runtime files and shared ONNX files are separate',()=>{
 const requires={hima:['hima.js','hima.wasm','worker.js'],laghu:['laghu_frontend.zip','vendor/fflate.mjs'],mithi:['mithi/worker.mjs','mithi/engine.mjs','mithi/mithi_py.zip','mithi/vendor/espeak/espeak-ng.js'],phonon:['vendor/phonon/index.js','vendor/phonon/worker.js','vendor/phonon-voices/neha.safetensors','vendor/phonon-voices/shreya.safetensors'],'onnx-common':['mithi/vendor/ort/ort.wasm.min.mjs','mithi/vendor/ort/ort-wasm-simd-threaded.wasm','mithi/vendor/pyodide/pyodide.mjs']};
 const seen=new Set();for(const [id,p] of Object.entries(m)){for(const f of requires[id])assert.ok(f in p.files,f);for(const f of Object.keys(p.files)){assert.ok(!seen.has(f),'duplicate file '+f);seen.add(f)}}
});
