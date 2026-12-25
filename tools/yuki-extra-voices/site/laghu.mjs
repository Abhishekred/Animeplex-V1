import * as ort from "./mithi/vendor/ort/ort.wasm.min.mjs";
import {unzipSync} from "./vendor/fflate.mjs";
import {loadPyodide} from "./mithi/vendor/pyodide/pyodide.mjs";
const url=p=>new URL(p,import.meta.url).href;
async function bytes(p){const r=await fetch(p);if(!r.ok)throw Error("Missing model file");return new Uint8Array(await r.arrayBuffer())}
function half(x){const sign=x&0x8000?-1:1,e=(x>>10)&31,m=x&1023;return sign*(e===0?m*2**-24:e===31?(m?NaN:Infinity):(1+m/1024)*2**(e-15))}
function npy(b){
  const d=new DataView(b.buffer,b.byteOffset,b.byteLength);
  if(b[0]!==147||new TextDecoder().decode(b.subarray(1,6))!=="NUMPY")throw Error("Invalid NPY");
  const start=b[6]===1?10:12, len=b[6]===1?d.getUint16(8,true):d.getUint32(8,true),end=start+len;
  const h=new TextDecoder().decode(b.subarray(start,end)),dtype=h.match(/'descr':\s*'([^']+)'/)?.[1],shape=h.match(/'shape':\s*\(([^)]*)\)/)?.[1].split(",").filter(x=>x.trim()).map(Number);
  if(!shape||!dtype||!h.includes("False"))throw Error("Unsupported NPY");
  const n=shape.reduce((a,c)=>a*c,1),a=new Float32Array(n);
  for(let i=0;i<n;i++)a[i]=dtype==="<f4"?d.getFloat32(end+4*i,true):dtype==="<f2"?half(d.getUint16(end+2*i,true)):dtype==="|i1"?d.getInt8(end+i):(()=>{throw Error("Unsupported dtype "+dtype)})();
  return {a,shape};
}
const T=(a,shape)=>new ort.Tensor("float32",a,shape);
const zero=shape=>T(new Float32Array(shape.reduce((a,b)=>a*b,1)),shape);
const pos=n=>new ort.Tensor("int64",BigInt64Array.of(BigInt(n)),[1]);
const concat=parts=>{const all=new Float32Array(parts.reduce((a,p)=>a+p.length,0));let n=0;for(const p of parts){all.set(p,n);n+=p.length}return all};
const normal=()=>Math.sqrt(-2*Math.log(Math.max(Number.MIN_VALUE,Math.random())))*Math.cos(2*Math.PI*Math.random());
export class Laghu {
  static async load(base){
    ort.env.wasm.numThreads=1;
    ort.env.wasm.wasmPaths={mjs:url("./mithi/vendor/ort/ort-wasm-simd-threaded.mjs"),wasm:url("./mithi/vendor/ort/ort-wasm-simd-threaded.wasm")};
    const a=new Laghu, options={executionProviders:["wasm"],graphOptimizationLevel:"all"};
    const session=async f=>ort.InferenceSession.create(await bytes(base+f),options);
    [a.lm,a.head,a.dec,a.meta,a.tables,a.voice,a.py]=await Promise.all([session("lm_step.onnx"),session("head.onnx"),session("decoder.onnx"),fetch(base+"meta.json").then(r=>r.json()),bytes(base+"tables.npz").then(unzipSync),bytes(base+"voices/female.npy").then(npy),loadPyodide({indexURL:url("./mithi/vendor/pyodide/")})]);
    for(const key of Object.keys(a.tables))a.tables[key.replace(/\.npy$/,"")]=npy(a.tables[key]).a;
    a.py.FS.writeFile("/tokenizer.model",await bytes(base+"tokenizer.model"));
    a.py.unpackArchive(await bytes(url("./laghu_frontend.zip")),"zip",{extractDir:"/laghu"});
    a.py.runPython("import sys\nsys.path.insert(0,'/laghu')\nfrom laghu_frontend import prompts");
    a.tokenize=a.py.globals.get("prompts");
    a.empty=Array.from({length:2*a.meta.lm_layers},()=>zero([1,0,a.meta.lm_kv_heads,a.meta.lm_head_dim]));
    a.null=(await a.prefill(T(a.tables.bos_before_voice,[1,1,a.meta.dim]),a.empty))[1];
    a.prompt=(await a.prefill(T(a.voice.a,a.voice.shape),a.empty))[1];
    return a;
  }
  async prefill(x,past){
    const f={x,pos0:pos(0)};
    for(let i=0;i<this.meta.lm_layers;i++){f["past_k_"+i]=past[2*i];f["past_v_"+i]=past[2*i+1]}
    const out=await this.lm.run(f);return [out.z,this.lm.outputNames.slice(1).map(n=>out[n])];
  }
  textEmb(tokens){
    const t=this.tables,out=new Float32Array(tokens.length*224);
    for(let i=0;i<tokens.length;i++){
      const id=tokens[i];if(id<0||id>=t.text_a_scale.length)throw Error("Unknown token");
      for(let j=0;j<64;j++){const v=t.text_a_i8[id*64+j]*t.text_a_scale[id];for(let k=0;k<224;k++)out[i*224+k]+=v*t.text_b[j*224+k]}
    }return T(out,[1,tokens.length,224]);
  }
  embed(latent){
    const a=latent||this.tables.bos_emb,out=new Float32Array(224),w=this.tables.input_linear;
    for(let j=0;j<224;j++)for(let k=0;k<32;k++)out[j]+=a[k]*w[j*32+k];return T(out,[1,1,224]);
  }
  async synth(text){
    const prompts=JSON.parse(this.tokenize(text));
    const all=[];for(const [tokens,tail] of prompts)all.push(...await this.short(tokens,tail));
    return all;
  }
  async short(tokens,tail){
    const m=this.meta,frames=[],out=[];
    let past=(await this.prefill(this.textEmb(tokens),this.prompt))[1],nil=this.null,latent=null,eos=-1;
    const max=Math.min(220,Math.ceil((tokens.length/m.tokens_per_second_estimate+m.gen_seconds_padding)*m.frame_rate));
    let st=m.decoder_state.map(l=>zero(l.shape.map(n=>n??0))),position=0,first=true;
    const kv=m.decoder_state.map((l,i)=>["k","v"].includes(l.key)?i:-1).filter(i=>i>=0);
    const ctx=Math.min(...m.decoder_state.map(l=>l.context).filter(Boolean));
    const decode=async()=>{
      if(!frames.length)return;
      const n=frames.length,f={latent:T(concat(frames.splice(0)),[1,n,32]),pos0:pos(position)};
      st.forEach((s,i)=>f["s"+i]=s);const r=await this.dec.run(f);
      st=this.dec.outputNames.slice(1).map(name=>r[name]);const p=st[kv[0]].dims[1];
      if(p>ctx){const cut=p-ctx;for(const i of kv){const s=st[i],stride=s.dims.slice(2).reduce((a,b)=>a*b,1);st[i]=T(s.data.slice(cut*stride),[1,ctx,...s.dims.slice(2)])}position+=cut}
      const pcm=r.audio.data;if(first){for(let j=0;j<Math.min(120,pcm.length);j++)pcm[j]*=j/119;first=false}out.push(pcm);
    };
    for(let i=0;i<max;i++){
      const x=this.embed(latent);let z,zn;[z,past]=await this.prefill(x,past);[zn,nil]=await this.prefill(x,nil);
      const guided=new Float32Array(64);for(let j=0;j<64;j++)guided[j]=zn.data[j]+2*(z.data[j]-zn.data[j]);
      const r=await this.head.run({z:T(guided,[1,64]),noise:T(Float32Array.from({length:32},()=>normal()*Math.sqrt(m.temp)),[1,32])});
      if(r.eos_logit.data[0]>m.eos_threshold&&eos<0&&i>=m.min_frames_before_eos)eos=i;
      if(eos>=0&&i>=eos+tail)break;
      latent=r.latent.data;frames.push(latent);if(frames.length>=4)await decode();
    }
    await decode();return out;
  }
}
