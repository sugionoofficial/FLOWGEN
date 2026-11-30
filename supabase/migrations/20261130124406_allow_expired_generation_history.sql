alter table public.generation_history
  drop constraint if exists generation_history_status_check;
alter table public.generation_history
  add constraint generation_history_status_check
  check (status = any (array['queued'::text,'processing'::text,'success'::text,'failed'::text,'cancelled'::text,'expired'::text]));