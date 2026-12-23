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
export default {async fetch(request,env,ctx){
 const url=new URL(request.url);
 if(url.pathname==='/health')return new Response(JSON.stringify({ok:!!env.GITHUB_MODELS_READ_TOKEN,version:'v1.0.0'}),{headers:{'Content-Type':'application/json','Cache-Control':'no-store'}});
 if(!url.pathname.startsWith(PREFIX)||url.search)return error(404,'Not found');
 const name=url.pathname.slice(PREFIX.length);
 if(!Object.hasOwn(ASSETS,name))return error(404,'Not found');
 const asset=ASSETS[name];
 if(request.method==='OPTIONS')return new Response(null,{status:204,headers:cors});
 if(request.method!=='GET'&&request.method!=='HEAD')return error(405,'Method not allowed',{Allow:'GET, HEAD, OPTIONS'});
 if(!env.GITHUB_MODELS_READ_TOKEN)return error(503,'Voice pack temporarily unavailable');
 const range=validRange(request.headers.get('Range'),asset.size);
 if(range===false)return error(416,'Range not satisfiable',{'Content-Range':'bytes */'+asset.size});
 const headers={...cors,'Content-Type':'application/octet-stream','Cache-Control':'public, max-age=86400, immutable','Accept-Ranges':'bytes','ETag':'"'+asset.sha+'"','X-Model-Sha256':asset.sha,'X-Content-Type-Options':'nosniff'};
 if(request.method==='HEAD')return new Response(null,{headers:{...headers,'Content-Length':String(asset.size)}});
 const key=new Request(url.href,{headers:range?{Range:range.header}:{}});
 try{
   const cached=await caches.default.match(key);
   if(cached&&(!range||cached.status===206))return cached;
   let response=await upstream(asset,range,env.GITHUB_MODELS_READ_TOKEN);
   if(![200,206].includes(response.status)||!response.body||/json|text\/html/i.test(response.headers.get('Content-Type')||''))return error(502,'Model storage unavailable');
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

