// Isolated PostgreSQL tests: synthetic credentials only; no provider calls.
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
const db = new PGlite();
await db.exec('create role anon; create role authenticated; create role service_role;');
await db.exec(readFileSync('supabase/migrations/20261207152715_maxadz_accounts.sql','utf8'));
await db.exec('create table public.maxadz_records(record_id text primary key, account_id bigint, status integer, result_url text);');
await db.exec("insert into public.maxadz_accounts(email,password,is_active,points) values ('cached-low@test.invalid','synthetic',true,1),('fifty@test.invalid','synthetic',true,50),('pending@test.invalid','synthetic',true,100),('unknown@test.invalid','synthetic',true,null);");
await db.exec(readFileSync('supabase/migrations/20261216000000_maxadz_credit_failover.sql','utf8'));
assert.equal((await db.query('select count(*)::int n from public.maxadz_accounts')).rows[0].n,4,'migration must not delete cached-low accounts');
async function asRole(role,sql,args=[]) {
  await db.exec(`set role ${role}`);
  try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); }
}
const rpc = async (name,args=[]) => (await asRole('service_role',`select public.maxadz_${name}(${args.map((_,i)=>'$'+(i+1)).join(',')}) r`,args))[0].r;
const claim = (excluded=[]) => rpc('claim_generation',[excluded]);
const credit = (c,n) => rpc('generation_credit',[c.account.id,c.lease,n]);
const release = (c,uncertain=false) => rpc('release_generation',[c.account.id,c.lease,uncertain]);
const account = async id => (await db.query('select * from public.maxadz_accounts where id=$1',[id])).rows[0];
for(const role of ['anon','authenticated']) {
  for(const [name,args] of [['claim_generation',[[]]],['generation_credit',[1,randomUUID(),0]],['release_generation',[1,randomUUID(),false]]]) {
    await assert.rejects(asRole(role,`select public.maxadz_${name}(${args.map((_,i)=>'$'+(i+1)).join(',')})`,args),/permission/);
  }
  await assert.rejects(asRole(role,'select * from private.maxadz_generation_leases'),/permission/);
}
const a=await claim(), b=await claim();
assert.equal(a.account.id,1); assert.equal(b.account.id,2,'active lease prevents selecting same account');
await assert.rejects(rpc('generation_credit',[1,randomUUID(),0]),/invalid_generation_lease/);
await assert.rejects(credit(a,null),/invalid_balance/);
await assert.rejects(credit(a,-1),/invalid_balance/);
await credit(a,49);
assert.equal((await account(1)).is_active,false);
assert.ok(await account(1),'leased account retained until release');
await release(a); assert.equal(await account(1),undefined,'fresh 49 physically deleted');
await credit(b,50); await release(b); assert.equal((await account(2)).is_active,true,'50 remains eligible');
await db.exec("insert into public.maxadz_records values('pending',3,0,null),('null-status',3,null,null);");
const c=await claim([2]); assert.equal(c.account.id,3);
await credit(c,0); await release(c);
assert.equal((await account(3)).credit_retiring,true,'pending credentials retained');
const d=await claim([2]); assert.equal(d.account.id,4,'retired account never selected');
await release(d); assert.equal((await account(4)).points,null,'unknown balance unchanged');
await db.exec("update public.maxadz_records set status=1,result_url='https://result.test/video' where record_id='pending';");
assert.ok(await account(3),'one unknown task still retains credentials');
await db.exec("update public.maxadz_records set status=2 where record_id='null-status';");
assert.equal(await account(3),undefined,'last terminal status deletes drained account');
assert.equal((await db.query("select result_url from public.maxadz_records where record_id='pending'")).rows[0].result_url,'https://result.test/video','history survives deletion');
const e=await claim([4]); await credit(e,10); await release(e,true);
assert.equal((await account(2)).status,'submit_unknown');
assert.equal((await account(2)).credit_retiring,false,'ambiguous submit prevents deletion');
assert.equal(await claim([4]),null,'uncertain account cannot be reused automatically');
await db.exec("update public.maxadz_accounts set is_active=true,status='active' where id=2;");
const f=await claim([4]);
await db.exec("update private.maxadz_generation_leases set expires_at=now()-interval '1 second';");
await assert.rejects(credit(f,0),/invalid_generation_lease/);
const g=await claim([4]); assert.equal(g.account.id,2); assert.notEqual(g.lease,f.lease);
await release(f); assert.ok((await db.query('select * from private.maxadz_generation_leases where account_id=2')).rows[0],'stale release cannot free new lease');
await release(g);
console.log('PASS: credit threshold, atomic lease exclusion, stale leases, private RPC/RLS, pending drain, uncertain submit and history preservation');
await db.close();
