// Real PostgreSQL (PGlite), entirely local: no production users/payments/files.
// Regression for the "free for everyone" contract (langganan dihapus):
// every signed-in user may generate/store anything they own, account limits are
// gone, and the payment/plan RPCs no longer exist.
// npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
// node tools/test-free-access.mjs
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
const db = new PGlite();
const [user, other, admin] = Array.from({ length: 3 }, () => randomUUID());
let checks = 0;
function ok(condition, message) { assert.ok(condition, message); console.log(`ok ${++checks} - ${message}`); }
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
for (const name of [
  '20261129160000_staff_subscription_management.sql',
  '20261210000000_subscription_transfer_checkout.sql',
  '20261210001000_free_flow_access.sql',
  '20261210010000_admin_subscription_read_contract.sql',
  '20261221090000_free_access_no_subscription.sql',
  '20261221091000_free_access_edge_compat.sql',
]) await db.exec(readFileSync(new URL(`../supabase/migrations/${name}`, import.meta.url), 'utf8'));
await db.query('insert into auth.users(id,email) values ($1,$2),($3,$4),($5,$6)', [user, 'free@test.invalid', other, 'other@test.invalid', admin, 'admin@test.invalid']);
await db.query("insert into user_roles values ($1,'admin')", [admin]);
async function asUser(uid, sql, args = []) {
  await db.exec('set role authenticated');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [uid ?? '']);
  try { return (await db.query(sql, args)).rows; } finally { await db.exec('reset role'); }
}
async function fails(uid, sql, args, message) {
  await assert.rejects(asUser(uid, sql, args)); ok(true, message);
}
// --- Semua jenis generate terbuka untuk setiap pengguna yang login. ---
const meta = (extra = {}) => JSON.stringify({ provider: 'google_flow', account_slot: 0, task_id: randomUUID(), ...extra });
for (const [label, metadata] of [
  ['Google Flow', meta()],
  ['MaxAdz', meta({ provider: 'maxadz' })],
  ['Bulk Flow', meta({ bulk_parent: 'bulk-local' })],
  ['Skill character sheet', meta({ skill: 'character_sheet' })],
]) {
  await asUser(user, "insert into generation_history(user_id,generation_type,metadata) values($1,'image',$2)", [user, metadata]);
  ok(true, `free user can create ${label} generation history`);
}
// --- Batas akun Google Flow hilang (null = tanpa batas) untuk semua. ---
ok((await asUser(user, 'select google_flow_account_limit() as n'))[0].n === null, 'free user has unlimited Google Flow account limit');
ok((await asUser(other, 'select google_flow_account_limit() as n'))[0].n === null, 'every account has unlimited Google Flow account limit');
await assert.rejects(asUser(null, 'select google_flow_account_limit()'), /AUTH_REQUIRED/);
ok(true, 'anonymous account limit still requires auth');
// --- Penyimpanan hasil generate terbuka untuk pemiliknya. ---
const task = JSON.parse(meta()).task_id;
await asUser(user, "insert into storage.objects(bucket_id,name) values('generation-results',$1)", [`${user}/${task}/image.jpg`]);
ok(true, 'free user can upload generation results for own task');
await asUser(user, "update storage.objects set metadata='{\"size\":1}' where bucket_id='generation-results' and name=$1", [`${user}/${task}/image.jpg`]);
ok(true, 'free user can update own generation results');
// --- Ownership tetap berlaku (bukan bagian langganan). ---
await fails(other, "insert into generation_history(user_id,generation_type,metadata) values($1,'image',$2)", [user, meta()], 'users still cannot write other users history');
await fails(other, "insert into storage.objects(bucket_id,name) values('generation-results',$1)", [`${user}/${task}/hack.jpg`], 'users still cannot write other users storage paths');
ok((await asUser(other, 'select * from generation_history where user_id=$1', [user])).length === 0, 'users still cannot read other users history');
// --- Riwayat bebas diubah (tidak ada lagi pembatasan tier). ---
await asUser(user, "update generation_history set metadata=$1 where user_id=$2", [meta({ skill: 'character_sheet' }), user]);
ok(true, 'history rows can be updated without entitlement checks');
// --- RPC pembayaran & pengelolaan paket benar-benar dihapus. ---
for (const rpc of [
  'select public.create_subscription_payment(null)',
  'select public.submit_subscription_payment(null,null,null,null)',
  'select public.cancel_subscription_payment(null)',
  'select public.admin_review_subscription_payment(null,true)',
  'select public.admin_list_subscription_payments()',
  'select public.admin_manage_subscription(null,null,null,null,null,null)',
]) {
  await fails(user, rpc, [], `dropped RPC stays gone: ${rpc.split('(')[0].split('.').pop()}`);
}
// --- Kompatibilitas edge function lama: baris akses aktif otomatis. ---
const fresh = randomUUID();
await db.query('insert into auth.users(id,email) values ($1,$2)', [fresh, 'fresh@test.invalid']);
const freshRow = (await db.query('select count(*)::int n from public.subscriptions where user_id=$1 and status=$2 and expires_at>now()', [fresh, 'active'])).rows[0];
ok(freshRow.n === 1, 'new users automatically get a perpetual free-access row (edge compat)');
const before = (await db.query('select count(*)::int n from public.subscriptions where user_id=$1', [user])).rows[0].n;
await db.query(`insert into public.subscriptions(user_id, status, started_at, expires_at)
  select u.id,'active',now(),'2099-12-31T00:00:00Z' from auth.users u
   where not exists (select 1 from public.subscriptions s where s.user_id=u.id and s.status='active' and s.expires_at>now())`);
ok((await db.query('select count(*)::int n from public.subscriptions where user_id=$1', [user])).rows[0].n === before, 'backfill rerun never duplicates access rows');
// --- Arsip langganan lama tidak memberi hak istimewa apa pun. ---
ok((await asUser(user, 'select private.has_active_subscription() as ok'))[0].ok === true, 'legacy has_active_subscription() is permissive (defensive)');
// --- Direktori admin (bukan fitur langganan) tetap staff-only. ---
await fails(user, 'select * from public.admin_list_subscription_accounts()', [], 'admin account directory stays staff-only');
console.log(`\n${checks} free-access SQL checks passed; subscriptions are gone, all fixtures local.`);
await db.close();
