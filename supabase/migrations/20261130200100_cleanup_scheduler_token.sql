-- Harden the generation-results cleanup scheduler (M4 of the 2026-11-30 audit).
-- The edge function now prefers a dedicated caller token over the public
-- publishable key. The token lives in the vault (cron) and must be mirrored
-- into the edge function secret CLEANUP_TOKEN (see supabase/functions).

do $$
begin
  if not exists (
    select 1 from vault.decrypted_secrets where name = 'flowgen_cleanup_token'
  ) then
    perform vault.create_secret(
      encode(gen_random_bytes(32), 'hex'),
      'flowgen_cleanup_token',
      'FLOWGEN cleanup-generation-results scheduler token'
    );
  end if;
end $$;

-- Run every 5 minutes instead of every minute (same 24h retention guarantee,
-- 5x fewer function invocations).
select cron.unschedule('flowgen-generation-results-cleanup');

select cron.schedule(
  'flowgen-generation-results-cleanup',
  '*/5 * * * *',
  $job$
    select net.http_post(
      url := (
        select decrypted_secret
        from vault.decrypted_secrets
        where name = 'flowgen_project_url'
      ) || '/functions/v1/cleanup-generation-results',
      headers := jsonb_build_object(
        'Content-Type', 'application/json',
        'apikey', (
          select decrypted_secret
          from vault.decrypted_secrets
          where name = 'flowgen_publishable_key'
        ),
        'x-flowgen-cleanup-token', (
          select decrypted_secret
          from vault.decrypted_secrets
          where name = 'flowgen_cleanup_token'
        )
      ),
      body := jsonb_build_object('scheduled_at', now()),
      timeout_milliseconds := 30000
    ) as request_id;
  $job$
);
