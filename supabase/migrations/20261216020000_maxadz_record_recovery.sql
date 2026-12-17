-- The hosted MaxAdz history table predates the repository migrations. Keep its
-- RLS and existing policies; only the edge service needs to upsert/read history.
-- The identity sequence is separate from table privileges in PostgreSQL.
grant select, insert, update on public.maxadz_records to service_role;
grant usage, select on sequence public.maxadz_records_id_seq to service_role;

-- A staff member may explicitly release an ambiguous submit after checking the
-- provider history. Never auto-recover accounts in a migration or from a token
-- refresh, balance check, or ordinary activation toggle.
create or replace function public.maxadz_admin_recover(p_id bigint, p_confirm boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare a public.maxadz_accounts%rowtype;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'staff_required';
  end if;
  if p_confirm is distinct from true then raise exception 'consent_required'; end if;
  if p_id is null or p_id <= 0 then raise exception 'account_not_found'; end if;

  select * into a from public.maxadz_accounts where id = p_id for update;
  if not found then raise exception 'account_not_found'; end if;
  if a.status = 'active' and a.is_active then
    return jsonb_build_object('id', a.id, 'status', a.status, 'ok', true);
  end if;
  if a.status <> 'submit_unknown' then raise exception 'account_not_quarantined'; end if;
  if a.credit_retiring then raise exception 'account_retiring'; end if;
  if exists(select 1 from private.maxadz_generation_leases l where l.account_id = p_id and l.expires_at > now()) then
    raise exception 'account_busy';
  end if;

  update public.maxadz_accounts
    set status = 'active', is_active = true, last_error = '', updated_at = now()
    where id = p_id;
  return jsonb_build_object('id', a.id, 'status', 'active', 'ok', true);
end;
$function$;
revoke all on function public.maxadz_admin_recover(bigint, boolean) from public, anon, authenticated;
grant execute on function public.maxadz_admin_recover(bigint, boolean) to authenticated;

notify pgrst, 'reload schema';
