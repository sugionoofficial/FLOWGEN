// Isolated SQL/state/RLS tests. pg_net is a queue stub: NO real provider calls.
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { createHash, randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
const db = new PGlite(); let checks = 0;
const ok = (value, name) => { assert.ok(value, name); console.log(`ok ${++checks} - ${name}`); };
await db.exec(`create role anon; create role authenticated; create role service_role;
create schema net;
create table net.http_request_queue(id bigint generated always as identity primary key,url text,headers jsonb,body jsonb);
create function net.http_post(url text,headers jsonb,body jsonb,timeout_milliseconds integer) returns bigint language plpgsql as $$
declare n bigint;begin insert into net.http_request_queue(url,headers,body) values(url,headers,body) returning id into n;return n;end$$;
`);
await db.exec(readFileSync(new URL('../supabase/migrations/20261207152715_maxadz_accounts.sql', import.meta.url), 'utf8'));
const hostedSchema = process.argv.includes('--hosted-schema');
if (hostedSchema) {
  // Reproduce observed production metadata without modifying production:
  // active-only lowercase uniqueness, nullable sessions, different defaults.
  await db.exec(`alter table public.maxadz_accounts drop constraint maxadz_accounts_email_key;
    create unique index maxadz_accounts_active_email_key on public.maxadz_accounts(lower(email)) where is_active;
    alter table public.maxadz_accounts
      alter column label drop default, alter column is_active set default true,
      alter column access_token drop not null, alter column access_token drop default,
      alter column refresh_token drop not null, alter column refresh_token drop default,
      alter column token_expires_at drop not null, alter column token_expires_at drop default,
      alter column last_error drop not null, alter column last_error drop default;`);
}
await db.exec(readFileSync(new URL('../supabase/migrations/20261210006000_maxadz_verified_import.sql', import.meta.url), 'utf8'));
async function asRole(role, sql, args=[]) {
  await db.exec(`set role ${role}`);
  try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); }
}
const rpc = async (name, args=[]) => (await asRole('service_role',`select public.${name}(${args.map((_,i)=>'$'+(i+1)).join(',')}) r`,args))[0].r;
const row = (email, reported_credits=250) => ({email,reported_credits});
const stage = (source, rows) => rpc('maxadz_import_stage',[source,JSON.stringify(rows)]);
const dispatch = job => rpc('maxadz_import_dispatch',[job]);
const ticket = async job => (await db.query('select q.body->>\'ticket\' token from private.maxadz_import_jobs j join net.http_request_queue q on q.id=j.request_id where j.id=$1',[job])).rows[0].token;
const claim = async job => rpc('maxadz_import_claim',[await ticket(job)]);
const complete = (c, code='ok', balance=415) => rpc('maxadz_import_complete',[c.job_id,c.lease,c.ordinal,code,code==='ok'?'synthetic-access':null,code==='ok'?'synthetic-refresh':null,1200,code==='ok'?balance:null]);
const rejects = async (fn, regex, label) => { await assert.rejects(fn,regex); ok(true,label); };
await db.exec(`insert into public.maxadz_accounts(label,email,password,is_active,points) values
('old one','owner+one@example.test','synthetic-shared-password',true,123),
('old two','owner+two@example.test','synthetic-shared-password',true,456);`);
const before = (await db.query('select to_jsonb(a) row from public.maxadz_accounts a order by id')).rows;
for (const role of ['anon','authenticated']) {
  for (const table of ['maxadz_import_jobs','maxadz_import_entries']) {
    await rejects(asRole(role,`select * from private.${table}`),/permission/,`${role} cannot read ${table}`);
    await rejects(asRole(role,`delete from private.${table}`),/permission/,`${role} cannot change ${table}`);
  }
  for (const [name,args] of [['maxadz_import_stage',[1,JSON.stringify([row('owner+one@example.test')])]],['maxadz_import_dispatch',[randomUUID()]],['maxadz_import_claim',['a'.repeat(64)]],['maxadz_import_complete',[randomUUID(),randomUUID(),1,'ok']]]) {
    await rejects(asRole(role,`select public.${name}(${args.map((_,i)=>'$'+(i+1)).join(',')})`,args),/permission/,`${role} cannot execute ${name}`);
  }
}
await rejects(stage(1,[]),/invalid_import/,'empty imports rejected');
await rejects(stage(1,Array.from({length:201},(_,i)=>row(`x+${i}@example.test`))),/invalid_import/,'bounded to 200 rows');
await rejects(stage(1,[row('bad address')]),/invalid_import/,'invalid email rejected');
await rejects(stage(1,[row('owner+one@example.test',-1)]),/invalid_import/,'invalid credit snapshot rejected');
await rejects(stage(1,[row('owner+one@example.test'),row('OWNER+ONE@example.test')]),/invalid_import/,'case-insensitive duplicates rejected');
await rejects(stage(1,[row('new-only@example.test')]),/source_password_not_consistent/,'source cannot be borrowed from outside approved manifest');
await db.exec("update public.maxadz_accounts set password='different' where id=2");
await rejects(stage(1,[row('owner+one@example.test'),row('owner+two@example.test')]),/source_password_not_consistent/,'inconsistent existing passwords stop import');
await db.exec("update public.maxadz_accounts set password='' where id=2");
await rejects(stage(1,[row('owner+one@example.test'),row('owner+two@example.test')]),/source_password_not_consistent/,'session-only account is not a password source');
await db.exec("update public.maxadz_accounts set password='synthetic-shared-password' where id=2");
const manifest=[row('owner+one@example.test'),row('owner+two@example.test'),row('owner+new1@example.test',999),row('owner+new2@example.test',999)];
const staged=await stage(1,manifest); const job=staged.job_id;
ok(staged.existing===2 && staged.pending===2,'stage preserves existing and keeps new targets out of active pool');
ok((await db.query('select count(*)::int n from public.maxadz_accounts')).rows[0].n===2,'staging inserts no unverified provider account');
ok((await stage(1,manifest)).job_id===job,'duplicate stage request is idempotent');
ok((await stage(1,[...manifest].reverse())).job_id===job,'reordering same manifest cannot repeat login attempts');
await rejects(stage(1,[row('owner+one@example.test'),row('overlap@example.test')]),/another_import_in_progress/,'overlapping imports cannot run concurrently');
await dispatch(job); const firstTicket=await ticket(job);
const queued=(await db.query('select * from net.http_request_queue order by id limit 1')).rows[0];
assert.deepEqual(queued.headers,{'Content-Type':'application/json'});
assert.deepEqual(Object.keys(queued.body),['ticket']);
ok(!JSON.stringify(queued).includes('synthetic-shared-password') && !JSON.stringify(queued).includes('@example.test'),'queue has no password/token/email/account IDs');
const savedTicket=(await db.query('select ticket_hash from private.maxadz_import_jobs where id=$1',[job])).rows[0].ticket_hash;
ok(savedTicket===createHash('sha256').update(firstTicket).digest('hex') && savedTicket!==firstTicket,'ticket stored only as SHA-256 in private table');
await dispatch(job);
ok((await db.query('select count(*)::int n from net.http_request_queue')).rows[0].n===1,'cannot stack duplicate queued tickets');
ok(await rpc('maxadz_import_claim',['f'.repeat(64)])===null,'forged ticket rejected');
const c=await claim(job);
ok(c.email==='owner+new1@example.test' && c.password==='synthetic-shared-password','service receives only one frozen target with approved source credential');
ok(await rpc('maxadz_import_claim',[firstTicket])===null,'ticket consumed atomically and cannot replay');
ok((await dispatch(job)).state==='busy','active lease prevents second worker');
ok(!(await rpc('maxadz_import_complete',[job,randomUUID(),c.ordinal,'ok','fake','fake',1200,999])).accepted,'wrong lease cannot activate an account');
await rejects(rpc('maxadz_import_complete',[job,c.lease,c.ordinal,'ok','valid','',1200,null]),/invalid_verified_result/,'missing live balance never substitutes cached credit');
ok((await complete(c,'ok',37)).accepted,'verified login and actual balance allow insert');
const imported=(await db.query("select * from public.maxadz_accounts where email='owner+new1@example.test'")).rows[0];
ok(imported.points===37 && imported.is_active && imported.password==='synthetic-shared-password','uses observed 37, not reported 999; password stays server-side');
ok(!(await complete(c,'ok',999)).accepted,'completion replay cannot overwrite account');
const c2=await claim(job);await complete(c2,'ok',0);
const zero=(await db.query("select * from public.maxadz_accounts where email='owner+new2@example.test'")).rows[0];
ok(zero.points===0 && !zero.is_active,'valid account with no credit is imported but disabled');
ok((await db.query('select state from private.maxadz_import_jobs where id=$1',[job])).rows[0].state==='completed','finite job completes and stops dispatching');
assert.deepEqual((await db.query('select to_jsonb(a) row from public.maxadz_accounts a where id in (1,2) order by id')).rows,before);
ok(true,'old accounts and their tokens/points/password/flags are unchanged');
ok((await db.query(`select count(*)::int n from private.maxadz_import_entries e
  join private.maxadz_import_jobs j on j.id=e.job_id
  join public.maxadz_accounts a on a.id=e.account_id
  where e.job_id=$1 and e.existing_fingerprint=encode(sha256(convert_to(j.salt::text||'|'||to_jsonb(a)::text,'UTF8')),'hex')`,[job])).rows[0].n===2,
  'private salted fingerprints verify complete old rows without exporting secrets');
const j2=(await stage(1,[row('owner+one@example.test'),row('expired@example.test')])).job_id;
await dispatch(j2);const expired=await ticket(j2);
await db.query("update private.maxadz_import_jobs set ticket_expires_at=now()-interval '1 second' where id=$1",[j2]);
ok(await rpc('maxadz_import_claim',[expired])===null,'expired ticket cannot claim a credential');
await dispatch(j2);const c3=await claim(j2);
await db.query("update private.maxadz_import_jobs set lease_until=now()-interval '1 second' where id=$1",[j2]);
ok(!(await complete(c3)).accepted,'expired lease cannot save tokens or activate');
ok((await dispatch(j2)).state==='halted','uncertain crashed worker is held rather than retried');
const j3=(await stage(1,[row('owner+one@example.test'),row('drift@example.test')])).job_id;
await dispatch(j3);const c4=await claim(j3);
await db.exec("update public.maxadz_accounts set password='changed-after-consent' where id=1");
ok(!(await complete(c4)).accepted,'changed source credential invalidates post-login save');
ok((await db.query("select count(*)::int n from public.maxadz_accounts where email='drift@example.test'")).rows[0].n===0,'source drift cannot create an account under different credentials');
await db.exec("update public.maxadz_accounts set password='synthetic-shared-password' where id=1");
const j4=(await stage(1,[row('owner+one@example.test'),row('r1@example.test'),row('r2@example.test')])).job_id;
await dispatch(j4); await complete(await claim(j4),'rate_limited');
ok((await db.query('select state from private.maxadz_import_jobs where id=$1',[j4])).rows[0].state==='halted','provider rate limit halts entire job, no evasion/retries');
const j5=(await stage(1,[row('owner+one@example.test'),...Array.from({length:4},(_,i)=>row(`auth${i}@example.test`))])).job_id;
await dispatch(j5);for(let i=0;i<3;i++)await complete(await claim(j5),'auth_rejected');
ok((await db.query('select state from private.maxadz_import_jobs where id=$1',[j5])).rows[0].state==='halted','three consecutive failures stop attempts on remaining accounts');
ok((await db.query("select count(*)::int n from private.maxadz_import_entries where job_id=$1 and state='pending'",[j5])).rows[0].n===1,'untested remainder stays pending, not marked connected');
const j6=(await stage(1,[row('owner+one@example.test'),row('race@example.test')])).job_id;
await dispatch(j6);const c6=await claim(j6);
await db.exec("insert into public.maxadz_accounts(label,email,password,points) values('created elsewhere','race@example.test','do-not-change',42)");
await complete(c6);
ok((await db.query("select password,points from public.maxadz_accounts where email='race@example.test'")).rows[0].password==='do-not-change','concurrent insertion preserved, no upsert of other credentials');
const j7=(await stage(1,[row('owner+one@example.test'),row('jobexpired@example.test')])).job_id;
await dispatch(j7); const t7=await ticket(j7);
await db.query("update private.maxadz_import_jobs set expires_at=now()-interval '1 second' where id=$1",[j7]);
ok(await rpc('maxadz_import_claim',[t7])===null,'whole import consent expires even if a ticket is still fresh');
ok((await dispatch(j7)).state==='halted','expired import cannot be rescheduled');
const j8=(await stage(1,[row('owner+one@example.test'),row('challenge@example.test'),row('unattempted@example.test')])).job_id;
await dispatch(j8);const c8=await claim(j8);
ok(!(await rpc('maxadz_import_complete',[j8,null,c8.ordinal,'ok','a','r',1200,5])).accepted,'null lease cannot save a verified result');
await complete(c8,'challenge_required');
ok((await dispatch(j8)).state==='halted','challenge requires manual resolution, never OTP/CAPTCHA bypass');
const j9=(await stage(1,[row('owner+one@example.test'),row('late+created@example.test')])).job_id;
await dispatch(j9);
await db.exec("insert into public.maxadz_accounts(label,email,password,points) values('added after staging','late+created@example.test','do-not-login',1)");
ok(await claim(j9)===null,'late-existing account is skipped before a provider login');
ok((await db.query("select state,attempts from private.maxadz_import_entries where job_id=$1 and ordinal=2",[j9])).rows[0].attempts===0,
  'late-existing preservation consumes no password attempt');
ok((await dispatch(j9)).state==='completed','all-skipped job finishes without launching more work');
// A full-size synthetic manifest never includes real emails or passwords.
const full=[row('owner+one@example.test'),...Array.from({length:165},(_,i)=>row(`batch+${i}@example.test`))];
const large=await stage(1,full);await dispatch(large.job_id);
for(let i=0;i<165;i++)await complete(await claim(large.job_id),'ok',i+1);
ok((await db.query('select state from private.maxadz_import_jobs where id=$1',[large.job_id])).rows[0].state==='completed','166-row synthetic import drains exactly its finite approved manifest');
ok((await db.query("select count(*)::int n from private.maxadz_import_entries where job_id=$1 and attempts>1",[large.job_id])).rows[0].n===0,'at most one login attempt per entry');
console.log(`PASS ${checks} MaxAdz import SQL/state/RLS checks (${hostedSchema?'hosted partial-index':'historical schema'}; offline, no provider requests)`);
await db.close();
