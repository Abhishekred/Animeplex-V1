// Only pinned public-upstream model assets; GitHub repo and token remain private.
const ASSETS = {
  "codec.00.gz": {
    "id": 929408472,
    "size": 8749812,
    "sha": "8e75c9c9fd037692e85a8e5bcbf63ae5bf2ba39d77127f09fba847630cd6eee8"
  },
  "codec.01.gz": {
    "id": 929408950,
    "size": 5820536,
    "sha": "3d4a7439e8925cef93ba312f47c570748c407e89ad1a1f211381f43137babde6"
  },
  "hi-shared.00.gz": {
    "id": 929409206,
    "size": 10064413,
    "sha": "d9e7f02db6dc73ae10d598b66dc5232fd00787f520d2d38d8baf27b64e29caa5"
  },
  "hi-shared.01.gz": {
    "id": 929409331,
    "size": 5617328,
    "sha": "3cb0c1a686f7284429e913bbf889723cf35c421f95092cce421456a42c1bb5d9"
  },
  "hi-voices.00.gz": {
    "id": 929409511,
    "size": 11443088,
    "sha": "f516dad02ba105addc0dfa639955d6ff8b39b1e18d6018dc2d684f78961d39cb"
  },
  "hi-voices.01.gz": {
    "id": 929409695,
    "size": 11890641,
    "sha": "01b8c66e069d3adb5db42474a84172c8529f52ced75e986e2bef8d09452fa5f0"
  },
  "hi-voices.02.gz": {
    "id": 929409868,
    "size": 11890549,
    "sha": "9a512e694cf6f83075070fb79af8789cfec07d2eed187df3c0450ce221b4fab9"
  },
  "hi-voices.03.gz": {
    "id": 929410044,
    "size": 11887058,
    "sha": "f0bc6df224398b24af53b0160bde481c6960ef81f24c22786fe9b27a728769e0"
  },
  "hi-voices.04.gz": {
    "id": 929410261,
    "size": 11566639,
    "sha": "844617b508ba6cdb66aa70e4f3f70e5391cafa282cce39e48470d4d0b96238e2"
  },
  "hi-voices.05.gz": {
    "id": 929410486,
    "size": 885796,
    "sha": "4dc26dd548166f20571d445a6388674d8d9eb088215b9944da07104fe13b7e38"
  },
  "manifest.json": {
    "id": 929410634,
    "size": 26745,
    "sha": "b08758e2ce35799f1c5ce8371bec2fdaa3afa7843699254fe78efbf09882ba5b"
  },
  "tts_hi_q8_0.gguf": {
    "id": 929410750,
    "size": 11141472,
    "sha": "649259b3bc566e978c7b37c4cb3ce5744b2dadfb9dbeaa61697096250e3fda39"
  }
};
const PREFIX = '/v1.0.0/';
const PREVIEW_PREFIX='/v1.1.0-preview/';
const RUNTIME_PREFIX='/v1.2.0-runtimes/';
const RUNTIME_ASSETS={
  "hima-runtime-v1.zip": {
    "id": 941382451,
    "size": 216019,
    "sha": "3012e1a372a62242c8c440a0808ba613e09d2094fccb065b726374090f12242e"
  },
  "laghu-runtime-v1.zip": {
    "id": 941382437,
    "size": 51958,
    "sha": "d1f74ccfe2db48ba81c7f13a6b4e5aeaac3585bdf807c7e2f1516df573bc98f0"
  },
  "mithi-runtime-v1.zip": {
    "id": 941382440,
    "size": 2555525,
    "sha": "c93e52b52a063620cf70c95dd4c82d99d67ea846550173523dca20be8dda89fd"
  },
  "onnx-common-runtime-v1.zip": {
    "id": 941382449,
    "size": 8875359,
    "sha": "840981c94daad424149cd621bc4091304323a97fb01439d51370d97c2309fef9"
  },
  "phonon-runtime-v1.zip": {
    "id": 941382447,
    "size": 7379665,
    "sha": "0ea48d3a077ec7424a1f41d334a16463c61793fd0ad3ed7fd7de2b0d334c34a6"
  },
  "runtime-manifest.json": {
    "id": 941382496,
    "size": 9831,
    "sha": "824129c368b0da33b8dcb52eebcd5b2232b1e1719c28484c3319dd3f606b982f"
  }
};
const PREVIEW_ASSETS={
  "laghu-tts-7m-hindi-int8.zip": {
    "id": 941093578,
    "size": 17844678,
    "sha": "669d31059736fdd5328a540b4acdab7660c74b538eb3b7d19bec4cd0f588b639"
  },
  "mithi-v1-edge.zip": {
    "id": 940981429,
    "size": 78615881,
    "sha": "87da9387e53fd3ec447550792f6da424ef162f039dccc2a2b153a4dbb02e983b"
  },
  "tiny-voca-indic-30m-q8.zip": {
    "id": 940982267,
    "size": 38608579,
    "sha": "3259e04a408fc07ba77b4012509ab9b3fdcc96cf879e729ca67844811f6c5778"
  }
};
const REPO = 'Abhishekred/AnimePlex-Voice-Models';
const redirectHosts = new Set(['release-assets.githubusercontent.com','objects.githubusercontent.com','github-releases.githubusercontent.com']);
const cors = {'Access-Control-Allow-Origin':'*','Access-Control-Allow-Methods':'GET, HEAD, OPTIONS','Access-Control-Allow-Headers':'Range','Access-Control-Expose-Headers':'Content-Length, Content-Range, Accept-Ranges, ETag, X-Model-Sha256'};
const error = (status,message,extra={}) => new Response(message,{status,headers:{...cors,'Cache-Control':'no-store','Content-Type':'text/plain',...extra}});
export function validRange(value,size) {
 if (!value) return null;
 const m = /^bytes=(\d+)-(\d*)$/.exec(value);
 if (!m) return false;
 const start = Number(m[1]), end = m[2] ? Math.min(Number(m[2]), size-1) : size-1;
 if(!Number.isSafeInteger(start)||!Number.isSafeInteger(end)||start<0||start>end||start>=size)return false;
 return {start,end,header:'bytes='+start+'-'+end};
}
export async function upstream(asset,range,token,fetcher=fetch) {
 const hdr={'Accept':'application/octet-stream','Authorization':'Bearer '+token,'User-Agent':'AnimePlex-Voice-Models','X-GitHub-Api-Version':'2026-03-10','Accept-Encoding':'identity'};
 if(range)hdr.Range=range.header;
 let r=await fetcher('https://api.github.com/repos/'+REPO+'/releases/assets/'+asset.id,{headers:hdr,redirect:'manual'});
 for(let i=0;i<3&&[301,302,303,307,308].includes(r.status);i++){
   const location=r.headers.get('Location'); if(!location)throw Error('Missing redirect');
   const u=new URL(location);if(u.protocol!=='https:'||!redirectHosts.has(u.hostname)||u.username||u.password)throw Error('Unexpected redirect');
   if(r.body)await r.body.cancel();
   const next={'Accept-Encoding':'identity'};if(range)next.Range=range.header;
   r=await fetcher(u.href,{headers:next,redirect:'manual'});
 }
 return r;
}
// The gated Phonon archive is not in the public asset map. Authenticate each
// request with the owner's existing AnimePlex session, and never cache it.
const PRIVATE_PATH='/private/v1.1.0-preview/phonon-40m-hi-q8.zip';
const PRIVATE_ASSET={id:941044409,size:64929920,sha:'0d833571a42be6206a05cd9008fa0ae126334a440825d1418cd493bebf56d328'};
const AUTH_USER_URL='https://iwiujqjipotwvigvaaid.supabase.co/auth/v1/user';
const PUBLIC_AUTH_KEY='sb_publishable_A436wPL9-Bfc6mg4dtUkQQ_2WLkfY9t';
const privateHeaders={'Cache-Control':'private, no-store, max-age=0','Pragma':'no-cache','X-Content-Type-Options':'nosniff','Vary':'Authorization'};
const privateError=(status,text,extra={})=>new Response(text,{status,headers:{...privateHeaders,'Content-Type':'text/plain',...extra}});
export async function servePrivateSiya(request,env,fetcher=fetch){
  if(request.method!=='GET'&&request.method!=='HEAD')return privateError(405,'Method not allowed',{Allow:'GET, HEAD'});
  if(!env.SIYA_OWNER_UID||!env.GITHUB_MODELS_READ_TOKEN)return privateError(503,'Private model temporarily unavailable');
  const auth=request.headers.get('Authorization')||'';
  if(!/^Bearer [A-Za-z0-9_.-]{20,8192}$/.test(auth))return privateError(401,'Sign in to your AnimePlex account');
  let user;
  try{
    const verified=await fetcher(AUTH_USER_URL,{headers:{Authorization:auth,apikey:PUBLIC_AUTH_KEY,'Accept':'application/json'},redirect:'error',cache:'no-store',signal:AbortSignal.timeout(10000)});
    if(verified.status===401||verified.status===403)return privateError(401,'Sign in again');
    if(!verified.ok)return privateError(503,'Account verification unavailable');
    user=await verified.json();
  }catch{return privateError(503,'Account verification unavailable')}
  if(user?.id!==env.SIYA_OWNER_UID||user?.is_anonymous===true)return privateError(403,'Private personal model is not available for this account');
  const asset=PRIVATE_ASSET,range=validRange(request.headers.get('Range'),asset.size);
  if(range===false)return privateError(416,'Range not satisfiable',{'Content-Range':'bytes */'+asset.size});
  const headers={...privateHeaders,'Content-Type':'application/octet-stream','Accept-Ranges':'bytes','ETag':'"'+asset.sha+'"','X-Model-Sha256':asset.sha};
  if(request.method==='HEAD')return new Response(null,{headers:{...headers,'Content-Length':String(asset.size)}});
  try{
    const response=await upstream(asset,range,env.GITHUB_MODELS_READ_TOKEN,fetcher);
    if(![200,206].includes(response.status)||!response.body||/json|text\/html/i.test(response.headers.get('Content-Type')||''))return privateError(502,'Private model storage unavailable');
    if(response.status===206){
      if(!range||response.headers.get('Content-Range')!==('bytes '+range.start+'-'+range.end+'/'+asset.size)||Number(response.headers.get('Content-Length'))!==range.end-range.start+1)return privateError(502,'Invalid upstream range');
      return new Response(response.body,{status:206,headers:{...headers,'Content-Range':'bytes '+range.start+'-'+range.end+'/'+asset.size,'Content-Length':String(range.end-range.start+1)}});
    }
    if(Number(response.headers.get('Content-Length'))!==asset.size)return privateError(502,'Unexpected model length');
    return new Response(response.body,{status:200,headers:{...headers,'Content-Length':String(asset.size)}});
  }catch{return privateError(502,'Private model storage unavailable')}
}
export default {async fetch(request,env,ctx){
 const url=new URL(request.url);
 if(url.pathname==='/health')return new Response(JSON.stringify({ok:!!env.GITHUB_MODELS_READ_TOKEN,version:'v1.0.0'}),{headers:{'Content-Type':'application/json','Cache-Control':'no-store'}});
 if(url.search)return error(404,'Not found');
 if(url.pathname===PRIVATE_PATH)return servePrivateSiya(request,env);
 const prefix=url.pathname.startsWith(RUNTIME_PREFIX)?RUNTIME_PREFIX:url.pathname.startsWith(PREVIEW_PREFIX)?PREVIEW_PREFIX:url.pathname.startsWith(PREFIX)?PREFIX:null;
 if(!prefix)return error(404,'Not found');
 const name=url.pathname.slice(prefix.length), assets=prefix===PREFIX?ASSETS:prefix===RUNTIME_PREFIX?RUNTIME_ASSETS:PREVIEW_ASSETS;
 if(!Object.hasOwn(assets,name))return error(404,'Not found');
 const asset=assets[name];
 if(request.method==='OPTIONS')return new Response(null,{status:204,headers:cors});
 if(request.method!=='GET'&&request.method!=='HEAD')return error(405,'Method not allowed',{Allow:'GET, HEAD, OPTIONS'});
 if(!env.GITHUB_MODELS_READ_TOKEN)return error(503,'Voice pack temporarily unavailable');
 const manifest=prefix===RUNTIME_PREFIX&&name==='runtime-manifest.json';
 const range=validRange(request.headers.get('Range'),asset.size);
 if(manifest&&range)return error(416,'Manifest requires full response',{'Content-Range':'bytes */'+asset.size});
 if(range===false)return error(416,'Range not satisfiable',{'Content-Range':'bytes */'+asset.size});
 const headers={...cors,'Content-Type':'application/octet-stream','Cache-Control':'public, max-age=86400, immutable','Accept-Ranges':'bytes','ETag':'"'+asset.sha+'"','X-Model-Sha256':asset.sha,'X-Content-Type-Options':'nosniff'};
 if(request.method==='HEAD')return new Response(null,{headers:{...headers,'Content-Length':String(asset.size)}});
 const key=new Request(url.href,{headers:range?{Range:range.header}:{}});
 try{
   const cached=await caches.default.match(key);
   if(cached&&(!range||cached.status===206))return cached;
   let response=await upstream(asset,range,env.GITHUB_MODELS_READ_TOKEN);
   if(![200,206].includes(response.status)||!response.body)return error(502,'Model storage unavailable');
   if(manifest){
     if(response.status!==200||Number(response.headers.get('Content-Length'))!==asset.size)return error(502,'Invalid manifest length');
     const data=await response.arrayBuffer();
     if(data.byteLength!==asset.size)return error(502,'Invalid manifest length');
     const sha=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',data)),b=>b.toString(16).padStart(2,'0')).join('');
     if(sha!==asset.sha)return error(502,'Invalid manifest digest');
     return new Response(data,{status:200,headers:{...headers,'Content-Length':String(asset.size)}});
   }
   if(/json|text\/html/i.test(response.headers.get('Content-Type')||''))return error(502,'Model storage unavailable');
   if(response.status===206){
     if(!range||response.headers.get('Content-Range')!==('bytes '+range.start+'-'+range.end+'/'+asset.size))return error(502,'Invalid upstream range');
     if(Number(response.headers.get('Content-Length'))!==range.end-range.start+1)return error(502,'Invalid upstream length');
     return new Response(response.body,{status:206,headers:{...headers,'Content-Range':'bytes '+range.start+'-'+range.end+'/'+asset.size,'Content-Length':String(range.end-range.start+1)}});
   }
   if(Number(response.headers.get('Content-Length'))!==asset.size)return error(502,'Unexpected model length');
   const result=new Response(response.body,{status:200,headers:{...headers,'Content-Length':String(asset.size)}});
   // Cache only verified release IDs and exact-length successful full responses. Clients verify SHA-256.
   if(!range)ctx.waitUntil(caches.default.put(new Request(url.href),result.clone()).catch(()=>{}));
   return result;
 }catch{return error(502,'Model storage unavailable');}
}};

