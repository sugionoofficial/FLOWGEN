-- FLOWGEN subscription plan assignment
-- Lets Admin/Owner pick which subscription package (plan) to apply to a
-- user's subscription from Admin Center -> User. admin_manage_subscription
-- gains an optional p_plan_id; when provided it is set on the subscription
-- (on insert and on update). Existing plan is kept when p_plan_id is null.

drop function if exists public.admin_manage_subscription(uuid, text, integer);

create or replace function public.admin_manage_subscription(
  p_user_id uuid,
  p_status text,
  p_extend_days integer default 0,
  p_plan_id uuid default null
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
  v_plan_id uuid;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_status is null or p_status not in ('active', 'pending', 'expired', 'cancelled', 'failed') then
    raise exception 'Status langganan tidak valid.';
  end if;
  if p_extend_days is null or p_extend_days < 0 or p_extend_days > 3650 then
    raise exception 'Perpanjangan harus antara 0 sampai 3650 hari.';
  end if;
  if p_plan_id is not null and not exists (
    select 1 from public.subscription_plans sp where sp.id = p_plan_id
  ) then
    raise exception 'Paket langganan tidak valid.';
  end if;

  select s.id, s.started_at, s.expires_at, s.plan_id
    into v_subscription_id, v_started_at, v_expires_at, v_plan_id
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
      user_id, status, plan_id, started_at, expires_at
    ) values (
      p_user_id,
      p_status,
      p_plan_id,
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
        plan_id = coalesce(p_plan_id, plan_id),
        started_at = v_started_at,
        expires_at = v_expires_at,
        updated_at = pg_catalog.now()
    where id = v_subscription_id;
  end if;

  return v_subscription_id;
end;
$function$;

revoke all on function public.admin_manage_subscription(uuid, text, integer, uuid) from public, anon;
grant execute on function public.admin_manage_subscription(uuid, text, integer, uuid) to authenticated;
