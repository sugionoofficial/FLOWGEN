// Real PostgreSQL (PGlite), entirely local: no production users/files.
// Regression for ban/Owner backend enforcement (20261225140000):
//   * admin tidak bisa mempromosikan diri/orang lain jadi Owner, tidak bisa
//     mengubah/men-ban akun Owner, tidak bisa mengubah diri sendiri;
//   * Owner bisa mempromosikan & menurunkan Owner lain, Owner aktif
//     terakhir terlindungi, target wajib ada, semua tercatat di audit_logs;
//   * akun banned/suspended ditolak can_create_generation, has_staff_role,
//     dan policy arena; self-unban lewat UPDATE profiles ditolak grant kolom;
//   * RPC user biasa ChatGPT/Google Flow (baseline produksi 20261225170000
//     + cek ban 20261225180000): user aktif & legacy tanpa profiles tetap
//     bisa (gratis, tanpa langganan), banned/suspended ditolak
//     'account_not_active' di kelima RPC, pesan belum-login tidak berubah.
// Stub hanya tabel/fungsi minimal; RPC admin lama (20261202073000) dan
// can_*_generation (20261221090000) dijalankan apa adanya sebelum migrasi
// baru, jadi yang diuji adalah transisi nyatanya.
// npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
// node tools/test-ban-owner-enforcement.mjs
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';
const db = new PGlite();
const [owner1, owner2, admin, bannedAdmin, user1, user2, bannedUser, legacy] =
  Array.from({ length: 8 }, () => randomUUID());
let checks = 0;
function ok(condition, message) { assert.ok(condition, message); console.log(`ok ${++checks} - ${message}`); }
await db.exec(`
  create role anon; create role authenticated; create role service_role;
  create schema auth; create schema private;
  create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
  create table auth.users(id uuid primary key,email varchar(255),created_at timestamptz default now());
  create table public.profiles(id uuid primary key,display_name text,avatar_url text,created_at timestamptz default now(),updated_at timestamptz default now());
  create table public.user_roles(user_id uuid primary key,role text not null default 'user',created_at timestamptz default now(),updated_at timestamptz default now(),constraint user_roles_role_check check (role in ('user','admin','owner')));
  create table public.audit_logs(id uuid primary key default gen_random_uuid(),actor_user_id uuid,action text not null,target_type text,target_id text,details jsonb not null default '{}'::jsonb,created_at timestamptz default now());
  create table public.subscription_plans(id uuid primary key,name text);
  create table public.subscriptions(id uuid primary key default gen_random_uuid(),user_id uuid,status text,expires_at timestamptz,plan_id uuid,created_at timestamptz default now());
  create table public.app_settings(key text primary key);
  create table public.generation_history(id uuid primary key default gen_random_uuid(),user_id uuid);
  create table public.providers(id uuid primary key);
  create table public.models(id uuid primary key);
  create table public.transactions(id uuid primary key);
  create table public.credit_ledger(id uuid primary key);
  create table public.google_flow_accounts(id uuid primary key);
  create table public.arena_agents(code text primary key);
  create table public.arena_user_agents(user_id uuid not null,agent_code text not null,enabled boolean not null default false,primary key(user_id,agent_code));
  create table public.arena_threads(id uuid primary key default gen_random_uuid(),user_id uuid not null,agent_code text not null,title text not null default '');
  create function private.has_staff_role() returns boolean language sql stable security definer as $$ select exists(select 1 from public.user_roles where user_id=auth.uid() and role in ('owner','admin')) $$;
  create function private.has_owner_role() returns boolean language sql stable security definer as $$ select exists(select 1 from public.user_roles where user_id=auth.uid() and role='owner') $$;
  grant usage on schema public,private,auth to anon,authenticated;
  grant select,insert,update,delete on public.profiles,public.user_roles,public.arena_threads,public.arena_user_agents to authenticated;
  grant select on public.profiles,public.user_roles,public.subscription_plans,public.subscriptions,public.app_settings,public.generation_history,public.providers,public.models,public.transactions,public.credit_ledger,public.audit_logs,public.google_flow_accounts to anon;
  alter table public.profiles enable row level security;
  create policy profiles_select_self_or_staff on public.profiles for select to authenticated using ((id=(select auth.uid())) or (select private.has_staff_role()));
  create policy profiles_update_self on public.profiles for update to authenticated using ((id=(select auth.uid()))) with check ((id=(select auth.uid())));
  alter table public.arena_threads enable row level security;
  create policy arena_threads_own on public.arena_threads for all to authenticated using (user_id=(select auth.uid())) with check (user_id=(select auth.uid()));
  alter table public.arena_user_agents enable row level security;
  create policy arena_user_agents_own on public.arena_user_agents for all to authenticated using (user_id=(select auth.uid())) with check (user_id=(select auth.uid()));
  insert into public.arena_agents(code) values ('prompt');
`);
for (const name of [
  '20261202073000_user_management.sql',
  '20261221090000_free_access_no_subscription.sql',
  '20261225140000_ban_owner_enforcement.sql',
]) await db.exec(readFileSync(new URL(`../supabase/migrations/${name}`, import.meta.url), 'utf8'));
// Migrasi harus idempoten: jalankan sekali lagi tanpa error.
await db.exec(readFileSync(new URL('../supabase/migrations/20261225140000_ban_owner_enforcement.sql', import.meta.url), 'utf8'));
ok(true, 'migration applies twice (idempotent)');

const seed = [
  [owner1, 'owner', 'active'], [owner2, 'owner', 'active'],
  [admin, 'admin', 'active'], [bannedAdmin, 'admin', 'banned'],
  [user1, 'user', 'active'], [user2, 'user', 'active'],
  [bannedUser, 'user', 'banned'],
];
for (const [id, role, status] of seed) {
  await db.query('insert into auth.users(id,email) values ($1,$2)', [id, `${id}@test.invalid`]);
  await db.query('insert into public.profiles(id,display_name,status) values ($1,$2,$3)', [id, 'Nama Awal', status]);
  await db.query('insert into public.user_roles(user_id,role) values ($1,$2)', [id, role]);
}
// legacy: ada di auth.users, tanpa baris profiles/user_roles.
await db.query('insert into auth.users(id,email) values ($1,$2)', [legacy, 'legacy@test.invalid']);

async function asUser(uid, sql, args = []) {
  await db.exec('set role authenticated');
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [uid ?? '']);
  try { return await db.query(sql, args); } finally { await db.exec('reset role'); }
}
const rows = async (uid, sql, args) => (await asUser(uid, sql, args)).rows;
async function fails(uid, sql, args, message, pattern) {
  await assert.rejects(asUser(uid, sql, args), pattern);
  ok(true, message);
}
const roleOf = async (id) => (await db.query('select role from public.user_roles where user_id=$1', [id])).rows[0]?.role;
const statusOf = async (id) => (await db.query('select status from public.profiles where id=$1', [id])).rows[0]?.status;

// --- Admin tidak bisa naik jadi Owner / mengangkat orang jadi Owner. ---
await fails(admin, 'select public.admin_update_user($1,$2,$3)', [admin, 'Saya', 'owner'], 'admin cannot promote self to owner', /sendiri/);
await fails(admin, 'select public.admin_update_user($1,$2,$3)', [user1, 'Nama', 'owner'], 'admin cannot promote another user to owner', /hanya Owner/);
ok(await roleOf(user1) === 'user', 'failed promotion left role unchanged');
// --- Admin tidak bisa menyentuh akun Owner sama sekali. ---
await fails(admin, 'select public.admin_update_user($1,$2,$3)', [owner1, 'Nama', 'admin'], 'admin cannot demote owner', /akun Owner/);
await fails(admin, 'select public.admin_update_user($1,$2,$3)', [owner1, 'Diganti Admin', 'owner'], 'admin cannot rename owner', /Owner/);
await fails(admin, 'select public.admin_set_user_status($1,$2)', [owner1, 'banned'], 'admin cannot ban owner', /akun Owner/);
ok(await roleOf(owner1) === 'owner' && await statusOf(owner1) === 'active', 'owner untouched by admin attempts');
// --- Admin tetap bisa mengelola user biasa, dan itu teraudit. ---
await rows(admin, 'select public.admin_set_user_status($1,$2)', [user2, 'suspended']);
ok(await statusOf(user2) === 'suspended', 'admin can still suspend a regular user');
await rows(admin, 'select public.admin_set_user_status($1,$2)', [user2, 'active']);
const audit1 = (await db.query(
  "select actor_user_id,details from public.audit_logs where action='admin_set_user_status' and target_id=$1 order by created_at limit 1", [user2])).rows[0];
ok(audit1?.actor_user_id === admin && audit1.details.old_status === 'active' && audit1.details.new_status === 'suspended',
  'audit log records actor and old->new status');
// --- Self-change ditolak untuk semua staff. ---
await fails(admin, 'select public.admin_set_user_status($1,$2)', [admin, 'banned'], 'admin cannot ban self', /sendiri/);
await fails(owner1, 'select public.admin_update_user($1,$2,$3)', [owner1, 'Saya', 'admin'], 'owner cannot demote self', /sendiri/);
await fails(owner1, 'select public.admin_set_user_status($1,$2)', [owner1, 'banned'], 'owner cannot ban self', /sendiri/);
// --- Target wajib ada; validasi lama tetap berlaku. ---
await fails(owner1, 'select public.admin_update_user($1,$2,$3)', [randomUUID(), 'Hantu', 'admin'], 'update of missing target is rejected', /tidak ditemukan/);
await fails(owner1, 'select public.admin_set_user_status($1,$2)', [randomUUID(), 'banned'], 'status change of missing target is rejected', /tidak ditemukan/);
await fails(owner1, 'select public.admin_update_user($1,$2,$3)', [user1, 'Nama', 'superuser'], 'invalid role still rejected', /Role tidak valid/);
await fails(owner1, 'select public.admin_set_user_status($1,$2)', [user1, 'gone'], 'invalid status still rejected', /Status akun tidak valid/);
// --- Owner bisa promosi & demosi Owner lain. ---
await rows(owner1, 'select public.admin_update_user($1,$2,$3)', [user2, 'User Dua', 'owner']);
ok(await roleOf(user2) === 'owner', 'owner can promote another user to owner');
await rows(owner1, 'select public.admin_update_user($1,$2,$3)', [user2, 'User Dua', 'user']);
ok(await roleOf(user2) === 'user', 'owner can demote another owner');
const audit2 = (await db.query(
  "select details from public.audit_logs where action='admin_update_user' and target_id=$1 order by created_at", [user2])).rows;
ok(audit2.length === 2 && audit2[0].details.old_role === 'user' && audit2[0].details.new_role === 'owner'
  && audit2[1].details.old_role === 'owner' && audit2[1].details.new_role === 'user',
  'audit log records old->new role for promotion and demotion');
// Owner bisa men-ban Owner lain selama masih ada Owner aktif lain.
await rows(owner1, 'select public.admin_set_user_status($1,$2)', [owner2, 'banned']);
ok(await statusOf(owner2) === 'banned', 'owner can ban another owner while an active owner remains');
await rows(owner1, 'select public.admin_set_user_status($1,$2)', [owner2, 'active']);
// --- Owner aktif terakhir terlindungi. ---
await rows(owner1, 'select public.admin_update_user($1,$2,$3)', [owner2, 'Owner Dua', 'admin']);
ok(await roleOf(owner2) === 'admin', 'owner demoted the second owner (one active owner left)');
await fails(owner1, 'select public.admin_update_user($1,$2,$3)', [owner1, 'Saya', 'user'], 'last active owner cannot be demoted (self)', /sendiri/);
await fails(owner2, 'select public.admin_update_user($1,$2,$3)', [owner1, 'Nama', 'user'], 'last active owner cannot be demoted by admin', /akun Owner/);
await fails(owner2, 'select public.admin_set_user_status($1,$2)', [owner1, 'deleted'], 'last active owner cannot be deleted by admin', /akun Owner/);
ok(await roleOf(owner1) === 'owner' && await statusOf(owner1) === 'active', 'last active owner intact');
// --- Staff banned kehilangan hak staff. ---
ok((await rows(bannedAdmin, 'select private.has_staff_role() as ok'))[0].ok === false, 'banned admin is no longer staff');
ok((await rows(admin, 'select private.has_staff_role() as ok'))[0].ok === true, 'active admin remains staff');
await fails(bannedAdmin, 'select public.admin_set_user_status($1,$2)', [user1, 'banned'], 'banned admin cannot use admin RPC', /hanya Admin dan Owner/);
// --- Ban akun legacy tanpa baris profiles benar-benar tercatat. ---
await rows(admin, 'select public.admin_set_user_status($1,$2)', [legacy, 'banned']);
ok(await statusOf(legacy) === 'banned', 'banning a legacy account without profiles row records the ban');
await rows(admin, 'select public.admin_set_user_status($1,$2)', [legacy, 'active']);
// --- can_create/can_store: banned ditolak, aktif & legacy boleh, anon tidak. ---
ok((await rows(bannedUser, "select private.can_create_generation('{}'::jsonb,null,'image') as ok"))[0].ok === false, 'banned user cannot create generation');
ok((await rows(bannedUser, "select private.can_store_generation_result('x/y.png') as ok"))[0].ok === false, 'banned user cannot store generation result');
ok((await rows(user1, "select private.can_create_generation('{}'::jsonb,null,'image') as ok"))[0].ok === true, 'active user can create generation');
ok((await rows(legacy, 'select private.is_account_active() as ok'))[0].ok === true, 'missing profiles row counts as active (legacy)');
await fails(bannedUser, 'select private.assert_account_active()', [], 'assert_account_active raises for banned user', /account_not_active/);
await rows(user1, 'select private.assert_account_active()');
ok(true, 'assert_account_active passes for active user');
// --- Arena: insert/update akun banned ditolak policy restrictive. ---
await rows(user1, "insert into public.arena_threads(user_id,agent_code,title) values ($1,'prompt','halo')", [user1]);
ok(true, 'active user can insert arena thread');
await fails(bannedUser, "insert into public.arena_threads(user_id,agent_code,title) values ($1,'prompt','halo')", [bannedUser], 'banned user cannot insert arena thread');
await db.query("insert into public.arena_threads(user_id,agent_code,title) values ($1,'prompt','lama')", [bannedUser]);
const upd = await asUser(bannedUser, "update public.arena_threads set title='baru' where user_id=$1", [bannedUser]);
ok((upd.affectedRows ?? 0) === 0, 'banned user cannot update arena thread');
await fails(bannedUser, "insert into public.arena_user_agents(user_id,agent_code,enabled) values ($1,'prompt',true)", [bannedUser], 'banned user cannot insert arena agent toggle');
// --- Self-unban ditutup grant kolom; display_name tetap boleh. ---
await fails(bannedUser, "update public.profiles set status='active' where id=$1", [bannedUser], 'banned user cannot self-unban via profiles update', /permission denied/);
ok(await statusOf(bannedUser) === 'banned', 'status unchanged after self-unban attempt');
await rows(bannedUser, "update public.profiles set display_name='Nama Baru' where id=$1", [bannedUser]);
ok((await db.query('select display_name from public.profiles where id=$1', [bannedUser])).rows[0].display_name === 'Nama Baru',
  'user can still update own display_name');
// --- Anon tidak lagi punya select tabel inti. ---
await db.exec('set role anon');
await assert.rejects(db.query('select * from public.profiles'), /permission denied/);
await db.exec('reset role');
ok(true, 'anon select on core tables revoked');
// --- RPC user biasa ChatGPT/Google Flow: cek ban (20261225180000). ---
// Harness di atas belum memuat baseline produksi; lengkapi stub yang
// dirujuk RPC baseline (kolom google_flow_accounts & subscription_plans.code
// sesuai skema produksi), lalu muat baseline DULU baru migrasi cek ban,
// urutan yang sama seperti produksi. has_active_subscription (true, gratis)
// dan google_flow_account_limit (null) sudah dibuat migrasi free-access di
// atas, jadi tidak perlu stub tambahan.
await db.exec(`
  alter table public.google_flow_accounts
    add column user_id uuid, add column email text,
    add column created_at timestamptz not null default now();
  alter table public.google_flow_accounts alter column id set default gen_random_uuid();
  alter table public.subscription_plans add column code text;
`);
await db.exec(readFileSync(new URL('../supabase/migrations/20261225170000_production_backend_baseline.sql', import.meta.url), 'utf8'));
// Seed: satu akun ChatGPT aktif (cookie dummy jelas, bukan sesi asli),
// user suspended, dan user legacy TANPA baris profiles (legacy di atas
// sudah punya baris profiles setelah uji ban/unban).
const chatgptId = randomUUID();
const suspendedUser = randomUUID();
const legacyRpc = randomUUID();
await db.query(
  `insert into public.chatgpt_accounts(id,label,email,session_cookies,status,is_active)
   values ($1,'dummy','dummy@test.invalid','dummy-cookie-for-test','active',true)`, [chatgptId]);
await db.query('insert into auth.users(id,email) values ($1,$2)', [suspendedUser, 'suspended@test.invalid']);
await db.query("insert into public.profiles(id,display_name,status) values ($1,'Suspended','suspended')", [suspendedUser]);
await db.query('insert into public.user_roles(user_id,role) values ($1,$2)', [suspendedUser, 'user']);
await db.query('insert into auth.users(id,email) values ($1,$2)', [legacyRpc, 'legacy-rpc@test.invalid']);
// Celah baseline: sebelum migrasi cek ban, user banned masih bisa acquire.
ok((await rows(bannedUser, 'select public.chatgpt_session_acquire() as r'))[0].r?.id === chatgptId,
  'baseline gap: banned user could still acquire ChatGPT session');
// Migrasi cek ban harus idempoten: jalankan dua kali tanpa error.
for (let i = 0; i < 2; i++)
  await db.exec(readFileSync(new URL('../supabase/migrations/20261225180000_ban_check_chatgpt_googleflow_rpc.sql', import.meta.url), 'utf8'));
ok(true, 'ban-check RPC migration applies twice (idempotent)');
// User aktif & legacy tetap bisa acquire (gratis, tanpa langganan).
const acquired = (await rows(user1, 'select public.chatgpt_session_acquire() as r'))[0].r;
ok(acquired?.id === chatgptId && acquired?.cookies === 'dummy-cookie-for-test',
  'active user can chatgpt_session_acquire');
ok((await rows(legacyRpc, 'select public.chatgpt_session_acquire() as r'))[0].r?.id === chatgptId,
  'legacy user without profiles row can still chatgpt_session_acquire');
// Google Flow user aktif: add -> list -> remove -> list kosong.
const added = (await rows(user1, 'select public.google_flow_account_add($1) as r', ['Flow.Dummy@Test.Invalid']))[0].r;
ok(added?.success === true && added?.email === 'flow.dummy@test.invalid' && added?.unlimited === true,
  'active user can google_flow_account_add (unlimited, free)');
const listed = (await rows(user1, 'select public.google_flow_account_list() as r'))[0].r;
ok(listed?.count === 1 && listed?.accounts?.[0]?.id === added.id, 'active user can google_flow_account_list');
ok((await rows(user1, 'select public.google_flow_account_remove($1) as r', [added.id]))[0].r?.success === true,
  'active user can google_flow_account_remove');
ok((await rows(user1, 'select public.google_flow_account_list() as r'))[0].r?.count === 0,
  'google_flow_account_remove actually removed the account');
// Banned & suspended ditolak 'account_not_active' di kelima RPC.
const bannedFlowId = (await db.query(
  'insert into public.google_flow_accounts(user_id,email) values ($1,$2) returning id',
  [bannedUser, 'banned-flow@test.invalid'])).rows[0].id;
for (const [uid, label, flowId] of [[bannedUser, 'banned', bannedFlowId], [suspendedUser, 'suspended', randomUUID()]]) {
  await fails(uid, 'select public.chatgpt_session_acquire()', [], `${label} user rejected by chatgpt_session_acquire`, /account_not_active/);
  await fails(uid, 'select public.chatgpt_session_report($1,$2,$3)', [chatgptId, 'expired', 'dummy'], `${label} user rejected by chatgpt_session_report`, /account_not_active/);
  await fails(uid, 'select public.google_flow_account_add($1)', [`${label}-flow@test.invalid`], `${label} user rejected by google_flow_account_add`, /account_not_active/);
  await fails(uid, 'select public.google_flow_account_list()', [], `${label} user rejected by google_flow_account_list`, /account_not_active/);
  await fails(uid, 'select public.google_flow_account_remove($1)', [flowId], `${label} user rejected by google_flow_account_remove`, /account_not_active/);
}
ok((await db.query('select status from public.chatgpt_accounts where id=$1', [chatgptId])).rows[0].status === 'active',
  'rejected reports did not expire the shared ChatGPT account');
ok((await db.query('select count(*)::int as n from public.google_flow_accounts where id=$1', [bannedFlowId])).rows[0].n === 1,
  'rejected remove left the google flow account in place');
// Report user aktif tetap bekerja seperti baseline.
await rows(user1, 'select public.chatgpt_session_report($1,$2,$3)', [chatgptId, 'limited', 'dummy test']);
ok((await db.query('select limited_until from public.chatgpt_accounts where id=$1', [chatgptId])).rows[0].limited_until !== null,
  'active user can chatgpt_session_report');
// Pesan error belum-login lama tidak berubah oleh assert.
await fails(null, 'select public.chatgpt_session_acquire()', [], 'logged-out acquire keeps old error message', /Belum login\./);
await fails(null, 'select public.google_flow_account_list()', [], 'logged-out google flow list keeps old error message', /AUTH_REQUIRED/);
console.log(`\n${checks} ban/owner SQL checks passed; all fixtures local.`);
await db.close();
