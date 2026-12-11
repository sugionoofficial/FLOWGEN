// Real PostgreSQL (PGlite), entirely local: no production users/payments/files.
// npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
// node tools/test-subscriptions.mjs
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
const db=new PGlite();
const [user,other,admin,premium,turbo]=Array.from({length:5},()=>randomUUID());
let checks=0;
function ok(condition,message) { assert.ok(condition,message); console.log(`ok ${++checks} - ${message}`); }
await db.exec(`
  create role anon; create role authenticated; create role service_role;
  create schema auth; create schema private; create schema storage;
  create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
  create table auth.users(id uuid primary key,email varchar(255),created_at timestamptz default now());
  create table public.profiles(id uuid primary key,display_name text);
  create table public.user_roles(user_id uuid,role text);
  create table public.subscription_plans(id uuid primary key,code text,name text,description text,price_amount numeric,currency text,billing_period text,is_active boolean,features jsonb,max_bulk_accounts int);
  create table public.subscriptions(id uuid primary key default gen_random_uuid(),user_id uuid references auth.users(id),plan_id uuid references public.subscription_plans(id),status text,started_at timestamptz,expires_at timestamptz,created_at timestamptz default now(),updated_at timestamptz default now());
  create table public.app_settings(key text primary key,value jsonb,description text);
  create table public.audit_logs(id uuid default gen_random_uuid(),actor_user_id uuid,action text,target_type text,target_id text,details jsonb);
  create table public.generation_history(id uuid primary key default gen_random_uuid(),user_id uuid,provider_id uuid,generation_type text,metadata jsonb,created_at timestamptz default now());
  create table storage.buckets(id text primary key,name text,public boolean,file_size_limit bigint,allowed_mime_types text[]);
  create table storage.objects(id uuid primary key default gen_random_uuid(),bucket_id text,name text,metadata jsonb);
  create function private.has_staff_role() returns boolean language sql stable security definer as $$ select exists(select 1 from public.user_roles where user_id=auth.uid() and role in ('owner','admin')) $$;
  create function private.has_active_subscription() returns boolean language sql stable security definer as $$ select exists(select 1 from public.subscriptions where user_id=auth.uid() and status='active' and expires_at>now()) $$;
  grant usage on schema public,private,auth,storage to authenticated;
  grant select,insert,update,delete on storage.objects,public.generation_history to authenticated;
  grant select on public.subscriptions to authenticated;
  alter table storage.objects enable row level security;
  alter table public.generation_history enable row level security;
  create policy generation_history_requires_subscription on public.generation_history as restrictive for insert to authenticated with check(private.has_active_subscription());
  create policy history_insert_own on public.generation_history for insert to authenticated with check(user_id=auth.uid());
  create policy history_select_own on public.generation_history for select to authenticated using(user_id=auth.uid());
  create policy history_update_own on public.generation_history for update to authenticated using(user_id=auth.uid()) with check(user_id=auth.uid());
  create policy generation_results_requires_subscription on storage.objects as restrictive for insert to authenticated with check(bucket_id<>'generation-results' or private.has_active_subscription());
  create policy generation_results_update_requires_subscription on storage.objects as restrictive for update to authenticated with check(bucket_id<>'generation-results' or private.has_active_subscription());
  create policy storage_owned_insert on storage.objects for insert to authenticated with check(bucket_id='generation-results' and split_part(name,'/',1)=auth.uid()::text);
  create policy storage_owned_select on storage.objects for select to authenticated using(bucket_id='generation-results' and split_part(name,'/',1)=auth.uid()::text);
  create policy storage_owned_update on storage.objects for update to authenticated using(bucket_id='generation-results' and split_part(name,'/',1)=auth.uid()::text) with check(bucket_id='generation-results' and split_part(name,'/',1)=auth.uid()::text);
`);
for(const name of ['20261129160000_staff_subscription_management.sql','20261210000000_subscription_transfer_checkout.sql','20261210001000_free_flow_access.sql']) await db.exec(readFileSync(new URL(`../supabase/migrations/${name}`,import.meta.url),'utf8'));
await db.query('insert into auth.users(id,email) values ($1,$2),($3,$4),($5,$6)',[user,'customer@test.invalid',other,'other@test.invalid',admin,'admin@test.invalid']);
await db.query("insert into user_roles values ($1,'admin')",[admin]);
await db.query("insert into subscription_plans values ($1,'premium','PREMIUM','',25000,'IDR','monthly',true,'[]',10),($2,'turbo','TURBO','',100000,'IDR','monthly',true,'[]',100)",[premium,turbo]);
async function asUser(uid,sql,args=[]) {
  await db.exec('set role authenticated');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)",[uid??'']);
  try { return (await db.query(sql,args)).rows; } finally { await db.exec('reset role'); }
}
async function fails(uid,sql,args,message) {
  await assert.rejects(asUser(uid,sql,args)); ok(true,message);
}
// Reproduce the actual hosted auth email type, rather than masking the RPC
// bug with a text-only fixture. This checks the old function fails first.
await assert.rejects(asUser(admin,'select * from public.admin_list_subscription_accounts()'), error => {
  assert.equal(error.code,'42804');
  assert.match(error.detail || '',/character varying.*text.*column 2/i);
  return true;
});
ok(true,'pre-fix hosted varchar email reproduces SQLSTATE 42804, column 2');
await db.exec(readFileSync(new URL('../supabase/migrations/20261210010000_admin_subscription_read_contract.sql',import.meta.url),'utf8'));
const accounts=uid=>asUser(uid,'select * from public.admin_list_subscription_accounts()');
const subscriptionSnapshot=async()=> (await db.query(`select jsonb_build_object(
  'subscriptions',(select jsonb_agg(to_jsonb(s) order by id) from public.subscriptions s),
  'plans',(select jsonb_agg(to_jsonb(p) order by id) from public.subscription_plans p),
  'payments',(select jsonb_agg(to_jsonb(r) order by id) from public.subscription_payment_requests r)) snapshot`)).rows[0].snapshot;
const beforeRead=await subscriptionSnapshot();
let listed=await accounts(admin);
ok(listed.length===3,'staff can read all accounts with hosted varchar emails');
ok(listed.find(r=>r.user_id===user).email==='customer@test.invalid','email is returned through the declared text contract');
ok(listed.find(r=>r.user_id===user).subscription_status==='none' && listed.find(r=>r.user_id===user).plan_name==='Belum ada paket','missing subscription is a visible none state, not a missing account');
ok(listed.find(r=>r.user_id===user).role==='user' && listed.find(r=>r.user_id===user).display_name==='','missing profile/role uses safe display defaults');
assert.deepEqual(await subscriptionSnapshot(),beforeRead);
ok(true,'reading accounts does not change plans, payments or subscription activation');
await fails(user,'select * from public.admin_list_subscription_accounts()',[],'ordinary users still cannot list other accounts');
await fails(null,'select * from public.admin_list_subscription_accounts()',[],'missing session cannot read the admin account list');
await db.exec('set role anon');
try { await assert.rejects(db.query('select * from public.admin_list_subscription_accounts()'),/permission denied/); }
finally { await db.exec('reset role'); }
ok(true,'anonymous execution remains revoked');
await db.query("insert into public.user_roles values ($1,'owner')",[admin]);
listed=await accounts(admin);
ok(listed.find(r=>r.user_id===admin).role==='owner','Owner is authorized and outranks Admin when both roles exist');
await db.query('update auth.users set email=null where id=$1',[other]);
ok((await accounts(admin)).find(r=>r.user_id===other).email==='','nullable email returns empty text without breaking the entire response');
await db.query('update auth.users set email=$1 where id=$2',['other@test.invalid',other]);
await db.query('delete from user_roles where user_id=$1',[admin]);
await fails(admin,'select * from public.admin_list_subscription_accounts()',[],'revoked staff role cannot use a previously available read RPC');
await db.query("insert into user_roles values ($1,'admin')",[admin]);
const emptyPayments=(await asUser(admin,'select public.admin_list_subscription_payments() r'))[0].r;
assert.deepEqual(emptyPayments,[]);
ok((await db.query('select count(*)::int n from public.subscription_plans where is_active')).rows[0].n===2,'an empty payment review queue does not imply missing subscription packages');
await fails(user,'select public.admin_list_subscription_payments()',[],'payment queue remains staff-only');
const create=async(uid,plan)=> (await asUser(uid,'select public.create_subscription_payment($1) as r',[plan]))[0].r;
const review=async(uid,id,approve,note='')=>(await asUser(uid,'select public.admin_review_subscription_payment($1,$2,$3) as r',[id,approve,note]))[0].r;
async function upload(uid,rid) {
  const path=`${uid}/${rid}/${randomUUID()}.jpg`;
  await asUser(uid,"insert into storage.objects(bucket_id,name,metadata) values('subscription-proofs',$1,'{\"mimetype\":\"image/jpeg\",\"size\":1000}')",[path]);
  return path;
}
const submit=async(uid,id,path)=>(await asUser(uid,'select public.submit_subscription_payment($1,$2,$3,$4) as r',[id,path,'Local test sender','test reference']))[0].r;
await fails(null,'select public.create_subscription_payment($1)',[premium],'checkout requires authentication');
await fails(user,'select public.create_subscription_payment($1)',[premium],'checkout rejects missing recipient instead of inventing a bank');
await db.exec(`update app_settings set value='{"enabled":true,"bank_name":"LOCAL TEST BANK","account_number":"LOCAL-TEST-ONLY","account_holder":"LOCAL TEST","instructions":"Local fixture, not a real recipient"}' where key='subscription_payment'`);
let order=await create(user,premium);
ok(order.amount===25000 && order.duration_days===30,'amount and duration come from the plan, not the client');
ok((await create(user,premium)).id===order.id,'repeated checkout resumes the same request');
await fails(user,'select public.create_subscription_payment($1)',[turbo],'a second open payment cannot be created for a different plan');
await fails(other,'select public.submit_subscription_payment($1,$2,$3)',[order.id,`${other}/fake/a.jpg`,'Other'],'another user cannot submit this payment');
await fails(user,'select public.submit_subscription_payment($1,$2,$3)',[order.id,`${user}/${order.id}/missing.jpg`,'Sender'],'missing proof is rejected');
await fails(user,'select public.admin_review_subscription_payment($1,true)',[order.id],'ordinary user cannot approve payments');
await fails(admin,'select public.admin_review_subscription_payment($1,true)',[order.id],'admin cannot approve a draft without uploaded proof');
await fails(user,"update subscription_payment_requests set status='approved' where id=$1",[order.id],'table permissions prevent direct status tampering');
ok((await asUser(other,'select * from subscription_payment_requests')).length===0,'RLS hides other users payment requests');
const proof=await upload(user,order.id);
await fails(other,"insert into storage.objects(bucket_id,name,metadata) values('subscription-proofs',$1,'{}')",[`${user}/${order.id}/fake.jpg`],'foreign proof uploads are rejected by storage RLS');
await submit(user,order.id,proof);
ok((await db.query('select count(*)::int as n from subscriptions where user_id=$1',[user])).rows[0].n===0,'upload/submission alone never activates a subscription');
ok((await submit(user,order.id,proof)).status==='pending','proof submission retries are idempotent');
ok((await asUser(other,"select * from storage.objects where name=$1",[proof])).length===0,'proofs are private to the owner and staff');
ok((await asUser(admin,"select * from storage.objects where name=$1",[proof])).length===1,'staff can inspect the private proof');
ok((await asUser(user,"update storage.objects set metadata='{}' where name=$1 returning id",[proof])).length===0,'submitted proof bytes cannot be replaced');
await fails(user,'select cancel_subscription_payment($1)',[order.id],'pending payment cannot be cancelled after review starts');
await db.query('update subscription_plans set price_amount=30000 where id=$1',[premium]);
ok((await create(user,premium)).amount===25000,'existing order keeps its price snapshot');
let approved=await review(admin,order.id,true);
ok(approved.status==='approved' && !!approved.activated_until,'admin approval activates and links the subscription');
ok((await review(admin,order.id,true)).activated_until===approved.activated_until,'double approval never extends twice');
const reviewHistory=(await asUser(admin,'select public.admin_list_subscription_payments() r'))[0].r;
ok(reviewHistory.length===1 && reviewHistory[0].status==='approved','review history can be nonempty even when there are no pending payments');
const activatedAccount=(await accounts(admin)).find(r=>r.user_id===user);
ok(activatedAccount.subscription_status==='active' && activatedAccount.plan_name==='PREMIUM','fixed account list displays the existing approved package without granting anything new');
await fails(admin,'select admin_review_subscription_payment($1,false,$2)',[order.id,'wrong'],'a completed decision cannot be overwritten');
order=await create(user,premium); await submit(user,order.id,await upload(user,order.id));
let renewed=await review(admin,order.id,true);
ok(Date.parse(renewed.activated_until)-Date.parse(approved.activated_until)===30*86400000,'same-plan renewal extends existing expiry by exactly 30 days');
order=await create(user,turbo); await submit(user,order.id,await upload(user,order.id));
const upgraded=await review(admin,order.id,true);
ok(Date.parse(upgraded.activated_until)<Date.parse(renewed.activated_until),'changing plan starts a fresh period instead of upgrading old time for free');
order=await create(other,premium); await submit(other,order.id,await upload(other,order.id));
await fails(admin,'select admin_review_subscription_payment($1,false,$2)',[order.id,''],'rejection requires a reason');
ok((await review(admin,order.id,false,'Unmatched local test proof')).status==='rejected','admin rejection records a visible reason');
ok((await db.query('select count(*)::int as n from subscriptions where user_id=$1',[other])).rows[0].n===0,'rejection never activates the package');
ok((await asUser(other,'select google_flow_account_limit() as n'))[0].n===1,'free account has a server account limit of 1');
ok((await asUser(user,'select google_flow_account_limit() as n'))[0].n===null,'Turbo retains unlimited server account limit');
const task=randomUUID(), meta={provider:'google_flow',account_slot:0,task_id:task};
await asUser(other,"insert into generation_history(user_id,generation_type,metadata) values($1,'image',$2)",[other,JSON.stringify(meta)]);
ok(true,'free Google Flow can save generation history');
await asUser(other,"insert into storage.objects(bucket_id,name) values('generation-results',$1)",[`${other}/${task}/image.jpg`]);
ok(true,'free Google Flow result upload is authorized only for its recorded task');
for(const denied of [{...meta,provider:'maxadz'},{...meta,bulk_parent:'bulk-local'},{...meta,skill:'character_sheet'}]) {
 await fails(other,"insert into generation_history(user_id,generation_type,metadata) values($1,'image',$2)",[other,JSON.stringify(denied)],'free account cannot create premium-provider, bulk or Skill history');
}
await fails(other,"insert into generation_history(user_id,generation_type,metadata) values($1,'image',$2)",[user,JSON.stringify(meta)],'free history still enforces ownership');
await fails(other,"insert into storage.objects(bucket_id,name) values('generation-results',$1)",[`${other}/unrecorded/image.jpg`],'free storage does not allow arbitrary unrelated uploads');
await fails(other,"update generation_history set metadata=$1 where user_id=$2",[JSON.stringify({...meta,skill:'character_sheet'}),other],'free history cannot be changed into a Skill task');
ok((await db.query("select public from storage.buckets where id='subscription-proofs'")).rows[0].public===false,'proof bucket is not public');
console.log(`\n${checks} subscription/access SQL checks passed; all fixtures are local.`);
await db.close();
