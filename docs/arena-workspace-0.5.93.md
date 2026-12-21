# Arena Workspace 0.5.93 — katalog agent yang bisa diaktifkan

Rilis ini menambahkan **tab Arena** di FLOWGEN: katalog agent AI yang bisa
dinyalakan/dimatikan per pengguna, dengan satu edge function sebagai satu-satunya
jalur ke Arena API. Rancangan lengkapnya ada di
[`docs/arena-workspace.md`](arena-workspace.md).

## Yang dikirim

| Lapisan | Berkas | Isi |
|---|---|---|
| Database | `supabase/migrations/20261221120000_arena_workspace.sql` | 5 tabel (`arena_agents`, `arena_user_agents`, `arena_threads`, `arena_messages`, `arena_usage`), RLS owner-only, 8 agent bawaan, baris provider `arena`, slot `provider_secrets`, flag `arena` |
| Backend | `supabase/functions/arena-agent/index.ts` | Verifikasi sesi, cek flag, saklar agent, staff-only, kuota harian, proxy SSE ke `api.arena.ai/v1/chat/completions`, retry 429 sekali, pencatatan pemakaian |
| Aplikasi | `app/.../arena/ArenaModels.kt`, `arena/ArenaRepository.kt`, `ArenaScreen.kt` | Katalog + saklar, chat streaming, label kuota/izin |
| Navigasi | `MainActivity.kt` | Tab & drawer **Arena** (muncul bila flag `arena` aktif) |
| Pengujian | `supabase/functions/arena-agent/index.test.ts`, `app/src/test/.../arena/ArenaParsingTest.kt` | 13 uji edge function (offline, fetch dimock) + 6 uji parsing |

## Batas keamanan yang dipegang

- **API key Arena tidak pernah masuk APK.** Hanya tersimpan di `provider_secrets`
  (grant hanya `service_role`) dan dibaca edge function. Uji memastikan key tidak
  muncul di respons mana pun.
- **Agent tidak bisa mengeksekusi apa pun.** Tidak ada scope `execute:*`; hasil
  agent adalah draf teks. Tombol Generate tetap di layar aslinya beserta consent
  30 detik / 1x pakai.
- **Konteks pengguna dibungkus penanda data** (`DATA_PENGGUNA … AKHIR_DATA_PENGGUNA`)
  supaya instruksi yang menyelinap di transkrip/media tidak diperlakukan sebagai
  perintah.
- **Riwayat tidak bisa dikarang klien.** `arena_messages` hanya diberi policy
  `select`; penulisan pesan dilakukan service role.
- **Kuota harian** per agent (default 30 pesan, `admin` tanpa batas) menahan biaya
  token karena FLOWGEN kini gratis untuk semua.

## Cara mengaktifkan (staff, sekali saja)

1. Jalankan migration `20261221120000_arena_workspace.sql`.
2. Admin Center → Provider → **Arena API**: isi API key, lalu nyalakan provider
   (`providers.is_active = true`, secret di `provider_secrets`).
3. Flag `arena` di `app_settings → feature_flags` sudah dibuat `true` oleh
   migration. Set `false` untuk menyembunyikan tab tanpa rilis APK.
4. Opsional: atur `arena_agents.daily_message_limit` per agent, atau
   `is_active = false` untuk mematikan satu agent.

Selama provider masih OFF atau key kosong, aplikasi menampilkan pesan
"Arena sedang OFF di Admin Center" — bukan error mentah.

## Pengujian

```bash
node --experimental-strip-types --test supabase/functions/arena-agent/index.test.ts
node tools/test-update-manifest.mjs
```

Uji Kotlin (`ArenaParsingTest`, 6 kasus) dijalankan CI bersama
`assembleDebug`. Tidak ada panggilan jaringan nyata, tidak ada key sungguhan, dan
tidak ada media pengguna yang dikirim keluar dalam pengujian.

## Belum dikerjakan (fase berikutnya)

- Agent `metadata` dan `clip` yang mengirim ringkasan/transkrip nyata ke
  `context` + tombol "Pakai hasil" ke layar Metadata/Clip.
- Halaman **Admin Center → Arena** untuk CRUD agent (saat ini lewat SQL).
- Laporan pemakaian token harian per pengguna.
- Generate gambar/audio lewat Arena (tidak ada endpoint-nya; tetap lewat
  Cloudflare/ONNX lokal).
