-- Official TikTok connection + reviewed/opt-in automatic replies.
-- All data is private; only authenticated edge functions can invoke the RPC.
-- App/worker secrets are generated inside Vault, never returned to clients.
do $$ begin
  if not exists(select 1 from vault.secrets where name='flowgen_tiktok_cipher') then
    perform vault.create_secret(encode(extensions.gen_random_bytes(32),'hex'),'flowgen_tiktok_cipher');
  end if;
  if not exists(select 1 from vault.secrets where name='flowgen_tiktok_worker') then
    perform vault.create_secret(encode(extensions.gen_random_bytes(32),'hex'),'flowgen_tiktok_worker');
  end if;
end $$;
create function private.tiktok_seal(v text) returns bytea language sql security definer set search_path='' as $$
  select extensions.pgp_sym_encrypt(v,(select decrypted_secret from vault.decrypted_secrets where name='flowgen_tiktok_cipher'),'cipher-algo=aes256')
$$;
create function private.tiktok_unseal(v bytea) returns text language sql security definer set search_path='' as $$
  select extensions.pgp_sym_decrypt(v,(select decrypted_secret from vault.decrypted_secrets where name='flowgen_tiktok_cipher'))
$$;
revoke all on function private.tiktok_seal(text),private.tiktok_unseal(bytea) from public,anon,authenticated;

create table private.tiktok_app (
  id boolean primary key default true check(id), enabled boolean not null default false,
  client_id text not null default '', secret bytea, authorize_url text not null default '',
  revision integer not null default 1, updated_at timestamptz not null default now()
);
insert into private.tiktok_app(id) values(true);
create table private.tiktok_oauth (
  state_hash text primary key check(length(state_hash)=64), user_id uuid not null references auth.users(id) on delete cascade,
  browser_hash text, proof_hash text not null check(length(proof_hash)=64), ticket_hash text unique, pending_cipher bytea, revision integer not null, expires_at timestamptz not null,
  started boolean not null default false, consumed boolean not null default false
);
create index on private.tiktok_oauth(user_id);
create table private.tiktok_connections (
  id uuid primary key default gen_random_uuid(), user_id uuid not null unique references auth.users(id) on delete cascade,
  open_id text not null unique, display_name text not null, username text not null default '',
  status text not null default 'connected', scopes text[] not null,
  access_cipher bytea not null, refresh_cipher bytea not null, expires_at timestamptz not null, refresh_expires_at timestamptz not null,
  lease uuid, lease_until timestamptz, last_error text not null default '', created_at timestamptz not null default now()
);
-- Non-content anti-abuse counters survive disconnect/reconnect.
create table private.tiktok_send_budget (
  user_id uuid primary key references auth.users(id) on delete cascade,
  utc_day date not null, attempts integer not null default 0, last_send_at timestamptz
);
create table private.tiktok_posts (
  connection_id uuid not null references private.tiktok_connections(id) on delete cascade,
  video_id text not null check(video_id ~ '^[0-9]{1,25}$'), caption text not null default '', share_url text not null default '',
  fetched_at timestamptz not null default now(), primary key(connection_id,video_id)
);
create table private.tiktok_campaigns (
  connection_id uuid primary key references private.tiktok_connections(id) on delete cascade,
  enabled boolean not null default false, mode text not null default 'review' check(mode in ('review','auto')),
  video_ids text[] not null default '{}', model text not null default '', tone text not null default 'friendly',
  language text not null default 'id', brand_facts text not null default '', consent_at timestamptz, auto_consent_at timestamptz, daily_limit integer not null default 10 check(daily_limit between 1 and 30),
  revision integer not null default 1, started_at timestamptz not null default now(), next_poll_at timestamptz not null default now(),
  last_poll_at timestamptz, last_manual_at timestamptz, last_error text not null default '',
  send_day date, sends_today integer not null default 0, last_send_at timestamptz
);
create table private.tiktok_jobs (
  id uuid primary key default gen_random_uuid(), connection_id uuid not null references private.tiktok_connections(id) on delete cascade,
  video_id text not null, comment_id text not null, comment_text text not null, caption text not null default '',
  comment_time timestamptz not null, reply_text text not null default '', note text not null default '',
  state text not null default 'queued' check(state in ('queued','review','sending','sent','uncertain','failed','skipped')),
  policy_revision integer not null, reply_id text, send_started_at timestamptz, created_at timestamptz not null default now(), updated_at timestamptz not null default now(),
  unique(connection_id,comment_id)
);
create index on private.tiktok_jobs(connection_id,state,created_at);

do $$ declare n text; begin
  foreach n in array array['tiktok_app','tiktok_oauth','tiktok_connections','tiktok_posts','tiktok_campaigns','tiktok_jobs','tiktok_send_budget'] loop
    execute format('alter table private.%I enable row level security',n);
    execute format('revoke all on private.%I from public,anon,authenticated',n);
  end loop;
end $$;

create function public.tiktok_runtime(p_action text,p_uid uuid default null,p_data jsonb default '{}')
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  a private.tiktok_app%rowtype;
  c private.tiktok_connections%rowtype;
  r private.tiktok_campaigns%rowtype;
  j private.tiktok_jobs%rowtype;
  budget private.tiktok_send_budget%rowtype;
  o private.tiktok_oauth%rowtype;
  x jsonb; vids text[]; sc text[]; result jsonb; new_secret text;
  lid uuid := nullif(p_data->>'lease','')::uuid;
  cid uuid := nullif(p_data->>'connection_id','')::uuid;
  jid uuid := nullif(p_data->>'job_id','')::uuid;
  today date := (clock_timestamp() at time zone 'UTC')::date;
begin
  select * into a from private.tiktok_app where id;
  if p_action in ('admin_read','admin_save') then
    if p_uid is null or not exists(select 1 from public.user_roles where user_id=p_uid and role in ('owner','admin')) then raise exception 'staff_required'; end if;
    if p_action='admin_save' then
      select * into a from private.tiktok_app where id for update;
      if a.client_id<>coalesce(p_data->>'client_id','') and exists(select 1 from private.tiktok_connections) then raise exception 'disconnect_before_app_change'; end if;
      new_secret:=nullif(p_data->>'client_secret','');
      if coalesce((p_data->>'enabled')::boolean,false) and
        (coalesce((p_data->>'approved')::boolean,false)=false or coalesce(p_data->>'client_id','')='' or
         coalesce(p_data->>'authorize_url','')='' or (a.secret is null and new_secret is null)) then raise exception 'configuration_incomplete'; end if;
      update private.tiktok_app set client_id=p_data->>'client_id',authorize_url=p_data->>'authorize_url',
        secret=case when new_secret is not null then private.tiktok_seal(new_secret) else secret end,
        enabled=coalesce((p_data->>'enabled')::boolean,false),revision=revision+1,updated_at=now() where id returning * into a;
      delete from private.tiktok_oauth;
      if not a.enabled then update private.tiktok_campaigns set enabled=false; end if;
    end if;
    return jsonb_build_object('enabled',a.enabled,'client_id',a.client_id,'secret_set',a.secret is not null,'authorize_url',a.authorize_url);
  end if;
  if p_action='configuration' then
    return jsonb_build_object('enabled',a.enabled,'client_id',a.client_id,'client_secret',private.tiktok_unseal(a.secret),'authorize_url',a.authorize_url,'revision',a.revision);
  end if;
  if p_action='worker_auth' then
    return jsonb_build_object('valid',coalesce(length(p_data->>'key')>=32 and
      extensions.digest(p_data->>'key','sha256')=(select extensions.digest(decrypted_secret,'sha256') from vault.decrypted_secrets where name='flowgen_tiktok_worker'),false));
  end if;
  if p_action='status' then
    if p_uid is null then raise exception 'login_required'; end if;
    select * into c from private.tiktok_connections where user_id=p_uid;
    select * into r from private.tiktok_campaigns where connection_id=c.id;
    select coalesce(jsonb_agg(to_jsonb(t) order by t.created_at desc),'[]') into result from
      (select id,video_id,comment_id,comment_text,reply_text,note,state,reply_id,created_at from private.tiktok_jobs where connection_id=c.id order by created_at desc limit 100) t;
    return jsonb_build_object('ready',a.enabled and a.secret is not null and a.client_id<>'',
      'connection',case when c.id is null then null else jsonb_build_object('id',c.id,'display_name',c.display_name,'username',c.username,'status',c.status,'last_error',c.last_error) end,
      'campaign',case when r.connection_id is null then null else to_jsonb(r)-'send_day' end,'jobs',result);
  end if;
  if p_action='oauth_create' then
    if not a.enabled then raise exception 'not_configured'; end if;
    if p_uid is null or not exists(select 1 from auth.users where id=p_uid) then raise exception 'login_required'; end if;
    select * into c from private.tiktok_connections where user_id=p_uid for update;
    if c.lease_until>now() then raise exception 'busy'; end if;
    update private.tiktok_campaigns set enabled=false where connection_id=c.id;
    delete from private.tiktok_oauth where user_id=p_uid or expires_at<now();
    insert into private.tiktok_oauth(state_hash,user_id,proof_hash,revision,expires_at) values(p_data->>'state_hash',p_uid,p_data->>'proof_hash',a.revision,now()+interval '10 minutes');
    return '{}';
  end if;
  if p_action in ('oauth_start','oauth_consume') then
    select * into o from private.tiktok_oauth where state_hash=p_data->>'state_hash' for update;
    if o.state_hash is null or o.expires_at<=now() or o.consumed or o.revision<>a.revision or not a.enabled then raise exception 'invalid_oauth_state'; end if;
    if p_action='oauth_start' then
      if o.started or length(coalesce(p_data->>'browser_hash',''))<>64 then raise exception 'invalid_oauth_state'; end if;
      update private.tiktok_oauth set started=true,browser_hash=p_data->>'browser_hash' where state_hash=o.state_hash;
    else
      if not o.started or o.browser_hash is distinct from p_data->>'browser_hash' then raise exception 'invalid_oauth_state'; end if;
      update private.tiktok_oauth set consumed=true where state_hash=o.state_hash;
    end if;
    return jsonb_build_object('user_id',o.user_id,'revision',o.revision);
  end if;
  if p_action='oauth_stage' then
    select * into o from private.tiktok_oauth where state_hash=p_data->>'state_hash' and user_id=p_uid and consumed and pending_cipher is null for update;
    if o.state_hash is null or o.expires_at<=now() or o.revision<>a.revision or not a.enabled then raise exception 'invalid_oauth_state'; end if;
    update private.tiktok_oauth set ticket_hash=p_data->>'ticket_hash',pending_cipher=private.tiktok_seal((p_data->'tokens')::text) where state_hash=o.state_hash;
    return '{}';
  end if;
  if p_action='oauth_complete' then
    select * into o from private.tiktok_oauth where ticket_hash=p_data->>'ticket_hash' and user_id=p_uid and proof_hash=p_data->>'proof_hash' for update;
    if o.state_hash is null or o.expires_at<=now() or o.pending_cipher is null then raise exception 'invalid_oauth_state'; end if;
    return public.tiktok_runtime('connect_finish',p_uid,private.tiktok_unseal(o.pending_cipher)::jsonb || jsonb_build_object('state_hash',o.state_hash,'revision',o.revision));
  end if;
  if p_action='connect_finish' then
    if not a.enabled or a.revision<>(p_data->>'revision')::integer then raise exception 'not_configured'; end if;
    select * into o from private.tiktok_oauth where state_hash=p_data->>'state_hash' and user_id=p_uid and consumed for update;
    if o.state_hash is null or o.expires_at<=now() then raise exception 'invalid_oauth_state'; end if;
    select array_agg(value) into sc from jsonb_array_elements_text(p_data->'scopes');
    if not array['video.list','comment.list','comment.list.manage']::text[] <@ coalesce(sc,'{}') then raise exception 'missing_scope'; end if;
    select * into c from private.tiktok_connections where user_id=p_uid for update;
    if c.lease_until>now() then raise exception 'busy'; end if;
    if c.id is not null and c.open_id<>p_data->>'open_id' then raise exception 'disconnect_before_account_change'; end if;
    if exists(select 1 from private.tiktok_connections where open_id=p_data->>'open_id' and user_id<>p_uid) then raise exception 'account_already_connected'; end if;
    insert into private.tiktok_connections(user_id,open_id,display_name,username,scopes,access_cipher,refresh_cipher,expires_at,refresh_expires_at)
      values(p_uid,p_data->>'open_id',left(p_data->>'display_name',100),left(coalesce(p_data->>'username',''),100),sc,
        private.tiktok_seal(p_data->>'access_token'),private.tiktok_seal(p_data->>'refresh_token'),
        now()+make_interval(secs=>least(86400,greatest(1,(p_data->>'expires_in')::integer))),
        now()+make_interval(secs=>least(31536000,greatest(1,(p_data->>'refresh_expires_in')::integer))))
      on conflict(user_id) do update set status='connected',display_name=excluded.display_name,username=excluded.username,
        scopes=excluded.scopes,access_cipher=excluded.access_cipher,refresh_cipher=excluded.refresh_cipher,
        expires_at=excluded.expires_at,refresh_expires_at=excluded.refresh_expires_at,last_error='',lease=null,lease_until=null returning * into c;
    insert into private.tiktok_campaigns(connection_id) values(c.id) on conflict do nothing;
    update private.tiktok_campaigns set enabled=false where connection_id=c.id;
    delete from private.tiktok_oauth where state_hash=o.state_hash;
    return jsonb_build_object('id',c.id);
  end if;

  if cid is null then select id into cid from private.tiktok_connections where user_id=p_uid; end if;
  select * into c from private.tiktok_connections where id=cid for update;
  if c.id is null then raise exception 'not_connected'; end if;
  -- Worker passes the owner only after obtaining an authenticated service-only
  -- scheduled connection ID; all user-facing handlers pass /auth/v1/user.id.
  if p_uid is distinct from c.user_id then raise exception 'not_owner'; end if;
  select * into r from private.tiktok_campaigns where connection_id=c.id for update;
  if p_action='disconnect' then
    if c.lease_until>now() then raise exception 'busy'; end if;
    result:=jsonb_build_object('access_token',private.tiktok_unseal(c.access_cipher));
    delete from private.tiktok_connections where id=c.id; -- tokens, posts, settings and history cascade
    delete from private.tiktok_oauth where user_id=p_uid;
    return result;
  end if;
  if p_action='pause' then
    update private.tiktok_campaigns set enabled=false where connection_id=c.id;
    return '{}';
  end if;
  if p_action='campaign_save' then
    if not a.enabled or c.status<>'connected' then raise exception 'not_configured'; end if;
    select array_agg(distinct value) into vids from jsonb_array_elements_text(p_data->'video_ids');
    if coalesce(array_length(vids,1),0) not between 1 and 3 or
      exists(select 1 from unnest(vids) v where not exists(select 1 from private.tiktok_posts p where p.connection_id=c.id and p.video_id=v and p.fetched_at>now()-interval '24 hours')) then raise exception 'post_not_owned'; end if;
    if coalesce(p_data->>'mode','') not in ('review','auto') or length(coalesce(p_data->>'brand_facts',''))>3000 or
       coalesce(p_data->>'tone','') not in ('friendly','casual','professional') or coalesce(p_data->>'language','') not in ('id','en','auto') or
       coalesce(p_data->>'model','')='' or coalesce((p_data->>'daily_limit')::integer,0) not between 1 and 30 or
       coalesce((p_data->>'consent')::boolean,false)=false then raise exception 'invalid_campaign'; end if;
    if p_data->>'mode'='auto' and (coalesce((p_data->>'auto_consent')::boolean,false)=false or length(trim(p_data->>'brand_facts'))<10) then raise exception 'automatic_consent_required'; end if;
    update private.tiktok_campaigns set enabled=true,mode=p_data->>'mode',video_ids=vids,model=p_data->>'model',
      tone=p_data->>'tone',language=p_data->>'language',brand_facts=p_data->>'brand_facts',daily_limit=(p_data->>'daily_limit')::integer,
      revision=revision+1,consent_at=now(),auto_consent_at=case when p_data->>'mode'='auto' then now() else null end,
      started_at=now(),next_poll_at=now(),last_error='' where connection_id=c.id;
    -- Existing work never becomes auto-sendable after a rule change/restart.
    update private.tiktok_jobs set state='review',note='Aturan berubah; periksa manual.',updated_at=now() where connection_id=c.id and state='queued';
    return '{}';
  end if;
  if p_action='request_sync' then
    if not a.enabled or not r.enabled then raise exception 'campaign_paused'; end if;
    if r.last_manual_at>now()-interval '1 minute' then raise exception 'too_soon'; end if;
    update private.tiktok_campaigns set next_poll_at=now(),last_manual_at=now() where connection_id=c.id;
    return '{}';
  end if;
  if p_action='skip' then
    if c.lease_until>now() and c.lease is distinct from lid then raise exception 'busy'; end if;
    update private.tiktok_jobs set state='skipped',note=left(coalesce(p_data->>'note','Dilewati oleh pengguna.'),400),updated_at=now() where id=jid and connection_id=c.id and state in ('queued','review','failed');
    return '{}';
  end if;
  if p_action='acquire' then
    if not a.enabled or c.status<>'connected' then raise exception 'not_configured'; end if;
    if c.lease is not null and c.lease_until>now() then raise exception 'busy'; end if;
    if lid is null then raise exception 'invalid_lease'; end if;
    update private.tiktok_connections set lease=lid,lease_until=now()+interval '140 seconds' where id=c.id;
    -- A lost send response is never automatically retried.
    update private.tiktok_jobs set state='uncertain',note='Hasil kirim belum terkonfirmasi. Periksa balasan, jangan kirim ulang.',updated_at=now()
      where connection_id=c.id and state='sending';
    return jsonb_build_object('id',c.id,'user_id',c.user_id,'open_id',c.open_id,'access_token',private.tiktok_unseal(c.access_cipher),
      'refresh_token',private.tiktok_unseal(c.refresh_cipher),'expires_at',c.expires_at,'refresh_expires_at',c.refresh_expires_at,
      'scopes',c.scopes,'campaign',to_jsonb(r));
  end if;
  if p_action='release' then
    update private.tiktok_connections set lease=null,lease_until=null where id=c.id and lease=lid;
    return '{}';
  end if;
  if c.lease is distinct from lid or c.lease_until<=now() or lid is null then raise exception 'invalid_lease'; end if;
  if p_action='token_save' then
    select array_agg(value) into sc from jsonb_array_elements_text(p_data->'scopes');
    if not array['video.list','comment.list','comment.list.manage']::text[] <@ coalesce(sc,'{}') then raise exception 'missing_scope'; end if;
    update private.tiktok_connections set access_cipher=private.tiktok_seal(p_data->>'access_token'),refresh_cipher=private.tiktok_seal(p_data->>'refresh_token'),
      expires_at=now()+make_interval(secs=>least(86400,greatest(1,(p_data->>'expires_in')::integer))),
      refresh_expires_at=now()+make_interval(secs=>least(31536000,greatest(1,(p_data->>'refresh_expires_in')::integer))),scopes=sc,last_error='' where id=c.id;
    return '{}';
  end if;
  if p_action='attention' then
    update private.tiktok_connections set last_error=left(p_data->>'error',250) where id=c.id;
    update private.tiktok_campaigns set enabled=false,last_error=left(p_data->>'error',250) where connection_id=c.id;
    return '{}';
  end if;
  if p_action='cache_posts' then
    for x in select value from jsonb_array_elements(p_data->'posts') loop
      insert into private.tiktok_posts(connection_id,video_id,caption,share_url) values(c.id,x->>'id',left(coalesce(x->>'caption',''),2000),left(coalesce(x->>'share_url',''),1000))
        on conflict(connection_id,video_id) do update set caption=excluded.caption,share_url=excluded.share_url,fetched_at=now();
    end loop; return '{}';
  end if;
  if p_action='ingest' then
    if not r.enabled or not a.enabled then raise exception 'campaign_paused'; end if;
    for x in select value from jsonb_array_elements(p_data->'comments') loop
      if x->>'video_id'=any(r.video_ids) and (r.mode='review' or to_timestamp((x->>'time')::double precision)>=r.started_at) and
        (select count(*) from private.tiktok_jobs where connection_id=c.id and state in ('queued','review'))<100 then
        insert into private.tiktok_jobs(connection_id,video_id,comment_id,comment_text,caption,comment_time,policy_revision)
          values(c.id,x->>'video_id',x->>'id',left(x->>'text',2000),left(coalesce(x->>'caption',''),2000),to_timestamp((x->>'time')::double precision),r.revision)
          on conflict(connection_id,comment_id) do nothing;
      end if;
    end loop;
    update private.tiktok_campaigns set last_poll_at=now(),last_error=left(coalesce(p_data->>'warning',''),250) where connection_id=c.id;
    return '{}';
  end if;
  if p_action='next_job' then
    if not r.enabled or not a.enabled then return null; end if;
    select * into j from private.tiktok_jobs where connection_id=c.id and state='queued' and policy_revision=r.revision order by created_at limit 1;
    return to_jsonb(j);
  end if;
  if p_action='defer' then
    update private.tiktok_campaigns set next_poll_at=now()+interval '30 minutes',last_error=left(p_data->>'error',250) where connection_id=c.id;
    return '{}';
  end if;
  if p_action='ai_context' then
    select * into j from private.tiktok_jobs where id=jid and connection_id=c.id;
    if j.id is null or j.state not in ('queued','review','failed') then raise exception 'already_processed'; end if;
    return jsonb_build_object('job',to_jsonb(j),'campaign',to_jsonb(r));
  end if;
  if p_action='job_get' then
    select * into j from private.tiktok_jobs where id=jid and connection_id=c.id;
    if j.id is null then raise exception 'not_owner'; end if; return to_jsonb(j);
  end if;
  if p_action='draft_save' then
    update private.tiktok_jobs set reply_text=left(p_data->>'text',300),note=left(coalesce(p_data->>'note',''),400),state='review',updated_at=now()
      where id=jid and connection_id=c.id and state in ('queued','review','failed'); return '{}';
  end if;
  if p_action='begin_send' then
    select * into j from private.tiktok_jobs where id=jid and connection_id=c.id for update;
    if j.id is null or j.created_at<now()-interval '30 days' or j.state not in ('review','failed') then raise exception 'already_processed'; end if;
    if not a.enabled or c.status<>'connected' or not j.video_id=any(r.video_ids) then raise exception 'campaign_paused'; end if;
    if coalesce((p_data->>'automatic')::boolean,false) and
      (not r.enabled or r.mode<>'auto' or r.auto_consent_at is null or j.policy_revision<>r.revision or j.comment_time<r.started_at or coalesce((p_data->>'safe')::boolean,false)=false) then raise exception 'campaign_paused'; end if;
    if not coalesce((p_data->>'automatic')::boolean,false) and coalesce((p_data->>'confirmed')::boolean,false)=false then raise exception 'review_required'; end if;
    if length(trim(coalesce(p_data->>'text',''))) not between 1 and 300 then raise exception 'invalid_reply'; end if;
    insert into private.tiktok_send_budget(user_id,utc_day) values(p_uid,today) on conflict do nothing;
    select * into budget from private.tiktok_send_budget where user_id=p_uid for update;
    today:=(clock_timestamp() at time zone 'UTC')::date;
    if budget.utc_day is distinct from today then budget.attempts:=0; end if;
    if budget.attempts>=r.daily_limit or budget.last_send_at>clock_timestamp()-interval '2 minutes' then raise exception 'send_limit'; end if;
    if exists(select 1 from private.tiktok_jobs where connection_id=c.id and state in ('sent','sending','uncertain') and lower(regexp_replace(reply_text,'\s+',' ','g'))=lower(regexp_replace(trim(p_data->>'text'),'\s+',' ','g')) and send_started_at>now()-interval '24 hours') then raise exception 'duplicate_reply'; end if;
    update private.tiktok_send_budget set utc_day=today,attempts=budget.attempts+1,last_send_at=clock_timestamp() where user_id=p_uid;
    update private.tiktok_campaigns set send_day=today,sends_today=budget.attempts+1,last_send_at=clock_timestamp() where connection_id=c.id;
    update private.tiktok_jobs set state='sending',reply_text=p_data->>'text',send_started_at=now(),updated_at=now() where id=j.id;
    return jsonb_build_object('video_id',j.video_id,'comment_id',j.comment_id,'text',p_data->>'text');
  end if;
  if p_action='finish_send' then
    if p_data->>'state' not in ('sent','uncertain','failed') then raise exception 'invalid_state'; end if;
    update private.tiktok_jobs set state=p_data->>'state',reply_id=p_data->>'reply_id',note=left(coalesce(p_data->>'note',''),400),updated_at=now()
      where id=jid and connection_id=c.id and state='sending'; return '{}';
  end if;
  if p_action='reconcile' then
    update private.tiktok_jobs set state='sent',reply_id=p_data->>'reply_id',note='Balasan dikonfirmasi melalui API TikTok.',updated_at=now()
      where id=jid and connection_id=c.id and state='uncertain'; return '{}';
  end if;
  raise exception 'unsupported_action';
end $$;
revoke all on function public.tiktok_runtime(text,uuid,jsonb) from public,anon,authenticated;
grant execute on function public.tiktok_runtime(text,uuid,jsonb) to service_role;

-- Scheduled invocations only when configured + explicitly enabled by a user.
-- Up to three connections per minute, each polled at least five minutes apart.
create function private.tiktok_tick() returns void language plpgsql security definer set search_path='' as $$
declare row record; worker_key text;
begin
  delete from private.tiktok_oauth where expires_at<now();
  update private.tiktok_jobs set state=case when state in ('queued','review','failed') then 'skipped' else state end, comment_text='',caption='',reply_text='',note='Konten dihapus setelah 30 hari.'
    where created_at<now()-interval '30 days' and (comment_text<>'' or reply_text<>'');
  if not exists(select 1 from private.tiktok_app where enabled) then return; end if;
  select decrypted_secret into worker_key from vault.decrypted_secrets where name='flowgen_tiktok_worker';
  for row in select r.connection_id,c.user_id from private.tiktok_campaigns r join private.tiktok_connections c on c.id=r.connection_id
    where r.enabled and c.status='connected' and r.next_poll_at<=now() and (c.lease_until is null or c.lease_until<=now())
    order by r.next_poll_at limit 3 for update of r skip locked loop
    update private.tiktok_campaigns set next_poll_at=now()+interval '5 minutes' where connection_id=row.connection_id;
    perform net.http_post(url:='https://oipycbtmsvundgkxqmuk.supabase.co/functions/v1/tiktok-worker',
      headers:=jsonb_build_object('Content-Type','application/json','x-flowgen-tiktok-worker',worker_key),
      body:=jsonb_build_object('connection_id',row.connection_id,'user_id',row.user_id),timeout_milliseconds:=120000);
  end loop;
end $$;
revoke all on function private.tiktok_tick() from public,anon,authenticated;
select cron.schedule('flowgen-tiktok-replies','* * * * *','select private.tiktok_tick()');
notify pgrst,'reload schema';
