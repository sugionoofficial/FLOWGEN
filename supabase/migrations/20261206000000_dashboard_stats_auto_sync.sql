-- Dashboard → Progress Akun otomatis sinkron dengan hasil generate sebenarnya.
--
-- Sebelumnya dashboard_account_stats berisi angka statis (diisi manual).
-- Sekarang angka dihitung dari generation_history: jumlah file hasil yang
-- benar-benar tersimpan per jenis (gambar / video / music), termasuk hasil
-- sebagian dari tugas yang dibatalkan / gagal / masih diproses.
--
-- Fungsi cleanup-generation-results mengosongkan storage_paths & result_urls
-- saat hasil kedaluwarsa. Trigger BEFORE UPDATE menyimpan jumlahnya ke
-- metadata.saved_count agar statistik tidak ikut berkurang.

-- Jumlah file hasil satu baris riwayat.
create or replace function private.generation_saved_count(p_meta jsonb, p_urls jsonb)
returns integer
language sql
immutable
set search_path = ''
as $$
  select greatest(
    case when jsonb_typeof(p_meta -> 'storage_paths') = 'array' then jsonb_array_length(p_meta -> 'storage_paths') else 0 end,
    case when coalesce(p_meta ->> 'saved_count', '') ~ '^[0-9]+$' then (p_meta ->> 'saved_count')::integer else 0 end,
    case when jsonb_typeof(p_urls) = 'array' then jsonb_array_length(p_urls) else 0 end
  );
$$;

-- Hitung ulang & simpan statistik satu pengguna.
create or replace function private.refresh_dashboard_account_stats(p_user uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_img integer := 0;
  v_vid integer := 0;
  v_mus integer := 0;
  v_email text;
  v_name text;
begin
  if p_user is null then
    return;
  end if;

  select u.email into v_email from auth.users u where u.id = p_user;
  if v_email is null then
    return; -- pengguna sudah dihapus
  end if;
  select p.display_name into v_name from public.profiles p where p.id = p_user;

  select
    coalesce(sum(n) filter (where kind = 'image'), 0),
    coalesce(sum(n) filter (where kind = 'video'), 0),
    coalesce(sum(n) filter (where kind = 'music'), 0)
  into v_img, v_vid, v_mus
  from (
    select
      case
        when lower(coalesce(h.generation_type, '')) like '%video%' then 'video'
        when lower(coalesce(h.generation_type, '')) ~ '(music|audio|song)' then 'music'
        else 'image'
      end as kind,
      private.generation_saved_count(h.metadata, h.result_urls) as n
    from public.generation_history h
    where h.user_id = p_user
  ) s;

  insert into public.dashboard_account_stats (user_id, display_name, email, image_count, video_count, music_count)
  values (p_user, coalesce(nullif(trim(v_name), ''), split_part(v_email, '@', 1)), v_email, v_img, v_vid, v_mus)
  on conflict (user_id) do update
    set image_count = excluded.image_count,
        video_count = excluded.video_count,
        music_count = excluded.music_count,
        email = excluded.email,
        display_name = coalesce(nullif(trim(v_name), ''), nullif(public.dashboard_account_stats.display_name, ''), excluded.display_name)
    where (public.dashboard_account_stats.image_count, public.dashboard_account_stats.video_count,
           public.dashboard_account_stats.music_count, public.dashboard_account_stats.email,
           public.dashboard_account_stats.display_name)
      is distinct from
          (excluded.image_count, excluded.video_count, excluded.music_count, excluded.email,
           coalesce(nullif(trim(v_name), ''), nullif(public.dashboard_account_stats.display_name, ''), excluded.display_name));
end;
$$;

-- Simpan jumlah hasil sebelum cleanup mengosongkan storage_paths/result_urls.
create or replace function private.generation_history_preserve_saved_count()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_old integer;
  v_new integer;
begin
  v_old := private.generation_saved_count(old.metadata, old.result_urls);
  v_new := private.generation_saved_count(new.metadata, new.result_urls);
  if new.status = 'expired' and v_old > v_new then
    new.metadata := coalesce(new.metadata, '{}'::jsonb)
      || jsonb_build_object('saved_count', v_old)
      || case when old.status is distinct from 'expired'
              then jsonb_build_object('status_before_expired', old.status)
              else '{}'::jsonb end;
  end if;
  return new;
end;
$$;

drop trigger if exists generation_history_preserve_saved_count on public.generation_history;
create trigger generation_history_preserve_saved_count
  before update on public.generation_history
  for each row execute function private.generation_history_preserve_saved_count();

-- Perbarui statistik setiap kali riwayat berubah.
create or replace function private.generation_history_sync_dashboard_stats()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if tg_op = 'UPDATE'
     and new.user_id is not distinct from old.user_id
     and new.generation_type is not distinct from old.generation_type
     and private.generation_saved_count(new.metadata, new.result_urls)
         = private.generation_saved_count(old.metadata, old.result_urls) then
    return null; -- jumlah hasil tidak berubah
  end if;
  if tg_op in ('INSERT', 'UPDATE') then
    perform private.refresh_dashboard_account_stats(new.user_id);
  end if;
  if tg_op = 'DELETE' or (tg_op = 'UPDATE' and new.user_id is distinct from old.user_id) then
    perform private.refresh_dashboard_account_stats(old.user_id);
  end if;
  return null;
end;
$$;

drop trigger if exists generation_history_sync_dashboard_stats on public.generation_history;
create trigger generation_history_sync_dashboard_stats
  after insert or update or delete on public.generation_history
  for each row execute function private.generation_history_sync_dashboard_stats();

-- Pengguna baru / ganti nama profil → baris statistik ikut dibuat / diperbarui.
create or replace function private.profiles_sync_dashboard_stats()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  perform private.refresh_dashboard_account_stats(new.id);
  return null;
end;
$$;

drop trigger if exists profiles_sync_dashboard_stats on public.profiles;
create trigger profiles_sync_dashboard_stats
  after insert or update of display_name on public.profiles
  for each row execute function private.profiles_sync_dashboard_stats();

-- Sinkron ulang semua akun (dipakai tombol "Sinkron" di Admin Center).
create or replace function public.sync_dashboard_account_stats()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
  r record;
  n integer := 0;
begin
  if not private.has_staff_role() then
    raise exception 'Khusus Owner/Admin.' using errcode = '42501';
  end if;
  for r in select id from auth.users loop
    perform private.refresh_dashboard_account_stats(r.id);
    n := n + 1;
  end loop;
  return n;
end;
$$;

revoke all on function public.sync_dashboard_account_stats() from public, anon;
grant execute on function public.sync_dashboard_account_stats() to authenticated;
revoke all on function private.refresh_dashboard_account_stats(uuid) from public, anon, authenticated;

-- Riwayat lama yang sudah kedaluwarsa sebelum perbaikan ini: file & daftar
-- path sudah terhapus, jumlah persisnya tidak diketahui. Tugas yang tercatat
-- sempat menyimpan hasil (results_saved_at) dihitung dengan output_count
-- (ditandai saved_count_estimated).
update public.generation_history
set metadata = metadata || jsonb_build_object(
  'saved_count', coalesce(nullif(metadata ->> 'output_count', '')::integer, 0),
  'saved_count_estimated', true)
where status = 'expired'
  and metadata ? 'results_saved_at'
  and not metadata ? 'saved_count'
  and coalesce(metadata ->> 'output_count', '') ~ '^[0-9]+$';

-- Hitung ulang semua akun sekarang.
do $$
declare
  r record;
begin
  for r in select id from auth.users loop
    perform private.refresh_dashboard_account_stats(r.id);
  end loop;
end;
$$;
