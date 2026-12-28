-- Enkripsi token sesi MaxAdz at-rest (tahap 2 dari 2): hapus plaintext.
--
-- Jalankan hanya setelah tahap 1, secret kunci terpasang, function baru
-- ter-deploy, dan terverifikasi. Fail-closed bila masih ada token plaintext
-- tanpa ciphertext pasangannya. Rollback: tambah lagi kolom access_token /
-- refresh_token text default '' lalu deploy ulang function lama; ciphertext
-- tetap bisa didekripsi selama kunci token ada.
do $$
begin
  if exists (
    select 1 from public.maxadz_accounts
    where (coalesce(access_token, '') <> '' and coalesce(access_token_encrypted, '') = '')
       or (coalesce(refresh_token, '') <> '' and coalesce(refresh_token_encrypted, '') = '')
  ) then
    raise exception 'maxadz_token_backfill_required';
  end if;
end $$;

alter table public.maxadz_accounts drop column if exists access_token;
alter table public.maxadz_accounts drop column if exists refresh_token;

notify pgrst, 'reload schema';
