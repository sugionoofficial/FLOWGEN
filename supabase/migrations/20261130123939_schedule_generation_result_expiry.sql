create extension if not exists pg_cron with schema pg_catalog;
create extension if not exists pg_net;

do $secrets$
begin
  if not exists (select 1 from vault.decrypted_secrets where name = 'flowgen_project_url') then
    perform vault.create_secret(
      'https://oipycbtmsvundgkxqmuk.supabase.co',
      'flowgen_project_url',
      'FLOWGEN project URL for scheduled generation cleanup'
    );
  end if;
  if not exists (select 1 from vault.decrypted_secrets where name = 'flowgen_publishable_key') then
    perform vault.create_secret(
      'sb_publishable_IItLu3syRLUL_PAGapdt2A_mT6N4_7l',
      'flowgen_publishable_key',
      'FLOWGEN public key for scheduled cleanup invocation'
    );
  end if;
end
$secrets$;

select cron.schedule(
  'flowgen-generation-results-cleanup',
  '* * * * *',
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
        )
      ),
      body := jsonb_build_object('scheduled_at', now()),
      timeout_milliseconds := 30000
    ) as request_id;
  $job$
);
