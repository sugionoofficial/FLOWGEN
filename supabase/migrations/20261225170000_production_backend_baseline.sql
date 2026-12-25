-- Baseline backend produksi yang sebelumnya tidak ada di repo.
-- Ditarik dari project Supabase FlowGen pada 2026-12-25 lewat introspeksi
-- katalog (pg_get_functiondef + information_schema), TANPA data baris.
--
-- PERINGATAN: file ini dokumentasi/baseline, BUKAN untuk dijalankan ulang
-- membabi buta di produksi. Objek di bawah SUDAH ADA di produksi persis
-- seperti ini. Di database kosong file ini merekonstruksinya; di produksi
-- menjalankannya hanya mengganti definisi fungsi dengan definisi yang sama.
-- Tabel chatgpt_accounts menyimpan cookie sesi ChatGPT bersama di kolom
-- session_cookies (plaintext) — lihat docs/backend-produksi-inventaris.md.

create table if not exists public.chatgpt_accounts (
  id uuid primary key default gen_random_uuid(),
  label text not null default ''::text,
  email text not null default ''::text,
  session_cookies text not null default ''::text,
  status text not null default 'pending'::text
    constraint chatgpt_accounts_status_check
    check (status = any (array['pending'::text, 'active'::text, 'expired'::text, 'error'::text])),
  is_active boolean not null default true,
  limited_until timestamptz,
  last_login_at timestamptz,
  last_used_at timestamptz,
  last_error text not null default ''::text,
  use_count bigint not null default 0,
  created_by uuid default auth.uid(),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
-- Produksi: RLS aktif, tanpa policy (akses hanya lewat RPC security definer
-- dan service_role), tanpa grant anon/authenticated ke tabel.
alter table public.chatgpt_accounts enable row level security;

CREATE OR REPLACE FUNCTION public.chatgpt_account_create(p_label text DEFAULT ''::text)
 RETURNS uuid
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare v uuid;
begin
  if not private.has_staff_role() then raise exception 'Hanya Owner/Admin.'; end if;
  insert into public.chatgpt_accounts(label, created_by) values (coalesce(left(p_label, 80), ''), auth.uid()) returning id into v;
  return v;
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_account_delete(p_id uuid)
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if not private.has_staff_role() then raise exception 'Hanya Owner/Admin.'; end if;
  delete from public.chatgpt_accounts where id = p_id;
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_account_list()
 RETURNS jsonb
 LANGUAGE plpgsql
 STABLE SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if not private.has_staff_role() then raise exception 'Hanya Owner/Admin.'; end if;
  return coalesce((select jsonb_agg(jsonb_build_object(
      'id', a.id, 'label', a.label, 'email', a.email, 'status', a.status,
      'is_active', a.is_active, 'has_session', a.session_cookies <> '',
      'limited_until', a.limited_until, 'last_login_at', a.last_login_at,
      'last_used_at', a.last_used_at, 'last_error', a.last_error, 'use_count', a.use_count,
      'created_at', a.created_at) order by a.created_at)
    from public.chatgpt_accounts a), '[]'::jsonb);
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_account_save_session(p_id uuid, p_email text, p_cookies text)
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if not private.has_staff_role() then raise exception 'Hanya Owner/Admin.'; end if;
  if coalesce(p_cookies, '') = '' then raise exception 'Sesi ChatGPT kosong.'; end if;
  update public.chatgpt_accounts set email = coalesce(left(p_email, 200), ''), session_cookies = p_cookies,
    status = 'active', last_login_at = now(), last_error = '', limited_until = null, updated_at = now()
  where id = p_id;
  if not found then raise exception 'Akun ChatGPT tidak ditemukan.'; end if;
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_account_set_active(p_id uuid, p_active boolean)
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if not private.has_staff_role() then raise exception 'Hanya Owner/Admin.'; end if;
  update public.chatgpt_accounts set is_active = p_active, updated_at = now() where id = p_id;
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_session_acquire(p_exclude uuid[] DEFAULT '{}'::uuid[])
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare r record;
begin
  if auth.uid() is null then raise exception 'Belum login.'; end if;
  if not (private.has_active_subscription() or private.has_staff_role()) then raise exception 'Butuh langganan aktif.'; end if;
  select a.id, a.email, a.session_cookies into r from public.chatgpt_accounts a
   where a.is_active and a.status = 'active' and a.session_cookies <> ''
     and (a.limited_until is null or a.limited_until < now())
     and not (a.id = any(coalesce(p_exclude, '{}')))
   order by a.last_used_at nulls first
   limit 1 for update skip locked;
  if r.id is null then return null; end if;
  update public.chatgpt_accounts set last_used_at = now(), use_count = use_count + 1 where id = r.id;
  return jsonb_build_object('id', r.id, 'email', r.email, 'cookies', r.session_cookies);
end $function$;

CREATE OR REPLACE FUNCTION public.chatgpt_session_report(p_id uuid, p_state text, p_error text DEFAULT ''::text)
 RETURNS void
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
begin
  if auth.uid() is null then raise exception 'Belum login.'; end if;
  if not (private.has_active_subscription() or private.has_staff_role()) then raise exception 'Butuh langganan aktif.'; end if;
  if p_state = 'expired' then
    update public.chatgpt_accounts set status = 'expired', last_error = left(coalesce(p_error, 'Sesi berakhir'), 300), updated_at = now() where id = p_id and status = 'active';
  elsif p_state = 'limited' then
    update public.chatgpt_accounts set limited_until = now() + interval '1 hour', last_error = left(coalesce(p_error, 'Batas pemakaian tercapai'), 300), updated_at = now() where id = p_id;
  end if;
end $function$;

CREATE OR REPLACE FUNCTION public.google_flow_account_add(p_email text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_limit integer;
  v_count integer;
  v_email text := lower(trim(coalesce(p_email, '')));
  v_id uuid;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  if v_email !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$' then
    raise exception 'INVALID_EMAIL';
  end if;

  perform pg_advisory_xact_lock(hashtextextended(v_uid::text, 0));
  v_limit := public.google_flow_account_limit();

  if exists (select 1 from public.google_flow_accounts where user_id = v_uid and lower(email) = v_email) then
    raise exception 'ACCOUNT_ALREADY_EXISTS';
  end if;

  select count(*) into v_count from public.google_flow_accounts where user_id = v_uid;
  if v_limit is not null and v_count >= v_limit then
    raise exception 'ACCOUNT_LIMIT_REACHED: limit=%', v_limit;
  end if;

  insert into public.google_flow_accounts(user_id, email)
  values (v_uid, v_email)
  returning id into v_id;

  return jsonb_build_object('success', true, 'id', v_id, 'email', v_email, 'count', v_count + 1, 'limit', v_limit, 'unlimited', v_limit is null);
end;
$function$;

CREATE OR REPLACE FUNCTION public.google_flow_account_list()
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_limit integer;
  v_count integer;
  v_plan_name text;
  v_accounts jsonb;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  v_limit := public.google_flow_account_limit();
  select count(*) into v_count from public.google_flow_accounts where user_id = v_uid;
  select coalesce(p.name, p.code, 'Paket 1') into v_plan_name
  from public.subscriptions s
  left join public.subscription_plans p on p.id = s.plan_id
  where s.user_id = v_uid order by s.created_at desc limit 1;
  select coalesce(jsonb_agg(jsonb_build_object('id', id, 'email', email, 'created_at', created_at) order by created_at), '[]'::jsonb)
    into v_accounts from public.google_flow_accounts where user_id = v_uid;
  return jsonb_build_object('accounts', v_accounts, 'count', v_count, 'limit', v_limit, 'unlimited', v_limit is null, 'plan_name', coalesce(v_plan_name, 'Paket 1'));
end;
$function$;

CREATE OR REPLACE FUNCTION public.google_flow_account_remove(p_account_id uuid)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_uid uuid := auth.uid();
  v_deleted integer;
begin
  if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
  delete from public.google_flow_accounts
  where id = p_account_id and user_id = v_uid;
  get diagnostics v_deleted = row_count;
  if v_deleted = 0 then raise exception 'ACCOUNT_NOT_FOUND'; end if;
  return jsonb_build_object('success', true);
end;
$function$;

CREATE OR REPLACE FUNCTION public.rls_auto_enable()
 RETURNS event_trigger
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'pg_catalog'
AS $function$
DECLARE
  cmd record;
  tbl name;
BEGIN
  FOR cmd IN
    SELECT *
    FROM pg_event_trigger_ddl_commands()
    WHERE command_tag IN ('CREATE TABLE', 'CREATE TABLE AS', 'SELECT INTO')
      AND object_type IN ('table','partitioned table')
  LOOP
     IF cmd.schema_name IS NOT NULL AND cmd.schema_name IN ('public') AND cmd.schema_name NOT IN ('pg_catalog','information_schema') AND cmd.schema_name NOT LIKE 'pg_toast%' AND cmd.schema_name NOT LIKE 'pg_temp%' THEN
      BEGIN
        SELECT c.relname INTO tbl FROM pg_catalog.pg_class c WHERE c.oid = cmd.objid;
        EXECUTE format('alter table if exists %I.%I enable row level security', cmd.schema_name, tbl);
        RAISE LOG 'rls_auto_enable: enabled RLS on %', cmd.object_identity;
      EXCEPTION
        WHEN OTHERS THEN
          RAISE LOG 'rls_auto_enable: failed to enable RLS on %', cmd.object_identity;
      END;
     ELSE
        RAISE LOG 'rls_auto_enable: skip % (either system schema or not in enforced list: %.)', cmd.object_identity, cmd.schema_name;
     END IF;
  END LOOP;
END;
$function$;

-- Event trigger produksi ensure_rls (ddl_command_end) menjalankan
-- public.rls_auto_enable() agar tabel public baru otomatis ber-RLS.
-- Dibuat idempoten sebisa mungkin:
do $$
begin
  if not exists (select 1 from pg_event_trigger where evtname = 'ensure_rls') then
    create event trigger ensure_rls on ddl_command_end
      execute function public.rls_auto_enable();
  end if;
end $$;

-- Grant execute produksi (terverifikasi 2026-12-25): RPC di atas hanya
-- authenticated (+service_role); anon tidak bisa. chatgpt_session_acquire
-- mengembalikan cookie sesi mentah ke caller yang lolos cek di dalam fungsi.
revoke all on function public.chatgpt_account_create(text) from public, anon;
revoke all on function public.chatgpt_account_delete(uuid) from public, anon;
revoke all on function public.chatgpt_account_list() from public, anon;
revoke all on function public.chatgpt_account_save_session(uuid, text, text) from public, anon;
revoke all on function public.chatgpt_account_set_active(uuid, boolean) from public, anon;
revoke all on function public.chatgpt_session_acquire(uuid[]) from public, anon;
revoke all on function public.chatgpt_session_report(uuid, text, text) from public, anon;
revoke all on function public.google_flow_account_add(text) from public, anon;
revoke all on function public.google_flow_account_list() from public, anon;
revoke all on function public.google_flow_account_remove(uuid) from public, anon;
grant execute on function public.chatgpt_account_create(text) to authenticated, service_role;
grant execute on function public.chatgpt_account_delete(uuid) to authenticated, service_role;
grant execute on function public.chatgpt_account_list() to authenticated, service_role;
grant execute on function public.chatgpt_account_save_session(uuid, text, text) to authenticated, service_role;
grant execute on function public.chatgpt_account_set_active(uuid, boolean) to authenticated, service_role;
grant execute on function public.chatgpt_session_acquire(uuid[]) to authenticated, service_role;
grant execute on function public.chatgpt_session_report(uuid, text, text) to authenticated, service_role;
grant execute on function public.google_flow_account_add(text) to authenticated, service_role;
grant execute on function public.google_flow_account_list() to authenticated, service_role;
grant execute on function public.google_flow_account_remove(uuid) to authenticated, service_role;
