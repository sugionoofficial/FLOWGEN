insert into storage.buckets (id, name, public, allowed_mime_types)
values (
  'generation-results',
  'generation-results',
  false,
  array[
    'image/png',
    'image/jpeg',
    'image/webp',
    'image/avif',
    'video/mp4',
    'video/webm',
    'video/quicktime'
  ]
)
on conflict (id) do update
set public = false,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists flowgen_generation_results_insert_own on storage.objects;
create policy flowgen_generation_results_insert_own
on storage.objects
for insert
to authenticated
with check (
  bucket_id = 'generation-results'
  and (storage.foldername(name))[1] = (select auth.uid())::text
);

drop policy if exists flowgen_generation_results_select_own on storage.objects;
create policy flowgen_generation_results_select_own
on storage.objects
for select
to authenticated
using (
  bucket_id = 'generation-results'
  and (storage.foldername(name))[1] = (select auth.uid())::text
);

drop policy if exists flowgen_generation_results_delete_own on storage.objects;
create policy flowgen_generation_results_delete_own
on storage.objects
for delete
to authenticated
using (
  bucket_id = 'generation-results'
  and (storage.foldername(name))[1] = (select auth.uid())::text
);

drop policy if exists history_update_own on public.generation_history;
create policy history_update_own
on public.generation_history
for update
to authenticated
using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));
