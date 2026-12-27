-- Enkripsi password MaxAdz at-rest (tahap 2 dari 2): hapus kolom plaintext.
--
-- Jalankan hanya setelah migrasi tahap 1, secret kunci terpasang, edge
-- function baru ter-deploy, dan jalur pool terverifikasi. Fail-closed:
-- bila masih ada baris berpassword plaintext yang belum punya ciphertext,
-- migrasi ini menolak berjalan (backfill harus lewat edge function yang
-- memegang kunci, bukan SQL). Rollback: tambah lagi kolom
-- `password text not null default ''` lalu deploy ulang function lama;
-- password yang sudah terenkripsi tetap bisa didekripsi selama kunci ada.
do $$
begin
  if exists (
    select 1 from public.maxadz_accounts
    where coalesce(password, '') <> '' and coalesce(password_encrypted, '') = ''
  ) then
    raise exception 'maxadz_password_backfill_required';
  end if;
end $$;

alter table public.maxadz_accounts drop column if exists password;

notify pgrst, 'reload schema';
