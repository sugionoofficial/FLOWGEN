# Inventaris backend produksi vs repo — 2026-12-25

Ditarik dari project Supabase FlowGen (`oipycbtmsvundgkxqmuk`) lewat
Management API + introspeksi katalog read-only, dibandingkan dengan repo
pada `main` v0.5.100. Tujuan: semua yang berjalan di produksi ada di repo
dan bisa diaudit. PR ini tidak mengubah perilaku produksi apa pun.

## Edge functions (22 ter-deploy)

`verify_jwt` kini ter-versioning di `supabase/config.toml`.
Hanya 3 function yang `verify_jwt = true`: `arena-admin`, `arena-agent`,
`maxadz`. Sisanya `false`, artinya gerbang otorisasi sepenuhnya ada di kode
masing-masing function (cek header Authorization sendiri).

Sembilan function sumbernya **tidak ada di repo** dan ditarik di PR ini
(bundle produksi yang dirapikan formatnya, variabel ter-minify):

| Slug | Versi produksi | Catatan |
|---|---|---|
| `maxadz-admin` | 1 | admin akun MaxAdz |
| `maxadz-tools` | 1 | tools MaxAdz |
| `tiktok-admin` | 1 | admin TikTok |
| `tiktok-ai-reply` | 3 | balas AI TikTok (Cloudflare Workers AI) |
| `tiktok-connect` | 1 | koneksi akun TikTok |
| `tiktok-dispatch` | 1 | dispatch job TikTok |
| `tiktok-oauth` | 1 | callback OAuth TikTok |
| `tiktok-reply-ai` | 1 | balas AI TikTok (Cloudflare Workers AI) |
| `tiktok-worker` | 2 | worker TikTok |

Function lain sudah ada di repo. Folder `maxadz-shim` ter-deploy sebagai
slug `maxadz`; folder `maxadz-legacy-source` adalah arsip, tidak ter-deploy.

Pindai secret pada 9 bundle: **tidak ditemukan secret hardcoded**
(JWT/API key/cookie/password literal). Semua kredensial Supabase dibaca dari
env bawaan (`SUPABASE_URL`, `SUPABASE_SECRET_KEYS`/`SUPABASE_SERVICE_ROLE_KEY`,
`SUPABASE_PUBLISHABLE_KEYS`/`SUPABASE_ANON_KEY`). Kredensial pihak ketiga
(MaxAdz/TikTok/Cloudflare) diambil dari tabel database, bukan env — lihat
temuan di bawah.

## Database (39 tabel/view, 53 function)

Skema `public` + `private`. Semua tabel RLS aktif; tidak ada grant tabel
untuk `anon`. 50 policy (38 public, 12 storage). Bucket:
`dashboard-videos` (publik, 350 MB), `generation-results` (privat, 100 MB),
`subscription-proofs` (privat, 5 MB).

Objek produksi yang **tidak terwakili migrasi repo**, ditarik sebagai
baseline `supabase/migrations/20261225170000_production_backend_baseline.sql`
(jangan dijalankan ulang membabi buta di produksi — objeknya sudah ada):

- Tabel `public.chatgpt_accounts` (RLS aktif, tanpa policy; kolom
  `session_cookies` menyimpan cookie sesi ChatGPT bersama secara plaintext).
- 7 RPC ChatGPT: `chatgpt_account_create/delete/list/save_session/set_active`,
  `chatgpt_session_acquire`, `chatgpt_session_report`.
- 3 RPC Google Flow: `google_flow_account_add/list/remove`
  (`search_path = public, pg_temp`, tidak seketat fungsi lain yang `''`).
- `public.rls_auto_enable()` + event trigger `ensure_rls`
  (tabel public baru otomatis mengaktifkan RLS — kebiasaan baik).

Sebaliknya, 6 RPC langganan lama ada di migrasi repo tapi sudah tidak ada
di produksi (dihapus era free-access): `admin_list_subscription_payments`,
`admin_manage_subscription`, `admin_review_subscription_payment`,
`cancel_subscription_payment`, `create_subscription_payment`,
`submit_subscription_payment`.

Grant execute terverifikasi: RPC publik hanya `authenticated`
(+`service_role`); `anon` hanya bisa mengeksekusi 4 fungsi trigger/helper
di skema `private` (tidak terjangkau PostgREST). RPC internal
(`maxadz_claim_generation`, `tiktok_runtime`, `claim_tiktok_*`,
`maxadz_import_claim/complete/dispatch/stage`, dll.) hanya `service_role`.

## Auth (konfigurasi non-rahasia)

- Email signup aktif, **konfirmasi email mati** (`mailer_autoconfirm = true`):
  siapa pun bisa daftar dengan email apa pun tanpa membuktikan kepemilikan.
- Anonymous sign-in mati. JWT 3600 detik. Captcha mati.
- `site_url` = `https://github.com/sugionoofficial/FLOWGEN` (sejak
  2026-12-26; sebelumnya `http://localhost:3000`); redirect allow-list
  hanya `flowgen://auth` (custom scheme), yang dipakai eksplisit oleh
  alur reset password aplikasi.
- Password minimum 6 (selaras validasi aplikasi); proteksi password
  bocor (HIBP) tidak tersedia di plan saat ini (butuh Pro).
- Konfirmasi email/captcha tetap mati per 2026-12-26: aplikasi belum
  menangani email belum terkonfirmasi/kirim ulang/captcha token, jadi
  menyalakannya butuh rilis aplikasi lebih dulu (keputusan pemilik).

## Pembaruan 2026-12-25: cek ban dipasang + ter-deploy

FLOWGEN gratis tanpa langganan (keputusan pemilik); model free-access
tidak diubah dan cookie ChatGPT tetap dikirim ke pengguna aktif seperti
sebelumnya. Yang ditutup hanya celah ban/suspend:

- Migrasi `20261225180000_ban_check_chatgpt_googleflow_rpc.sql` menambah
  `private.assert_account_active()` ke RPC user biasa
  `chatgpt_session_acquire`, `chatgpt_session_report`,
  `google_flow_account_add/list/remove` — sudah dijalankan di produksi
  dan terverifikasi lewat introspeksi definisi fungsi. User
  banned/suspended kini ditolak `account_not_active`; user aktif dan
  akun legacy tanpa baris `profiles` tidak berubah perilakunya.
- Cek `_shared/account-status.ts` (403 `account_not_active`) dipasang
  setelah autentikasi user di `maxadz-admin`, `maxadz-tools`,
  `tiktok-admin`, `tiktok-ai-reply`, `tiktok-connect`, dan
  `tiktok-dispatch` (yang ternyata user-facing, bukan internal), lalu
  kesembilan function yang ditarik di-deploy ulang dari repo ini
  (versi baru ACTIVE, `verify_jwt` dipertahankan).
- Dikecualikan dengan alasan: `tiktok-oauth` (callback OAuth publik
  tanpa JWT user; ban ditegakkan di function pembuat state),
  `tiktok-reply-ai` (internal, header `x-flowgen-internal`), dan
  `tiktok-worker` (tiket sekali klaim dari sistem). Ketiganya tetap
  di-deploy ulang dari sumber repo ini agar sumber = produksi.

## Temuan keamanan terpenting

1. **`chatgpt_session_acquire` mengembalikan cookie sesi ChatGPT mentah ke
   caller**, dan syaratnya `has_active_subscription() or has_staff_role()`.
   Sejak free-access, `has_active_subscription()` selalu `true` — itu
   model gratis yang disengaja, bukan bug. Celah ban-nya sudah ditutup
   (lihat pembaruan di atas); risiko tersisa yang diterima pemilik:
   pengguna aktif bisa mengambil cookie akun bersama untuk dipakai di
   luar aplikasi.
2. RPC admin ChatGPT (`create/delete/list/save_session/set_active`)
   memeriksa `has_staff_role()` — yang sejak v0.5.100 juga mensyaratkan
   akun aktif. `chatgpt_account_list` tidak mengembalikan cookie, hanya
   flag `has_session`. Bagus. (`chatgpt_session_report` bukan staff-only;
   ia user biasa dan kini ikut cek ban.)
3. 19 dari 22 edge function `verify_jwt = false`; keamanan bergantung pada
   cek manual di tiap function. Cek ban kini terpasang di semua function
   user-facing yang ditarik (lihat pembaruan di atas).
4. Konfirmasi email mati + captcha mati memudahkan pembuatan akun massal,
   yang memperbesar dampak temuan 1.

## Otorisasi 9 function yang ditarik (dari kode bundle)

Semua `verify_jwt = false`, tetapi tidak satu pun bisa dipanggil anon
begitu saja kecuali callback OAuth yang memang publik:

- `maxadz-admin` / `maxadz-tools`: auth manual Bearer → `/auth/v1/user`,
  lalu cek `user_roles`/`subscriptions` segar tiap request. Aksi admin
  MaxAdz wajib staff (admin = owner, tidak ada owner-only); aksi tools
  wajib staff atau subscriber aktif. Kredensial MaxAdz dari tabel
  `maxadz_accounts`, tidak dikembalikan ke caller. Sejak 2026-12-27 password
  pool tersimpan terenkripsi AES-256-GCM di `password_encrypted` (kunci hanya
  di secret edge function `MAXADZ_PASSWORD_ENCRYPTION_KEY`, dekripsi hanya di
  server; `password_fingerprint` HMAC untuk cek kesamaan di jalur import);
  kolom plaintext dihapus. Sejak 2026-12-28 token sesi juga terenkripsi AES-256-GCM di `access_token_encrypted`/`refresh_token_encrypted` dengan kunci terpisah `MAXADZ_TOKEN_ENCRYPTION_KEY`; kolom token plaintext dihapus. Cek banned/suspended
  kini terpasang (lihat pembaruan di atas).
  - Jalur proxy: sejak 2026-12-25 fail-closed. Hanya aksi pengguna
    bersama yang dikenal (submit/status/records/estimate/options/points/
    list/upload/video_info/video_frames/template_*) yang diteruskan ke
    function `maxadz`; `action` tak dikenal ditolak 403 untuk user biasa
    dan 400 untuk staff. Aksi pengelola pool (accounts/create/send_code/
    save_session/set_active/delete/balance) tetap staff aktif saja.
  - `maxadz-tools` aksi `list` mengembalikan riwayat kreasi **semua akun
    pool bersama** (prompt + URL hasil): ini model akun bersama yang
    memang dipilih pemilik (2026-12-25), bukan kebocoran yang ditutup.
    Upload/ffmpeg atas nama akun bersama tanpa kuota atau rate-limit per
    user di lapisan ini.
- TikTok (7): pola rapi — auth manual, validasi input ketat, state/token
  hanya lewat RPC `tiktok_runtime` yang terverifikasi **hanya bisa
  dieksekusi `service_role`** (begitu juga `claim_tiktok_worker_ticket`
  dan `claim_tiktok_reply_usage`), jadi user biasa tidak bisa memanggilnya
  langsung lewat PostgREST. `tiktok-oauth` publik dengan state hash +
  cookie `__Host-` + proof perangkat, state sekali pakai. `tiktok-worker`
  memakai tiket bearer 64 hex sekali klaim. `tiktok-reply-ai` internal
  dengan header `x-flowgen-internal` yang isinya **service-role key itu
  sendiri** (sebaiknya secret khusus terpisah). `tiktok-ai-reply` bisa
  dipakai semua user login, dibatasi kuota RPC. Cek banned/suspended kini terpasang di function TikTok user-facing
  (admin/ai-reply/connect/dispatch); oauth/reply-ai/worker jalur sistem
  dikecualikan dengan alasan di pembaruan di atas.
- `provider_secrets`/`maxadz_accounts`/`chatgpt_accounts`: RLS aktif dan
  tanpa grant client sama sekali (hanya service_role/RPC definer).
