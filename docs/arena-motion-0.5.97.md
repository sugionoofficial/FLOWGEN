# 0.5.97 (210) — Agent "Bedah Video → Prompt" (gerakan video jadi prompt)

Fitur yang diminta: **membedah video menjadi prompt gerakan**. Sebelum rilis ini FLOWGEN
belum punya jalur itu — yang ada hanya:

| Yang sudah ada | Bedanya |
|---|---|
| Generate **Motion** (`FlowMotion.kt`) | video referensi dipakai sebagai *gerakan* saat generate, bukan dibaca menjadi teks |
| **Clip** (`ClipToolScreen.kt`) | analisis 100% berbasis **transkrip ucapan** ("bukan tebakan frame"), tidak membaca gerakan |
| Agent Arena `story` / `prompt` | hanya menerima **foto** referensi |

0.5.97 menambahkan agent kesembilan di tab Arena: **`motion` — Bedah Video → Prompt**.

## 1. Alur pengguna

1. Tab **Arena** → kartu **Bedah Video → Prompt** (ikon play, aksen ungu).
2. **PILIH VIDEO · 6 FRAME OTOMATIS** → pilih satu video dari galeri.
3. Aplikasi mengambil **6 frame merata** (di titik tengah tiap potongan waktu, jadi
   mewakili fase awal→akhir) lalu menyusunnya jadi **satu contact sheet** grid 3×2,
   tiap sel diberi label `nomor · timestamp`.
4. Isi formulir: **Yang disorot** (wajib, ada preset *Gerakan tubuh / Gerakan kamera /
   Keduanya / Tempo & irama*), **Kedalaman** (Ringkas · Per fase), **Durasi target**
   (4s/6s/8s/10s).
5. **BEDAH GERAKAN** → jawaban muncul sebagai kartu hasil, dengan tombol
   **SALIN HASIL** dan **BUKA GENERATE**.

Keluaran agent selalu berformat enam bagian:

```
1) RINGKASAN        — satu kalimat aksi utama + tempo
2) FASE GERAKAN     — per frame: pose, arah gerak, tempo, perubahan
3) KAMERA           — statis/pan/tilt/dolly/orbit/handheld + ketinggian, jarak, lensa
4) PROMPT           — satu paragraf bahasa Inggris ≤ 70 kata, siap tempel
5) NEGATIVE         — 3 frasa negative prompt
6) MOTION CONTROL   — pakai video referensi Motion atau cukup prompt + durasi cocok
```

## 2. Kenapa satu contact sheet, bukan 6 gambar

Edge function `arena-agent` membatasi **maksimal 3 lampiran gambar** per permintaan, dan
model tetap butuh melihat urutan gerakan. Jadi 6 frame digabung menjadi **satu** gambar
(grid bernomor + timestamp). Untungnya:

- kontrak edge function **tidak berubah** (tidak perlu deploy ulang fungsi);
- ukuran kiriman kecil (±200–400 KB base64, batas 1,6 jt karakter/foto);
- model membaca urutan lewat label `1 · 0.4s`, `2 · 1.2s`, … yang digambar di sudut frame;
- prompt sistem agent `motion` menjelaskan bahwa urutan dibaca **kiri→kanan lalu atas→bawah**.

## 3. Berkas dan perubahan

| Berkas | Perubahan |
|---|---|
| `app/src/main/java/com/flowgen/ai/arena/ArenaVideoFrames.kt` (baru) | `ArenaVideoSheet` + `arenaVideoContactSheet(...)`: ambil frame (`MediaMetadataRetriever`, `getScaledFrameAtTime` di API ≥ 27), susun grid, gambar label, JPEG 80, base64 |
| `app/src/main/java/com/flowgen/ai/arena/ArenaImageLoader.kt` | `scaleDown` → `arenaScaleDown` (internal, dipakai bersama) |
| `app/src/main/java/com/flowgen/ai/arena/ArenaAgentSpecs.kt` | `videoFrames`/`videoLabel` pada `ArenaSpec`, spec `motion`, pesan formulir menyebut contact sheet |
| `app/src/main/java/com/flowgen/ai/ArenaScreen.kt` | pemilih video (`OpenDocument`, `video/*`), pratinjau sheet + tombol GANTI, validasi "pilih video dulu", pembersihan sheet setelah satu permintaan |
| `supabase/migrations/20261222090000_arena_motion_agent.sql` (baru) | seed agent `motion` (sort 15, kuota 20/hari, `staff_only = false`, scope `read:video_frames`) |
| `app/src/test/java/com/flowgen/ai/arena/ArenaParsingTest.kt` | tes baru: spec `motion`, kolom wajib, penanda contact sheet, dan agent lain tidak menyebut contact sheet |

Tidak ada perubahan pada APK-side consent: agent tetap **hanya menulis draf**. Generate
tetap di layar lama dengan consent 30 detik / 1x pakai.

## 4. Data & privasi

- Video **tidak diunggah** dan **tidak disimpan**. Yang keluar dari perangkat hanya
  contact sheet JPEG (6 frame) pada satu permintaan yang sedang berjalan.
- Setelah satu permintaan selesai, sheet di formulir dikosongkan (sekali pakai).
- `arena_agents.system_prompt` bisa diubah staff lewat Admin Center tanpa rilis APK.
- Kuota 20 pesan/hari sebagai pengaman biaya token. Semua fitur tetap gratis.

## 5. Pengujian

```bash
node --test tools/test-update-manifest.mjs                                    # 4 pass
node --experimental-strip-types --test supabase/functions/arena-agent/index.test.ts   # 16 pass
node --experimental-strip-types --test supabase/functions/arena-admin/index.test.ts   # 9 pass
./gradlew :app:assembleDebug      # CI (compile)
./gradlew :app:testDebugUnitTest  # ArenaParsingTest bertambah 1 tes
```

## 6. Catatan rilis

- Versi **0.5.97 (210)**. Agent `motion` sudah aktif di database pada saat rilis
  (baris `arena_agents` kode `motion`, `is_active = true`), jadi APK langsung
  menampilkannya di katalog setelah update.
- Bila ingin mematikan sementara: Admin Center → Provider → Arena → saklar agent
  `motion`, atau `arena_agents.is_active = false`.
