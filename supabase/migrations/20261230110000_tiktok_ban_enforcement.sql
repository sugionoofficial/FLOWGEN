-- Ban/suspend menghentikan automasi TikTok terjadwal, bukan hanya fungsi
-- user-facing: ticket tidak dibuat dan tidak bisa ditukar untuk akun yang
-- status profiles-nya bukan active (profil hilang = legacy, dianggap aktif,
-- konsisten dengan private.is_account_active()).
create or replace function public.claim_tiktok_worker_ticket(p_ticket text) returns jsonb
language plpgsql security definer set search_path='' as $$
declare t private.tiktok_worker_tickets%rowtype;
begin
  if p_ticket is null or p_ticket !~ '^[a-f0-9]{64}$' then return null; end if;
  delete from private.tiktok_worker_tickets
    where ticket_hash=encode(extensions.digest(p_ticket,'sha256'),'hex') and expires_at>clock_timestamp()
    returning * into t;
  if t.ticket_hash is null then return null; end if;
  if exists(select 1 from public.profiles p where p.id=t.user_id and p.status<>'active') then return null; end if;
  if not exists(select 1 from private.tiktok_app where enabled and revision=t.app_revision) or not exists(
    select 1 from private.tiktok_connections c join private.tiktok_campaigns r on r.connection_id=c.id
    where c.id=t.connection_id and c.user_id=t.user_id and c.status='connected' and r.enabled and r.revision=t.campaign_revision
  ) then return null; end if;
  return jsonb_build_object('user_id',t.user_id,'connection_id',t.connection_id);
end $$;
revoke all on function public.claim_tiktok_worker_ticket(text) from public,anon,authenticated;
grant execute on function public.claim_tiktok_worker_ticket(text) to service_role;

create or replace function private.tiktok_tick() returns void language plpgsql security definer set search_path='' as $$
declare row record; ticket text; app_rev integer;
begin
  delete from private.tiktok_oauth where expires_at<now();
  delete from private.tiktok_worker_tickets where expires_at<clock_timestamp();
  update private.tiktok_jobs set state=case when state in ('queued','review','failed') then 'skipped' else state end, comment_text='',caption='',reply_text='',note='Konten dihapus setelah 30 hari.'
    where created_at<now()-interval '30 days' and (comment_text<>'' or reply_text<>'');
  select revision into app_rev from private.tiktok_app where enabled;
  if app_rev is null then return; end if;
  for row in select r.connection_id,c.user_id,r.revision from private.tiktok_campaigns r join private.tiktok_connections c on c.id=r.connection_id
    where r.enabled and c.status='connected' and r.next_poll_at<=now() and (c.lease_until is null or c.lease_until<=now())
      and not exists(select 1 from public.profiles p where p.id=c.user_id and p.status<>'active')
      and not exists(select 1 from private.tiktok_worker_tickets t where t.connection_id=c.id)
    order by r.next_poll_at limit 3 for update of r skip locked loop
    ticket:=encode(extensions.gen_random_bytes(32),'hex');
    insert into private.tiktok_worker_tickets(ticket_hash,connection_id,user_id,app_revision,campaign_revision,expires_at)
      values(encode(extensions.digest(ticket,'sha256'),'hex'),row.connection_id,row.user_id,app_rev,row.revision,clock_timestamp()+interval '2 minutes');
    update private.tiktok_campaigns set next_poll_at=now()+interval '5 minutes' where connection_id=row.connection_id;
    perform net.http_post(url:='https://oipycbtmsvundgkxqmuk.supabase.co/functions/v1/tiktok-worker',
      headers:='{"Content-Type":"application/json"}'::jsonb,body:=jsonb_build_object('ticket',ticket),timeout_milliseconds:=120000);
  end loop;
end $$;
revoke all on function private.tiktok_tick() from public,anon,authenticated;
notify pgrst,'reload schema';
