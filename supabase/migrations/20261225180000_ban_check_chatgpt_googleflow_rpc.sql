-- FLOWGEN: cek ban pada RPC user biasa ChatGPT & Google Flow.
--
-- Latar: FLOWGEN gratis untuk semua (free-access disengaja, lihat
-- 20261221090000_free_access_no_subscription.sql) — migrasi ini TIDAK
-- mengubah itu dan tidak menambah syarat langganan apa pun. Yang ditutup
-- hanya celah ban: lima RPC user biasa dari baseline produksi
-- (20261225170000_production_backend_baseline.sql) sebelumnya tidak
-- memeriksa status akun, jadi user banned/suspended yang JWT-nya masih
-- berlaku tetap bisa mengambil sesi ChatGPT bersama
-- (chatgpt_session_acquire/report) dan mengelola akun Google Flow-nya
-- (google_flow_account_add/list/remove). RPC staff-only
-- (chatgpt_account_*) tidak disentuh: sudah aman lewat
-- private.has_staff_role() yang sejak 20261225140000 mensyaratkan akun
-- aktif.
--
-- Perubahan: definisi kelima fungsi di bawah PERSIS baseline, ditambah
-- satu baris `perform private.assert_account_active();` segera setelah
-- cek login yang sudah ada. Helper itu (20261225140000) melempar
-- 'account_not_active' (errcode 42501) bila profiles.status != 'active';
-- baris profiles yang hilang tetap dianggap aktif (legacy). Cek login
-- eksplisit dipertahankan sebelum assert agar pesan error lama untuk
-- yang belum login ('Belum login.' / 'AUTH_REQUIRED') tidak berubah,
-- walaupun assert sendiri juga menolak auth.uid() null. Signature,
-- return, pesan error lain, dan perilaku user aktif tidak berubah.
-- Revoke/grant execute di akhir sama seperti baseline agar idempoten.

CREATE OR REPLACE FUNCTION public.chatgpt_session_acquire(p_exclude uuid[] DEFAULT '{}'::uuid[])
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare r record;
begin
  if auth.uid() is null then raise exception 'Belum login.'; end if;
  perform private.assert_account_active();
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
  perform private.assert_account_active();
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
  perform private.assert_account_active();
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
  perform private.assert_account_active();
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
  perform private.assert_account_active();
  delete from public.google_flow_accounts
  where id = p_account_id and user_id = v_uid;
  get diagnostics v_deleted = row_count;
  if v_deleted = 0 then raise exception 'ACCOUNT_NOT_FOUND'; end if;
  return jsonb_build_object('success', true);
end;
$function$;

-- Grant execute sama seperti baseline produksi: hanya authenticated
-- (+service_role); anon tidak bisa.
revoke all on function public.chatgpt_session_acquire(uuid[]) from public, anon;
revoke all on function public.chatgpt_session_report(uuid, text, text) from public, anon;
revoke all on function public.google_flow_account_add(text) from public, anon;
revoke all on function public.google_flow_account_list() from public, anon;
revoke all on function public.google_flow_account_remove(uuid) from public, anon;
grant execute on function public.chatgpt_session_acquire(uuid[]) to authenticated, service_role;
grant execute on function public.chatgpt_session_report(uuid, text, text) to authenticated, service_role;
grant execute on function public.google_flow_account_add(text) to authenticated, service_role;
grant execute on function public.google_flow_account_list() to authenticated, service_role;
grant execute on function public.google_flow_account_remove(uuid) to authenticated, service_role;

notify pgrst, 'reload schema';
