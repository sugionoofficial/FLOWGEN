-- FLOWGEN admin user management
-- Adds per-user account status (active/suspended/banned/deleted) and
-- security-definer RPCs so Admin/Owner can edit, suspend, ban, delete
-- users and manage their subscriptions from one screen.

alter table public.profiles
  add column if not exists status text not null default 'active';

alter table public.profiles
  drop constraint if exists profiles_status_check;
alter table public.profiles
  add constraint profiles_status_check check (status in ('active', 'suspended', 'banned', 'deleted'));

update public.profiles
  set status = 'active'
  where status is null or status = '';

create or replace function public.admin_list_users()
returns table (
  user_id uuid,
  email text,
  display_name text,
  role text,
  user_status text,
  subscription_status text,
  plan_name text,
  expires_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  return query
  select
    u.id,
    coalesce(u.email::text, ''),
    coalesce(p.display_name, ''),
    coalesce(r.role, 'user'),
    coalesce(p.status, 'active'),
    coalesce(s.status, 'none'),
    coalesce(sp.name, 'Belum ada paket'),
    s.expires_at
  from auth.users u
  left join public.profiles p on p.id = u.id
  left join lateral (
    select ur.role
    from public.user_roles ur
    where ur.user_id = u.id
    order by case ur.role when 'owner' then 1 when 'admin' then 2 else 3 end
    limit 1
  ) r on true
  left join lateral (
    select sub.status, sub.expires_at, sub.plan_id
    from public.subscriptions sub
    where sub.user_id = u.id
    order by sub.created_at desc
    limit 1
  ) s on true
  left join public.subscription_plans sp on sp.id = s.plan_id
  where coalesce(p.status, 'active') <> 'deleted'
  order by u.created_at desc;
end;
$function$;

create or replace function public.admin_update_user(
  p_user_id uuid,
  p_display_name text,
  p_role text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_role is null or p_role not in ('user', 'admin', 'owner') then
    raise exception 'Role tidak valid: user, admin, atau owner.';
  end if;

  update public.profiles
  set display_name = p_display_name,
      updated_at = pg_catalog.now()
  where id = p_user_id;

  insert into public.user_roles (user_id, role, updated_at)
  values (p_user_id, p_role, pg_catalog.now())
  on conflict (user_id)
  do update set role = excluded.role, updated_at = pg_catalog.now();

  return p_user_id;
end;
$function$;

create or replace function public.admin_set_user_status(
  p_user_id uuid,
  p_status text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_status is null or p_status not in ('active', 'suspended', 'banned', 'deleted') then
    raise exception 'Status akun tidak valid: active, suspended, banned, deleted.';
  end if;

  update public.profiles
  set status = p_status,
      updated_at = pg_catalog.now()
  where id = p_user_id;

  if p_status = 'deleted' then
    delete from public.subscriptions where user_id = p_user_id;
  end if;

  return p_user_id;
end;
$function$;

revoke all on function public.admin_list_users() from public, anon;
revoke all on function public.admin_update_user(uuid, text, text) from public, anon;
revoke all on function public.admin_set_user_status(uuid, text) from public, anon;
grant execute on function public.admin_list_users() to authenticated;
grant execute on function public.admin_update_user(uuid, text, text) to authenticated;
grant execute on function public.admin_set_user_status(uuid, text) to authenticated;
