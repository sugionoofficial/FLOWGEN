# Laporan Audit Proyek APK FLOWGEN

**Tanggal audit:** 2026-11-30
**Cakupan:** Seluruh sumber aplikasi Android (`app/`), migrasi & fungsi Supabase (`supabase/`), workflow CI (`.github/`), manifest update (`update/`), konfigurasi build, dan README.
**Fokus:** Alur proses *generate di balik layar* untuk Google Flow.

---

## 1. Ringkasan eksekutif

FLOWGEN adalah aplikasi Android asli (Kotlin + Jetpack Compose) yang mengautomasikan Google Flow melalui WebView terisolasi per akun, lalu menyimpan hasilnya ke Supabase Storage dengan riwayat generate dan kedaluwarsa otomatis 24 jam.

**Kondisi umum:** fondasi keamanan dasar sudah cukup baik — tanpa service-role key di klien, bucket privat dengan RLS per-user, RPC admin `SECURITY DEFINER` dengan `search_path` kosong, `allowBackup=false`, blokir cleartext, dan guard verifikasi DOM sebelum menekan Generate. Namun ada **3 temuan berisiko tinggi** yang perlu ditangani sebelum dianggap siap produksi:

| # | Temuan | Severity |
|---|--------|----------|
| H1 | Penegakan langganan hanya di UI — tidak ada verifikasi server-side pada alur generate/storage | 🔴 Tinggi |
| H2 | Otomatisasi penuh UI Google Flow + auto-klik dialog persetujuan + multi-akun → risiko ToS/pemblokiran akun | 🔴 Tinggi |
| H3 | Migrasi DB tidak lengkap di repo (RLS insert/select `generation_history`, tabel inti tidak ter-versioning) → tidak dapat diaudit/direproduksi penuh | 🔴 Tinggi |
| M1 | Deep link pemulihan password memakai custom scheme `flowgen://auth` tanpa App Links | 🟠 Sedang |
| M2 | Manifest update tanpa verifikasi tanda tangan; `releaseUrl` bisa menunjuk repo GitHub mana pun | 🟠 Sedang |
| M3 | Access token Supabase dibawa via Intent extras lintas proses | 🟠 Sedang |
| M4 | Fungsi cleanup hanya diamankan oleh publishable key (publik di APK) | 🟠 Sedang |
| M5 | WebView mengizinkan navigasi ke domain mana pun + third-party cookies aktif | 🟠 Sedang |
| M6 | Bucket storage tanpa `file_size_limit` dan tanpa rate limit insert riwayat/upload | 🟠 Sedang |

Detail dan rekomendasi di bagian 4–6.

---

## 2. Peta arsitektur

```
┌──────────────────────────── Aplikasi Android (com.flowgen.ai) ────────────────────────────┐
│                                                                                          │
│  MainActivity (Compose)                                                                  │
│   ├─ Auth (Supabase email/password, deep link flowgen://auth)                            │
│   ├─ Profile / role (profiles, user_roles) + status langganan                            │
│   ├─ Remote feature flags (app_settings.feature_flags)                                   │
│   ├─ Update check (update/update.json via raw.githubusercontent.com)                     │
│   └─ Tab Generate ──► GoogleFlowGenerateScreen                                           │
│                          │  membangun task JSON (prompt, model, rasio, output, ref)      │
│                          ▼                                                               │
│              Intent(EXTRA_TASK_JSON, EXTRA_APP_USER_ID, EXTRA_APP_ACCESS_TOKEN)          │
│                          │                                                               │
│   ┌──────────────────────┴──────────── 8 slot proses terpisah ─────────────────────┐     │
│   │ GoogleFlowBrowserSlot0..7Activity  (android:process=":flow_account_N")         │     │
│   │  ├─ WebView data dir suffix "flow_account_N" (isolasi cookie per akun, API 28+)│     │
│   │  ├─ Overlay panel FLOWGEN ("GENERATE OTOMATIS — bekerja di balik layar")      │     │
│   │  └─ Pipeline otomatisasi DOM (lihat bagian 3)                                  │     │
│   └────────────────────────────────────────────────────────────────────────────────┘     │
└──────────────────────────────────────────┬───────────────────────────────────────────────┘
                                           │ HTTPS (user JWT + publishable key)
                                           ▼
┌────────────────────────────── Supabase ──────────────────────────────────────────────────┐
│  Auth (email/password)                                                                  │
│  REST: generation_history (insert/update own), profiles, user_roles, subscriptions      │
│  RPC:  admin_list_subscription_accounts(), admin_manage_subscription()  [staff only]    │
│  Storage: bucket "generation-results" (private, MIME whitelist, folder = auth.uid())     │
│  Edge fn: cleanup-generation-results  ◄── pg_cron tiap 1 menit (pg_net)                 │
│  Vault: flowgen_project_url, flowgen_publishable_key                                    │
└──────────────────────────────────────────────────────────────────────────────────────────┘

Google Flow (flow.google.com)  ◄── WebView otomatis: buat project → isi prompt →
                                    unggah referensi → set parameter → klik Generate →
                                    pantau selesai → unduh 1K → unggah ke Supabase
```

**Prinsip keamanan yang sudah benar:**
- Klien hanya memegang URL + publishable key; tidak ada service-role key di APK, README, maupun kode aplikasi (service key hanya di environment fungsi server).
- Sesi Google dipisah per slot: satu proses Android + satu suffix direktori WebView per akun (`WebView.setDataDirectorySuffix`), dibatasi Android 9+ dengan pesan jelas untuk versi lama.
- Bridge JS `FlowGenBridge` dijaga token UUID acak per sesi — halaman web tidak bisa memakai bridge tanpa token.
- `shouldOverrideUrlLoading` memblokir skema non-http(s) (intent:, file:, dsb.), `mixedContentMode = NEVER_ALLOW`, `usesCleartextTraffic="false"`, `allowBackup="false"`.
- Sebelum menekan Generate, skrip memvalidasi ulang prompt, referensi terpasang, mode Toggle (Agent OFF), dan seluruh parameter — mencegah generate dengan konfigurasi salah.
- Otomatisasi hanya berjalan jika `location.hostname === 'flow.google.com'`.
- Admin subscription: RPC `SECURITY DEFINER`, `set search_path = ''`, `revoke ... from public, anon`, validasi input ketat.
- Fungsi cleanup memvalidasi path `storage_paths` (harus diawali `user_id/` dan bebas `..`) sebelum menghapus.
- Update manifest membatasi `releaseUrl` ke `https://github.com/`.

---

## 3. Audit proses generate "di balik layar" (pipeline inti)

Seluruh pipeline berada di `GoogleFlowBrowserActivity.kt` (±2.575 baris). Urutan langkah:

| Tahap | Fungsi | Guard / mekanisme | Catatan audit |
|-------|--------|-------------------|---------------|
| 1. Menerima tugas | `onCreate` | Task JSON di-parse; state (riwayat, submitted, final, path) dipersist ke SharedPreferences per `taskId` | Token user & task JSON dikirim via Intent extras → lihat M3 |
| 2. Cek kesiapan halaman | `waitForFlowReady` | Polling maks 40× (30 dtk), cek landmark DOM nyata (textbox prompt, tombol onboarding), tolak jika bukan flow.google.com | ✅ baik; terikat bahasa UI (lihat M7) |
| 3. Catat riwayat | `createGenerationHistory` | Insert `generation_history` (status `processing`) dengan user JWT **sebelum** automation; jika gagal → generate dihentikan | ✅ baik (tidak ada generate tanpa jejak). Tapi tidak cek langganan → H1 |
| 4. Buat project / onboarding | `runPromptAutomation` | Klik "Project baru"; auto-scroll & klik "Lanjutkan" pada wizard legal akun baru | ⚠️ auto-klik persetujuan onboarding → H2 |
| 5. Isi prompt | `runPromptAutomation` | `execCommand insertText` + fallback `textContent` + event input; verifikasi teks sama persis | ✅ input di-quote via `JSONObject.quote` (aman dari injeksi skrip) |
| 6. Unggah referensi | `uploadFlowReferences` | Native tap Android ke tombol + (menghindari penolakan event sintetis Angular), auto-feed URI ke file chooser, auto-klik "Setujui" pada dialog hak gambar, verifikasi nama file/media di composer | ⚠️ auto-persetujuan dialog hak penggunaan gambar → H2; ada jalur manual "SAYA SUDAH MENYETUJUI" |
| 7. Set parameter | `configureFlowSettings` | Pilih jenis/model/rasio/output inline atau drawer; verifikasi ringkasan kontrol; gagal → **tidak** menekan Generate | ✅ fail-safe |
| 8. Klik Generate | `clickFlowGenerate` | Validasi ulang prompt + referensi + settings + Agent OFF + tombol enable; penanda `__flowgenAutoGenerateClicked` mencegah klik ganda | ✅ baik |
| 9. Pantau selesai | `monitorGenerationCompletion` | Polling 2 dtk, maks 900 poll (30 mnt), hanya klik jalur resmi: buka hasil → menu 3 titik → Download media → 1K | ✅ terbatas pada jalur resmi; timeout → status `failed` di riwayat |
| 10. Unduh hasil | `handleFlowDownload` / `streamBlobResultFromWebView` | Dedup URL, cookie ikut dikirim untuk unduhan, blob dialirkan chunk base64 ke bridge, timeout 10 mnt | Bridge token-guarded ✅ |
| 11. Simpan hasil | `uploadResultToSupabase` | POST ke bucket `generation-results` dengan path `user_id/taskId/NN_nama`, MIME whitelist klien+bucket, `x-upsert` | ⚠️ tanpa ukuran file & rate limit → M6 |
| 12. Finalisasi | `finishGenerationSuccess` / `patchGenerationHistory` | Retry 3×; `status=success`, `result_urls` (signed URL 24 jam), `metadata.storage_paths` | ✅ |
| 13. Deteksi gagal | `monitorGenerationFailure` + `handleDetectedGenerationFailure` | Baseline+multiset signature tombol "Coba lagi"; retry maks 3 batch; gagal → `status=failed` | State ganda (SharedPreferences + localStorage Google) → rumit, lihat M8 |
| 14. Pembersihan | cron `* * * * *` → `cleanup-generation-results` | Hapus objek yang `metadata.expires_at < now`, set `status=expired`, kosongkan `result_urls`/`storage_paths` | ✅ path tervalidasi; auth lemah → M4; status `queued` tak pernah dibersihkan → M9 |

**Penilaian pipeline:** secara teknis matang dan berhati-hati (fail-safe sebelum klik Generate, verifikasi berlapis, isolasi sesi, jejak riwayat wajib). Kelemahannya bukan pada mekanisme klik-nya, melainkan pada **(a)** tidak adanya gerbang langganan server-side, **(b)** sifat otomatisasi terhadap produk pihak ketiga, dan **(c)** kerapuhan selector yang terikat bahasa UI.

---

## 4. Temuan keamanan terperinci

### 🔴 H1 — Penegakan langganan hanya di UI (tanpa verifikasi server-side)

**Bukti:**
- `MainActivity.openTab()` hanya memblokir tab Generate saat langganan tidak aktif — ini UI.
- `GoogleFlowGenerateScreen` hanya mengecek feature flag `google_flow` — bukan langganan.
- `createGenerationHistory()` dan `uploadResultToSupabase()` memakai user JWT tanpa memeriksa `subscriptions` sama sekali.
- RLS storage (migrasi `20261130123823`) hanya memeriksa kepemilikan folder `auth.uid()`, tidak ada cek langganan.
- Policy `history_update_own` hanya memeriksa `user_id = auth.uid()`.

**Dampak:** Pengguna dengan langganan kedaluwarsa (atau memakai klien yang dimodifikasi) tetap dapat menyisipkan riwayat, mengunggah, dan mengunduh hasil. README sendiri mewajibkan: *"server-side authorization must independently verify expiry before any protected generation"* — persyaratan ini **belum diimplementasikan**.

**Rekomendasi:**
1. Buat fungsi `private.has_active_subscription()` (SECURITY DEFINER, cek `status='active' AND expires_at > now()`).
2. Sisipkan ke RLS `generation_history` (INSERT/SELECT) dan storage policy bucket `generation-results` (`with check` / `using`).
3. Lebih kuat lagi: jadikan generate sebagai endpoint server (Edge Function) yang memverifikasi langganan **sebelum** menerima tugas, bukan insert langsung dari klien.

---

### 🔴 H2 — Otomatisasi Google Flow: risiko ToS, pemblokiran akun, dan auto-persetujuan

**Bukti:**
- 8 slot akun Google paralel (`:flow_account_0..7`), tiap slot WebView sendiri, automation penuh: buat project, isi prompt, unggah file, set parameter, klik Generate, unduh hasil.
- Skrip **menggulir teks legal onboarding lalu mengklik "Lanjutkan" otomatis** (`ONBOARDING_SCROLL` → `ONBOARDING_NEXT`).
- Skrip **mengklik "Setujui" otomatis** pada dialog *"hak untuk menggunakan gambar ini"* (`UPLOAD_CONSENT_CLICKED`) — menyetujui persetujuan hak penggunaan gambar atas nama pengguna.
- Jejak automasi terekam di origin Google: global `window.__flowgen*` dan `localStorage` key `flowgen:*` pada `flow.google.com` — dapat dideteksi.
- Selector memakai label bahasa Indonesia/Inggris yang keras ("Apa yang ingin Anda buat?", "Mulai pembuatan", "Tambahkan bahan ke kotak perintah") → rapuh terhadap perubahan UI maupun locale akun.

**Dampak:** Pelanggaran ketentuan layanan Google yang cukup jelas (automasi consumer product, multi-akun, penerimaan persetujuan otomatis). Konsekuensi realistis: pemblokiran/limitasi akun Google pengguna, bukan hanya bug. Aspek hukum: persetujuan hak gambar dan onboarding legal yang diklik otomatis dipertanyakan keabsahannya.

**Rekomendasi:**
1. Paling aman: gunakan jalur resmi (API Google yang didukung) atau minimal batasi automation pada interaksi yang tidak menyentuh persetujuan/legalisasi.
2. Untuk dialog persetujuan & onboarding: **hentikan otomatisasi dan minta pengguna menekan tombolnya sendiri** (jangan auto-klik "Setujui"/"Lanjutkan").
3. Hapus jejak `window.__flowgen*` / `localStorage flowgen:*` setelah tugas selesai bila tetap mempertahankan automation.
4. Sadari batas: README sudah menyatakan Google dapat memblokir login WebView — jangan coba dlewati.

---

### 🔴 H3 — Migrasi database tidak lengkap / tidak dapat direproduksi

**Bukti:** Repo hanya berisi migrasi pendukung. Yang **tidak ada** di repo:
- `CREATE TABLE generation_history` beserta policy **INSERT** dan **SELECT**-nya (yang menentukan apakah user bisa melihat/menulis riwayat orang lain) — kritis untuk H1.
- Tabel `profiles`, `user_roles`, `subscriptions`, `subscription_plans`, `app_settings`, dan policy RLS-nya.
- Fungsi `private.has_staff_role()` (direferensikan 2× dalam RPC admin).
- Index, trigger `updated_at`, dan constraint awal.

**Dampak:** Audit keamanan tidak dapat memverifikasi gerbang terpenting (insert/select riwayat, read flag); lingkungan baru tidak bisa dibangun dari repo; perubahan schema rentan drift antara dashboard dan versi kontrol.

**Rekomendasi:** Versioning-kan seluruh schema sebagai migrasi (ekspor dari proyek aktif → baseline migration), termasuk semua policy RLS, lalu jalankan `supabase db lint`/pemeriksaan policy di CI.

---

### 🟠 M1 — Deep link pemulihan memakai custom scheme

`MainActivity` diekspor dengan `scheme="flowgen" host="auth"`. Custom scheme tidak dimiliki satu aplikasi — aplikasi lain dapat mendaftarkan skema sama dan **mengintercept tautan reset password** (token pemulihan jatuh ke aplikasi penipu → pengambilalihan akun). Fragment `access_token` juga bisa dipalsukan aplikasi lain ke aplikasi ini.

**Rekomendasi:** Gunakan Android App Links (HTTPS + `assetlinks.json`) untuk alur recovery, atau setidaknya verifikasi origin token di sisi server dan pastikan token sekali-pakai. Registrasi `flowgen` hanya sebagai fallback dengan peringatan.

### 🟠 M2 — Manifest update tanpa verifikasi tanda tangan

`UpdateChecker` mempercaya `update.json` mentah dari `raw.githubusercontent.com` tanpa signature. `releaseUrl` dibatasi prefix `https://github.com/` tetapi **boleh menunjuk repo mana pun** (bukan hanya `sugionoofficial/FLOWGEN`) — penyerang yang bisa mengubah manifest (kompromi repo/akun) dapat mengarahkan pengguna ke rilis APK berbahaya dengan dialog "Lihat pembaruan". `forceUpdate=true` juga dapat memaksa pengguna bertindak.

**Rekomendasi:** Batasi `releaseUrl` ke `https://github.com/sugionoofficial/FLOWGEN/releases/`; tambahkan checksum APK di manifest + verifikasi sebelum instal; pertimbangkan signing manifest (mis. kunci publik di-build ke APK).

### 🟠 M3 — Access token via Intent extras

`EXTRA_APP_ACCESS_TOKEN` (JWT berlaku ±1 jam, kuasa penuh atas data user) dikirim lintas proses lewat Intent. Intent dapat terekspos pada situasi tertentu (recents snapshot, dump proses pada perangkat tidak aman, log intent pada build tertentu).

**Rekomendasi:** Kirim lewat mekanisme in-memory lintas proses (mis. `ContentProvider` one-time read, atau bangun token sesaat dari SDK yang diinisialisasi di proses slot), atau setidaknya `Intent.FLAG_ACTIVITY_NO_HISTORY` + hapus extras segera setelah dibaca.

### 🟠 M4 — Cleanup function hanya dicek publishable key

`cleanup-generation-results` menerima siapa pun yang mengirim `apikey = publishable key` — key yang memang publik (ada di APK & repo). Dampaknya terbatas (hanya memproses baris yang `expires_at` sudah lewat), tetapi tetap membuka: pemanggilan berulang (pemborosan kuota fungsi) dan pemaksaan status baris kedaluwarsa lebih awal.

**Rekomendasi:** Tambahkan header rahasia khusus (mis. secret `CLEANUP_SECRET` di vault, dibaca hanya oleh cron) atau batasi pemanggilan ke `pg_cron` via internal endpoint. Minimal: jangan andalkan satu-satunya publishable key.

### 🟠 M5 — Navigasi WebView terlalu terbuka

`shouldOverrideUrlLoading` mengizinkan **semua** http/https (hanya memblokir skema non-web), `setAcceptThirdPartyCookies(true)`, dan `setDownloadListener` aktif global. Jika terjadi redirect/redirection tak terduga di luar `flow.google.com`, WebView dengan cookie Google tetap hidup di halaman lain; halaman lain juga bisa memicu listener unduhan (hasil unduhan asing ikut terunggah ke storage user).

**Rekomendasi:** Whitelist host: `flow.google.com`, `accounts.google.com`, `*.google.com` (dan domain login/CDN yang sah); tolak sisanya. Nonaktifkan third-party cookies bila tidak mutlak diperlukan.

### 🟠 M6 — Tanpa batas ukuran file & rate limit

Bucket `generation-results` tidak menyetel `file_size_limit` (migrasi hanya `public=false` + MIME). Insert `generation_history` dan upload storage tidak dibatasi per user.

**Rekomendasi:** Set `file_size_limit` bucket (mis. 50 MB image / 200 MB video), batasi jumlah upload & row riwayat per menit (via RLS/trigger/Edge Function), dan pantau kuota storage.

### M7 (Rendah–Sedang) — Selector rapuh & terikat locale
Automation bergantung pada teks UI spesifik bahasa Indonesia/Inggris. Jika akun Flow berbahasa lain atau Google mengubah UI, pipeline berhenti (kondisi gagal sudah ditangani dengan aman — tidak mengklik membabi buta — tetapi fungsi tetap terganggu). **Rekomendasi:** Deteksi locale, dan pegang selector via `data-testid`/ARIA stabil bila tersedia.

### M8 (Rendah) — State retensi ganda & kompleksitas
Status tugas tersebar di SharedPreferences Android (`flowgen_generation_tasks`, `flowgen_retry_log`) **dan** `localStorage` origin Google (`flowgen:*`) — rawan race saat renderer mati/recreate (`onRenderProcessGone` memulihkan WebView tetapi tidak semua state JS). **Rekomendasi:** Jadikan SharedPreferences sebagai satu-satunya sumber kebenaran; simpan state automation hanya untuk resume sesi.

### M9 (Rendah) — Pembersihan cron
- Cron `* * * * *` (1.440/hari) memanggil fungsi meski tidak ada yang kedaluwarsa — boros kuota fungsi (masih di bawah kuota tipikal, tetapi bisa dijadwal per 15 menit).
- Status `queued` tidak termasuk filter cleanup → baris macet `queue` tak pernah dibersihkan.
- Jika secrets fungsi hilang, cron gagal diam-diam tiap menit (log perlu pemantauan).

### M10 (Rendah) — Lain-lain
- **Publishable key hard-coded** di `.github/workflows/android-build.yml` dan migrasi vault: dapat diterima (memang publik), tetapi pastikan benar-benar `sb_publishable_*`, bukan anon/service key; siapkan rotasi.
- **`GenerationHistoryScreen`** menerima `http://` pada `result_urls` → batasi `https://` saja sebelum `openUri`.
- **Email akun Google** disimpan plaintext di SharedPreferences (`flowgen_machine_accounts`) — sudah dibantu `allowBackup=false`; pertimbangkan EnryptedSharedPreferences.
- **Tidak ada `FLAG_SECURE`** pada activity browser (screenshot sesi Google bisa diambil pihak lain di perangkat).
- **GitHub Actions tidak di-pin ke SHA** (`actions/checkout@v4` dsb.) — pin ke commit hash untuk supply-chain.
- **Tidak ada Gradle wrapper** (diakui README) dan **nol unit/instrumentation test** — tidak ada jaring pengaman regresi.
- **`config/remote-config.json`** tampak mati (RemoteConfig membaca dari Supabase) — hapus atau dokumentasikan agar tidak menyesatkan.
- **`update.json` `versionCode: 1`** sedangkan aplikasi `versionCode: 2` — inkonsisten dengan narasi README (build #30).
- **`onBackPressed` memblokir keluar** saat generate berjalan tanpa tombol batal → pengguna bisa terjebak sampai timeout 30 menit; sediakan tombol "Batalkan tugas".
- **Bridge token** diekspos ke context halaman saat transfer blob berlangsung (skrip `evaluateJavascript` memuat token literal) — risiko rendah karena hanya aktif sesaat di origin Google; pertimbangkan hashing challenge bila diperketat.

---

## 5. Kepatuhan & privasi (non-teknis tapi material)

1. **Google Terms of Service / kebijakan Flow** — automation multi-akun kemungkinan besar dilarang; siapkan mitigasi (bagian H2) dan komunikasikan risiko pemblokiran akun ke pengguna.
2. **Data pengguna ke pihak ketiga** — prompt dan file referensi (gambar/video) dikirim ke Google Flow; perlu kebijakan privasi yang menyebut ini.
3. **Data disimpan di Supabase** — prompt, metadata, dan hasil selama 24 jam; pastikan lokasi pemrosesan & retensi dinyatakan.
4. **Persetujuan otomatis** — auto-klik "Setujui" pada dialog hak gambar perlu diganti consent eksplisit pengguna (H2).
5. **Peran admin** — pengelolaan langganan oleh staff sudah dijaga di database (baik); pastikan akun Owner/terproteksi (MFA di Supabase Auth).

---

## 6. Rekomendasi prioritas

**Segera (sebelum produksi):**
1. **H1** — Gerbang langganan server-side: `has_active_subscription()` → RLS `generation_history` + storage; audit ulang semua policy yang tidak ter-versioning (H3).
2. **H3** — Baseline-migration seluruh schema dari proyek aktif ke repo.
3. **H2** — Hentikan auto-klik persetujuan (onboarding & hak gambar); serahkan ke pengguna; dokumentasikan risiko ToS.
4. **M1** — Pindah recovery ke App Links HTTPS.
5. **M4 + M6** — Secret khusus untuk cleanup; `file_size_limit` + rate limit.

**Menengah:**
6. **M2** — Persempit `releaseUrl` ke repo resmi + checksum APK.
7. **M5** — Whitelist host navigasi WebView.
8. **M3** — Hapus token dari Intent extras.
9. Tambahkan minimal: unit test untuk parser/state machine pipeline, Gradle wrapper, pin Actions ke SHA, `FLAG_SECURE`, tombol batal tugas.

**Rutin:**
10. Jadwal cron cleanup dikurangi; pantau log fungsi; konsistensi `update.json` vs `versionCode`; bersihkan state retry lama.

---

## 7. Metode audit

- Pembacaan seluruh berkas sumber (11 file Kotlin, 7 migrasi SQL, 1 fungsi Edge, workflow, manifest, konfiguri build, README).
- Pencarian pola: secret/service-role, TODO/FIXME, permukaan `@JavascriptInterface`, kebijakan RLS, export activity, blokir cleartext.
- Verifikasi klaim README terhadap kode (mis. kewajiban verifikasi langganan server-side ditemukan belum diimplementasikan → H1).
- **Batasan:** audit kode statis dari repo; tidak termasuk pemeriksaan isi proyek Supabase yang aktif (policy yang sudah terpasang di dashboard di luar repo), pengujian dinamis pada perangkat, dan analisis APK hasil build.
