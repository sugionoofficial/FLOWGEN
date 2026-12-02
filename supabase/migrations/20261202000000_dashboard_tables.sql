-- ---------------------------------------------------------------------------
-- FLOWGEN dashboard tables
-- ---------------------------------------------------------------------------
-- Backing tables for the main dashboard:
--   dashboard_account_stats: one row per account with the number of
--                            generated images, videos, and music.
--   dashboard_videos:        example videos shown on the dashboard,
--                            managed from Admin Center → Dashboard.
-- ---------------------------------------------------------------------------

create table if not exists public.dashboard_account_stats (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null unique references auth.users (id) on delete cascade,
  display_name text not null default '',
  email text not null default '',
  image_count integer not null default 0,
  video_count integer not null default 0,
  music_count integer not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.dashboard_videos (
  id uuid primary key default gen_random_uuid(),
  title text not null default '',
  category text not null default 'vlog',
  url text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

-- ---------------------------------------------------------------------------
-- Indexes
-- ---------------------------------------------------------------------------
create index if not exists dashboard_account_stats_user_created_idx
  on public.dashboard_account_stats (user_id);
create index if not exists dashboard_videos_category_idx
  on public.dashboard_videos (category);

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

drop trigger if exists dashboard_account_stats_set_updated_at on public.dashboard_account_stats;
create trigger dashboard_account_stats_set_updated_at
  before update on public.dashboard_account_stats
  for each row execute function public.set_updated_at();

drop trigger if exists dashboard_videos_set_updated_at on public.dashboard_videos;
create trigger dashboard_videos_set_updated_at
  before update on public.dashboard_videos
  for each row execute function public.set_updated_at();

-- ---------------------------------------------------------------------------
-- Row level security
-- ---------------------------------------------------------------------------
alter table public.dashboard_account_stats enable row level security;
alter table public.dashboard_videos enable row level security;

-- Regular users can read their own stats row.
drop policy if exists dashboard_account_stats_select_self on public.dashboard_account_stats;
create policy dashboard_account_stats_select_self on public.dashboard_account_stats
  for select
  to authenticated
  using (user_id = auth.uid());

-- Staff can read all stats rows (Admin Center).
drop policy if exists dashboard_account_stats_select_staff on public.dashboard_account_stats;
create policy dashboard_account_stats_select_staff on public.dashboard_account_stats
  for select
  to authenticated
  using (private.has_staff_role());

-- Regular users cannot modify their own stats — statistics are managed
-- through Admin Center only (staff).
drop policy if exists dashboard_account_stats_staff_all on public.dashboard_account_stats;
create policy dashboard_account_stats_staff_all on public.dashboard_account_stats
  for all
  to authenticated
  using (private.has_staff_role())
  with check (private.has_staff_role());

-- Contoh video tampil di dashboard untuk semua authenticated user (read).
drop policy if exists dashboard_videos_select_all on public.dashboard_videos;
create policy dashboard_videos_select_all on public.dashboard_videos
  for select
  to authenticated
  using (true);

-- Hanya staff yang dapat mengelola contoh video (Admin Center → Dashboard).
drop policy if exists dashboard_videos_staff_manage on public.dashboard_videos;
create policy dashboard_videos_staff_manage on public.dashboard_videos
  for all
  to authenticated
  using (private.has_staff_role())
  with check (private.has_staff_role());

-- The RLS policies above rely on private.has_staff_role(). Role
-- 'authenticated' must hold EXECUTE on the helper functions, otherwise
-- policy evaluation fails with "permission denied" for every authenticated
-- request (staff or not).
grant execute on function private.has_staff_role() to authenticated;
grant execute on function private.has_owner_role() to authenticated;
grant execute on function private.has_active_subscription() to authenticated;

-- RLS only controls which rows are visible. PostgreSQL also requires
-- table-level privileges for the authenticated role to run SELECT/INSERT/
-- UPDATE/DELETE at all — without these grants every write (and read) fails
-- with "permission denied" even when the RLS policy would allow it.
grant select, insert, update, delete on public.dashboard_account_stats to authenticated;
grant select, insert, update, delete on public.dashboard_videos to authenticated;
