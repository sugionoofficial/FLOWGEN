-- FLOWGEN penegakan ban & perlindungan Owner di backend.
--
-- Latar: status akun (active/suspended/banned/deleted) dan role
-- (user/admin/owner) sebelumnya hanya ditegakkan di klien. Di database:
--   * private.has_staff_role()/has_owner_role() tidak memeriksa status,
--     jadi staff yang di-ban tetap staff;
--   * admin_update_user/admin_set_user_status hanya memeriksa staff,
--     jadi admin bisa mempromosikan diri menjadi Owner, men-ban Owner,
--     atau men-ban dirinya sendiri, tanpa jejak audit;
--   * policy profiles_update_self + grant update tanpa batas kolom
--     membuat user bisa PATCH status dirinya kembali 'active' (self-unban);
--   * can_create_generation/can_store_generation_result hanya memeriksa
--     login, jadi user banned tetap bisa generate & menyimpan hasil;
--   * tabel inti memberi grant select ke anon (RLS memang menutupnya,
--     tapi grant-nya tidak perlu ada).
--
-- Migrasi ini menutup semuanya di sisi server. JWT Auth yang sudah terbit
-- TIDAK dicabut oleh migrasi ini (itu urusan Auth admin API); yang berubah
-- adalah setiap jalur data/fungsi di bawah menolak akun non-aktif.

-- ---------------------------------------------------------------------------
-- 1) Helper status akun.
--    Baris profiles yang hilang diperlakukan 'active' (legacy: akun lama
--    yang dibuat sebelum trigger profiles ada tidak boleh terkunci).
--    Tanpa login (auth.uid() null) selalu false.
-- ---------------------------------------------------------------------------
create or replace function private.is_account_active()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select auth.uid()) is not null
     and coalesce(
           (select coalesce(p.status, 'active') = 'active'
              from public.profiles p
             where p.id = (select auth.uid())),
           true
         );
$function$;

create or replace function private.assert_account_active()
returns void
language plpgsql
stable
security definer
set search_path = ''
as $function$
begin
  if not coalesce((select private.is_account_active()), false) then
    raise exception 'account_not_active' using errcode = '42501';
  end if;
end;
$function$;

-- ---------------------------------------------------------------------------
-- 2) Staff/Owner hanya berlaku untuk akun aktif. Semua policy & RPC yang
--    sudah memakai kedua fungsi ini otomatis ikut menegakkan ban.
-- ---------------------------------------------------------------------------
create or replace function private.has_staff_role()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select private.is_account_active())
     and exists (
       select 1 from public.user_roles r
       where r.user_id = (select auth.uid())
         and r.role in ('admin', 'owner')
     );
$function$;

create or replace function private.has_owner_role()
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select private.is_account_active())
     and exists (
       select 1 from public.user_roles r
       where r.user_id = (select auth.uid())
         and r.role = 'owner'
     );
$function$;

-- ---------------------------------------------------------------------------
-- 3) Generate & simpan hasil: login saja tidak cukup, akun harus aktif.
--    Signature dan sisa logika sama persis dengan 20261221090000.
-- ---------------------------------------------------------------------------
create or replace function private.can_create_generation(p_metadata jsonb, p_provider uuid, p_kind text)
returns boolean language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
     and (select private.is_account_active())
$$;

create or replace function private.can_store_generation_result(p_name text)
returns boolean language sql stable security definer set search_path = '' as $$
  select (select auth.uid()) is not null
     and (select private.is_account_active())
$$;

-- ---------------------------------------------------------------------------
-- 4) Arena: akun non-aktif tidak bisa membuat/mengubah thread & saklar
--    agent miliknya (policy restrictive, AND dengan policy own yang ada).
--    Select/delete tidak disentuh. Dijaga to_regclass agar migrasi tetap
--    aman dijalankan di database yang belum punya tabel arena.
-- ---------------------------------------------------------------------------
do $$
begin
  if pg_catalog.to_regclass('public.arena_threads') is not null then
    drop policy if exists arena_threads_requires_active_insert on public.arena_threads;
    create policy arena_threads_requires_active_insert on public.arena_threads
      as restrictive for insert to authenticated
      with check ((select private.is_account_active()));
    drop policy if exists arena_threads_requires_active_update on public.arena_threads;
    create policy arena_threads_requires_active_update on public.arena_threads
      as restrictive for update to authenticated
      using ((select private.is_account_active()))
      with check ((select private.is_account_active()));
  end if;

  if pg_catalog.to_regclass('public.arena_user_agents') is not null then
    drop policy if exists arena_user_agents_requires_active_insert on public.arena_user_agents;
    create policy arena_user_agents_requires_active_insert on public.arena_user_agents
      as restrictive for insert to authenticated
      with check ((select private.is_account_active()));
    drop policy if exists arena_user_agents_requires_active_update on public.arena_user_agents;
    create policy arena_user_agents_requires_active_update on public.arena_user_agents
      as restrictive for update to authenticated
      using ((select private.is_account_active()))
      with check ((select private.is_account_active()));
  end if;
end;
$$;

-- ---------------------------------------------------------------------------
-- 5) Tutup self-unban: user hanya boleh mengubah kolom profilnya sendiri
--    yang memang untuk itu. Aplikasi tidak pernah UPDATE profiles langsung
--    (hanya select; perubahan nama/role/status lewat RPC admin), jadi
--    display_name + avatar_url sudah lebih dari cukup. RPC admin adalah
--    security definer sehingga tidak terpengaruh grant kolom ini.
-- ---------------------------------------------------------------------------
revoke update on public.profiles from authenticated;
grant update (display_name, avatar_url) on public.profiles to authenticated;

-- ---------------------------------------------------------------------------
-- 6) RPC admin: aturan Owner, larangan ubah diri sendiri, target wajib ada,
--    perlindungan Owner aktif terakhir, dan audit log dalam transaksi sama.
--    Signature & return sama persis dengan 20261202073000.
--
--    Advisory lock transaksi menserialkan pengelolaan user antar-admin,
--    sehingga dua Owner tidak bisa saling menurunkan/men-ban dalam race
--    yang menyisakan nol Owner aktif. Volume admin kecil, biayanya nol.
-- ---------------------------------------------------------------------------
create or replace function public.admin_update_user(
  p_user_id uuid,
  p_display_name text,
  p_role text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_actor uuid := (select auth.uid());
  v_actor_is_owner boolean;
  v_old_role text;
  v_old_display_name text;
  v_old_status text;
  v_active_owners integer;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_role is null or p_role not in ('user', 'admin', 'owner') then
    raise exception 'Role tidak valid: user, admin, atau owner.';
  end if;
  if p_user_id = v_actor then
    raise exception 'Akses ditolak: tidak dapat mengubah akun sendiri lewat Admin Center.';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtext('flowgen.admin_user_management'));

  if not exists (select 1 from auth.users u where u.id = p_user_id) then
    raise exception 'User tidak ditemukan.';
  end if;

  v_actor_is_owner := coalesce((select private.has_owner_role()), false);

  select r.role into v_old_role
    from public.user_roles r
   where r.user_id = p_user_id
     for update;
  v_old_role := coalesce(v_old_role, 'user');

  select p.display_name, coalesce(p.status, 'active')
    into v_old_display_name, v_old_status
    from public.profiles p
   where p.id = p_user_id
     for update;
  v_old_status := coalesce(v_old_status, 'active');

  if p_role = 'owner' and not v_actor_is_owner then
    raise exception 'Akses ditolak: hanya Owner yang dapat memberikan role Owner.';
  end if;
  if v_old_role = 'owner' and not v_actor_is_owner then
    raise exception 'Akses ditolak: akun Owner hanya dapat diubah oleh Owner.';
  end if;

  if v_old_role = 'owner' and p_role <> 'owner' and v_old_status = 'active' then
    select pg_catalog.count(*) into v_active_owners
      from public.user_roles r
      left join public.profiles p on p.id = r.user_id
     where r.role = 'owner'
       and coalesce(p.status, 'active') = 'active';
    if v_active_owners <= 1 then
      raise exception 'Akses ditolak: Owner aktif terakhir tidak dapat diturunkan.';
    end if;
  end if;

  insert into public.profiles (id, display_name, updated_at)
  values (p_user_id, p_display_name, pg_catalog.now())
  on conflict (id)
  do update set display_name = excluded.display_name,
                updated_at = pg_catalog.now();

  insert into public.user_roles (user_id, role, updated_at)
  values (p_user_id, p_role, pg_catalog.now())
  on conflict (user_id)
  do update set role = excluded.role, updated_at = pg_catalog.now();

  insert into public.audit_logs (actor_user_id, action, target_type, target_id, details)
  values (
    v_actor,
    'admin_update_user',
    'user',
    p_user_id::text,
    pg_catalog.jsonb_build_object(
      'old_role', v_old_role,
      'new_role', p_role,
      'old_display_name', v_old_display_name,
      'new_display_name', p_display_name
    )
  );

  return p_user_id;
end;
$function$;

create or replace function public.admin_set_user_status(
  p_user_id uuid,
  p_status text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_actor uuid := (select auth.uid());
  v_actor_is_owner boolean;
  v_target_role text;
  v_old_status text;
  v_active_owners integer;
begin
  if not coalesce((select private.has_staff_role()), false) then
    raise exception 'Akses ditolak: hanya Admin dan Owner.';
  end if;

  if p_user_id is null then
    raise exception 'User ID wajib diisi.';
  end if;
  if p_status is null or p_status not in ('active', 'suspended', 'banned', 'deleted') then
    raise exception 'Status akun tidak valid: active, suspended, banned, deleted.';
  end if;
  if p_user_id = v_actor then
    raise exception 'Akses ditolak: tidak dapat mengubah status akun sendiri lewat Admin Center.';
  end if;

  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtext('flowgen.admin_user_management'));

  if not exists (select 1 from auth.users u where u.id = p_user_id) then
    raise exception 'User tidak ditemukan.';
  end if;

  v_actor_is_owner := coalesce((select private.has_owner_role()), false);

  select r.role into v_target_role
    from public.user_roles r
   where r.user_id = p_user_id
     for update;
  v_target_role := coalesce(v_target_role, 'user');

  select coalesce(p.status, 'active') into v_old_status
    from public.profiles p
   where p.id = p_user_id
     for update;
  v_old_status := coalesce(v_old_status, 'active');

  if v_target_role = 'owner' and not v_actor_is_owner then
    raise exception 'Akses ditolak: status akun Owner hanya dapat diubah oleh Owner.';
  end if;

  if v_target_role = 'owner' and p_status <> 'active' and v_old_status = 'active' then
    select pg_catalog.count(*) into v_active_owners
      from public.user_roles r
      left join public.profiles p on p.id = r.user_id
     where r.role = 'owner'
       and coalesce(p.status, 'active') = 'active';
    if v_active_owners <= 1 then
      raise exception 'Akses ditolak: Owner aktif terakhir tidak dapat dinonaktifkan.';
    end if;
  end if;

  -- Upsert: akun legacy tanpa baris profiles tetap bisa di-ban, dan
  -- ban-nya benar-benar tercatat (sebelumnya update diam-diam no-op).
  insert into public.profiles (id, status, updated_at)
  values (p_user_id, p_status, pg_catalog.now())
  on conflict (id)
  do update set status = excluded.status,
                updated_at = pg_catalog.now();

  if p_status = 'deleted' then
    delete from public.subscriptions where user_id = p_user_id;
  end if;

  insert into public.audit_logs (actor_user_id, action, target_type, target_id, details)
  values (
    v_actor,
    'admin_set_user_status',
    'user',
    p_user_id::text,
    pg_catalog.jsonb_build_object(
      'old_status', v_old_status,
      'new_status', p_status,
      'target_role', v_target_role
    )
  );

  return p_user_id;
end;
$function$;

-- ---------------------------------------------------------------------------
-- 7) Cabut grant select anon pada tabel inti baseline. Semua policy tabel
--    ini `to authenticated` dan aplikasi selalu membaca dengan token user,
--    jadi anon memang tidak pernah mendapat baris; grant-nya saja yang
--    berlebih. Dijaga to_regclass agar aman di database parsial.
-- ---------------------------------------------------------------------------
do $$
declare
  t text;
begin
  foreach t in array array[
    'profiles', 'user_roles', 'subscription_plans', 'subscriptions',
    'app_settings', 'generation_history', 'providers', 'models',
    'transactions', 'credit_ledger', 'audit_logs', 'google_flow_accounts'
  ]
  loop
    if pg_catalog.to_regclass('public.' || t) is not null then
      execute pg_catalog.format('revoke select on public.%I from anon', t);
    end if;
  end loop;
end;
$$;

-- ---------------------------------------------------------------------------
-- Grants fungsi (pola repo: revoke dari public/anon, grant ke authenticated)
-- ---------------------------------------------------------------------------
revoke all on function private.is_account_active() from public, anon;
revoke all on function private.assert_account_active() from public, anon;
revoke all on function private.has_staff_role() from public, anon;
revoke all on function private.has_owner_role() from public, anon;
revoke all on function private.can_create_generation(jsonb, uuid, text) from public, anon;
revoke all on function private.can_store_generation_result(text) from public, anon;
revoke all on function public.admin_update_user(uuid, text, text) from public, anon;
revoke all on function public.admin_set_user_status(uuid, text) from public, anon;

grant execute on function private.is_account_active() to authenticated;
grant execute on function private.assert_account_active() to authenticated;
grant execute on function private.has_staff_role() to authenticated;
grant execute on function private.has_owner_role() to authenticated;
grant execute on function private.can_create_generation(jsonb, uuid, text) to authenticated;
grant execute on function private.can_store_generation_result(text) to authenticated;
grant execute on function public.admin_update_user(uuid, text, text) to authenticated;
grant execute on function public.admin_set_user_status(uuid, text) to authenticated;

notify pgrst, 'reload schema';
