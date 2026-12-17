-- Staff-facing, credential-free entry points for the Android MaxAdz CSV import.
-- The existing service-only stage/dispatch/claim/complete functions remain intact.
create or replace function public.maxadz_import_admin_sources()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'staff_required';
  end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object('id', a.id, 'label', coalesce(a.label, ''), 'email', a.email) order by a.id)
    from public.maxadz_accounts a
    where a.is_active is true and a.status = 'active'
      and coalesce(a.password, '') <> ''
  ), '[]'::jsonb);
end;
$function$;
revoke all on function public.maxadz_import_admin_sources() from public, anon, authenticated;
grant execute on function public.maxadz_import_admin_sources() to authenticated;

-- Read-only aggregate progress. No entries, passwords, tokens, tickets, leases,
-- fingerprints, or provider responses are exposed to an Android client.
create or replace function public.maxadz_import_admin_status(p_job uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare j private.maxadz_import_jobs%rowtype; counts jsonb;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'staff_required';
  end if;
  select * into j from private.maxadz_import_jobs where id = p_job;
  if j.id is null then raise exception 'import_not_found'; end if;
  select jsonb_build_object(
    'total', count(*),
    'existing', count(*) filter (where e.state = 'existing'),
    'pending', count(*) filter (where e.state = 'pending'),
    'verifying', count(*) filter (where e.state = 'verifying'),
    'imported', count(*) filter (where e.state = 'imported'),
    'no_credit', count(*) filter (where e.state = 'no_credit'),
    'failed', count(*) filter (where e.state = 'failed'),
    'unknown', count(*) filter (where e.state = 'unknown'),
    'verified_credits', coalesce(sum(e.verified_credits), 0)
  ) into counts from private.maxadz_import_entries e where e.job_id = j.id;
  return jsonb_build_object('job_id', j.id, 'state', j.state, 'last_code', j.last_code) || counts;
end;
$function$;
revoke all on function public.maxadz_import_admin_status(uuid) from public, anon, authenticated;
grant execute on function public.maxadz_import_admin_status(uuid) to authenticated;

-- A new manifest dispatches once, only after explicit in-app consent. Replays
-- return the original job's status and never dispatch/revive a halted import.
create or replace function public.maxadz_import_admin_start(p_source bigint, p_rows jsonb, p_confirm boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare staged jsonb; job uuid; status jsonb;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'staff_required';
  end if;
  if p_confirm is distinct from true then raise exception 'consent_required'; end if;
  if p_source is null or p_source <= 0 then raise exception 'invalid_source_account'; end if;
  if jsonb_typeof(p_rows) is distinct from 'array' or jsonb_array_length(p_rows) not between 1 and 200 then
    raise exception 'invalid_import';
  end if;
  if exists (
    select 1 from jsonb_array_elements(p_rows) x
    where case when jsonb_typeof(x.value) = 'object' then
      exists (select 1 from jsonb_object_keys(x.value) k where k not in ('email', 'reported_credits'))
    else true end
  ) then raise exception 'invalid_import'; end if;

  staged := public.maxadz_import_stage(p_source, p_rows);
  job := (staged->>'job_id')::uuid;
  if coalesce((staged->>'already_staged')::boolean, false) then
    status := public.maxadz_import_admin_status(job);
    return status || jsonb_build_object('already_staged', true);
  end if;
  if coalesce((staged->>'pending')::integer, 0) > 0 then
    perform public.maxadz_import_dispatch(job);
  end if;
  status := public.maxadz_import_admin_status(job);
  return status || jsonb_build_object('already_staged', false);
end;
$function$;
revoke all on function public.maxadz_import_admin_start(bigint, jsonb, boolean) from public, anon, authenticated;
grant execute on function public.maxadz_import_admin_start(bigint, jsonb, boolean) to authenticated;

notify pgrst, 'reload schema';
