-- FLOWGEN subscription administration
-- All roles require an active subscription. Only Admin/Owner may manage subscriptions.

-- Mutations are intentionally available only through the SECURITY DEFINER RPCs below.
-- Do not grant direct table INSERT/UPDATE to staff through RLS.
drop policy if exists subscriptions_staff_insert on public.subscriptions;
drop policy if exists subscriptions_staff_update on public.subscriptions;

alter table public.subscriptions
  drop constraint if exists subscriptions_active_requires_dates_check;
alter table public.subscriptions
  add constraint subscriptions_active_requires_dates_check
  check (
    status <> 'active'
    or (started_at is not null and expires_at is not null)
  );

create or replace function public.admin_list_subscription_accounts()
returns table (
  user_id uuid,
  email text,
  display_name text,
  role text,
  subscription_status text,
  expires_at timestamptz,
  plan_name text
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
    coalesce(u.email, ''),
    coalesce(p.display_name, ''),
    coalesce(r.role, 'user'),
    coalesce(s.status, 'none'),
    s.expires_at,
    coalesce(sp.name, 'Belum ada paket')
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
  order by u.created_at desc;
end;
$function$;

create or replace function public.admin_manage_subscription(
  p_user_id uuid,
  p_status text,
  p_extend_days integer default 0
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_subscription_id uuid;
  v_expires_at timestamptz;
  v_started_at timestamptz;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_status is null or p_status not in ('active', 'inactive', 'cancelled', 'expired', 'pending') then
    raise exception 'Status langganan tidak valid.';
  end if;
  if p_extend_days is null or p_extend_days < 0 or p_extend_days > 3650 then
    raise exception 'Perpanjangan harus antara 0 sampai 3650 hari.';
  end if;

  select s.id, s.started_at, s.expires_at
    into v_subscription_id, v_started_at, v_expires_at
  from public.subscriptions s
  where s.user_id = p_user_id
  order by s.created_at desc
  limit 1
  for update;

  if v_subscription_id is null then
    if p_status = 'active' and p_extend_days < 1 then
      raise exception 'Langganan baru yang aktif minimal 1 hari.';
    end if;

    insert into public.subscriptions (
      user_id, status, started_at, expires_at
    ) values (
      p_user_id,
      p_status,
      case when p_status = 'active' then pg_catalog.now() else null end,
      case when p_status = 'active' then pg_catalog.now() + pg_catalog.make_interval(days => p_extend_days) else null end
    )
    returning id into v_subscription_id;
  else
    if p_status = 'active' then
      if p_extend_days = 0 and (v_expires_at is null or v_expires_at <= pg_catalog.now()) then
        raise exception 'Masukkan jumlah hari untuk mengaktifkan atau memperpanjang langganan.';
      end if;
      v_started_at := coalesce(v_started_at, pg_catalog.now());
      if p_extend_days > 0 then
        v_expires_at := greatest(coalesce(v_expires_at, pg_catalog.now()), pg_catalog.now())
          + pg_catalog.make_interval(days => p_extend_days);
      end if;
    end if;

    update public.subscriptions
    set status = p_status,
        started_at = v_started_at,
        expires_at = v_expires_at,
        updated_at = pg_catalog.now()
    where id = v_subscription_id;
  end if;

  return v_subscription_id;
end;
$function$;

revoke all on function public.admin_list_subscription_accounts() from public, anon;
revoke all on function public.admin_manage_subscription(uuid, text, integer) from public, anon;
grant execute on function public.admin_list_subscription_accounts() to authenticated;
grant execute on function public.admin_manage_subscription(uuid, text, integer) to authenticated;
