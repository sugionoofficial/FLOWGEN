-- Freebeat Music (v0.5.17): Admin Center → Provider → Freebeat (banyak akun OAuth)
-- dan History → MUSIK.
--
-- Token OAuth Freebeat hanya disimpan di tabel di bawah (RLS aktif tanpa policy,
-- tanpa grant untuk anon/authenticated). Hanya edge function `freebeat-music`
-- (service role) yang membaca/menulisnya — token tidak pernah dikirim ke HP.

-- 1) History: izinkan generation_type 'music'.
alter table public.generation_history drop constraint if exists generation_history_generation_type_check;
alter table public.generation_history
  add constraint generation_history_generation_type_check
  check (generation_type = any (array['image'::text, 'video'::text, 'music'::text, 'other'::text]));

-- 2) Akun Freebeat (pool, dirotasi bergiliran).
create table if not exists public.freebeat_accounts (
  id uuid primary key default gen_random_uuid(),
  label text not null default '',
  email text not null default '',
  email_source text not null default '',
  oauth_subject text not null default '',
  client_id text,
  access_token text,
  refresh_token text,
  token_expires_at timestamptz,
  token_issued_at timestamptz,
  generate_access boolean not null default false,
  is_active boolean not null default true,
  status text not null default 'pending'
    check (status in ('pending', 'connected', 'expired', 'error')),
  balance_credits numeric,
  balance_checked_at timestamptz,
  limited_until timestamptz,
  refresh_lock_until timestamptz,
  last_used_at timestamptz,
  last_login_at timestamptz,
  last_error text,
  use_count bigint not null default 0,
  connected_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
alter table public.freebeat_accounts enable row level security;
revoke all on public.freebeat_accounts from anon, authenticated;
grant all on public.freebeat_accounts to service_role;

-- 3) Sesi OAuth yang sedang berjalan (PKCE verifier, state, hasil callback).
create table if not exists public.freebeat_oauth_pending (
  state text primary key,
  account_id uuid not null references public.freebeat_accounts(id) on delete cascade,
  client_id text not null,
  verifier text not null,
  redirect_uri text not null,
  created_by uuid references auth.users(id) on delete set null,
  result text not null default 'pending' check (result in ('pending', 'connected', 'failed')),
  message text,
  created_at timestamptz not null default now()
);
alter table public.freebeat_oauth_pending enable row level security;
revoke all on public.freebeat_oauth_pending from anon, authenticated;
grant all on public.freebeat_oauth_pending to service_role;

-- 4) Kunci refresh per akun. Freebeat merotasi refresh token: dua refresh
--    paralel dengan token yang sama mencabut seluruh grant.
create or replace function public.freebeat_lock_refresh(p_id uuid, p_seconds integer default 25)
returns boolean
language plpgsql
security definer
set search_path to ''
as $$
declare
  v_ok boolean;
begin
  update public.freebeat_accounts
     set refresh_lock_until = now() + make_interval(secs => greatest(5, least(p_seconds, 120)))
   where id = p_id
     and (refresh_lock_until is null or refresh_lock_until < now())
  returning true into v_ok;
  return coalesce(v_ok, false);
end;
$$;
revoke all on function public.freebeat_lock_refresh(uuid, integer) from public, anon, authenticated;
grant execute on function public.freebeat_lock_refresh(uuid, integer) to service_role;

create index if not exists generation_history_music_processing_idx
  on public.generation_history (user_id, created_at desc)
  where generation_type = 'music';
