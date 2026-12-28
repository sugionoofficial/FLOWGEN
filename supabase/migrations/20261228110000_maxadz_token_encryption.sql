-- Enkripsi token sesi MaxAdz at-rest (tahap 1 dari 2).
--
-- access_token/refresh_token akun MaxAdz bersama tidak lagi disimpan
-- plaintext. Edge function menulis access_token_encrypted /
-- refresh_token_encrypted (AES-256-GCM, IV acak per nilai, kunci terpisah
-- hanya di secret MAXADZ_TOKEN_ENCRYPTION_KEY). Worker import mengenkripsi
-- token hasil login sebelum memanggil RPC complete, jadi RPC ini hanya
-- menerima dan menyimpan ciphertext. Model akun bersama tidak berubah;
-- RLS/grant tidak dilonggarkan.
--
-- Urutan: secret -> migrasi ini -> deploy function -> verifikasi -> tahap 2.
-- Kolom plaintext diberi default '' agar kode baru bisa insert sebelum
-- kolom dihapus. Backfill tidak bisa di SQL (kunci di luar database);
-- tahap 2 fail-closed bila plaintext belum terenkripsi.
alter table public.maxadz_accounts
  add column if not exists access_token_encrypted text not null default '',
  add column if not exists refresh_token_encrypted text not null default '';
alter table public.maxadz_accounts alter column access_token set default '';
alter table public.maxadz_accounts alter column refresh_token set default '';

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
    if coalesce(length(p_access),0) not between 1 and 12000 or coalesce(p_access,'') not like 'enc:v1:%' or coalesce(length(p_refresh),0)>12000 or (coalesce(p_refresh,'')<>'' and p_refresh not like 'enc:v1:%') or p_balance is null or p_balance not between 0 and 1000000000 then raise exception 'invalid_verified_result'; end if;
    perform pg_advisory_xact_lock(hashtextextended('maxadz-email:'||e.email,0));
    select id into aid from public.maxadz_accounts where lower(email)=e.email order by id limit 1;
    if aid is null then
      insert into public.maxadz_accounts(label,email,password_encrypted,password_fingerprint,access_token_encrypted,refresh_token_encrypted,token_expires_at,points,status,is_active,last_error)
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

notify pgrst, 'reload schema';
