import test from 'node:test';
import assert from 'node:assert/strict';
import worker,{servePrivateSiya} from './voice-gateway.mjs';
const url='https://animeplex-voice-models.ttest.workers.dev/private/v1.1.0-preview/phonon-40m-hi-q8.zip';
const token='mock.valid.owner.jwt.signature';
const env={SIYA_OWNER_UID:'only-owner',GITHUB_MODELS_READ_TOKEN:'mock-github-secret'};
const req=(method='GET',auth=token,range)=>new Request(url,{method,headers:{...(auth?{Authorization:'Bearer '+auth}:{}),...(range?{Range:range}:{})}});
test('private model cannot be obtained from public preview, missing identity, or forbidden method',async()=>{
  const never=()=>assert.fail('Unauthorized request must not fetch upstream');
  assert.equal((await servePrivateSiya(req('GET',null),env,never)).status,401);
  assert.equal((await servePrivateSiya(req('POST'),env,never)).status,405);
  assert.equal((await servePrivateSiya(req(),{GITHUB_MODELS_READ_TOKEN:'test'},never)).status,503);
  assert.equal((await worker.fetch(new Request(url.replace('/private','')),env,{})).status,404);
});
test('wrong account and invalid session never hit GitHub',async()=>{
  let calls=0;
  const wrong=await servePrivateSiya(req(),env,async(u,opts)=>{calls++;assert.match(u,/supabase\.co\/auth\/v1\/user$/);assert.equal(opts.headers.Authorization,'Bearer '+token);return Response.json({id:'other-user'})});
  assert.equal(wrong.status,403);assert.equal(calls,1);assert.match(wrong.headers.get('Cache-Control'),/no-store/);
  const invalid=await servePrivateSiya(req(),env,async()=>new Response(null,{status:401}));assert.equal(invalid.status,401);
});
test('owner HEAD and resumed range are verified, uncached, do not forward auth to storage',async()=>{
 let calls=0;
 const owner=async (u,opts)=>{calls++;
  if(u.includes('supabase.co')){assert.equal(opts.headers.Authorization,'Bearer '+token);return Response.json({id:env.SIYA_OWNER_UID,is_anonymous:false})}
  if(u.startsWith('https://api.github.com/')){assert.match(u,/941044409$/);assert.equal(opts.headers.Authorization,'Bearer '+env.GITHUB_MODELS_READ_TOKEN);return new Response(null,{status:302,headers:{Location:'https://release-assets.githubusercontent.com/verified'}})}
  assert.equal(opts.headers.Authorization,undefined);assert.equal(opts.headers.Range,'bytes=0-63');return new Response(new Uint8Array(64),{status:206,headers:{'Content-Range':'bytes 0-63/64929920','Content-Length':'64'}});
 };
 const head=await servePrivateSiya(req('HEAD'),env,owner);assert.equal(head.status,200);assert.equal(head.headers.get('Content-Length'),'64929920');assert.equal(calls,1);
 const r=await servePrivateSiya(req('GET',token,'bytes=0-63'),env,owner);assert.equal(r.status,206);assert.equal((await r.arrayBuffer()).byteLength,64);assert.equal(calls,4);assert.match(r.headers.get('Cache-Control'),/private, no-store/);assert.equal(r.headers.get('Access-Control-Allow-Origin'),null);
});
