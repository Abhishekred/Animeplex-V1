import test from 'node:test';
import assert from 'node:assert/strict';
import {validRange,upstream} from './index.mjs';
test('validates and normalizes resume byte ranges',()=>{
 assert.deepEqual(validRange('bytes=400-',1000),{start:400,end:999,header:'bytes=400-999'});
 assert.equal(validRange('bytes=1000-',1000),false);
 assert.equal(validRange('bytes=0-1,3-4',1000),false);
 assert.equal(validRange('bytes=-1',1000),false);
 assert.deepEqual(validRange('bytes=1-9999',1000),{start:1,end:999,header:'bytes=1-999'});
});
test('restricts redirect hosts and never forwards token to asset CDN',async()=>{
 let calls=[];
 const r=await upstream({id:123},{header:'bytes=2-3'},'test-secret',async(u,opts)=>{
  calls.push({u,opts});return calls.length===1?new Response(null,{status:302,headers:{Location:'https://release-assets.githubusercontent.com/test'}}):new Response('ab',{status:206});
 });
 assert.equal(r.status,206);assert.equal(calls[0].opts.headers.Authorization,'Bearer test-secret');
 assert.equal(calls[1].opts.headers.Authorization,undefined);assert.equal(calls[1].opts.headers.Range,'bytes=2-3');
 await assert.rejects(upstream({id:123},null,'test-secret',async()=>new Response(null,{status:302,headers:{Location:'https://evil.example/'}})));
});
