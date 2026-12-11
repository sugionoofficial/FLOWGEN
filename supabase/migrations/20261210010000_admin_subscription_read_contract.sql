-- auth.users.email is varchar(255) in hosted Supabase. PL/pgSQL RETURN QUERY
-- requires the exact declared result types: COALESCE(varchar,'') is still
-- varchar, not text. This caused SQLSTATE 42804 instead of an account list.
-- Read contract only: do not change prices, roles, payments, or subscriptions.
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
    coalesce(u.email, '')::text,
    coalesce(p.display_name, '')::text,
    coalesce(r.role, 'user')::text,
    coalesce(s.status, 'none')::text,
    s.expires_at,
    coalesce(sp.name, 'Belum ada paket')::text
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

revoke all on function public.admin_list_subscription_accounts() from public, anon;
grant execute on function public.admin_list_subscription_accounts() to authenticated;
notify pgrst, 'reload schema';
