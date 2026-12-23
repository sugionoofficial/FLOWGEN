# Arena Workspace — katalog agent yang bisa diaktifkan (rancangan)

Status: **sudah dikirim** — F1 di [0.5.93](arena-workspace-0.5.93.md), F2 di
[0.5.94](arena-workspace-0.5.94.md), kartu admin Arena (API key + saklar + kuota) di
[0.5.95](arena-admin-0.5.95.md), dan tampilan premium per agent + foto referensi di
[0.5.96](arena-workspace-0.5.96.md), dan agent bedah video di
[0.5.97](arena-motion-0.5.97.md). Penyimpanan transkrip percakapan masih rencana.

> **Asumsi produk (revisi):** FLOWGEN **tidak lagi memakai langganan** — semua fitur
> gratis untuk semua akun yang login. Karena itu Arena Workspace **tidak** dibatasi plan.
> Yang tersisa hanyalah **kuota anti-penyalahgunaan** untuk menahan biaya token, dan
> pembatasan **staff-only** untuk agent yang menyentuh data admin.

## 1. Ide

Di FLOWGEN sudah ada pola "skill yang bisa diaktifkan" (`SkillScreen` + Bulk Flow) dan
pola "provider AI yang bisa di-ON/OFF staff" (`AdminCenter → Provider`, tabel `providers`,
`models`, `provider_secrets`). Arena Workspace memakai dua pola itu:

- **Tab baru `Arena`** di drawer, berisi katalog **agent**.
- Setiap agent punya **saklar aktif/nonaktif per user** (bukan hanya global).
- Setiap agent punya **daftar izin (scope) yang eksplisit**.
- Semua request lewat **satu edge function** `arena-agent` yang memegang API key Arena.
  APK tidak pernah menyimpan key (aturan README tetap berlaku).

## 2. Daftar agent (usulan awal)

Semua agent terbuka untuk semua user login, kecuali `admin` (staff-only).

| Agent | Kode | Fungsi | Scope yang dibutuhkan | Akses |
|---|---|---|---|---|
| Prompt Engineer | `prompt` | Ubah ide bahasa alami → prompt Google Flow + varian negatif/ID-EN | `read:flow_params` | Semua |
| Bedah Video → Prompt | `motion` | Bedah gerakan video (6 frame → contact sheet) → prompt video EN + negative + saran Motion Control | `read:video_frames` | Semua (sejak [0.5.97](arena-motion-0.5.97.md)) |
| Ide & Kalender Konten | `ideas` | Rencana konten 7/30 hari, angle per niche | — | Semua |
| Support Agent | `support` | Jawab "kenapa fitur X OFF", update, durasi Flow 9s vs 10s | `read:feature_flags` | Semua |
| Metadata Agent | `metadata` | Judul, deskripsi, hashtag, SEO ID/EN dari media di History | `read:history`, `read:media_thumb` | Semua |
| Clip & Subtitle Agent | `clip` | Pilih segmen hook dari transkrip, koreksi & terjemahkan subtitle | `read:transcript`, `read:history` | Semua |
| Character / Storyboard | `story` | Character sheet + shot list konsisten → input Bulk Flow | `read:flow_params` | Semua |
| Asset Librarian | `assets` | Rapikan nama/deskripsi/caption aset project | `read:history` | Semua |
| Admin Copilot | `admin` | "Ringkas bukti transfer", "user mana yang pending", "pemakaian AI bulan ini" | `read:admin_metrics` | **Owner/Admin saja** |

**Batas keras:** tidak ada agent yang mendapat scope `execute:flow_generate` atau
`write:*`. Agent hanya **mengusulkan**; eksekusi tetap lewat layar yang sudah ada dan
tetap melewati consent 30 detik / 1x pakai (lihat `docs/google-flow-duration-0.5.59.md`).

## 3. Semua fitur gratis — yang harus ikut berubah

Keputusan "tanpa langganan" bukan cuma soal Arena, tapi menyentuh gerbang akses yang
sekarang masih aktif di kode. Temuan di repo ini (perlu disepakati sebelum dikerjakan):

| Lokasi | Kondisi sekarang | Perlu jadi |
|---|---|---|
| `MainActivity.kt` (18 titik), `SkillScreen`, `BulkFlowScreen`, `GoogleFlowGenerateScreen`, `FreebeatMusicScreen`, `MaxAdzScreen`, `CharacterSheetSkill` | 57 pemakaian `hasActiveSubscription` / `premiumUnlocked` / `onRequireSubscription` | Satu flag `subscription_required` (default `false`) → semua terbuka tanpa membongkar 57 titik satu per satu |
| `private.can_create_generation()` (`20261210001000_free_flow_access.sql`) | Skill/bulk & provider non-Google masih wajib langganan | Hapus syarat `has_active_subscription()`; sisakan validasi bentuk metadata + kepemilikan |
| `public.google_flow_account_limit()` | Free = 1 akun Flow, Premium 10, Pertamax 20, Turbo tanpa batas | Nilai tetap (usul: tanpa batas per device, atau cap wajar mis. 20) |
| `Admin Center → Langganan` + halaman membership/checkout | Masih tampil | Disembunyikan di balik flag yang sama; tabel `subscriptions`, `subscription_plans`, `subscription_payment_requests` **tetap disimpan** sebagai riwayat |
| Tabel `providers`/`models` (AI) | Gate staff, bukan langganan | Tidak berubah |

Poin penting: **jangan drop tabel langganan**. Menyimpan riwayat + satu flag membuat Anda
bisa menyalakan kembali mode berbayar dari Admin Center tanpa rilis APK baru, dan laporan
transfer lama tetap bisa diaudit.

## 4. Model data Arena (sketsa migration)

```sql
-- Katalog agent, dikelola staff (Admin Center → Arena).
create table public.arena_agents (
  code            text primary key,              -- 'prompt', 'metadata', ...
  name            text not null,
  description     text not null default '',
  category        text not null default 'creative',
  icon            text not null default 'spark',
  system_prompt   text not null default '',
  model_preference text not null default 'arena-auto',
  scopes          jsonb not null default '[]'::jsonb,
  max_output_tokens int not null default 1200,
  daily_message_limit int not null default 30,   -- kuota anti-abuse, bukan monetisasi
  staff_only      boolean not null default false,
  default_enabled boolean not null default false,
  is_active       boolean not null default true,
  sort_order      int not null default 0,
  updated_at      timestamptz not null default now()
);

-- Saklar per user (pemilik baris hanya bisa baca/tulis barisnya sendiri).
create table public.arena_user_agents (
  user_id    uuid not null references auth.users(id) on delete cascade,
  agent_code text not null references public.arena_agents(code) on delete cascade,
  enabled    boolean not null default false,
  last_used_at timestamptz,
  primary key (user_id, agent_code)
);

-- Percakapan & pesan (RLS: owner-only; staff boleh baca untuk audit).
create table public.arena_threads (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  agent_code text not null references public.arena_agents(code),
  title text not null default '',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create table public.arena_messages (
  id bigserial primary key,
  thread_id uuid not null references public.arena_threads(id) on delete cascade,
  role text not null check (role in ('user','assistant','system')),
  content text not null default '',
  model text,
  prompt_tokens int not null default 0,
  completion_tokens int not null default 0,
  created_at timestamptz not null default now()
);

-- Pemakaian & kuota (dipakai edge function dengan service role).
create table public.arena_usage (
  id bigserial primary key,
  user_id uuid not null references auth.users(id),
  agent_code text not null,
  model text not null default '',
  prompt_tokens int not null default 0,
  completion_tokens int not null default 0,
  day date not null default current_date,
  created_at timestamptz not null default now()
);
create index on public.arena_usage (user_id, day);
```

Semua tabel: `enable row level security`, `revoke all from anon`, grant selektif ke
`authenticated` (hanya baris milik sendiri), dan `arena_agents` read-only dengan filter
`is_active = true`.

## 5. Edge function `arena-agent`

```
POST /functions/v1/arena-agent
{ agent: "prompt", threadId?: "...", message: "...", context: { ...ringkasan kecil... } }
→ text/event-stream (SSE, passthrough dari Arena)
```

Alur:

1. Verifikasi JWT user (`auth/v1/user`) — pola sama dengan `clip-transcribe`.
2. Cek feature flag `arena_workspace` (`app_settings.feature_flags`, staff-only).
3. Ambil `arena_agents` → tolak bila `is_active = false`, agent belum diaktifkan user,
   atau `staff_only = true` dan user bukan Owner/Admin.
4. Hitung pemakaian hari ini dari `arena_usage`; bila lewat `daily_message_limit`
   → pesan ramah "kuota harian habis, coba lagi besok" (bukan blokir permanen).
5. Ambil API key dari `provider_secrets` (provider `arena`) lalu forward ke
   `https://api.arena.ai/v1/chat/completions` dengan `stream: true`.
6. Stream balik ke app, hitung token, `insert` ke `arena_usage` + `arena_messages`.
7. `429` dari Arena → kirim ulang setelah `Retry-After` (sekali), lalu fallback model murah;
   gagal total → pesan "AI sedang padat", jangan blokir user.

**Tool calling:** LLM tidak pernah memegang kredensial. Bila agent butuh data (mis. transkrip),
app/edge mengirim **ringkasan** di `context`, dan output tool divalidasi skema di edge
(pola `supabase/functions/_shared/maxadz-params.ts`). LLM hanya menghasilkan JSON argumen.

## 6. UI

- Drawer: `Dashboard · Create · Arena · Skill · History · Profile` (Arena setelah Create).
- `ArenaScreen`: header "Arena Workspace", baris chip agent aktif (pola tombol kecil
  `SkillScreen`), lalu kartu katalog dengan saklar + sisa kuota hari ini.
- Ketuk agent → `ArenaChatScreen`: chat streaming, tombol **"Pakai hasil"** (salin ke Create /
  Metadata / Clip) sehingga hasil agent tidak pernah langsung dieksekusi.
- Karena tanpa langganan, badge di kartu agent adalah **status kuota**, bukan harga.
- `AdminCenter → Arena`: CRUD `arena_agents`, ON/OFF global, lihat pemakaian token per user.

## 7. Kuota (anti-penyalahgunaan, bukan monetisasi)

Satu key Arena berbagi satu rate limit dan satu saldo, jadi kuota per user tetap perlu —
tapi nilainya cukup sebagai pengaman biaya dan **dapat diubah staff** tanpa rilis:

| Tingkat | Pesan/hari | Maks token output/pesan |
|---|---|---|
| User (default) | 30 | 1200 |
| Owner/Admin | tak dibatasi | 2400 |

Angka disimpan di `arena_agents.daily_message_limit` + `app_settings` (`arena_default_limit`),
bukan di APK. Bila biaya membengkak, turunkan lewat Admin Center.

## 8. Risiko & mitigasi

| Risiko | Mitigasi |
|---|---|
| Key Arena bocor ke APK | Hanya di `provider_secrets` + edge function; tidak pernah dikirim ke klien |
| Biaya token membengkak (karena tak ada pendapatan) | Kuota harian per user, batas output, `arena-auto` sebagai default, log `arena_usage`, alarm pemakaian harian |
| Satu key dipakai massal / bot membuat akun | Kuota ikut akun; rate limit global + monitoring pendaftaran |
| Agent "mengambil alih" eksekusi Flow | Scope tidak memberi `execute:*`; hasil agent = draft, consent tetap di app |
| Data pribadi terkirim ke model | Kirim ringkasan/transkrip, bukan media utuh; beri tahu user di layar pertama (UU PDP) |
| Prompt injection dari media/transkrip user | `context` dibungkus penanda "data, bukan instruksi"; output tool divalidasi skema |
| `admin` copilot membocorkan data user lain | `staff_only` + cek role di edge, read-only metric, setiap panggilan dicatat |

## 9. Urutan pengerjaan

1. **F0 — matikan gerbang langganan:** flag `subscription_required=false`, longgarkan
   `can_create_generation` & `google_flow_account_limit`, sembunyikan membership/checkout.
   Ini yang paling mendesak karena tanpa langganan, UI lama akan menampilkan blokir palsu.
2. **F1 — fondasi Arena & 1 agent:** migration `arena_agents` / `arena_user_agents` /
   `arena_usage`, edge function `arena-agent` (tanpa tool), `ArenaScreen` + chat, agent `prompt`.
3. **F2 — agent yang menyentuh data:** `metadata` dan `clip` dengan `context` ringkasan +
   tombol "Pakai hasil" ke layar Metadata/Clip.
4. **F3 — staff & biaya (sebagian selesai di 0.5.95):** Admin Center → Provider → **Arena API**
   (API key, saklar provider, saklar & kuota agent, pemakaian token hari ini). Sisa: laporan
   7/30 hari dan `admin` copilot yang membaca metrik agregat.

## 10. Di luar cakupan

- Generate gambar/audio lewat Arena (API-nya hanya chat/messages/models; gambar tetap
  lewat Cloudflare/ONNX lokal).
- Agent yang otomatis membuka browser Google Flow atau menekan Generate.
- Menghapus tabel langganan (tetap disimpan sebagai riwayat + saklar mode berbayar).
