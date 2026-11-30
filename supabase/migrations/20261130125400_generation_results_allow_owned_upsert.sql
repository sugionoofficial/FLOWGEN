drop policy if exists flowgen_generation_results_update_own on storage.objects;
create policy flowgen_generation_results_update_own
on storage.objects
for update
to authenticated
using (
  bucket_id = 'generation-results'
  and (storage.foldername(name))[1] = (select auth.uid())::text
)
with check (
  bucket_id = 'generation-results'
  and (storage.foldername(name))[1] = (select auth.uid())::text
);