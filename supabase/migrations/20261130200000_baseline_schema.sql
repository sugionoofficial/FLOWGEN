-- FLOWGEN baseline schema (H3 of the 2026-11-30 audit)
-- Idempotent reconstruction of every public object that exists in the live
-- FlowGen Supabase project, so a fresh environment can be provisioned from
-- the repository alone. Safe to run repeatedly: CREATE ... IF NOT EXISTS,
-- CREATE OR REPLACE, and drop/create policy patterns only.

create extension if not exists pgcrypto with schema extensions;

-- ---------------------------------------------------------------------------
-- Schemas
-- ---------------------------------------------------------------------------
create schema if not exists private;

-- ---------------------------------------------------------------------------
-- Tables
-- ---------------------------------------------------------------------------
create table if not exists public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  display_name text,
  avatar_url text,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.user_roles (
  user_id uuid primary key references auth.users (id) on delete cascade,
  role text not null default 'user',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint user_roles_role_check check (role in ('user','admin','owner'))
);

create table if not exists public.subscription_plans (
  id uuid primary key default gen_random_uuid(),
  code text not null unique,
  name text not null,
  description text,
  price_amount numeric not null default 0,
  currency text not null default 'IDR',
  billing_period text not null default 'monthly',
  is_active boolean not null default false,
  features jsonb not null default '[]'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.subscriptions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  plan_id uuid references public.subscription_plans (id) on delete set null,
  status text not null default 'pending',
  started_at timestamptz,
  expires_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint subscriptions_status_check check (
    status in ('pending','active','inactive','cancelled','expired')
  )
);

create table if not exists public.app_settings (
  key text primary key,
  value jsonb not null default '{}'::jsonb,
  description text,
  updated_at timestamptz not null default now()
);

create table if not exists public.generation_history (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  provider_id uuid,
  model_id uuid,
  generation_type text not null,
  prompt text,
  status text not null default 'queued',
  result_urls jsonb not null default '[]'::jsonb,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint generation_history_status_check check (
    status in ('queued','processing','success','failed','cancelled','expired')
  )
);

create table if not exists public.providers (
  id uuid primary key default gen_random_uuid(),
  code text not null unique,
  name text not null,
  description text,
  integration_type text not null,
  is_active boolean not null default false,
  config jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.models (
  id uuid primary key default gen_random_uuid(),
  provider_id uuid not null references public.providers (id) on delete cascade,
  code text not null,
  name text not null,
  description text,
  category text not null,
  is_active boolean not null default false,
  config jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  unique (provider_id, code)
);

create table if not exists public.transactions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  plan_id uuid references public.subscription_plans (id) on delete set null,
  amount numeric not null,
  currency text not null default 'IDR',
  status text not null default 'pending',
  payment_provider text,
  external_reference text,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.credit_ledger (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  amount integer not null,
  balance_after integer,
  entry_type text not null,
  reference_id uuid,
  description text,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create table if not exists public.audit_logs (
  id uuid primary key default gen_random_uuid(),
  actor_user_id uuid,
  action text not null,
  target_type text,
  target_id text,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create table if not exists public.google_flow_accounts (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users (id) on delete cascade,
  email text not null,
  created_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- Indexes
-- ---------------------------------------------------------------------------
create index if not exists generation_history_user_created_idx
  on public.generation_history (user_id, created_at desc);
create index if not exists generation_history_status_idx
  on public.generation_history (status);
create index if not exists generation_history_provider_id_idx
  on public.generation_history (provider_id);
create index if not exists generation_history_model_id_idx
  on public.generation_history (model_id);
create index if not exists subscriptions_user_status_idx
  on public.subscriptions (user_id, status);
create index if not exists subscriptions_plan_id_idx
  on public.subscriptions (plan_id);
create index if not exists transactions_user_created_idx
  on public.transactions (user_id, created_at desc);
create index if not exists transactions_plan_id_idx
  on public.transactions (plan_id);
create index if not exists credit_ledger_user_created_idx
  on public.credit_ledger (user_id, created_at desc);
create index if not exists audit_logs_created_idx
  on public.audit_logs (created_at desc);
create index if not exists audit_logs_actor_user_id_idx
  on public.audit_logs (actor_user_id);
create index if not exists google_flow_accounts_user_created_idx
  on public.google_flow_accounts (user_id, created_at);
create unique index if not exists google_flow_accounts_user_email_uq
  on public.google_flow_accounts (user_id, lower(email));
create index if not exists models_provider_active_idx
  on public.models (provider_id, is_active);

-- ---------------------------------------------------------------------------
-- Helper functions (private)
-- ---------------------------------------------------------------------------
create or replace function private.has_staff_role()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1 from public.user_roles r
    where r.user_id = (select auth.uid())
      and r.role in ('admin','owner')
  );
$function$;

create or replace function private.has_owner_role()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1 from public.user_roles r
    where r.user_id = (select auth.uid())
      and r.role = 'owner'
  );
$function$;

create or replace function private.has_active_subscription()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1
    from public.subscriptions s
    where s.user_id = (select auth.uid())
      and s.status = 'active'
      and s.expires_at is not null
      and s.expires_at > now()
  );
$function$;

revoke all on function private.has_staff_role() from public, anon;
revoke all on function private.has_owner_role() from public, anon;
revoke all on function private.has_active_subscription() from public, anon;
grant execute on function private.has_staff_role() to authenticated;
grant execute on function private.has_owner_role() to authenticated;
grant execute on function private.has_active_subscription() to authenticated;

-- ---------------------------------------------------------------------------
-- updated_at triggers
-- ---------------------------------------------------------------------------
create or replace function public.set_updated_at()
returns trigger
language plpgsql
set search_path = ''
as $function$
begin
  new.updated_at = now();
  return new;
end;
$function$;

do $$
declare
  t record;
begin
  for t in
    select * from (values
      ('app_settings','settings_set_updated_at'),
      ('generation_history','history_set_updated_at'),
      ('models','models_set_updated_at'),
      ('profiles','profiles_set_updated_at'),
      ('providers','providers_set_updated_at'),
      ('subscription_plans','plans_set_updated_at'),
      ('subscriptions','subscriptions_set_updated_at'),
      ('transactions','transactions_set_updated_at'),
      ('user_roles','roles_set_updated_at')
    ) as v(tbl, trg)
  loop
    if not exists (
      select 1 from pg_trigger tg
      join pg_class c on c.oid = tg.tgrelid
      join pg_namespace n on n.oid = c.relnamespace
      where n.nspname = 'public' and c.relname = t.tbl and tg.tgname = t.trg
    ) then
      execute format(
        'create trigger %I before update on public.%I for each row execute function public.set_updated_at()',
        t.trg, t.tbl
      );
    end if;
  end loop;
end $$;

-- ---------------------------------------------------------------------------
-- New-user provisioning trigger
-- ---------------------------------------------------------------------------
create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
begin
  insert into public.profiles (id, display_name, avatar_url)
  values (
    new.id,
    nullif(new.raw_user_meta_data ->> 'display_name',''),
    nullif(new.raw_user_meta_data ->> 'avatar_url','')
  )
  on conflict (id) do nothing;

  insert into public.user_roles (user_id, role)
  values (new.id, 'user')
  on conflict (user_id) do nothing;

  return new;
end;
$function$;

do $$
begin
  if not exists (
    select 1 from pg_trigger tg
    join pg_class c on c.oid = tg.tgrelid
    join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'auth' and c.relname = 'users' and tg.tgname = 'on_auth_user_created'
  ) then
    create trigger on_auth_user_created
      after insert on auth.users
      for each row execute function public.handle_new_user();
  end if;
end $$;

-- ---------------------------------------------------------------------------
-- RLS
-- ---------------------------------------------------------------------------
alter table public.profiles enable row level security;
alter table public.user_roles enable row level security;
alter table public.subscription_plans enable row level security;
alter table public.subscriptions enable row level security;
alter table public.app_settings enable row level security;
alter table public.generation_history enable row level security;
alter table public.providers enable row level security;
alter table public.models enable row level security;
alter table public.transactions enable row level security;
alter table public.credit_ledger enable row level security;
alter table public.audit_logs enable row level security;
alter table public.google_flow_accounts enable row level security;

-- profiles
drop policy if exists profiles_select_self_or_staff on public.profiles;
create policy profiles_select_self_or_staff on public.profiles
  for select to authenticated
  using ((id = (select auth.uid())) or (select private.has_staff_role()));
drop policy if exists profiles_update_self on public.profiles;
create policy profiles_update_self on public.profiles
  for update to authenticated
  using ((id = (select auth.uid())))
  with check ((id = (select auth.uid())));

-- user_roles
drop policy if exists roles_select_self_or_staff on public.user_roles;
create policy roles_select_self_or_staff on public.user_roles
  for select to authenticated
  using ((user_id = (select auth.uid())) or (select private.has_staff_role()));

-- subscription_plans
drop policy if exists plans_read_active_or_staff on public.subscription_plans;
create policy plans_read_active_or_staff on public.subscription_plans
  for select to authenticated
  using (is_active or (select private.has_staff_role()));
drop policy if exists plans_staff_manage on public.subscription_plans;
create policy plans_staff_manage on public.subscription_plans
  for all to authenticated
  using ((select private.has_staff_role()))
  with check ((select private.has_staff_role()));

-- subscriptions
drop policy if exists subscriptions_select_own_or_staff on public.subscriptions;
create policy subscriptions_select_own_or_staff on public.subscriptions
  for select to authenticated
  using ((user_id = (select auth.uid())) or (select private.has_staff_role()));

-- app_settings
drop policy if exists settings_read_authenticated on public.app_settings;
create policy settings_read_authenticated on public.app_settings
  for select to authenticated using (true);
drop policy if exists settings_staff_manage on public.app_settings;
create policy settings_staff_manage on public.app_settings
  for all to authenticated
  using ((select private.has_staff_role()))
  with check ((select private.has_staff_role()));

-- generation_history
drop policy if exists history_insert_own on public.generation_history;
create policy history_insert_own on public.generation_history
  for insert to authenticated
  with check ((user_id = (select auth.uid())));
drop policy if exists history_select_own_or_staff on public.generation_history;
create policy history_select_own_or_staff on public.generation_history
  for select to authenticated
  using ((user_id = (select auth.uid())) or (select private.has_staff_role()));
drop policy if exists history_update_own on public.generation_history;
create policy history_update_own on public.generation_history
  for update to authenticated
  using ((user_id = (select auth.uid())))
  with check ((user_id = (select auth.uid())));
-- Server-side subscription gate (H1): restrictive policies AND with the
-- permissive ownership policies above, so expired users cannot start a
-- generation even from a modified client.
drop policy if exists generation_history_requires_subscription on public.generation_history;
create policy generation_history_requires_subscription on public.generation_history
  as restrictive for insert to authenticated
  with check ((select private.has_active_subscription()));

-- providers / models
drop policy if exists providers_read_active_or_staff on public.providers;
create policy providers_read_active_or_staff on public.providers
  for select to authenticated
  using (is_active or (select private.has_staff_role()));
drop policy if exists providers_staff_manage on public.providers;
create policy providers_staff_manage on public.providers
  for all to authenticated
  using ((select private.has_staff_role()))
  with check ((select private.has_staff_role()));
drop policy if exists models_read_active_or_staff on public.models;
create policy models_read_active_or_staff on public.models
  for select to authenticated
  using (
    (is_active and exists (
      select 1 from public.providers p where p.id = models.provider_id and p.is_active
    )) or (select private.has_staff_role())
  );
drop policy if exists models_staff_manage on public.models;
create policy models_staff_manage on public.models
  for all to authenticated
  using ((select private.has_staff_role()))
  with check ((select private.has_staff_role()));

-- transactions / credits / audit
drop policy if exists transactions_select_own_or_staff on public.transactions;
create policy transactions_select_own_or_staff on public.transactions
  for select to authenticated
  using ((user_id = (select auth.uid())) or (select private.has_staff_role()));
drop policy if exists ledger_select_own_or_staff on public.credit_ledger;
create policy ledger_select_own_or_staff on public.credit_ledger
  for select to authenticated
  using ((user_id = (select auth.uid())) or (select private.has_staff_role()));
drop policy if exists audit_staff_read on public.audit_logs;
create policy audit_staff_read on public.audit_logs
  for select to authenticated
  using ((select private.has_staff_role()));

-- google_flow_accounts (client currently stores accounts locally; RPC-managed)
drop policy if exists "Users read own Google Flow accounts" on public.google_flow_accounts;
create policy "Users read own Google Flow accounts" on public.google_flow_accounts
  for select to authenticated
  using ((select auth.uid()) = user_id);

-- ---------------------------------------------------------------------------
-- Grants (RLS remains the enforcement layer)
-- ---------------------------------------------------------------------------
grant usage on schema public to anon, authenticated, service_role;
grant select, insert, update, delete on
  public.profiles, public.user_roles, public.subscription_plans,
  public.subscriptions, public.app_settings, public.generation_history,
  public.providers, public.models, public.transactions, public.credit_ledger,
  public.audit_logs, public.google_flow_accounts
  to authenticated;
grant select on
  public.profiles, public.user_roles, public.subscription_plans,
  public.subscriptions, public.app_settings, public.generation_history,
  public.providers, public.models, public.transactions, public.credit_ledger,
  public.audit_logs, public.google_flow_accounts
  to anon;
grant all on all tables in schema public to service_role;

-- ---------------------------------------------------------------------------
-- Storage: generation-results hardening (M6)
-- ---------------------------------------------------------------------------
insert into storage.buckets (id, name, public, allowed_mime_types, file_size_limit)
values (
  'generation-results',
  'generation-results',
  false,
  array['image/png','image/jpeg','image/webp','image/avif','video/mp4','video/webm','video/quicktime'],
  104857600 -- 100 MB per file
)
on conflict (id) do update
set public = false,
    allowed_mime_types = excluded.allowed_mime_types,
    file_size_limit = excluded.file_size_limit;

drop policy if exists flowgen_generation_results_insert_own on storage.objects;
create policy flowgen_generation_results_insert_own on storage.objects
  for insert to authenticated
  with check (
    bucket_id = 'generation-results'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );
drop policy if exists flowgen_generation_results_select_own on storage.objects;
create policy flowgen_generation_results_select_own on storage.objects
  for select to authenticated
  using (
    bucket_id = 'generation-results'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );
drop policy if exists flowgen_generation_results_update_own on storage.objects;
create policy flowgen_generation_results_update_own on storage.objects
  for update to authenticated
  using (
    bucket_id = 'generation-results'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  )
  with check (
    bucket_id = 'generation-results'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );
drop policy if exists flowgen_generation_results_delete_own on storage.objects;
create policy flowgen_generation_results_delete_own on storage.objects
  for delete to authenticated
  using (
    bucket_id = 'generation-results'
    and (storage.foldername(name))[1] = (select auth.uid())::text
  );
-- Restrictive subscription gate on result uploads (H1).
drop policy if exists generation_results_requires_subscription on storage.objects;
create policy generation_results_requires_subscription on storage.objects
  as restrictive for insert to authenticated
  with check (
    bucket_id = 'generation-results'
    and (select private.has_active_subscription())
  );
drop policy if exists generation_results_update_requires_subscription on storage.objects;
create policy generation_results_update_requires_subscription on storage.objects
  as restrictive for update to authenticated
  with check (
    bucket_id = 'generation-results'
    and (select private.has_active_subscription())
  );
