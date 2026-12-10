// Network-mocked contract tests; never authenticates with TikTok or posts publicly.
import { test, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';
(globalThis as any).Deno = { env: { get: (k: string) => ({ SUPABASE_URL: 'https://database.test', SUPABASE_SERVICE_ROLE_KEY: 'private-service-fixture', SUPABASE_ANON_KEY: 'public-fixture' }[k]) }, serve: () => {} };
async function load(name: string) { return await import(process.env.TIKTOK_CONNECTED_BUNDLES ? pathToFileURL(resolve(process.env.TIKTOK_CONNECTED_BUNDLES, `${name}.mjs`)).href : `../${name}/index.ts`); }
const connect = (await load('tiktok-connect')).handleRequest, oauth = (await load('tiktok-oauth')).handleRequest;
const admin = (await load('tiktok-admin')).handleRequest, worker = (await load('tiktok-worker')).handleRequest;
const dispatch = (await load('tiktok-dispatch')).handleRequest, ai = (await load('tiktok-reply-ai')).handleRequest;
const shared = await import('../_shared/tiktok-connected.ts');
const uid='11111111-1111-4111-8111-111111111111', cid='22222222-2222-4222-8222-222222222222', jid='33333333-3333-4333-8333-333333333333', lease='44444444-4444-4444-8444-444444444444';
const model='@cf/meta/llama-3.3-70b-instruct-fp8-fast';
const callback='https://database.test/functions/v1/tiktok-oauth/callback/';
const authorize='https://www.tiktok.com/v2/auth/authorize/?'+new URLSearchParams({ client_key:'app-fixture',redirect_uri:callback,scope:'video.list,comment.list,comment.list.manage',response_type:'code' });
const text='Tersedia hitam dan putih.';
let calls: any[], scenario: Record<string, any>, job: any, campaign: any;
const response=(data: any,status=200)=>new Response(JSON.stringify(data),{status});
const api=(data: any)=>response({code:0,data,request_id:'request-fixture'});
const req=(action: string,data: any={},auth='Bearer user-fixture')=>new Request('https://edge.test',{method:'POST',headers:{'Content-Type':'application/json',...(auth?{Authorization:auth}:{})},body:JSON.stringify({action,...data})});
const actions=()=>calls.filter(c=>c.path.endsWith('/rpc/tiktok_runtime')).map(c=>c.body.p_action);
const sends=()=>calls.filter(c=>c.path.endsWith('/business/comment/reply/create/'));
const inference=()=>calls.filter(c=>c.host==='api.cloudflare.com');
beforeEach(()=>{
  calls=[];scenario={};job={id:jid,connection_id:cid,comment_id:'2001',video_id:'1001',comment_text:'Warna apa?',caption:'Kaos',state:'review',reply_text:text,policy_revision:1,send_started_at:new Date().toISOString()};
  campaign={enabled:true,mode:'auto',video_ids:['1001'],model,tone:'friendly',language:'id',brand_facts:'Tersedia warna hitam dan putih.',revision:1};
  globalThis.fetch=(async (url: any,init: RequestInit={})=>{
    const u=new URL(String(url)), body=init.body?JSON.parse(String(init.body)):null;
    calls.push({host:u.hostname,path:u.pathname,query:u.searchParams,body,headers:new Headers(init.headers),redirect:init.redirect});
    assert.ok(['database.test','api.cloudflare.com','business-api.tiktok.com'].includes(u.hostname),'outbound URL is fixed');
    if(u.pathname==='/auth/v1/user')return response({id:uid},scenario.authStatus||200);
    if(u.pathname.endsWith('/rpc/claim_tiktok_worker_ticket')){
      const valid=scenario.ticketValid!==false&&!scenario.ticketUsed&&body.p_ticket==='a'.repeat(64);
      if(valid)scenario.ticketUsed=true;
      return response(valid?{user_id:uid,connection_id:cid}:null);
    }
    if(u.pathname.endsWith('/rpc/tiktok_runtime')){
      const a=body.p_action,d=body.p_data;
      if(scenario.rpcError===a)return response({message:scenario.rpcMessage||'not_owner'},400);
      if(a==='configuration')return response({enabled:scenario.enabled!==false,client_id:'app-fixture',client_secret:'private-app-fixture',authorize_url:authorize,revision:1});
      if(a==='status')return response({ready:scenario.enabled!==false,connection:null,campaign:null,jobs:[]});
      if(a==='admin_read'||a==='admin_save')return response({enabled:false,client_id:'app-fixture',secret_set:true,authorize_url:authorize});
      if(a==='oauth_consume')return response({user_id:uid,revision:1});
      if(a==='acquire')return response({id:cid,user_id:uid,open_id:'owned-fixture',access_token:'private-tiktok-fixture',refresh_token:'private-refresh-fixture',scopes:shared.requiredScopes,expires_at:new Date(Date.now()+(scenario.expired?-1000:86400000)).toISOString(),refresh_expires_at:new Date(Date.now()+86400000*100).toISOString(),campaign});
      if(a==='job_get'||a==='next_job')return response(scenario.noJob?null:job);
      if(a==='ai_context')return response({job,campaign});
      if(a==='draft_save'){job.state='review';job.reply_text=d.text;return response({});}
      if(a==='begin_send'){job.state='sending';return response({video_id:job.video_id,comment_id:job.comment_id,text:d.text});}
      if(a==='finish_send'){job.state=d.state;return response({});}
      if(a==='disconnect')return response({access_token:'private-tiktok-fixture'});
      return response({});
    }
    if(u.pathname.endsWith('/providers'))return response([{id:'provider',is_active:true,config:{account_id:'a'.repeat(32)}}]);
    if(u.pathname.endsWith('/provider_secrets'))return response([{api_token:'private-cf-fixture'}]);
    if(u.pathname.endsWith('/models'))return response([{code:model,name:'Test',category:'llm'}]);
    if(u.pathname.endsWith('/claim_tiktok_reply_usage'))return response({allowed:scenario.quota!==false});
    if(u.hostname==='api.cloudflare.com')return response({choices:[{message:{content:JSON.stringify({replies:[scenario.reply??text],review_note:'Test note',auto_safe:scenario.safe??true})}}]});
    if(u.pathname==='/functions/v1/tiktok-reply-ai'){
      if(scenario.aiError)return response({error:'quota'},429);
      job.state='review';return response({text,safe:scenario.safe!==false});
    }
    if(u.pathname.endsWith('/tt_user/oauth2/token/')||u.pathname.endsWith('/tt_user/oauth2/refresh_token/'))return api({open_id:'owned-fixture',access_token:'private-new-access',refresh_token:'private-new-refresh',expires_in:86400,refresh_token_expires_in:31536000,scope:scenario.scopes??shared.requiredScopes.join(','),token_type:'Bearer'});
    if(u.pathname.endsWith('/tt_user/oauth2/revoke/'))return api({});
    if(u.pathname.endsWith('/business/video/list/'))return api({videos:[{item_id:'1001',caption:'Kaos',share_url:'https://www.tiktok.com/@fixture/video/1001?tracking=secret'}],has_more:false,cursor:1});
    if(u.pathname.endsWith('/business/comment/list/'))return api({comments:[{comment_id:'2001',video_id:'1001',text:scenario.changed?'changed':job.comment_text,create_time:String(Math.floor(Date.now()/1000)),owner:false,status:scenario.hidden?'HIDDEN':'PUBLIC',...(scenario.parent?{parent_comment_id:'0'}:{})}],has_more:scenario.commentMore??false,cursor:1});
    if(u.pathname.endsWith('/business/comment/reply/list/'))return api({comments:scenario.owners?[{owner:true,comment_id:'9000',parent_comment_id:'2001',text,create_time:String(Math.floor(Date.now()/1000))}]:[],has_more:scenario.repliesMore??false,cursor:1});
    if(u.pathname.endsWith('/business/comment/reply/create/')){
      if(scenario.sendTimeout)throw new Error('private-tiktok-fixture');
      if(scenario.sendReject)return response({code:40001,message:'private provider detail'},400);
      if(scenario.send500)return response({code:50000,message:'private provider detail'},500);
      return api({comment_id:'9001',parent_comment_id:'2001',video_id:'1001'});
    }
    assert.fail('Unexpected mock route '+u.pathname);
  }) as typeof fetch;
});

test('all public actions require auth; internal handlers reject a normal user bearer',async()=>{
  for(const h of [connect,admin,dispatch]){assert.equal((await h(req('status',{},''))).status,401);}
  assert.equal((await worker(req('status'))).status,401);assert.equal((await ai(req('draft'))).status,401);
  assert.equal(calls.length,0);
});
test('invalid auth cannot reach credential RPC or TikTok',async()=>{
  scenario.authStatus=401;assert.equal((await connect(req('connect_begin',{proof_hash:'a'.repeat(64)}))).status,401);assert.equal(actions().length,0);
});
test('configuration gate blocks OAuth without issuing fake URL',async()=>{
  scenario.enabled=false;const r=await connect(req('connect_begin',{proof_hash:'a'.repeat(64)}));assert.equal(r.status,409);assert.ok(!(await r.text()).includes('private-app'));assert.equal(actions().includes('oauth_create'),false);
});
test('OAuth begin stores hashes and uses verified auth user, never caller ID',async()=>{
  const r=await connect(req('connect_begin',{proof_hash:'a'.repeat(64),user_id:'attacker'}));const out=await r.json();assert.equal(r.status,200);
  const u=new URL(out.url);assert.equal(u.hostname,'database.test');assert.equal(u.pathname,'/functions/v1/tiktok-oauth/start/');
  const c=calls.find(c=>c.body?.p_action==='oauth_create');assert.equal(c.body.p_uid,uid);assert.equal(c.body.p_data.state_hash,await shared.hash(u.searchParams.get('state')!));assert.ok(!JSON.stringify(out).includes('private-'));
});
test('browser start binds HttpOnly same-site cookie and preserves official auth URL',async()=>{
  const r=await oauth(new Request('https://edge.test/functions/v1/tiktok-oauth/start/?state='+'a'.repeat(64)));
  assert.equal(r.status,303);assert.match(r.headers.get('set-cookie')!,/HttpOnly; Secure; SameSite=Lax/);assert.equal(r.headers.get('referrer-policy'),'no-referrer');
  const u=new URL(r.headers.get('location')!);assert.equal(u.hostname,'www.tiktok.com');assert.equal(u.searchParams.get('redirect_uri'),callback);assert.equal(u.searchParams.get('state'),'a'.repeat(64));assert.equal(u.searchParams.get('disable_auto_auth'),'1');
});
test('callback without matching browser context never exchanges a token',async()=>{
  const r=await oauth(new Request(callback+'?state='+'a'.repeat(64)+'&auth_code=code'));
  assert.match(r.headers.get('location')!,/error=authorization_failed/);assert.equal(calls.length,0);
});
test('callback stores encrypted-pending payload via RPC and hands off only an opaque ticket',async()=>{
  const r=await oauth(new Request(callback+'?state='+'a'.repeat(64)+'&auth_code=code',{headers:{Cookie:'__Host-flowgen-tiktok='+'b'.repeat(64)}}));
  assert.equal(r.status,303);const loc=r.headers.get('location')!;assert.match(loc,/^flowgen:\/\/tiktok\/connected\?ticket=[a-f0-9]{64}$/);assert.ok(!loc.includes('private-'));
  assert.deepEqual(actions(),['oauth_consume','configuration','oauth_stage']);
  const token=calls.find(c=>c.path.endsWith('/oauth2/token/'));assert.equal(token.body.redirect_uri,callback);assert.equal(token.body.auth_code,'code');assert.equal(token.query.size,0);
});
test('missing comment permission blocks callback completion',async()=>{
  scenario.scopes='video.list,comment.list';const r=await oauth(new Request(callback+'?state='+'a'.repeat(64)+'&auth_code=code',{headers:{Cookie:'__Host-flowgen-tiktok='+'b'.repeat(64)}}));assert.match(r.headers.get('location')!,/error=/);assert.equal(actions().includes('oauth_stage'),false);
});
test('native completion hashes proof/ticket; never trusts caller owner',async()=>{
  const r=await connect(req('connect_complete',{proof:'a'.repeat(64),ticket:'b'.repeat(64),user_id:'attacker'}));assert.equal(r.status,200);const c=calls.find(c=>c.body?.p_action==='oauth_complete');assert.equal(c.body.p_uid,uid);assert.equal(c.body.p_data.proof_hash,await shared.hash('a'.repeat(64)));
});
test('authorization URL rejects arbitrary hosts, wrong callback, missing scopes and secrets',()=>{
  for(const u of [authorize.replace('www.tiktok.com','evil.test'),authorize.replace('https%3A%2F%2Fdatabase.test','https%3A%2F%2Fevil.test'),authorize.replace('comment.list.manage','other'),authorize+'&client_secret=bad','https://ads.tiktok.com/marketing_api/auth'])assert.throws(()=>shared.authUrl(u,'app-fixture'));
});
test('admin guard is enforced before secret configuration is saved',async()=>{
  scenario.rpcError='admin_read';scenario.rpcMessage='staff_required';const r=await admin(req('admin_save',{enabled:true,client_secret:'never-echo'}));assert.equal(r.status,403);assert.ok(!(await r.text()).includes('never-echo'));assert.equal(actions().includes('admin_save'),false);
});
test('status does not access account tokens or TikTok',async()=>{
  assert.equal((await connect(req('status'))).status,200);assert.deepEqual(actions(),['status']);assert.equal(calls.some(c=>c.host==='business-api.tiktok.com'),false);
});
test('posts always use stored account identity and token, stripping tracking URLs',async()=>{
  const r=await connect(req('posts',{business_id:'attacker',access_token:'attacker'}));const d=await r.json();assert.equal(r.status,200);const c=calls.find(c=>c.path.endsWith('/business/video/list/'));assert.equal(c.query.get('business_id'),'owned-fixture');assert.equal(c.headers.get('Access-Token'),'private-tiktok-fixture');assert.equal(c.redirect,'error');assert.equal(d.posts[0].share_url,'https://www.tiktok.com/@fixture/video/1001');assert.equal(actions().at(-1),'release');assert.ok(!JSON.stringify(d).includes('private-'));
});
test('refresh rotates both tokens under lease with documented request body',async()=>{
  scenario.expired=true;assert.equal((await connect(req('posts'))).status,200);const c=calls.find(c=>c.path.endsWith('/oauth2/refresh_token/'));assert.deepEqual(c.body,{client_id:'app-fixture',client_secret:'private-app-fixture',grant_type:'refresh_token',refresh_token:'private-refresh-fixture'});assert.ok(actions().indexOf('token_save')<actions().indexOf('cache_posts'));
});
test('forged/non-owned campaign post cannot start',async()=>{
  const r=await connect(req('campaign_save',{video_ids:['9999'],mode:'auto',model,tone:'friendly',language:'id',brand_facts:'Test facts',daily_limit:10,consent:true,auto_consent:true}));assert.equal(r.status,403);assert.equal(actions().includes('campaign_save'),false);
});
test('manual send requires explicit review and rejects invalid reply before acquiring lease',async()=>{
  for(const data of [{confirmed:false,text},{confirmed:true,text:'a'.repeat(301)},{confirmed:true,text:'\n'}])assert.equal((await dispatch(req('send',{job_id:jid,...data}))).status,400);
  assert.equal(sends().length,0);assert.equal(actions().length,0);
});
test('manual send preflights latest comment/replies before atomic admission and publication',async()=>{
  const r=await dispatch(req('send',{job_id:jid,text,confirmed:true,user_id:'attacker'}));assert.equal(r.status,200);assert.equal(sends().length,1);assert.deepEqual(sends()[0].body,{business_id:'owned-fixture',video_id:'1001',comment_id:'2001',text});
  const begin=calls.findIndex(c=>c.body?.p_action==='begin_send'),send=calls.findIndex(c=>c.path.endsWith('/reply/create/'));assert.ok(begin<send);assert.equal(job.state,'sent');assert.equal(actions().at(-1),'release');
});
test('existing owner reply, changed/hidden comment, incomplete pagination all block send',async()=>{
  for(const flag of ['owners','changed','hidden','repliesMore','parent']){scenario={[flag]:true};const r=await dispatch(req('send',{job_id:jid,text,confirmed:true}));assert.notEqual(r.status,200);assert.equal(sends().length,0);}
});
test('send timeout is uncertain, not automatically retried, no credential leak',async()=>{
  scenario.sendTimeout=true;const r=await dispatch(req('send',{job_id:jid,text,confirmed:true}));assert.notEqual(r.status,200);assert.equal(job.state,'uncertain');assert.equal(sends().length,1);assert.ok(!(await r.text()).includes('private-'));
});
test('TikTok application rejection is retryable only manually; server error stays uncertain',async()=>{
  scenario.sendReject=true;await dispatch(req('send',{job_id:jid,text,confirmed:true}));assert.equal(job.state,'failed');
  scenario={send500:true};job.state='review';await dispatch(req('send',{job_id:jid,text,confirmed:true}));assert.equal(job.state,'uncertain');
});
test('pause/lease invalidation at begin_send stops publication',async()=>{
  scenario.rpcError='begin_send';scenario.rpcMessage='campaign_paused';assert.equal((await dispatch(req('send',{job_id:jid,text,confirmed:true}))).status,409);assert.equal(sends().length,0);
});
test('unknown delivery reconciliation never publishes a new reply',async()=>{
  job.state='uncertain';scenario.owners=true;const r=await dispatch(req('reconcile',{job_id:jid}));assert.equal(r.status,200);assert.equal(actions().includes('reconcile'),true);assert.equal(sends().length,0);
});
const workerReq=(extra: Record<string,unknown>={})=>new Request('https://edge.test',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({ticket:'a'.repeat(64),...extra})});
test('worker rejects unknown/expired/consumed ticket before account access',async()=>{
  scenario.ticketValid=false;assert.equal((await worker(workerReq())).status,401);assert.deepEqual(actions(),[]);
  assert.equal(calls.length,1);assert.equal(calls[0].path,'/rest/v1/rpc/claim_tiktok_worker_ticket');
});
test('legacy worker key and service/user bearer alone no longer authorize a job',async()=>{
  const r=await worker(new Request('https://edge.test',{method:'POST',headers:{'Content-Type':'application/json','x-flowgen-tiktok-worker':'a'.repeat(64),Authorization:'Bearer private-service-fixture'},body:JSON.stringify({user_id:uid,connection_id:cid})}));
  assert.equal(r.status,401);assert.equal(calls.length,0);
});
test('worker ignores caller account IDs and returns only a generic queue-safe receipt',async()=>{
  scenario.noJob=true;
  const r=await worker(workerReq({user_id:'attacker',connection_id:'attacker'}));
  assert.equal(r.status,200);assert.deepEqual(await r.json(),{ok:true});
  const c=calls.find(c=>c.body?.p_action==='acquire');assert.equal(c.body.p_uid,uid);assert.equal(c.body.p_data.connection_id,cid);
  assert.deepEqual(calls[0].body,{p_ticket:'a'.repeat(64)});assert.equal(calls[0].headers.get('Authorization'),'Bearer private-service-fixture');assert.equal(calls[0].redirect,'error');
});
test('changed or replayed worker ticket cannot produce another poll or send',async()=>{
  scenario.noJob=true;
  assert.equal((await worker(workerReq({ticket:'b'.repeat(64)}))).status,401);
  assert.equal((await worker(workerReq())).status,200);
  const n=actions().length;assert.equal((await worker(workerReq())).status,401);assert.equal(actions().length,n);assert.equal(sends().length,0);
});
test('worker errors never expose private diagnostics in pg_net responses',async()=>{
  scenario.rpcError='acquire';scenario.rpcMessage='private-token-comment-fixture';
  const r=await worker(workerReq());assert.equal(r.status,503);assert.deepEqual(await r.json(),{error:'Worker unavailable'});assert.equal(sends().length,0);
});
test('worker reads only chosen owned posts then generates and sends one safe job',async()=>{
  job.state='queued';assert.equal((await worker(workerReq())).status,200);assert.equal(sends().length,1);assert.equal(calls.filter(c=>c.path==='/functions/v1/tiktok-reply-ai').length,1);const c=calls.find(c=>c.body?.p_action==='ingest');assert.equal(c.body.p_data.comments[0].video_id,'1001');assert.equal(job.state,'sent');
});
test('review mode never publishes even if AI labels safe',async()=>{
  campaign.mode='review';job.state='queued';assert.equal((await worker(workerReq())).status,200);assert.equal(sends().length,0);assert.equal(job.state,'review');
});
test('sensitive comments skip inference and publication into human review',async()=>{
  job.comment_text='Saya minta refund karena alergi obat';job.state='queued';assert.equal((await worker(workerReq())).status,200);assert.equal(sends().length,0);assert.equal(calls.some(c=>c.path==='/functions/v1/tiktok-reply-ai'),false);assert.equal(job.state,'review');
});
test('unsafe/ambiguous AI classification keeps the reply in review',async()=>{
  scenario.safe=false;job.state='queued';assert.equal((await worker(workerReq())).status,200);assert.equal(sends().length,0);
});
test('AI failure gets manual review and backoff, not repeated inference',async()=>{
  scenario.aiError=true;job.state='queued';assert.notEqual((await worker(workerReq())).status,200);assert.equal(job.state,'review');assert.equal(actions().includes('defer'),true);assert.equal(sends().length,0);
});
const aiReq=()=>new Request('https://edge.test',{method:'POST',headers:{'Content-Type':'application/json','x-flowgen-internal':'private-service-fixture'},body:JSON.stringify({user_id:uid,connection_id:cid,lease,job_id:jid})});
test('internal AI is ownership/lease scoped, shares quota, never receives account tokens in prompt',async()=>{
  const r=await ai(aiReq());assert.equal(r.status,200);assert.equal(inference().length,1);const prompt=JSON.stringify(inference()[0].body.messages);assert.ok(prompt.includes('auto_safe'));assert.ok(!prompt.includes('private-'));assert.deepEqual(calls.find(c=>c.path.endsWith('/claim_tiktok_reply_usage')).body,{p_user_id:uid});assert.equal(actions().includes('draft_save'),true);
});
test('internal AI defaults missing safety flag to review and has a separate sensitive-output gate',async()=>{
  scenario.safe=null;scenario.reply='Hubungi whatsapp 12345678';const r=await ai(aiReq());assert.equal((await r.json()).safe,false);
});
test('AI quota and lease failure prevent paid inference',async()=>{
  scenario.quota=false;assert.equal((await ai(aiReq())).status,429);assert.equal(inference().length,0);
  scenario={rpcError:'ai_context',rpcMessage:'invalid_lease'};assert.equal((await ai(aiReq())).status,409);assert.equal(inference().length,0);
});
test('disconnect drops local data before remote revoke; no token in client response',async()=>{
  const r=await connect(req('disconnect',{confirmed:true}));assert.equal(r.status,200);assert.deepEqual(actions(),['pause','configuration','disconnect']);assert.ok(!(await r.text()).includes('private-'));assert.equal(calls.at(-1).path.endsWith('/oauth2/revoke/'),true);
});
