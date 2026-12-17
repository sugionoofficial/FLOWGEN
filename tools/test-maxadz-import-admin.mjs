// Staff CSV import RPCs: isolated PostgreSQL and a stubbed pg_net queue; no provider calls.
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';

const db = new PGlite(); let checks = 0;
const ok = (value, name) => { assert.ok(value, name); console.log(`ok ${++checks} - ${name}`); };
const [admin, owner, ordinary] = Array.from({ length: 3 }, () => randomUUID());
await db.exec(`
  create role anon; create role authenticated; create role service_role;
  create schema auth; create schema private; create schema net;
  create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
  create table public.user_roles(user_id uuid primary key,role text);
  create function private.has_staff_role() returns boolean language sql stable security definer set search_path='' as $$
    select exists(select 1 from public.user_roles where user_id=auth.uid() and role in ('admin','owner')) $$;
  grant usage on schema public,private,auth to authenticated;
  grant execute on function private.has_staff_role() to authenticated;
  create table net.http_request_queue(id bigint generated always as identity primary key,url text,headers jsonb,body jsonb);
  create function net.http_post(url text,headers jsonb,body jsonb,timeout_milliseconds integer) returns bigint language plpgsql as $$
  declare n bigint; begin insert into net.http_request_queue(url,headers,body) values(url,headers,body) returning id into n; return n; end $$;
`);
const migration = name => readFileSync(new URL(`../supabase/migrations/${name}`, import.meta.url), 'utf8');
await db.exec(migration('20261207152715_maxadz_accounts.sql'));
if (process.argv.includes('--hosted-schema')) {
  await db.exec(`alter table public.maxadz_accounts drop constraint maxadz_accounts_email_key;
    create unique index maxadz_accounts_active_email_key on public.maxadz_accounts(lower(email)) where is_active;
    alter table public.maxadz_accounts alter column label drop default, alter column is_active set default true,
      alter column access_token drop not null, alter column access_token drop default,
      alter column refresh_token drop not null, alter column refresh_token drop default,
      alter column token_expires_at drop not null, alter column token_expires_at drop default,
      alter column last_error drop not null, alter column last_error drop default;`);
}
await db.exec(migration('20261210006000_maxadz_verified_import.sql'));
await db.exec(migration('20261216010000_maxadz_import_admin.sql'));
await db.query('insert into public.user_roles values ($1,$2),($3,$4),($5,$6)', [admin,'admin',owner,'owner',ordinary,'user']);
await db.exec(`insert into public.maxadz_accounts(label,email,password,is_active,status,points,access_token,refresh_token) values
  ('Source','owner@example.test','synthetic-shared-password',true,'active',250,'synthetic-access','synthetic-refresh'),
  ('Inactive','inactive@example.test','synthetic-shared-password',false,'active',100,'',''),
  ('Session','session@example.test','',true,'active',100,'synthetic-session',''),
  ('Warning','warning@example.test','synthetic-shared-password',true,'submit_unknown',100,'','');`);

async function asRole(role, uid, sql, args=[]) {
  await db.exec(`set role ${role}`);
  if (uid !== undefined) await db.query("select set_config('request.jwt.claim.sub',$1,false)", [uid ?? '']);
  try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); }
}
const rpc = async (uid, name, args=[]) => (await asRole('authenticated',uid,`select public.${name}(${args.map((_,i)=>'$'+(i+1)).join(',')}) r`,args))[0].r;
const sources = uid => rpc(uid,'maxadz_import_admin_sources');
const start = (uid, source, rows, consent=true) => rpc(uid,'maxadz_import_admin_start',[source,JSON.stringify(rows),consent]);
const status = (uid, job) => rpc(uid,'maxadz_import_admin_status',[job]);
const row = (email, reported_credits=300) => ({ email, reported_credits });
const manifest = [row('owner@example.test'),row('new@example.test',999)];
const queue = async () => (await db.query('select * from net.http_request_queue order by id')).rows;
const rejects = async (fn, regex, label) => { await assert.rejects(fn,regex); ok(true,label); };

for (const [name,args] of [['maxadz_import_admin_sources',[]],['maxadz_import_admin_status',[randomUUID()]],['maxadz_import_admin_start',[1,JSON.stringify(manifest),true]]]) {
  await rejects(() => asRole('anon',undefined,`select public.${name}(${args.map((_,i)=>'$'+(i+1)).join(',')})`,args),/permission denied/,`anon cannot execute ${name}`);
}
await rejects(() => sources(ordinary),/staff_required/,'ordinary authenticated users cannot list sources');
await rejects(() => start(ordinary,1,manifest),/staff_required/,'ordinary authenticated users cannot start imports');
await rejects(() => status(ordinary,randomUUID()),/staff_required/,'ordinary authenticated users cannot inspect import status');
await rejects(() => sources(null),/staff_required/,'missing session cannot list sources');
const eligible = await sources(admin);
assert.deepEqual(eligible,[{id:1,label:'Source',email:'owner@example.test'}]);
ok(true,'admin sees only active password-backed sources, not inactive/session/warning accounts');
ok(!JSON.stringify(eligible).includes('synthetic-') && !JSON.stringify(eligible).includes('password'),'source response never includes passwords or tokens');
assert.deepEqual(await sources(owner),eligible); ok(true,'owner has the same staff access');
await rejects(() => start(admin,1,manifest,false),/consent_required/,'explicit consent is mandatory');
await rejects(() => start(admin,1,[row('new@example.test')]),/source_password_not_consistent/,'source cannot be borrowed outside the manifest');
await rejects(() => start(admin,2,[row('inactive@example.test'),row('new@example.test')]),/invalid_source_account/,'inactive sources cannot start imports');
await rejects(() => start(admin,1,[{...row('owner@example.test'),password:'synthetic-secret'}]),/invalid_import/,'credential fields are rejected by the staff RPC');
await rejects(() => start(admin,1,[null]),/invalid_import/,'non-object rows are rejected safely');
await rejects(() => start(admin,1,[row('owner@example.test'),row('OWNER@example.test')]),/invalid_import/,'case-insensitive duplicate rows are rejected');
await rejects(() => start(admin,1,[]),/invalid_import/,'empty manifests are rejected');
await rejects(() => status(admin,randomUUID()),/import_not_found/,'unknown job IDs are not exposed as empty status');
ok((await queue()).length===0,'invalid requests never queue provider work');

const started = await start(admin,1,manifest);
assert.equal(started.state,'running'); assert.equal(started.total,2); assert.equal(started.existing,1); assert.equal(started.pending,1); assert.equal(started.already_staged,false);
ok(true,'valid staff start stages and dispatches once, preserving the existing source');
const firstQueue = await queue();
assert.equal(firstQueue.length,1); assert.deepEqual(Object.keys(firstQueue[0].body),['ticket']);
assert.match(firstQueue[0].body.ticket,/^[a-f0-9]{64}$/);
ok(!JSON.stringify(firstQueue).includes('example.test') && !JSON.stringify(firstQueue).includes('synthetic-'),'queue contains only a one-use ticket, never account data or credentials');
const repeated = await start(owner,1,[...manifest].reverse());
assert.equal(repeated.job_id,started.job_id); assert.equal(repeated.already_staged,true); assert.equal((await queue()).length,1);
ok(true,'identical manifests replay status without stacking tickets');
await rejects(() => start(admin,1,[row('owner@example.test'),row('another@example.test')]),/another_import_in_progress/,'a second unfinished manifest cannot overlap');
const statusBefore = await status(admin,started.job_id);
assert.deepEqual(Object.keys(statusBefore).sort(),['existing','failed','imported','job_id','last_code','no_credit','pending','state','total','unknown','verified_credits','verifying'].sort());
ok(!JSON.stringify(statusBefore).includes('synthetic-') && !JSON.stringify(statusBefore).includes('example.test'),'status exposes counts and state only');

const claim = (await asRole('service_role',undefined,'select public.maxadz_import_claim($1) r',[firstQueue[0].body.ticket]))[0].r;
assert.equal(claim.email,'new@example.test');
await asRole('service_role',undefined,'select public.maxadz_import_complete($1,$2,$3,$4) r',[claim.job_id,claim.lease,claim.ordinal,'rate_limited']);
const halted = await status(owner,started.job_id);
assert.equal(halted.state,'halted'); assert.equal(halted.last_code,'rate_limited'); assert.equal(halted.failed,1); assert.equal(halted.pending,0);
ok(true,'provider rate limit is visible as halted without exposing provider details');
const replayHalted = await start(admin,1,manifest);
assert.equal(replayHalted.state,'halted'); assert.equal(replayHalted.already_staged,true); assert.equal((await queue()).length,1);
ok(true,'replaying a halted manifest never retries or revives it');
const attempts = (await db.query('select attempts from private.maxadz_import_entries where job_id=$1 and ordinal=2',[started.job_id])).rows[0].attempts;
assert.equal(attempts,1); ok(true,'halted account retains exactly one attempt');
const untouched = (await db.query('select label,email,password,points,access_token,refresh_token from public.maxadz_accounts where id=1')).rows[0];
assert.deepEqual(untouched,{label:'Source',email:'owner@example.test',password:'synthetic-shared-password',points:250,access_token:'synthetic-access',refresh_token:'synthetic-refresh'});
ok(true,'existing source credentials and balance are unchanged');
const allExisting = await start(admin,1,[row('owner@example.test')]);
assert.equal(allExisting.state,'completed'); assert.equal(allExisting.pending,0); assert.equal(allExisting.existing,1); assert.equal((await queue()).length,1);
ok(true,'an all-existing manifest completes without dispatching provider work');
console.log(`PASS ${checks} MaxAdz staff import RPC checks (${process.argv.includes('--hosted-schema') ? 'hosted partial-index' : 'historical schema'}; offline)`);
await db.close();
