import { test } from 'node:test';
import assert from 'node:assert/strict';
(globalThis as any).Deno={ env:{ get:(k:string)=> k==='SUPABASE_URL'?'https://database.test':undefined },serve:()=>{} };
const { requireUser }=await import('./index.ts');
test('Metadata allows a signed-in free user without querying subscriptions',async()=>{
 const paths:string[]=[];
 globalThis.fetch=(async(input:any)=>{
   const path=new URL(String(input)).pathname; paths.push(path);
   assert.equal(path,'/auth/v1/user');
   return new Response(JSON.stringify({id:'local-free-user'}),{status:200});
 }) as typeof fetch;
 const r=await requireUser(new Request('https://function.test',{headers:{Authorization:'Bearer local-test-token'}}));
 assert.deepEqual(r,{id:'local-free-user'});
 assert.deepEqual(paths,['/auth/v1/user']);
});
test('Metadata still rejects unauthenticated and invalid sessions',async()=>{
 globalThis.fetch=(async()=>new Response('{}',{status:401})) as typeof fetch;
 const anonymous=await requireUser(new Request('https://function.test'));
 assert.ok(anonymous instanceof Response); assert.equal(anonymous.status,401);
 const expired=await requireUser(new Request('https://function.test',{headers:{Authorization:'Bearer local-expired'}}));
 assert.ok(expired instanceof Response); assert.equal(expired.status,401);
});
