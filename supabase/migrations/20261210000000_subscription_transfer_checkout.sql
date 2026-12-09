-- Manual checkout: prices/recipient are snapshotted by the server; only a
-- staff review activates a subscription. Proofs are PRIVATE and immutable.
create table if not exists public.subscription_payment_requests (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  plan_id uuid references public.subscription_plans(id) on delete set null,
  plan_code text not null,
  plan_name text not null,
  amount numeric not null check (amount > 0),
  currency text not null,
  billing_period text not null,
  duration_days integer not null check (duration_days between 1 and 366),
  bank_name text not null,
  account_number text not null,
  account_holder text not null,
  instructions text not null default '',
  status text not null default 'awaiting_payment'
    check (status in ('awaiting_payment','pending','approved','rejected','cancelled')),
  payer_name text,
  reference text,
  proof_path text,
  submitted_at timestamptz,
  reviewed_at timestamptz,
  reviewed_by uuid references auth.users(id) on delete set null,
  review_note text,
  subscription_id uuid references public.subscriptions(id) on delete set null,
  activated_until timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint payment_requires_proof check (status not in ('pending','approved','rejected') or proof_path is not null)
);
create unique index if not exists subscription_one_open_payment
  on public.subscription_payment_requests(user_id) where status in ('awaiting_payment','pending');
create index if not exists subscription_payments_review_queue
  on public.subscription_payment_requests(status, created_at desc);
alter table public.subscription_payment_requests enable row level security;
revoke all on public.subscription_payment_requests from anon, authenticated;
grant select on public.subscription_payment_requests to authenticated;
grant all on public.subscription_payment_requests to service_role;
create policy payment_request_read_own_or_staff on public.subscription_payment_requests
  for select to authenticated using (user_id = (select auth.uid()) or (select private.has_staff_role()));

-- Intentionally disabled until staff supplies a REAL recipient in Admin Center.
insert into public.app_settings(key,value,description)
values ('subscription_payment', '{"enabled":false,"bank_name":"","account_number":"","account_holder":"","instructions":"Transfer sesuai nominal, lalu unggah bukti pembayaran."}'::jsonb,
  'Rekening tujuan transfer langganan; bukan kredensial. Dikelola Admin Center.')
on conflict (key) do nothing;

create or replace function public.create_subscription_payment(p_plan_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid(); p public.subscription_plans%rowtype;
  r public.subscription_payment_requests%rowtype; cfg jsonb; days integer;
begin
  if uid is null then raise exception 'Login diperlukan.'; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(uid::text, 47));
  select * into r from public.subscription_payment_requests
    where user_id=uid and status in ('awaiting_payment','pending') for update;
  if found then
    if r.plan_id is distinct from p_plan_id then
      raise exception 'Selesaikan atau batalkan pembayaran sebelumnya sebelum memilih paket lain.';
    end if;
    return to_jsonb(r);
  end if;
  select * into p from public.subscription_plans where id=p_plan_id and is_active;
  if not found or p.price_amount <= 0 then raise exception 'Paket tidak tersedia.'; end if;
  days := case lower(p.billing_period)
    when 'monthly' then 30 when 'month' then 30
    when 'yearly' then 365 when 'year' then 365
    when 'weekly' then 7 when 'week' then 7
    when 'daily' then 1 when 'day' then 1 else null end;
  if days is null then raise exception 'Periode paket belum mendukung pembayaran transfer. Hubungi admin.'; end if;
  select value into cfg from public.app_settings where key='subscription_payment';
  if coalesce(cfg->>'enabled','false') <> 'true' or
    nullif(trim(cfg->>'bank_name'),'') is null or
    nullif(trim(cfg->>'account_number'),'') is null or
    nullif(trim(cfg->>'account_holder'),'') is null then
    raise exception 'Rekening pembayaran belum diaktifkan admin. Silakan hubungi admin atau coba lagi nanti.';
  end if;
  insert into public.subscription_payment_requests
    (user_id,plan_id,plan_code,plan_name,amount,currency,billing_period,duration_days,bank_name,account_number,account_holder,instructions)
  values (uid,p.id,p.code,p.name,p.price_amount,p.currency,p.billing_period,days,
    left(trim(cfg->>'bank_name'),80),left(trim(cfg->>'account_number'),80),left(trim(cfg->>'account_holder'),120),left(coalesce(cfg->>'instructions',''),1000))
  returning * into r;
  return to_jsonb(r);
end $$;

create or replace function public.submit_subscription_payment(
  p_request_id uuid, p_proof_path text, p_payer_name text, p_reference text default ''
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare r public.subscription_payment_requests%rowtype;
begin
  if auth.uid() is null then raise exception 'Login diperlukan.'; end if;
  select * into r from public.subscription_payment_requests where id=p_request_id and user_id=auth.uid() for update;
  if not found then raise exception 'Pembayaran tidak ditemukan.'; end if;
  if r.status in ('pending','approved','rejected') and r.proof_path=p_proof_path then return to_jsonb(r); end if;
  if r.status<>'awaiting_payment' then raise exception 'Pembayaran ini sudah diproses.'; end if;
  if length(trim(coalesce(p_payer_name,''))) not between 2 and 120 then raise exception 'Nama pengirim harus 2–120 karakter.'; end if;
  if p_proof_path is null or split_part(p_proof_path,'/',1)<>auth.uid()::text or
    split_part(p_proof_path,'/',2)<>r.id::text or
    not exists (select 1 from storage.objects o where o.bucket_id='subscription-proofs' and o.name=p_proof_path
      and o.metadata->>'mimetype' in ('image/jpeg','image/png','image/webp')
      and (o.metadata->>'size')::bigint between 1 and 5242880) then
    raise exception 'Unggah bukti transfer JPG, PNG, atau WebP (maksimal 5 MB) terlebih dahulu.';
  end if;
  update public.subscription_payment_requests set status='pending',proof_path=p_proof_path,
    payer_name=trim(p_payer_name),reference=left(trim(coalesce(p_reference,'')),160),submitted_at=now(),updated_at=now()
    where id=r.id returning * into r;
  return to_jsonb(r);
end $$;

create or replace function public.cancel_subscription_payment(p_request_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Login diperlukan.'; end if;
  update public.subscription_payment_requests set status='cancelled',updated_at=now()
    where id=p_request_id and user_id=auth.uid() and status='awaiting_payment';
  if not found then raise exception 'Hanya pembayaran yang belum dikirim ke admin yang dapat dibatalkan.'; end if;
end $$;

create or replace function public.admin_list_subscription_payments()
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
  if not coalesce(private.has_staff_role(),false) then raise exception 'Hanya Admin dan Owner.'; end if;
  return coalesce((select jsonb_agg(to_jsonb(q)) from (
    select r.*, u.email from public.subscription_payment_requests r
    join auth.users u on u.id=r.user_id
    where r.status in ('pending','approved','rejected')
    order by (r.status='pending') desc,r.submitted_at desc limit 100
  ) q),'[]'::jsonb);
end $$;

create or replace function public.admin_review_subscription_payment(
  p_request_id uuid, p_approve boolean, p_note text default ''
) returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  r public.subscription_payment_requests%rowtype; s public.subscriptions%rowtype;
  target_status text; start_at timestamptz; end_at timestamptz; sid uuid;
begin
  if not coalesce(private.has_staff_role(),false) then raise exception 'Hanya Admin dan Owner.'; end if;
  if p_approve is null then raise exception 'Keputusan pembayaran wajib diisi.'; end if;
  target_status := case when p_approve then 'approved' else 'rejected' end;
  select * into r from public.subscription_payment_requests where id=p_request_id;
  if not found then raise exception 'Pembayaran tidak ditemukan.'; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(r.user_id::text,47));
  select * into r from public.subscription_payment_requests where id=p_request_id for update;
  -- Idempotent: double taps / network retries cannot activate the package twice.
  if r.status=target_status then return to_jsonb(r); end if;
  if r.status<>'pending' then raise exception 'Pembayaran sudah diproses atau belum memiliki bukti.'; end if;
  if not p_approve and nullif(trim(p_note),'') is null then raise exception 'Alasan penolakan wajib diisi.'; end if;
  if p_approve then
    if r.plan_id is null then raise exception 'Paket telah dihapus. Tolak pembayaran dan hubungi pengguna.'; end if;
    select * into s from public.subscriptions where user_id=r.user_id order by created_at desc limit 1 for update;
    -- Renew SAME plan from existing expiry. A different plan starts a fresh
    -- paid period now; old cheaper-plan time is never converted into free time.
    if found and s.status='active' and s.expires_at>now() and s.plan_id=r.plan_id then
      start_at := coalesce(s.started_at,now());
      end_at := s.expires_at + pg_catalog.make_interval(days=>r.duration_days);
    else
      start_at := now(); end_at := now()+pg_catalog.make_interval(days=>r.duration_days);
    end if;
    if s.id is null then
      insert into public.subscriptions(user_id,plan_id,status,started_at,expires_at)
        values(r.user_id,r.plan_id,'active',start_at,end_at) returning id into sid;
    else
      update public.subscriptions set plan_id=r.plan_id,status='active',started_at=start_at,expires_at=end_at,updated_at=now()
        where id=s.id returning id into sid;
    end if;
  end if;
  update public.subscription_payment_requests set status=target_status,reviewed_by=auth.uid(),reviewed_at=now(),
    review_note=left(trim(coalesce(p_note,'')),1000),subscription_id=sid,activated_until=end_at,updated_at=now()
    where id=r.id returning * into r;
  insert into public.audit_logs(actor_user_id,action,target_type,target_id,details)
    values(auth.uid(),'subscription_payment_'||target_status,'subscription_payment',r.id::text,
      jsonb_build_object('user_id',r.user_id,'plan_id',r.plan_id,'amount',r.amount,'subscription_id',sid));
  return to_jsonb(r);
end $$;

revoke all on function public.create_subscription_payment(uuid) from public,anon;
revoke all on function public.submit_subscription_payment(uuid,text,text,text) from public,anon;
revoke all on function public.cancel_subscription_payment(uuid) from public,anon;
revoke all on function public.admin_list_subscription_payments() from public,anon;
revoke all on function public.admin_review_subscription_payment(uuid,boolean,text) from public,anon;
grant execute on function public.create_subscription_payment(uuid),public.submit_subscription_payment(uuid,text,text,text),
  public.cancel_subscription_payment(uuid),public.admin_list_subscription_payments(),
  public.admin_review_subscription_payment(uuid,boolean,text) to authenticated;

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('subscription-proofs','subscription-proofs',false,5242880,array['image/jpeg','image/png','image/webp'])
on conflict(id) do update set public=false,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;

create or replace function private.can_upload_subscription_proof(p_name text)
returns boolean language sql stable security definer set search_path = '' as $$
  select split_part(p_name,'/',1)=(select auth.uid())::text and exists (
    select 1 from public.subscription_payment_requests r where r.id::text=split_part(p_name,'/',2)
      and r.user_id=(select auth.uid()) and r.status='awaiting_payment'
  );
$$;
revoke all on function private.can_upload_subscription_proof(text) from public,anon;
grant execute on function private.can_upload_subscription_proof(text) to authenticated;
create policy subscription_proofs_insert_own_draft on storage.objects for insert to authenticated
  with check(bucket_id='subscription-proofs' and private.can_upload_subscription_proof(name));
create policy subscription_proofs_read_own_or_staff on storage.objects for select to authenticated
  using(bucket_id='subscription-proofs' and (split_part(name,'/',1)=(select auth.uid())::text or (select private.has_staff_role())));
-- No UPDATE/DELETE policy: an uploaded proof cannot be swapped after review.
notify pgrst, 'reload schema';
