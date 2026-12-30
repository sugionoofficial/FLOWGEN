-- FLOWGEN heartbeat versi aplikasi (pengukuran adopsi).
--
-- Latar: gerbang konfirmasi email mensyaratkan mayoritas pengguna aktif
-- sudah memakai klien yang menangani konfirmasi, tetapi backend tidak
-- tahu versi aplikasi siapa pun (profiles tanpa kolom versi, aplikasi
-- tidak melapor). Migrasi aditif ini menambah dua kolom dan dua RPC:
--
--   * report_app_version(p_version_code): pengguna login melaporkan
--     versi aplikasinya sendiri. Security definer yang sempit: hanya
--     baris auth.uid() sendiri, hanya dua kolom heartbeat, divalidasi,
--     dan dibatasi server maksimal ~sekali sehari per pengguna (kecuali
--     versi berubah). Grant UPDATE profiles TIDAK dilonggarkan — tetap
--     hanya display_name/avatar_url (20261225140000), jadi jalur
--     self-unban tetap tertutup dan kolom status/role tidak tersentuh.
--   * admin_app_version_adoption(): agregat staff-only — pengguna aktif
--     14/30 hari (auth.users.last_sign_in_at) sebagai denominator dan
--     distribusi versi heartbeat sebagai numerator. Tanpa data pribadi.
--
-- Gerbang adopsi sesudah rilis heartbeat (v0.5.102/215): mayoritas
-- pengguna aktif 30 hari terdeteksi heartbeat versi >= 215. Autoconfirm
-- tidak diubah migrasi ini.

alter table public.profiles
  add column if not exists app_version_code integer,
  add column if not exists app_version_seen_at timestamptz;

do $$
begin
  if not exists (
    select 1 from pg_catalog.pg_constraint
    where conname = 'profiles_app_version_code_check'
      and conrelid = 'public.profiles'::regclass
  ) then
    alter table public.profiles
      add constraint profiles_app_version_code_check
      check (app_version_code is null or app_version_code between 1 and 999999);
  end if;
end;
$$;

create index if not exists profiles_app_version_seen_at_idx
  on public.profiles (app_version_seen_at);

create or replace function public.report_app_version(p_version_code integer)
returns boolean
language plpgsql
volatile
security definer
set search_path = ''
as $function$
declare
  v_uid uuid := (select auth.uid());
  v_rows integer;
begin
  if v_uid is null then
    raise exception 'not_authenticated' using errcode = '42501';
  end if;
  if p_version_code is null or p_version_code < 1 or p_version_code > 999999 then
    raise exception 'invalid_version_code' using errcode = '22023';
  end if;

  insert into public.profiles (id, app_version_code, app_version_seen_at)
  values (v_uid, p_version_code, pg_catalog.now())
  on conflict (id) do update
     set app_version_code = excluded.app_version_code,
         app_version_seen_at = excluded.app_version_seen_at
   where public.profiles.app_version_code is distinct from excluded.app_version_code
      or public.profiles.app_version_seen_at is null
      or public.profiles.app_version_seen_at < pg_catalog.now() - interval '20 hours';

  get diagnostics v_rows = row_count;
  return v_rows > 0;
end;
$function$;

revoke all on function public.report_app_version(integer) from public, anon;
grant execute on function public.report_app_version(integer) to authenticated;

create or replace function public.admin_app_version_adoption()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $function$
declare
  v_result jsonb;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'staff_only' using errcode = '42501';
  end if;

  select pg_catalog.jsonb_build_object(
    'active_14d', (
      select pg_catalog.count(*) from auth.users u
      where u.last_sign_in_at >= pg_catalog.now() - interval '14 days'),
    'active_30d', (
      select pg_catalog.count(*) from auth.users u
      where u.last_sign_in_at >= pg_catalog.now() - interval '30 days'),
    'heartbeat_14d', (
      select pg_catalog.count(*) from public.profiles p
      where p.app_version_seen_at >= pg_catalog.now() - interval '14 days'),
    'heartbeat_30d', (
      select pg_catalog.count(*) from public.profiles p
      where p.app_version_seen_at >= pg_catalog.now() - interval '30 days'),
    'by_version_30d', coalesce((
      select pg_catalog.jsonb_agg(
               pg_catalog.jsonb_build_object(
                 'version_code', t.app_version_code,
                 'users', t.users)
               order by t.app_version_code desc)
      from (
        select p.app_version_code, pg_catalog.count(*) as users
        from public.profiles p
        where p.app_version_seen_at >= pg_catalog.now() - interval '30 days'
          and p.app_version_code is not null
        group by p.app_version_code
      ) t), '[]'::jsonb)
  ) into v_result;

  return v_result;
end;
$function$;

revoke all on function public.admin_app_version_adoption() from public, anon;
grant execute on function public.admin_app_version_adoption() to authenticated;
