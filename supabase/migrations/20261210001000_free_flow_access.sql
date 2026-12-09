-- Free accounts may generate through their own Google Flow account, but not
-- premium Skill/bulk tasks or other providers. Ownership RLS is unchanged.
create or replace function private.can_create_generation(p_metadata jsonb, p_provider uuid, p_kind text)
returns boolean language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null and (
    private.has_active_subscription() or (
      p_provider is null and p_kind in ('image','video')
      and p_metadata->>'provider'='google_flow'
      and coalesce(p_metadata->>'bulk_parent','')=''
      and coalesce(p_metadata->>'skill','')=''
      and coalesce(p_metadata->>'account_slot','') ~ '^[0-9]{1,2}$'
    )
  );
$$;
revoke all on function private.can_create_generation(jsonb,uuid,text) from public,anon;
grant execute on function private.can_create_generation(jsonb,uuid,text) to authenticated;
alter policy generation_history_requires_subscription on public.generation_history
  with check(private.can_create_generation(metadata,provider_id,generation_type));
-- Prevent changing a free history row into a premium/provider row afterwards.
create policy generation_history_update_entitlement on public.generation_history
  as restrictive for update to authenticated
  with check(private.can_create_generation(metadata,provider_id,generation_type));

create or replace function private.can_store_generation_result(p_name text)
returns boolean language sql stable security definer set search_path = '' as $$
  select private.has_active_subscription() or exists (
    select 1 from public.generation_history h
      where h.user_id=(select auth.uid()) and split_part(p_name,'/',1)=h.user_id::text
        and h.metadata->>'task_id'=split_part(p_name,'/',2)
        and private.can_create_generation(h.metadata,h.provider_id,h.generation_type)
        and h.created_at > now()-interval '24 hours'
  );
$$;
revoke all on function private.can_store_generation_result(text) from public,anon;
grant execute on function private.can_store_generation_result(text) to authenticated;
alter policy generation_results_requires_subscription on storage.objects
  with check(bucket_id<>'generation-results' or private.can_store_generation_result(name));
alter policy generation_results_update_requires_subscription on storage.objects
  with check(bucket_id<>'generation-results' or private.can_store_generation_result(name));

-- Align the existing server account-management RPC with the client limits.
-- No staff bypass: a non-subscribing admin/owner also gets one Flow account.
create or replace function public.google_flow_account_limit()
returns integer language plpgsql stable security definer set search_path = '' as $$
declare p public.subscription_plans%rowtype;
begin
  if auth.uid() is null then raise exception 'AUTH_REQUIRED'; end if;
  select sp.* into p from public.subscriptions s join public.subscription_plans sp on sp.id=s.plan_id
    where s.user_id=auth.uid() and s.status='active' and s.expires_at>now()
    order by s.created_at desc limit 1;
  if not found then return 1; end if;
  case lower(p.code)
    when 'turbo' then return null;
    when 'pertamax' then return coalesce(nullif(p.max_bulk_accounts,0),20);
    when 'premium' then return coalesce(nullif(p.max_bulk_accounts,0),10);
    else return 1;
  end case;
end $$;
revoke all on function public.google_flow_account_limit() from public,anon;
grant execute on function public.google_flow_account_limit() to authenticated;
notify pgrst, 'reload schema';
