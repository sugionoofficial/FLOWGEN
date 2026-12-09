-- TikTok AI Reply v1 is draft-only. No TikTok tokens, comments or replies are
-- stored server-side. These private counters bound shared AI spend for ALL plans.
create schema if not exists private;

create table private.tiktok_reply_usage (
  user_id uuid primary key references auth.users(id) on delete cascade,
  utc_day date not null,
  daily_count integer not null default 0 check (daily_count >= 0),
  window_started_at timestamptz not null,
  window_count integer not null default 0 check (window_count >= 0)
);
create table private.tiktok_reply_budget (
  singleton boolean primary key default true check (singleton),
  utc_day date not null,
  daily_count integer not null default 0 check (daily_count >= 0)
);
alter table private.tiktok_reply_usage enable row level security;
alter table private.tiktok_reply_budget enable row level security;
revoke all on private.tiktok_reply_usage, private.tiktok_reply_budget from public, anon, authenticated;

-- Callable only by the authenticated edge function's service role, never by
-- Android. p_user_id must come from /auth/v1/user, not from request JSON.
-- Locks are always budget -> user; admission and increments are atomic.
create function public.claim_tiktok_reply_usage(p_user_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  t timestamptz := clock_timestamp();
  d date := (t at time zone 'UTC')::date;
  reset_at timestamptz := ((d + 1)::timestamp at time zone 'UTC');
  u private.tiktok_reply_usage%rowtype;
  b private.tiktok_reply_budget%rowtype;
  reason text;
  retry integer := 0;
begin
  if p_user_id is null or not exists(select 1 from auth.users where id = p_user_id) then
    raise exception 'Valid user required' using errcode = '22023';
  end if;
  insert into private.tiktok_reply_budget(singleton,utc_day) values (true,d)
    on conflict (singleton) do nothing;
  select * into b from private.tiktok_reply_budget where singleton for update;
  -- Recompute after waiting for the shared lock (including midnight rollover).
  t := clock_timestamp(); d := (t at time zone 'UTC')::date;
  reset_at := ((d + 1)::timestamp at time zone 'UTC');
  if b.utc_day <> d then b.utc_day := d; b.daily_count := 0; end if;
  insert into private.tiktok_reply_usage(user_id,utc_day,window_started_at)
    values (p_user_id,d,t) on conflict (user_id) do nothing;
  select * into u from private.tiktok_reply_usage where user_id = p_user_id for update;
  if u.utc_day <> d then u.utc_day := d; u.daily_count := 0; end if;
  if u.window_started_at <= t - interval '1 minute' then
    u.window_started_at := t; u.window_count := 0;
  end if;
  if b.daily_count >= 1200 then reason := 'global_daily';
  elsif u.daily_count >= 60 then reason := 'user_daily';
  elsif u.window_count >= 4 then reason := 'user_burst';
  end if;
  if reason is not null then
    retry := greatest(1,ceil(extract(epoch from
      (case when reason = 'user_burst' then u.window_started_at + interval '1 minute' else reset_at end) - t))::integer);
    return jsonb_build_object('allowed',false,'reason',reason,'retry_after',retry,
      'daily_limit',60,'remaining',greatest(0,60-u.daily_count),'reset_at',reset_at);
  end if;
  update private.tiktok_reply_budget set utc_day=d,daily_count=b.daily_count+1 where singleton;
  update private.tiktok_reply_usage set utc_day=d,daily_count=u.daily_count+1,
    window_started_at=u.window_started_at,window_count=u.window_count+1 where user_id=p_user_id;
  return jsonb_build_object('allowed',true,'daily_limit',60,'remaining',59-u.daily_count,'reset_at',reset_at);
end;
$$;
revoke all on function public.claim_tiktok_reply_usage(uuid) from public, anon, authenticated;
grant execute on function public.claim_tiktok_reply_usage(uuid) to service_role;
comment on function public.claim_tiktok_reply_usage(uuid) is
  'Draft-only AI admission: 4/minute, 60/day/user, 1200/day/project; UTC reset. Count attempts, including upstream failures. Service role only.';
notify pgrst, 'reload schema';
