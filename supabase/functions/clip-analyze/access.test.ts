import { test } from 'node:test';
import assert from 'node:assert/strict';
(globalThis as any).Deno={ env:{ get:(k:string)=> k==='SUPABASE_URL'?'https://database.test':undefined },serve:()=>{} };
const { requireUser, normalizeClipAnalysis, parseClipJson, clampMs }=await import('./index.ts');
test('Clip allows a signed-in free user without querying subscriptions',async()=>{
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
test('Clip still rejects unauthenticated and invalid sessions',async()=>{
 globalThis.fetch=(async()=>new Response('{}',{status:401})) as typeof fetch;
 const anonymous=await requireUser(new Request('https://function.test'));
 assert.ok(anonymous instanceof Response); assert.equal(anonymous.status,401);
 const expired=await requireUser(new Request('https://function.test',{headers:{Authorization:'Bearer local-expired'}}));
 assert.ok(expired instanceof Response); assert.equal(expired.status,401);
});
test('normalizeClipAnalysis clamps timestamps to the video duration',()=>{
 const out=normalizeClipAnalysis({
   summary:'  Video   masak  ',
   hooks:[{start_ms:-500,end_ms:999999,title:'Hook',why:'menarik'}],
   clips:[{start_ms:1000,end_ms:20000,title:'Klip A',caption:'caption',hashtags:['#fyp','viral'],score:150}],
   subtitles:[{start_ms:0,end_ms:2000,text:'halo'},{start_ms:1500,end_ms:3000,text:'tumpang tindih'}],
 },60000,5);
 assert.equal(out.summary,'Video masak');
 assert.equal(out.hooks[0].start_ms,0);
 assert.equal(out.hooks[0].end_ms,60000);
 assert.equal(out.clips[0].score,100);
 assert.deepEqual(out.clips[0].hashtags,['fyp','viral']);
 // Baris subtitle yang tumpang tindih dibuang.
 assert.equal(out.subtitles.length,1);
 assert.equal(out.subtitles[0].text,'halo');
});
test('normalizeClipAnalysis drops invalid ranges and sorts clips by score',()=>{
 const out=normalizeClipAnalysis({
   hooks:[{start_ms:5000,end_ms:5500,title:'terlalu pendek'}],
   clips:[
     {start_ms:0,end_ms:10000,title:'Rendah',score:10},
     {start_ms:20000,end_ms:30000,title:'Tinggi',score:95},
     {start_ms:40000,end_ms:42000,title:'terlalu pendek',score:99},
   ],
   subtitles:[],
 },60000,2);
 assert.equal(out.hooks.length,0);
 assert.equal(out.clips.length,2);
 assert.equal(out.clips[0].title,'Tinggi');
 assert.equal(out.clips[1].title,'Rendah');
});
test('parseClipJson accepts fenced and plain JSON, rejects garbage',()=>{
 assert.deepEqual(parseClipJson('```json\n{"summary":"x"}\n```'),{summary:'x'});
 assert.deepEqual(parseClipJson('teks dulu {"summary":"y"} teks sesudah'),{summary:'y'});
 assert.equal(parseClipJson('bukan json sama sekali'),null);
 assert.equal(parseClipJson(''),null);
});
test('clampMs handles non-numeric and out-of-range values',()=>{
 assert.equal(clampMs('abc',1000),0);
 assert.equal(clampMs(-5,1000),0);
 assert.equal(clampMs(5000,1000),1000);
 assert.equal(clampMs(250,1000),250);
});
