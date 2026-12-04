-- Kebijakan RESTRICTIVE "requires_subscription" sebelumnya mewajibkan
-- bucket_id = 'generation-results' untuk SEMUA insert/update di storage.objects,
-- sehingga upload ke bucket lain (mis. 'dashboard-videos' dari Admin Center)
-- selalu gagal: "new row violates row-level security policy".
-- Batasi syarat langganan hanya untuk bucket generation-results.
alter policy generation_results_requires_subscription on storage.objects
  with check ((bucket_id <> 'generation-results') or (select private.has_active_subscription()));
alter policy generation_results_update_requires_subscription on storage.objects
  with check ((bucket_id <> 'generation-results') or (select private.has_active_subscription()));
