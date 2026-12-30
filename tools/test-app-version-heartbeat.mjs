// Real PostgreSQL (PGlite), entirely local: no production users.
// Regression heartbeat versi (20261229093000):
//   * report_app_version hanya menulis baris sendiri + dua kolom heartbeat;
//   * grant UPDATE profiles tetap hanya display_name/avatar_url, jadi
//     self-unban / ubah status lewat UPDATE langsung tetap ditolak;
//   * throttle server ~sekali sehari kecuali versi berubah;
//   * admin_app_version_adoption staff-only, agregat tanpa data pribadi.
// npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
// node tools/test-app-version-heartbeat.mjs
import { PGlite } from '../.cache/test-deps/node_modules/@electric-sql/pglite/dist/index.js';
import { readFileSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import assert from 'node:assert/strict';

const db = new PGlite();
const [admin, user1, user2, banned] = Array.from({ length: 4 }, () => randomUUID());
let checks = 0;
function ok(cond, msg) { assert.ok(cond, msg); console.log(`ok ${++checks} - ${msg}`); }
async function fails(sql, pattern, msg) {
  let err = null;
  try { await db.exec(sql); } catch (e) { err = e; }
  ok(err && pattern.test(String(err.message)), `${msg} (error: ${err?.message?.split('\n')[0]})`);
}
async function asUser(uid, sql) {
  await db.exec(`set role authenticated; set request.jwt.claim.sub = '${uid}';`);
  try { return await db.query(sql); }
  finally { await db.exec(`reset role; reset request.jwt.claim.sub;`); }
}

await db.exec(`
  create role anon; create role authenticated; create role service_role;
  create schema auth; create schema private;
  create function auth.uid() returns uuid language sql stable as
    $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
  create table auth.users(id uuid primary key, email varchar(255),
    last_sign_in_at timestamptz);
  create table public.profiles(id uuid primary key, display_name text,
    avatar_url text, created_at timestamptz default now(),
    updated_at timestamptz default now(),
    status text not null default 'active');
  create table public.user_roles(user_id uuid primary key, role text not null default 'user');
  create function private.is_account_active() returns boolean language sql stable
    security definer set search_path = '' as $$
      select (select auth.uid()) is not null and coalesce(
        (select coalesce(p.status,'active') = 'active' from public.profiles p
          where p.id = (select auth.uid())), true) $$;
  create function private.has_staff_role() returns boolean language sql stable
    security definer set search_path = '' as $$
      select (select private.is_account_active()) and exists (
        select 1 from public.user_roles r
        where r.user_id = (select auth.uid()) and r.role in ('admin','owner')) $$;
  grant usage on schema public, private, auth to anon, authenticated;
  alter table public.profiles enable row level security;
  create policy profiles_select_self_or_staff on public.profiles
    for select to authenticated using (id = (select auth.uid()));
  create policy profiles_update_self on public.profiles
    for update to authenticated
    using (id = (select auth.uid())) with check (id = (select auth.uid()));
  grant select on public.profiles to authenticated;
  -- keadaan sesudah 20261225140000: grant update hanya dua kolom profil
  grant update (display_name, avatar_url) on public.profiles to authenticated;
  insert into auth.users values
    ('${admin}','a@x', now()), ('${user1}','u1@x', now()),
    ('${user2}','u2@x', now() - interval '20 days'),
    ('${banned}','b@x', now());
  insert into public.profiles(id,status) values
    ('${admin}','active'), ('${user1}','active'),
    ('${user2}','active'), ('${banned}','banned');
  insert into public.user_roles values ('${admin}','admin');
`);

await db.exec(readFileSync(
  new URL('../supabase/migrations/20261229093000_app_version_heartbeat.sql', import.meta.url),
  'utf8'));

// 1) heartbeat menulis baris sendiri
let r = await asUser(user1, `select public.report_app_version(215) as wrote`);
ok(r.rows[0].wrote === true, 'heartbeat pertama user1 tertulis');
r = await db.query(`select app_version_code, app_version_seen_at is not null as seen
  from public.profiles where id='${user1}'`);
ok(r.rows[0].app_version_code === 215 && r.rows[0].seen, 'kolom heartbeat user1 terisi 215');

// 2) throttle: panggilan kedua versi sama dalam sehari tidak menulis
r = await asUser(user1, `select public.report_app_version(215) as wrote`);
ok(r.rows[0].wrote === false, 'heartbeat kedua versi sama ter-throttle server');
// versi berubah langsung tertulis
r = await asUser(user1, `select public.report_app_version(216) as wrote`);
ok(r.rows[0].wrote === true, 'versi berubah langsung tertulis');
await asUser(user1, `select public.report_app_version(215)`);

// 3) tidak bisa menyentuh baris/kolom lain
await fails(`set role authenticated; set request.jwt.claim.sub='${banned}';
  update public.profiles set status='active' where id='${banned}';`,
  /permission denied/, 'self-unban lewat UPDATE status tetap ditolak grant kolom');
await db.exec(`reset role; reset request.jwt.claim.sub;`);
await fails(`set role authenticated; set request.jwt.claim.sub='${user1}';
  update public.profiles set app_version_code=999 where id='${user1}';`,
  /permission denied/, 'UPDATE langsung kolom heartbeat ditolak (hanya lewat RPC)');
await db.exec(`reset role; reset request.jwt.claim.sub;`);
r = await db.query(`select status from public.profiles where id='${banned}'`);
ok(r.rows[0].status === 'banned', 'status banned tidak berubah');
await fails(`select public.report_app_version(215)`, /not_authenticated/,
  'tanpa login ditolak');
await fails(`set role authenticated; set request.jwt.claim.sub='${user1}';
  select public.report_app_version(0);`, /invalid_version_code/,
  'versi tidak valid ditolak');
await db.exec(`reset role; reset request.jwt.claim.sub;`);

// 4) agregat staff-only
await asUser(user2, `select public.report_app_version(215)`);
await fails(`set role authenticated; set request.jwt.claim.sub='${user1}';
  select public.admin_app_version_adoption();`, /staff_only/,
  'agregat adopsi ditolak untuk user biasa');
await db.exec(`reset role; reset request.jwt.claim.sub;`);
r = await asUser(admin, `select public.admin_app_version_adoption() as agg`);
const agg = r.rows[0].agg;
ok(agg.active_30d === 4 && agg.active_14d === 3, `denominator aktif 14/30 hari benar (${agg.active_14d}/${agg.active_30d})`);
ok(agg.heartbeat_30d === 2, `numerator heartbeat 30 hari benar (${agg.heartbeat_30d})`);
ok(agg.by_version_30d.length === 1 && agg.by_version_30d[0].version_code === 215
  && agg.by_version_30d[0].users === 2,
  'distribusi versi benar tanpa data pribadi');

console.log(`\n${checks}/${checks} lolos`);
