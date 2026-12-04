-- Admin Center → Dashboard: upload contoh video (maks 1 menit, dicek di aplikasi).
-- Bucket publik agar video contoh bisa diputar langsung di Dashboard semua
-- pengguna; hanya Owner/Admin yang boleh mengunggah / mengganti / menghapus.

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'dashboard-videos',
  'dashboard-videos',
  true,
  104857600, -- 100 MB
  array['video/mp4', 'video/webm', 'video/quicktime', 'video/3gpp', 'video/x-matroska']
)
on conflict (id) do update
  set public = excluded.public,
      file_size_limit = excluded.file_size_limit,
      allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists dashboard_videos_staff_select on storage.objects;
create policy dashboard_videos_staff_select on storage.objects
  for select to authenticated
  using (bucket_id = 'dashboard-videos' and (select private.has_staff_role()));

drop policy if exists dashboard_videos_staff_insert on storage.objects;
create policy dashboard_videos_staff_insert on storage.objects
  for insert to authenticated
  with check (bucket_id = 'dashboard-videos' and (select private.has_staff_role()));

drop policy if exists dashboard_videos_staff_update on storage.objects;
create policy dashboard_videos_staff_update on storage.objects
  for update to authenticated
  using (bucket_id = 'dashboard-videos' and (select private.has_staff_role()))
  with check (bucket_id = 'dashboard-videos' and (select private.has_staff_role()));

drop policy if exists dashboard_videos_staff_delete on storage.objects;
create policy dashboard_videos_staff_delete on storage.objects
  for delete to authenticated
  using (bucket_id = 'dashboard-videos' and (select private.has_staff_role()));
