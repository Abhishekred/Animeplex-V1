import test from 'node:test';
import assert from 'node:assert/strict';
import worker from './index.mjs';

const origin='https://animeplex-admin-control.vercel.app';
const target='11111111-1111-4111-8111-111111111111';
const limit={limit:async()=>({success:true})};
function environment(answer,extra={}) {
 return {IP_LIMIT:limit,USER_LIMIT:limit,AI:{run:async()=>({response:JSON.stringify({action:'other',reply:answer,emotion:'neutral',title:''})})},...extra};
}
function chat(content,version=3){
 return new Request('https://example.test/chat',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({clientVersion:version,messages:[{role:'user',content}]})});
}
function adminRequest(authToken,site=origin){
 return new Request('https://example.test/admin/diagnostics',{method:'POST',headers:{Origin:site,...(authToken?{Authorization:'Bearer '+authToken}:{}),'content-type':'application/json'},body:JSON.stringify({accountId:target})});
}
test('health version and no sensitive configuration',async()=>{
 const res=await worker.fetch(new Request('https://example.test/health'),environment('hello'));
 const data=await res.json(); assert.equal(data.brain,7);assert.equal(res.headers.get('cache-control'),'no-store');assert.deepEqual(Object.keys(data).sort(),['automaticMemory','brain','memory','ok','transcription']);
});
test('ordinary chat is preserved',async()=>{const r=await worker.fetch(chat('hello'),environment('Hello there'));assert.equal(r.status,200);assert.match((await r.json()).reply,/Hello there/);});
test('credentials in model reply are blocked',async()=>{const r=await worker.fetch(chat('hello'),environment('password: example123456'));assert.doesNotMatch((await r.json()).reply,/example123456/);});
test('exact configured secret is blocked without a known prefix',async()=>{const secret='synthetic-example-value';const r=await worker.fetch(chat('hello'),environment(secret,{ELEVENLABS_API_KEY:secret}));assert.doesNotMatch((await r.json()).reply,/synthetic-example-value/);});
test('guest cannot retrieve account memory',async()=>{const r=await worker.fetch(chat('show memory'),environment('no'));assert.match((await r.json()).reply,/signed-in account/i);});
test('diagnostics are optional and do not store raw conversations',async()=>{const r=await worker.fetch(chat('diagnostics info'),environment('no'));assert.match((await r.json()).reply,/No chat text, voice, passwords or tokens/);});
test('guest cannot enable diagnostics',async()=>{const r=await worker.fetch(chat('diagnostics on'),environment('no'));assert.match((await r.json()).reply,/sign in/i);});
test('admin endpoint rejects wrong origin',async()=>{const r=await worker.fetch(adminRequest('fake','https://untrusted.test'),environment('no',{MEMORY:{}}));assert.equal(r.status,403);});
test('admin endpoint requires authenticated session',async()=>{const r=await worker.fetch(adminRequest(null),environment('no',{MEMORY:{}}));assert.equal(r.status,401);});
test('admin role, consent and audit fail closed',async(t)=>{
 const realFetch=globalThis.fetch;
 let role={role:'viewer',is_active:true},consent=false,auditFails=false,audited=0;
 globalThis.fetch=async url=>String(url).includes('/auth/v1/user')?Response.json({id:'22222222-2222-4222-8222-222222222222'}):Response.json([role]);
 const db={prepare(sql){return {bind(){return {sql,first:async()=>({enabled:consent?1:0})}}}},async batch(stmts){if(auditFails)throw Error('test audit error');assert.ok(stmts.some(s=>s.sql?.includes('INSERT INTO yuki_diagnostics_audit')));audited++;return [{},{},{results:[{kind:'chat',hits:3}]}]}};
 try{
  const env=environment('no',{MEMORY:db});
  let r=await worker.fetch(adminRequest('fake'),env);assert.equal(r.status,403);
  role={role:'admin',is_active:false};r=await worker.fetch(adminRequest('fake'),env);assert.equal(r.status,403);
  role={role:'admin',is_active:true};r=await worker.fetch(adminRequest('fake'),env);assert.deepEqual(await r.json(),{available:false,counts:[]});
  consent=true;auditFails=true;r=await worker.fetch(adminRequest('fake'),env);assert.equal(r.status,503);
  auditFails=false;r=await worker.fetch(adminRequest('fake'),env);assert.equal(r.status,200);assert.deepEqual(await r.json(),{available:true,counts:[{kind:'chat',hits:3}]});assert.equal(audited,1);
 }finally{globalThis.fetch=realFetch;}
});

test('report sharing requires an explicit command and signed-in account',async()=>{
 let r=await worker.fetch(chat('report info'),environment('no'));assert.match((await r.json()).reply,/explicitly shares/);
 r=await worker.fetch(chat('share report: example reply'),environment('no'));assert.match((await r.json()).reply,/Sign in/);
});
test('all structured model output fields are checked for configured secrets',async()=>{
 const secret='synthetic-secret-example';
 for(const field of ['reply','title','genre','reactions']){
  const payload={action:'other',reply:'hello',emotion:'neutral',title:''};
  if(field==='reactions'){payload.reply=secret;payload.reactions=[{emotion:'neutral',text:secret}];}else payload[field]=secret;
  const env=environment('no',{ELEVENLABS_API_KEY:secret,AI:{run:async()=>({response:JSON.stringify(payload)})}});
  const res=await worker.fetch(chat('hello'),env);assert.doesNotMatch(JSON.stringify(await res.json()),/synthetic-secret-example/);
 }
});
