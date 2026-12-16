-- Credit-aware submission pool. Only service-role code may claim credentials,
-- report a freshly verified provider balance, or retire accounts. Installation
-- does NOT delete accounts based on cached balances.
create schema if not exists private;
alter table public.maxadz_accounts add column if not exists credit_retiring boolean not null default false;
create table private.maxadz_generation_leases (
  account_id bigint primary key,
  lease uuid not null,
  expires_at timestamptz not null
);
alter table private.maxadz_generation_leases enable row level security;
revoke all on private.maxadz_generation_leases from public, anon, authenticated;

create function private.maxadz_delete_retired(p_id bigint) returns void
language plpgsql security definer set search_path='' as $$
begin
  perform 1 from public.maxadz_accounts where id=p_id for update;
  delete from public.maxadz_accounts a where a.id=p_id and a.credit_retiring and a.points < 50
    and not exists(select 1 from private.maxadz_generation_leases l where l.account_id=a.id and l.expires_at>now())
    and not exists(select 1 from public.maxadz_records r where r.account_id=a.id and (r.status is null or r.status not in (1,2)));
  if not exists(select 1 from public.maxadz_accounts where id=p_id) then
    delete from private.maxadz_generation_leases where account_id=p_id;
  end if;
end $$;
revoke all on function private.maxadz_delete_retired(bigint) from public, anon, authenticated;

create function public.maxadz_claim_generation(p_excluded bigint[] default '{}') returns jsonb
language plpgsql security definer set search_path='' as $$
declare v_account public.maxadz_accounts%rowtype; ticket uuid := gen_random_uuid(); retired record;
begin
  for retired in select id from public.maxadz_accounts where credit_retiring limit 100 loop
    perform private.maxadz_delete_retired(retired.id);
  end loop;
  select a.* into v_account from public.maxadz_accounts a where a.is_active and a.status='active' and not a.credit_retiring
    and not (a.id=any(coalesce(p_excluded,'{}'::bigint[])))
    and not exists(select 1 from private.maxadz_generation_leases l where l.account_id=a.id and l.expires_at>now())
    order by a.last_used_at asc nulls first,a.id for update of a skip locked limit 1;
  if not found then return null; end if;
  insert into private.maxadz_generation_leases values(v_account.id,ticket,now()+interval '10 minutes')
    on conflict(account_id) do update set lease=excluded.lease,expires_at=excluded.expires_at;
  update public.maxadz_accounts set last_used_at=now(),use_count=coalesce(use_count,0)+1,updated_at=now() where id=v_account.id;
  return jsonb_build_object('account',to_jsonb(v_account),'lease',ticket);
end $$;
revoke all on function public.maxadz_claim_generation(bigint[]) from public,anon,authenticated;
grant execute on function public.maxadz_claim_generation(bigint[]) to service_role;

create function public.maxadz_generation_credit(p_id bigint,p_lease uuid,p_points bigint) returns void
language plpgsql security definer set search_path='' as $$
begin
  if p_points is null or p_points<0 or p_points>9007199254740991 then raise exception 'invalid_balance'; end if;
  perform 1 from public.maxadz_accounts where id=p_id for update;
  if not exists(select 1 from private.maxadz_generation_leases where account_id=p_id and lease=p_lease and expires_at>now()) then
    raise exception 'invalid_generation_lease';
  end if;
  update public.maxadz_accounts set points=p_points,updated_at=now(),
    credit_retiring=credit_retiring or p_points<50,
    is_active=case when p_points<50 then false else is_active end,
    status=case when p_points<50 then 'low_credit' else status end
    where id=p_id;
end $$;
revoke all on function public.maxadz_generation_credit(bigint,uuid,bigint) from public,anon,authenticated;
grant execute on function public.maxadz_generation_credit(bigint,uuid,bigint) to service_role;

create function public.maxadz_release_generation(p_id bigint,p_lease uuid,p_uncertain boolean default false) returns void
language plpgsql security definer set search_path='' as $$
begin
  perform 1 from public.maxadz_accounts where id=p_id for update;
  if not exists(select 1 from private.maxadz_generation_leases where account_id=p_id and lease=p_lease) then return; end if;
  -- A timeout or unpersisted accepted submit must never lead to deletion or an
  -- automatic duplicate generation. Keep it out of the pool for admin review.
  if p_uncertain then
    update public.maxadz_accounts set is_active=false,status='submit_unknown',credit_retiring=false,
      last_error='Status submit belum pasti. Periksa di MaxAdz sebelum mengaktifkan ulang.',updated_at=now() where id=p_id;
  end if;
  delete from private.maxadz_generation_leases where account_id=p_id and lease=p_lease;
  perform private.maxadz_delete_retired(p_id);
end $$;
revoke all on function public.maxadz_release_generation(bigint,uuid,boolean) from public,anon,authenticated;
grant execute on function public.maxadz_release_generation(bigint,uuid,boolean) to service_role;

create function private.maxadz_retired_after_record() returns trigger
language plpgsql security definer set search_path='' as $$
begin
  perform private.maxadz_delete_retired(old.account_id);
  return null;
end $$;
revoke all on function private.maxadz_retired_after_record() from public,anon,authenticated;
create trigger maxadz_retired_after_record after update of status or delete on public.maxadz_records
  for each row execute function private.maxadz_retired_after_record();
