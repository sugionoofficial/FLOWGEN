-- Arena Workspace: katalog agent AI yang bisa diaktifkan pengguna.
--
-- Fitur FLOWGEN gratis untuk semua (tanpa langganan), jadi tabel di sini TIDAK
-- punya kolom plan. Yang ada hanya:
--   * saklar agent per pengguna (arena_user_agents),
--   * kuota harian kecil sebagai pengaman biaya token (arena_usage),
--   * pembatas staff untuk agent yang menyentuh data admin (staff_only).
--
-- API key Arena TIDAK pernah masuk APK: hanya tersimpan di provider_secrets
-- (grant-nya hanya service_role) dan dibaca edge function `arena-agent`.

-- 1) Katalog agent, dikelola staff dari Admin Center → Arena.
create table if not exists public.arena_agents (
  code                text primary key,
  name                text not null,
  description         text not null default '',
  category            text not null default 'creative',
  icon                text not null default 'spark',
  system_prompt       text not null default '',
  model_preference    text not null default 'arena-auto',
  scopes              jsonb not null default '[]'::jsonb,
  max_output_tokens   integer not null default 1200 check (max_output_tokens between 128 and 4096),
  daily_message_limit integer not null default 30 check (daily_message_limit >= 0),
  staff_only          boolean not null default false,
  default_enabled     boolean not null default true,
  is_active           boolean not null default true,
  sort_order          integer not null default 0,
  updated_at          timestamptz not null default now()
);

-- 2) Saklar per pengguna.
create table if not exists public.arena_user_agents (
  user_id      uuid not null references auth.users(id) on delete cascade,
  agent_code   text not null references public.arena_agents(code) on delete cascade,
  enabled      boolean not null default false,
  last_used_at timestamptz,
  primary key (user_id, agent_code)
);

-- 3) Percakapan & pesan.
create table if not exists public.arena_threads (
  id         uuid primary key default gen_random_uuid(),
  user_id    uuid not null references auth.users(id) on delete cascade,
  agent_code text not null references public.arena_agents(code) on delete cascade,
  title      text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists arena_threads_user_idx on public.arena_threads (user_id, updated_at desc);

create table if not exists public.arena_messages (
  id                bigserial primary key,
  thread_id         uuid not null references public.arena_threads(id) on delete cascade,
  role              text not null check (role in ('user', 'assistant', 'system')),
  content           text not null default '',
  model             text,
  prompt_tokens     integer not null default 0,
  completion_tokens integer not null default 0,
  created_at        timestamptz not null default now()
);
create index if not exists arena_messages_thread_idx on public.arena_messages (thread_id, id);

-- 4) Pemakaian harian (hanya service role yang menulis).
create table if not exists public.arena_usage (
  id                bigserial primary key,
  user_id           uuid not null references auth.users(id) on delete cascade,
  agent_code        text not null,
  model             text not null default '',
  prompt_tokens     integer not null default 0,
  completion_tokens integer not null default 0,
  day               date not null default current_date,
  created_at        timestamptz not null default now()
);
create index if not exists arena_usage_user_day_idx on public.arena_usage (user_id, day);
create index if not exists arena_usage_user_agent_day_idx on public.arena_usage (user_id, agent_code, day);

-- 5) RLS: semua tertutup untuk anon, pengguna hanya melihat miliknya sendiri.
alter table public.arena_agents      enable row level security;
alter table public.arena_user_agents enable row level security;
alter table public.arena_threads     enable row level security;
alter table public.arena_messages    enable row level security;
alter table public.arena_usage       enable row level security;

revoke all on public.arena_agents, public.arena_user_agents, public.arena_threads,
  public.arena_messages, public.arena_usage from anon;
grant select on public.arena_agents to authenticated;
grant select, insert, update, delete on public.arena_user_agents to authenticated;
grant select, insert, update, delete on public.arena_threads to authenticated;
grant select, insert on public.arena_messages to authenticated;
grant select on public.arena_usage to authenticated;
grant usage, select on sequence public.arena_messages_id_seq to authenticated;
grant all on public.arena_agents, public.arena_user_agents, public.arena_threads,
  public.arena_messages, public.arena_usage to service_role;
grant usage, select on sequence public.arena_messages_id_seq to service_role;

drop policy if exists arena_agents_read on public.arena_agents;
create policy arena_agents_read on public.arena_agents
  for select to authenticated
  using (
    is_active
    and (not staff_only or (select private.has_staff_role()))
  );

drop policy if exists arena_user_agents_own on public.arena_user_agents;
create policy arena_user_agents_own on public.arena_user_agents
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

drop policy if exists arena_threads_own on public.arena_threads;
create policy arena_threads_own on public.arena_threads
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

drop policy if exists arena_messages_read_own on public.arena_messages;
create policy arena_messages_read_own on public.arena_messages
  for select to authenticated
  using (exists (
    select 1 from public.arena_threads t
     where t.id = arena_messages.thread_id and t.user_id = (select auth.uid())
  ));

-- Pesan hanya ditulis server (edge function). Klien tidak boleh mengarang
-- riwayat "assistant" palsu.
drop policy if exists arena_messages_no_client_insert on public.arena_messages;

drop policy if exists arena_usage_read_own on public.arena_usage;
create policy arena_usage_read_own on public.arena_usage
  for select to authenticated
  using (user_id = (select auth.uid()));

-- 6) Agent bawaan. Prompt sengaja melarang agent mengeksekusi apa pun:
--    hasil agent selalu berupa draf yang dipakai pengguna dari layar aslinya.
insert into public.arena_agents
  (code, name, description, category, icon, system_prompt, scopes,
   max_output_tokens, daily_message_limit, staff_only, default_enabled, sort_order)
values
  ('prompt', 'Prompt Engineer',
   'Ubah ide bahasa alami menjadi prompt Google Flow yang siap dipakai.',
   'creative', 'movie',
   E'Kamu asisten prompt untuk Google Flow di aplikasi FLOWGEN.\nTugas: ubah ide pengguna menjadi prompt video sinematik berbahasa Inggris yang ringkas (maksimal 90 kata), lalu sertakan 1 varian bahasa Indonesia dan 3 negative prompt.\nSelalu jawab dengan format: "PROMPT:", "VARIAN ID:", "NEGATIVE:".\nJangan pernah mengaku sudah membuat video, menekan tombol Generate, atau mengubah setelan akun. Kamu hanya menulis draf teks.',
   '["read:flow_params"]'::jsonb, 1200, 30, false, true, 10),

  ('ideas', 'Ide & Kalender Konten',
   'Rencana konten 7 atau 30 hari beserta angle per niche.',
   'creative', 'lightbulb',
   E'Kamu perencana konten video pendek berbahasa Indonesia.\nBuat rencana konten yang bisa langsung dieksekusi: tanggal, judul, hook 3 detik pertama, format visual, dan caption.\nTandai ide yang butuh referensi gambar. Jangan menjanjikan hasil generate; kamu hanya menyusun rencana.',
   '[]'::jsonb, 1600, 30, false, true, 20),

  ('support', 'Support Agent',
   'Menjelaskan status fitur, update aplikasi, dan aturan durasi Google Flow.',
   'support', 'help',
   E'Kamu asisten bantuan FLOWGEN. Jawab singkat, ramah, dan akurat berdasarkan konteks fitur yang diberikan.\nFLOWGEN kini gratis untuk semua tanpa langganan. Fitur bisa dinonaktifkan staff (feature flag) atau sedang maintenance.\nUntuk durasi Google Flow: jika Flow menampilkan durasi lebih pendek (mis. 9 dtk) dari permintaan (10 dtk), pengguna harus memilih "Gunakan setelan Flow" secara sadar; JANGAN menyarankan mengakali dialog itu.\nJangan pernah meminta kata sandi, token, atau kode OTP.',
   '["read:feature_flags"]'::jsonb, 900, 40, false, true, 30),

  ('metadata', 'Metadata Agent',
   'Judul, deskripsi, hashtag, dan SEO Indonesia/Inggris dari media History.',
   'tools', 'sell',
   E'Kamu penulis metadata untuk video pendek. Dari ringkasan media yang diberikan, hasilkan JSON dengan kunci: title, description, hashtags (array), seo_id, seo_en.\nHashtag maksimal 12, relevan, tanpa spam. Jangan menambah klaim yang tidak ada di data. Bila data kurang, sebutkan bagian yang perlu dicek pengguna.',
   '["read:history", "read:media_thumb"]'::jsonb, 1200, 30, false, true, 40),

  ('clip', 'Clip & Subtitle Agent',
   'Memilih potongan paling menarik dari transkrip dan merapikan subtitle.',
   'tools', 'content_cut',
   E'Kamu editor video pendek. Dari transkrip bertimestamp, pilih maksimal 5 segmen 15-60 detik dengan hook terkuat.\nBalas JSON: clips[{start_ms,end_ms,reason,hook}], subtitle_fixes[{start_ms,end_ms,text}].\nJangan mengarang ucapan yang tidak ada di transkrip dan jangan mengubah timestamp di luar yang diberikan.',
   '["read:transcript", "read:history"]'::jsonb, 1600, 30, false, true, 50),

  ('story', 'Character & Storyboard',
   'Character sheet dan shot list konsisten untuk Bulk Flow.',
   'creative', 'auto_stories',
   E'Kamu sutradara animasi. Buat character sheet (nama, usia, ciri fisik, pakaian, palette) dan shot list 6-12 shot untuk cerita pengguna.\nSetiap shot: nomor, deskripsi visual, gerakan kamera, durasi detik (1-10), dan prompt siap tempel.\nJaga konsistensi ciri karakter di semua shot. Kamu tidak menjalankan generate apa pun.',
   '["read:flow_params"]'::jsonb, 2000, 25, false, true, 60),

  ('assets', 'Asset Librarian',
   'Merapikan nama file, deskripsi, dan caption aset project.',
   'tools', 'folder',
   E'Kamu pustakawan aset. Dari daftar file/ringkasan yang diberikan, usulkan nama file yang konsisten (huruf kecil, tanda hubung), deskripsi satu baris, dan caption.\nBalas JSON: assets[{old,new,description,caption}]. Jangan mengubah isi media, hanya usulan teks.',
   '["read:history"]'::jsonb, 1200, 25, false, true, 70),

  ('admin', 'Admin Copilot',
   'Ringkasan operasional untuk Owner/Admin: pendaftaran, aktivitas, pemakaian AI.',
   'admin', 'insights',
   E'Kamu analis operasional untuk staff FLOWGEN. Jawab hanya dari data agregat yang diberikan.\nJangan pernah menampilkan email, nomor telepon, token, atau data pribadi pengguna lain; gunakan jumlah, tren, dan ID internal.\nBila data tidak tersedia, katakan tidak tersedia — jangan menebak angka.',
   '["read:admin_metrics"]'::jsonb, 1600, 0, true, false, 80)
on conflict (code) do nothing;

-- 7) Provider Arena (saklar staff) + slot secret kosong yang harus diisi staff.
insert into public.providers (code, name, description, integration_type, is_active, config)
values (
  'arena',
  'Arena API',
  'Gateway model frontier (OpenAI/Anthropic-compatible) untuk Arena Workspace.',
  'official_api',
  false,
  jsonb_build_object('base_url', 'https://api.arena.ai/v1')
)
on conflict (code) do nothing;

insert into public.provider_secrets (provider_id, api_token)
select id, '' from public.providers where code = 'arena'
on conflict (provider_id) do nothing;

-- 8) Feature flag: tab Arena bisa dimatikan staff tanpa rilis APK.
insert into public.app_settings (key, value, description)
values ('feature_flags', jsonb_build_object('arena', true), 'Flag fitur aplikasi')
on conflict (key) do update
set value = coalesce(public.app_settings.value, '{}'::jsonb) || jsonb_build_object('arena', true);

notify pgrst, 'reload schema';
