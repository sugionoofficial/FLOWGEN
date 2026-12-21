-- FLOWGEN kini gratis untuk semua: fitur langganan dihapus.
-- Semua batasan langganan dilepas; kepemilikan data (ownership RLS) tetap
-- berlaku. Tabel subscription_* disimpan sebagai arsip tanpa RPC pembayaran.

-- 1) Semua jenis generate kini diizinkan untuk pengguna yang login.
create or replace function private.can_create_generation(p_metadata jsonb, p_provider uuid, p_kind text)
returns boolean language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
$$;
revoke all on function private.can_create_generation(jsonb,uuid,text) from public,anon;
grant execute on function private.can_create_generation(jsonb,uuid,text) to authenticated;

-- 2) Penyimpanan hasil generate diizinkan untuk pengguna yang login
--    (jalur berkas tetap dibatasi kebijakan storage_owned_*).
create or replace function private.can_store_generation_result(p_name text)
returns boolean language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
$$;
revoke all on function private.can_store_generation_result(text) from public,anon;
grant execute on function private.can_store_generation_result(text) to authenticated;

-- 3) Defensif: kebijakan lama yang merujuk fungsi ini tetap aman.
create or replace function private.has_active_subscription()
returns boolean language sql stable security definer set search_path = '' as $$
  select true
$$;
revoke all on function private.has_active_subscription() from public,anon;
grant execute on function private.has_active_subscription() to authenticated;

-- 4) Batas akun Google Flow dihapus untuk semua (null = tanpa batas).
create or replace function public.google_flow_account_limit()
returns integer language plpgsql stable security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  return null;
end $$;
revoke all on function public.google_flow_account_limit() from public,anon;
grant execute on function public.google_flow_account_limit() to authenticated;

-- 5) Alur pembayaran & pengelolaan paket langganan dihapus (fitur tidak ada).
drop function if exists public.create_subscription_payment;
drop function if exists public.submit_subscription_payment;
drop function if exists public.cancel_subscription_payment;
drop function if exists public.admin_review_subscription_payment;
drop function if exists public.admin_list_subscription_payments;
drop function if exists public.admin_manage_subscription;

notify pgrst, 'reload schema';
