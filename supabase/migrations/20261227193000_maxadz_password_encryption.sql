-- Enkripsi password MaxAdz at-rest (tahap 1 dari 2).
--
-- Password akun MaxAdz bersama tidak lagi disimpan plaintext. Edge function
-- menulis `password_encrypted` (AES-256-GCM, kunci hanya di secret edge
-- function MAXADZ_PASSWORD_ENCRYPTION_KEY) dan `password_fingerprint`
-- (HMAC-SHA256 untuk cek kesamaan password di jalur import tanpa dekripsi
-- di SQL). Model akun bersama dan siapa yang bisa memakai pool tidak berubah;
-- RLS/grant tabel tidak dilonggarkan (tetap service_role saja).
--
-- Urutan deploy: pasang secret kunci -> migrasi ini -> deploy edge function
-- (maxadz-admin/tools/gen/balance/import-worker) -> verifikasi -> migrasi
-- tahap 2 menghapus kolom plaintext. Kolom `password` diberi default ''
-- supaya kode baru (yang tidak lagi menulis kolom itu) bisa insert sebelum
-- kolom dihapus. Backfill baris lama tidak bisa dilakukan di SQL karena
-- kunci tidak ada di database; migrasi tahap 2 menolak berjalan bila masih
-- ada plaintext yang belum terenkripsi (fail-closed).
alter table public.maxadz_accounts
  add column if not exists password_encrypted text not null default '',
  add column if not exists password_fingerprint text not null default '';
alter table public.maxadz_accounts alter column password set default '';

-- RPC import: kesamaan password kini diperiksa lewat fingerprint, klaim
-- membawa ciphertext (worker mendekripsi di server), dan baris hasil import
-- menyalin ciphertext+fingerprint akun sumber.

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
      and coalesce(a.password_fingerprint, '') <> ''
  ), '[]'::jsonb);
end;
$function$;
revoke all on function public.maxadz_import_admin_sources() from public, anon, authenticated;
grant execute on function public.maxadz_import_admin_sources() to authenticated;

create or replace function public.maxadz_import_stage(p_source bigint,p_rows jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare j private.maxadz_import_jobs%rowtype; r record; n integer; have integer; kinds integer;
  source_fingerprint text; manifest text; existing_id bigint; existing_fingerprint text; pending_count integer;
begin
  if jsonb_typeof(p_rows) is distinct from 'array' or jsonb_array_length(p_rows) not between 1 and 200 then
    raise exception 'invalid_import';
  end if;
  if exists(select 1 from jsonb_array_elements(p_rows) x where jsonb_typeof(x) is distinct from 'object'
      or length(coalesce(x->>'email','')) not between 3 and 320
      or lower(trim(x->>'email')) !~ '^[a-z0-9._%+-]+@[a-z0-9.-]+[.][a-z]{2,}$'
      or jsonb_typeof(x->'reported_credits') is distinct from 'number'
      or (x->>'reported_credits') !~ '^[0-9]{1,10}$'
      or (x->>'reported_credits')::numeric > 1000000000)
    or (select count(distinct lower(trim(x->>'email'))) from jsonb_array_elements(p_rows) x) <> jsonb_array_length(p_rows) then
    raise exception 'invalid_import';
  end if;
  select count(*),count(nullif(a.password_fingerprint,'')),count(distinct nullif(a.password_fingerprint,'')) into n,have,kinds
    from public.maxadz_accounts a join jsonb_array_elements(p_rows) x on lower(a.email)=lower(trim(x->>'email'));
  if n=0 or n<>have or kinds<>1 then raise exception 'source_fingerprint_not_consistent'; end if;
  select a.password_fingerprint into source_fingerprint from public.maxadz_accounts a
    where a.id=p_source and a.is_active and a.status='active'
      and exists(select 1 from jsonb_array_elements(p_rows) x where lower(trim(x->>'email'))=lower(a.email));
  if source_fingerprint is null or source_fingerprint='' then raise exception 'invalid_source_account'; end if;
  select encode(sha256(convert_to(p_source::text||':'||string_agg(lower(trim(x->>'email'))||':'||(x->>'reported_credits'),E'\n' order by lower(trim(x->>'email'))),'UTF8')),'hex')
    into manifest from jsonb_array_elements(p_rows) x;
  -- Serialize duplicate stage requests; no repeat login/import on a replay.
  perform pg_advisory_xact_lock(hashtextextended('maxadz-import-stage',0));
  select * into j from private.maxadz_import_jobs where manifest_hash=manifest;
  if j.id is not null then return jsonb_build_object('job_id',j.id,'state',j.state,'already_staged',true); end if;
  if exists(select 1 from private.maxadz_import_jobs where state in ('staged','running')) then
    raise exception 'another_import_in_progress';
  end if;
  j.id:=gen_random_uuid(); j.salt:=gen_random_uuid();
  insert into private.maxadz_import_jobs(id,source_account_id,salt,source_hash,manifest_hash)
    values(j.id,p_source,j.salt,encode(sha256(convert_to(j.salt::text||'|'||source_fingerprint,'UTF8')),'hex'),manifest);
  for r in select value,ordinality::integer as ordinal from jsonb_array_elements(p_rows) with ordinality loop
    select a.id,encode(sha256(convert_to(j.salt::text||'|'||to_jsonb(a)::text,'UTF8')),'hex') into existing_id,existing_fingerprint
      from public.maxadz_accounts a where lower(a.email)=lower(trim(r.value->>'email')) order by a.id limit 1;
    insert into private.maxadz_import_entries(job_id,ordinal,email,reported_credits,state,account_id,result_code,existing_fingerprint)
      values(j.id,r.ordinal,lower(trim(r.value->>'email')),(r.value->>'reported_credits')::bigint,
        case when existing_id is null then 'pending' else 'existing' end,existing_id,
        case when existing_id is null then '' else 'existing_preserved' end,existing_fingerprint);
  end loop;
  select count(*) into pending_count from private.maxadz_import_entries where job_id=j.id and state='pending';
  if pending_count=0 then update private.maxadz_import_jobs set state='completed' where id=j.id; end if;
  return jsonb_build_object('job_id',j.id,'total',jsonb_array_length(p_rows),'existing',jsonb_array_length(p_rows)-pending_count,'pending',pending_count);
end $$;
revoke all on function public.maxadz_import_stage(bigint,jsonb) from public,anon,authenticated;
grant execute on function public.maxadz_import_stage(bigint,jsonb) to service_role;

create or replace function public.maxadz_import_claim(p_ticket text) returns jsonb
language plpgsql security definer set search_path='' as $$
declare j private.maxadz_import_jobs%rowtype; e private.maxadz_import_entries%rowtype; source_encrypted text; source_fingerprint text; claim uuid; existing_id bigint; fingerprint text;
begin
  if p_ticket is null or p_ticket !~ '^[a-f0-9]{64}$' then return null; end if;
  select * into j from private.maxadz_import_jobs where ticket_hash=encode(sha256(convert_to(p_ticket,'UTF8')),'hex')
    and ticket_expires_at>clock_timestamp() and state='running' for update;
  if j.id is null or j.lease is not null then return null; end if;
  if j.expires_at<=clock_timestamp() then
    update private.maxadz_import_jobs set state='halted',last_code='import_expired',ticket_hash=null,updated_at=now() where id=j.id; return null;
  end if;
  update private.maxadz_import_jobs set ticket_hash=null,ticket_expires_at=null where id=j.id;
  select password_encrypted, password_fingerprint into source_encrypted, source_fingerprint from public.maxadz_accounts where id=j.source_account_id and is_active and status='active';
  if source_fingerprint is null or source_fingerprint='' or encode(sha256(convert_to(j.salt::text||'|'||source_fingerprint,'UTF8')),'hex')<>j.source_hash then
    update private.maxadz_import_jobs set state='halted',last_code='source_changed',updated_at=now() where id=j.id;
    return null;
  end if;
  loop
    select * into e from private.maxadz_import_entries where job_id=j.id and state='pending' and attempts=0 order by ordinal limit 1 for update;
    if e.job_id is null then
      update private.maxadz_import_jobs set state='completed',updated_at=now() where id=j.id; return null;
    end if;
    -- An admin may have added this email since staging. Skip it before login,
    -- not just before insertion, to avoid changing that account's live session.
    select a.id,encode(sha256(convert_to(j.salt::text||'|'||to_jsonb(a)::text,'UTF8')),'hex') into existing_id,fingerprint
      from public.maxadz_accounts a where lower(a.email)=e.email order by a.id limit 1;
    exit when existing_id is null;
    update private.maxadz_import_entries set state='existing',account_id=existing_id,result_code='existing_preserved',existing_fingerprint=fingerprint
      where job_id=j.id and ordinal=e.ordinal;
  end loop;
  claim:=gen_random_uuid();
  update private.maxadz_import_jobs set lease=claim,lease_until=clock_timestamp()+interval '2 minutes',updated_at=now() where id=j.id;
  update private.maxadz_import_entries set state='verifying',attempts=1 where job_id=j.id and ordinal=e.ordinal;
  return jsonb_build_object('job_id',j.id,'lease',claim,'ordinal',e.ordinal,'email',e.email,'password_encrypted',source_encrypted);
end $$;
revoke all on function public.maxadz_import_claim(text) from public,anon,authenticated;
grant execute on function public.maxadz_import_claim(text) to service_role;

create or replace function public.maxadz_import_complete(p_job uuid,p_lease uuid,p_ordinal integer,p_code text,
  p_access text default null,p_refresh text default null,p_expires integer default null,p_balance bigint default null) returns jsonb
language plpgsql security definer set search_path='' as $$
declare j private.maxadz_import_jobs%rowtype; e private.maxadz_import_entries%rowtype; a public.maxadz_accounts%rowtype;
  aid bigint; target_state text; failures integer; stop boolean; inserted boolean:=false;
begin
  select * into j from private.maxadz_import_jobs where id=p_job for update;
  if j.id is null or j.state<>'running' or p_lease is null or j.lease is null or j.lease_until is null
    or j.lease is distinct from p_lease or j.lease_until<=clock_timestamp() or j.expires_at<=clock_timestamp() then return jsonb_build_object('accepted',false); end if;
  select * into e from private.maxadz_import_entries where job_id=p_job and ordinal=p_ordinal and state='verifying' for update;
  if e.job_id is null then return jsonb_build_object('accepted',false); end if;
  if p_code is null or p_code not in ('ok','auth_rejected','challenge_required','rate_limited','upstream_error','invalid_response','network_error') then raise exception 'invalid_result_code'; end if;
  -- Hosted MaxAdz has a partial lower(email) index for active rows, unlike
  -- the historical local schema's UNIQUE(email). Serialize the short save
  -- with legacy admin writes too; do not add constraints/change old accounts.
  lock table public.maxadz_accounts in share row exclusive mode;
  select * into a from public.maxadz_accounts where id=j.source_account_id;
  if a.id is null or a.is_active is distinct from true or a.status is distinct from 'active' or coalesce(a.password_encrypted,'')='' or coalesce(a.password_fingerprint,'')='' or encode(sha256(convert_to(j.salt::text||'|'||a.password_fingerprint,'UTF8')),'hex')<>j.source_hash then
    update private.maxadz_import_jobs set state='halted',last_code='source_changed',lease=null,updated_at=now() where id=p_job;
    update private.maxadz_import_entries set state='failed',result_code='source_changed' where job_id=p_job and ordinal=p_ordinal;
    return jsonb_build_object('accepted',false);
  end if;
  if p_code='ok' then
    if coalesce(length(p_access),0) not between 1 and 8192 or coalesce(length(p_refresh),0)>8192 or p_balance is null or p_balance not between 0 and 1000000000 then raise exception 'invalid_verified_result'; end if;
    perform pg_advisory_xact_lock(hashtextextended('maxadz-email:'||e.email,0));
    select id into aid from public.maxadz_accounts where lower(email)=e.email order by id limit 1;
    if aid is null then
      insert into public.maxadz_accounts(label,email,password_encrypted,password_fingerprint,access_token,refresh_token,token_expires_at,points,status,is_active,last_error)
        values('Impor MaxAdz #'||lpad(e.ordinal::text,3,'0'),e.email,a.password_encrypted,a.password_fingerprint,p_access,coalesce(p_refresh,''),
          now()+make_interval(secs=>case when p_expires>0 then least(p_expires,604800) else 1200 end),p_balance,'active',p_balance>0,'')
        on conflict do nothing returning id into aid;
      inserted:=aid is not null;
      if not inserted then select id into aid from public.maxadz_accounts where lower(email)=e.email order by id limit 1; end if;
    end if;
    if aid is null then raise exception 'import_save_failed'; end if;
    target_state:=case when not inserted then 'existing' when p_balance=0 then 'no_credit' else 'imported' end;
    update private.maxadz_import_entries set state=target_state,account_id=aid,verified_credits=case when inserted then p_balance else null end,
      result_code=case when inserted then 'verified' else 'existing_preserved' end where job_id=p_job and ordinal=p_ordinal;
    failures:=0;
  else
    target_state:='failed'; failures:=j.consecutive_failures+1;
    update private.maxadz_import_entries set state='failed',result_code=p_code where job_id=p_job and ordinal=p_ordinal;
  end if;
  stop:=p_code in ('rate_limited','challenge_required') or failures>=3;
  update private.maxadz_import_jobs set lease=null,lease_until=null,consecutive_failures=failures,
    state=case when stop then 'halted' else 'running' end,last_code=p_code,updated_at=now() where id=p_job;
  if not stop then perform public.maxadz_import_dispatch(p_job); end if;
  return jsonb_build_object('accepted',true,'state',target_state,'halted',stop);
end $$;
revoke all on function public.maxadz_import_complete(uuid,uuid,integer,text,text,text,integer,bigint) from public,anon,authenticated;
grant execute on function public.maxadz_import_complete(uuid,uuid,integer,text,text,text,integer,bigint) to service_role;

notify pgrst,'reload schema';
