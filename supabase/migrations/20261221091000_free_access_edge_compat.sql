-- Kompatibilitas edge function lama (free access untuk semua).
--
-- Sumber edge function di repo (maxadz-gen, freebeat-music) sudah TANPA gerbang
-- langganan. Versi yang masih ter-deploy mengecek tabel `subscriptions` melalui
-- REST (`status=eq.active & expires_at>now`). Supaya semua orang langsung bebas
-- tanpa menunggu deploy ulang function, setiap pengguna (lama & baru) mendapat
-- satu baris akses aktif abadi lewat trigger standar `auth.users`.
--
-- Hapus trigger + baris expires_at 2099 bila suatu saat ingin mengembalikan
-- model langganan, atau setelah semua edge function versi bebas dideploy.

create or replace function private.ensure_free_access_row()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if not exists (
    select 1 from public.subscriptions
      where user_id = new.id and status = 'active' and expires_at > now()
  ) then
    insert into public.subscriptions(user_id, status, started_at, expires_at)
    values (new.id, 'active', now(), '2099-12-31T00:00:00Z');
  end if;
  return new;
end $$;
revoke all on function private.ensure_free_access_row() from public,anon;
grant execute on function private.ensure_free_access_row() to authenticated;

drop trigger if exists on_auth_user_free_access on auth.users;
create trigger on_auth_user_free_access
  after insert on auth.users
  for each row execute function private.ensure_free_access_row();

-- Backfill akun yang sudah ada.
insert into public.subscriptions(user_id, status, started_at, expires_at)
select u.id, 'active', now(), '2099-12-31T00:00:00Z'
  from auth.users u
 where not exists (
   select 1 from public.subscriptions s
    where s.user_id = u.id and s.status = 'active' and s.expires_at > now()
 );

notify pgrst, 'reload schema';
