// Synthetic credentials and mocked HTTP only. No accounts/provider traffic.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createImportHandler } from './index.ts';
import { encryptMaxAdzPassword } from '../_shared/maxadz-password.ts';
const ticket = 'a'.repeat(64);
const sourcePassword = 'synthetic-secret-not-a-real-password';
const sourceEmail = 'owner+fixture@example.test';
const TEST_KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(7)));
const sourceEncrypted = await encryptMaxAdzPassword(sourcePassword, TEST_KEY);
function setup(options: Record<string, unknown> = {}) {
  const calls: { url: string; init: RequestInit; body: Record<string, unknown> | null }[] = [], delays: number[] = [];
  const json = (data: unknown, status=200) => new Response(JSON.stringify(data),{status,headers:{'Content-Type':'application/json'}});
  const handle = createImportHandler({
    env: name => name==='SUPABASE_URL'?'https://fixture.supabase.co':name==='SUPABASE_SERVICE_ROLE_KEY'?'synthetic-service-key':name==='MAXADZ_PASSWORD_ENCRYPTION_KEY'||name==='MAXADZ_TOKEN_ENCRYPTION_KEY'?TEST_KEY:undefined,
    delay: async ms => { delays.push(ms); },
    fetch: (async (url: string | URL | Request, init: RequestInit = {}) => {
      const href=String(url), body=init.body?JSON.parse(String(init.body)):null; calls.push({url:href,init,body});
      if(href.endsWith('/rpc/maxadz_import_claim')) {
        if(options.claimFailure) return json({error:sourcePassword},500);
        return json(options.noClaim?null:{job_id:'00000000-0000-4000-8000-000000000001',lease:'00000000-0000-4000-8000-000000000002',ordinal:1,email:sourceEmail,password_encrypted:sourceEncrypted});
      }
      if(href.endsWith('/auth/email/login')) {
        if(options.envelopeCode) return json({code:options.envelopeCode,msg:''});
        if(options.networkError) throw new Error('must never leak '+sourcePassword);
        if(options.loginStatus) return json({code:options.loginStatus,msg:options.message||sourcePassword},Number(options.loginStatus));
        return json({code:0,data:options.login ?? {accessToken:'synthetic-access',refreshToken:'synthetic-refresh',expiresIn:3600}});
      }
      if(href.endsWith('/points/balance')) {
        if(options.balanceFailure) return json({error:sourcePassword},500);
        return json({code:0,data:{balance:options.balance??'415'}});
      }
      if(href.endsWith('/rpc/maxadz_import_complete')) {
        if(options.saveFailure) return json({error:sourcePassword},500);
        return json({accepted:!options.rejectedSave,halted:options.halted===true,state:'imported'});
      }
      throw new Error('Unexpected destination');
    }) as typeof fetch,
  });
  const run = (data: unknown = {ticket}, method='POST') => handle(new Request('https://fixture.supabase.co/functions/v1/maxadz-import-worker',{
    method,...(method==='GET'?{}:{body:JSON.stringify(data)})}));
  return {run,calls,delays,result:()=>calls.find(c=>c.url.endsWith('/rpc/maxadz_import_complete'))?.body};
}
test('invalid tickets, methods and arbitrary job/credential payloads never make network calls',async()=>{
  for(const data of [{},{ticket:'x'},{ticket,email:sourceEmail},{ticket,password_encrypted:sourceEncrypted},{ticket,job_id:'arbitrary'},[]]){
    const f=setup(); assert.equal((await f.run(data)).status,400); assert.equal(f.calls.length,0);
  }
  const f=setup();assert.equal((await f.run({},'GET')).status,405);assert.equal(f.calls.length,0);
});
test('valid-looking but unauthorized/replayed/expired ticket never contacts provider',async()=>{
  const f=setup({noClaim:true}); assert.equal((await f.run()).status,401);assert.equal(f.calls.length,1);
});
test('only fixed login and live balance endpoints; safe body contains no credentials',async()=>{
  const f=setup();const response=await f.run();const body=await response.text();
  assert.equal(response.status,200);assert.deepEqual(JSON.parse(body),{processed:1,halted:false});
  assert.equal(response.headers.get('Cache-Control'),'no-store');
  for(const forbidden of [sourcePassword,sourceEmail,'synthetic-access','synthetic-refresh','synthetic-service-key'])assert.ok(!body.includes(forbidden));
  assert.deepEqual(f.calls.map(c=>new URL(c.url).pathname),['/rest/v1/rpc/maxadz_import_claim','/api/auth/email/login','/api/points/balance','/rest/v1/rpc/maxadz_import_complete']);
  assert.deepEqual(f.calls[1].body,{email:sourceEmail,password:sourcePassword});
  for(const c of f.calls){ assert.equal(new URL(c.url).search,'');assert.equal(c.init.redirect,'error'); }
  assert.deepEqual(f.delays,[2000]);assert.equal(f.result()?.p_balance,415);assert.equal(f.result()?.p_code,'ok');assert.match(String(f.result()?.p_access),/^enc:v1:/);assert.match(String(f.result()?.p_refresh),/^enc:v1:/);assert.ok(!String(f.result()?.p_access).includes('synthetic-access'));
  assert.equal(f.calls[2].init.headers && new Headers(f.calls[2].init.headers).get('Authorization'),'Bearer synthetic-access');
});
for(const [status,code] of [[401,'auth_rejected'],[403,'challenge_required'],[429,'rate_limited'],[500,'upstream_error']] as const){
  test(`provider ${status} is sanitized and never retried/activated`,async()=>{
    const f=setup({loginStatus:status});const res=await f.run();const body=await res.text();
    assert.equal(f.result()?.p_code,code);assert.ok(!('p_access' in (f.result()||{})));
    assert.equal(f.calls.filter(c=>c.url.endsWith('/auth/email/login')).length,1);
    assert.equal(f.calls.filter(c=>c.url.endsWith('/points/balance')).length,0);
    assert.ok(!body.includes(sourcePassword));assert.deepEqual(f.delays,[2000]);
  });
}
test('network error does not leak its message, replay login or invent a balance',async()=>{
  const f=setup({networkError:true});const body=await (await f.run()).text();
  assert.equal(f.result()?.p_code,'network_error');assert.ok(!body.includes(sourcePassword));assert.ok(!('p_balance' in (f.result()||{})));
});
test('successful login alone is not enough; balance failure saves no token/account',async()=>{
  const f=setup({balanceFailure:true});await f.run();assert.equal(f.result()?.p_code,'upstream_error');
  assert.ok(!('p_access' in (f.result()||{})));assert.ok(!('p_balance' in (f.result()||{})));
});
test('zero balance is explicit, not replaced by a cached/imported credit figure',async()=>{
  const f=setup({balance:0});await f.run();assert.equal(f.result()?.p_balance,0);assert.equal(f.result()?.p_code,'ok');
});
test('invalid balance formats are never treated as verified credit',async()=>{
  for(const balance of ['','415 credits',-1,1.5,'Infinity',1000000001,{}]){
    const f=setup({balance});await f.run();assert.equal(f.result()?.p_code,'invalid_response');
  }
});
test('invalid token or a different provider identity stops without activation',async()=>{
  for(const login of [{},{accessToken:''},{accessToken:'header\r\ninjection'},{accessToken:'valid',email:'other@example.test'},{accessToken:'valid',refreshToken:{}}]){
    const f=setup({login});await f.run();assert.equal(f.result()?.p_code,'invalid_response');
    assert.equal(f.calls.filter(c=>c.url.endsWith('/points/balance')).length,0);
  }
});
test('claim/database failures are opaque and do not expose DB credential echoes',async()=>{
  const f=setup({claimFailure:true});const r=await f.run();assert.equal(r.status,503);assert.ok(!(await r.text()).includes(sourcePassword));assert.equal(f.calls.length,1);
});
test('uncertain save and revoked lease do not claim connection success or retry',async()=>{
  for(const options of [{saveFailure:true},{rejectedSave:true}]){
    const f=setup(options);const r=await f.run();assert.notEqual(r.status,200);assert.ok(!(await r.text()).includes(sourcePassword));
    assert.equal(f.calls.filter(c=>c.url.endsWith('/rpc/maxadz_import_complete')).length,1);
  }
});
test('provider challenge text stops with a fixed code instead of executing any requested action',async()=>{
  const f=setup({loginStatus:400,message:'CAPTCHA verification code required; '+sourcePassword});await f.run();
  assert.equal(f.result()?.p_code,'challenge_required');assert.equal(f.calls.length,3);
});

test('HTTP 200 rate/challenge envelopes halt just like HTTP 429/403',async()=>{
  for(const [envelopeCode,code] of [[429,'rate_limited'],[403,'challenge_required']]){
    const f=setup({envelopeCode});await f.run();assert.equal(f.result()?.p_code,code);
    assert.equal(f.calls.filter(c=>c.url.endsWith('/points/balance')).length,0);
  }
});
test('oversized public requests are bounded before any database/provider call',async()=>{
  const f=setup();assert.equal((await f.run({ticket:'a'.repeat(5000)})).status,400);assert.equal(f.calls.length,0);
});
