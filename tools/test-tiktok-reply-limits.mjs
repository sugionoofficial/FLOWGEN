// Isolated PostgreSQL fixtures. Never connects to production or consumes AI quota.
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
const db = new PGlite();
const user = randomUUID(), other = randomUUID();
let checks = 0;
const ok = (condition, label) => { assert.ok(condition, label); console.log(`ok ${++checks} - ${label}`); };
await db.exec(`create role anon; create role authenticated; create role service_role;
  create schema auth; create schema private; create table auth.users(id uuid primary key);
  grant usage on schema public,private to anon,authenticated,service_role;`);
await db.query('insert into auth.users values ($1),($2)', [user,other]);
await db.exec(readFileSync(new URL('../supabase/migrations/20261210002000_tiktok_reply_limits.sql',import.meta.url),'utf8'));
async function asRole(role, sql, args = []) {
  await db.exec(`set role ${role}`);
  try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); }
}
const claim = async (uid = user) => (await asRole('service_role','select public.claim_tiktok_reply_usage($1) as r',[uid]))[0].r;
for (const role of ['anon','authenticated']) {
  await assert.rejects(asRole(role,'select public.claim_tiktok_reply_usage($1)',[user]));
  ok(true, `${role} cannot invoke quota RPC for any user`);
  for (const table of ['tiktok_reply_usage','tiktok_reply_budget']) {
    await assert.rejects(asRole(role,`select * from private.${table}`));
    await assert.rejects(asRole(role,`delete from private.${table}`));
    ok(true, `${role} cannot inspect or reset ${table}`);
  }
}
await assert.rejects(claim(null)); await assert.rejects(claim(randomUUID()));
ok(true,'null/unknown users rejected');
let result = await claim();
ok(result.allowed && result.remaining===59 && result.daily_limit===60,'service-only claim admits a free user and counts atomically');
for (let i=0; i<3; i++) await claim();
result=await claim();
ok(!result.allowed && result.reason==='user_burst' && result.retry_after>=1 && result.retry_after<=60,'5th request in a minute is blocked');
ok((await db.query('select daily_count from private.tiktok_reply_usage where user_id=$1',[user])).rows[0].daily_count===4,'denied requests do not increment counters');
ok((await claim(other)).allowed,'each user has a separate minute quota');
await db.query("update private.tiktok_reply_usage set window_started_at=now()-interval '61 seconds' where user_id=$1",[user]);
ok((await claim()).allowed,'minute window resets after expiry');
await db.query('update private.tiktok_reply_usage set daily_count=60 where user_id=$1',[user]);
result=await claim();
ok(!result.allowed && result.reason==='user_daily' && result.remaining===0,'daily per-user cap enforced before inference');
ok((await claim(other)).allowed,'one user reaching their daily cap does not block another');
await db.query("update private.tiktok_reply_usage set utc_day=(now() at time zone 'UTC')::date-1,window_started_at=now()-interval '2 minutes' where user_id=$1",[user]);
result=await claim();
ok(result.allowed && result.remaining===59,'UTC date rollover resets per-user daily quota');
await db.exec('update private.tiktok_reply_budget set daily_count=1200');
result=await claim();
ok(!result.allowed && result.reason==='global_daily','shared project ceiling stops runaway AI spending');
await db.exec("update private.tiktok_reply_budget set utc_day=(now() at time zone 'UTC')::date-1");
ok((await claim()).allowed,'UTC rollover resets shared budget');
ok((await db.query("select count(*)::int as n from information_schema.columns where table_schema='private' and table_name in ('tiktok_reply_usage','tiktok_reply_budget') and column_name ~ '(comment|reply_text|token|prompt)' ")).rows[0].n===0,'usage tables contain no comments, prompts, replies or credentials');
ok((await db.query("select bool_and(relrowsecurity) as enabled from pg_class where oid in ('private.tiktok_reply_usage'::regclass,'private.tiktok_reply_budget'::regclass)")).rows[0].enabled,'both private tables have RLS');
await db.query('delete from auth.users where id=$1',[user]);
ok((await db.query('select count(*)::int as n from private.tiktok_reply_usage where user_id=$1',[user])).rows[0].n===0,'account deletion removes its usage record');
console.log(`\n${checks} TikTok draft quota SQL checks passed; all fixtures are local.`);
await db.close();
