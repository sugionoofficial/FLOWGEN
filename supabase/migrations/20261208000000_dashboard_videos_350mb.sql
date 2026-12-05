-- Admin Center → Dashboard: batas upload contoh video dinaikkan ke 350 MB.
-- (Batas global "Upload file size limit" di Storage settings proyek harus ≥ 350 MB.)
update storage.buckets
set file_size_limit = 367001600 -- 350 MB
where id = 'dashboard-videos';
