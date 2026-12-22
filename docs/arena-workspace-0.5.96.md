# Arena Workspace 0.5.96 — tampilan premium + formulir per agent + foto referensi

Rilis ini menjawab keluhan utama: versi 0.5.95 secara teknis sudah tersambung ke API
Arena, tetapi tampilannya masih terasa seperti **chat kosong** — kolom pesan, balon
jawaban, tanpa kejelasan fungsi. 0.5.96 mengganti seluruh layar Arena dengan
**workspace per agent**: setiap agent punya tujuan yang tertulis, formulirnya sendiri,
preset sekali ketuk, unggahan **foto referensi**, dan hasil yang bisa disalin atau
dibuka langsung di alat FLOWGEN terkait.

## 1. Apa yang berubah di layar

### Katalog agent (tab Arena)

- **Hero** gelap dengan gradien aksen: judul `ARENA WORKSPACE`, satu baris penjelasan,
  dan chip `8 agent` / `N aktif` / `tanpa langganan`.
- **Kartu agent** premium: ikon bulat beraksen, nama + tagline fungsi (mis. *"Character
  sheet + shot list dari foto"*), chip kuota harian dan daftar izin, pil **ON/OFF** yang
  bisa diketuk langsung di kartu, dan label `BUKA ›`.
- Kartu memakai gradien + border beraksen per agent, jadi tiap agent punya identitas
  visual sendiri (bukan daftar teks polos).
- Kegagalan muat katalog ditampilkan sebagai pesan + tombol `COBA LAGI`.

### Workspace agent (setelah kartu dibuka)

Bukan kolom chat. Isinya berurutan:

1. **Header** — tombol kembali, nama agent, tagline, dan pil ON/OFF.
2. **Kartu peran** — tagline besar berwarna aksen + penjelasan apa yang dihasilkan agent
   + chip kuota dan izin.
3. **Formulir** (`FORMULIR`) — kolom khusus agent, bukan satu kotak pesan bebas:
   - `prompt`: ide video (multi-baris), gaya visual, rasio, durasi.
   - `story`: cerita/premis, gaya visual, jumlah shot.
   - `metadata`: konteks media/History, fokus metadata.
   - `clip`: transkrip/naskah, target durasi, platform.
   - `ideas`: niche, platform, jumlah hari.
   - `assets`: daftar file/aset, tujuan penamaan.
   - `support`: topik (preset), pertanyaan.
   - `admin` (staff): permintaan ringkasan admin.
   Tiap kolom punya **chip preset** sekali ketuk (mis. `Cinematic`, `Anime`, `9:16`,
   `6`, `8`, `12`) supaya pengguna tidak perlu menghafal format.
4. **Lampiran History** (agent `metadata`/`assets`) — tombol `LAMPIRKAN HISTORY` membaca
   5 aktivitas terakhir milik pengguna sendiri (tipe, model, tanggal, potongan prompt;
   tanpa URL media dan tanpa data pengguna lain).
5. **Foto referensi** — untuk `story`/character sheet sampai **3 foto**, untuk `prompt`
   sampai **2 foto** gaya. Strip thumbnail bisa dihapus satu per satu, dan ada kotak `+`
   untuk memilih foto dari galeri (`OpenMultipleDocuments`, `image/*`).
6. **Tombol aksi utama** — mis. `SUSUN PROMPT`, `SUSUN STORYBOARD`, `RINGKAS`, gradien
   penuh selebar layar; berubah jadi `MEMPROSES…` (dengan spinner) saat streaming, dan
   `AGENT OFF` bila agent dimatikan.
7. **Kartu hasil** — jawaban agent ditampilkan sebagai kartu ber-border aksen dengan
   tombol `SALIN HASIL` (clipboard) dan tombol alat tujuan, mis. `BUKA GENERATE`
   (`prompt`/`story`) atau `BUKA METADATA`/`BUKA CLIP`. Permintaan pengguna tetap
   ditampilkan sebagai satu baris ringkas `› …` supaya konteks percakapan tidak hilang.

Semua agent hanya **menulis draf**. Tidak ada agent yang menekan Generate, mengubah akun,
atau mengunggah media; eksekusi tetap di layar lama dengan consent 30 detik / 1x pakai.

## 2. Foto referensi: cara kerjanya

| Lapisan | Perilaku |
|---|---|
| Pemilih | `ActivityResultContracts.OpenMultipleDocuments`, filter `image/*`, maksimum sesuai agent (2–3 foto) |
| `ArenaImageLoader.kt` (baru) | `BitmapFactory` dengan `inSampleSize` → skala ke sisi terpanjang 1024 px → JPEG kualitas 80 → base64 tanpa baris baru; ditolak bila > 1,5 MB |
| Thumbnail | versi ±160 px hanya untuk pratinjau di formulir (tidak dikirim) |
| `ArenaImage` (`ArenaModels.kt`) | `mime` + `base64`, hidup di memori perangkat; **tidak** disimpan ke disk, **tidak** ditulis server |
| `ArenaRepository.chat(...)` | meneruskan `images` ke edge function bersama pesan |
| `arena-agent/index.ts` | `sanitizeImages` (JPEG/PNG/WebP, ≤3 foto, ≤1.600.000 karakter base64 per foto) → `image_url` data-URI untuk model multimodal |
| Batas permintaan | body maksimum 6 MB; `images` tidak valid → HTTP 400 dengan pesan jelas |

Foto dikirim **sekali pakai**: setelah satu permintaan selesai, daftar foto di formulir
dikosongkan, jadi foto tidak menumpuk di permintaan berikutnya.

## 3. Berkas yang berubah

| Berkas | Perubahan |
|---|---|
| `app/src/main/java/com/flowgen/ai/ArenaScreen.kt` | ditulis ulang: hero, kartu agent, workspace per agent, formulir + preset, strip foto, kartu hasil, aksi salin/buka alat |
| `app/src/main/java/com/flowgen/ai/arena/ArenaAgentSpecs.kt` (baru) | `ArenaFieldSpec`, `ArenaSpec`, `arenaSpec(code)` untuk 8 agent, `composeAgentMessage`, `arenaFormReady` |
| `app/src/main/java/com/flowgen/ai/arena/ArenaImageLoader.kt` (baru) | muat foto → `ArenaImage` (downsample + JPEG) dan thumbnail pratinjau |
| `app/src/main/java/com/flowgen/ai/arena/ArenaModels.kt` | `ArenaImage`, `buildChatPayload(..., images)` |
| `app/src/main/java/com/flowgen/ai/arena/ArenaRepository.kt` | `chat(..., images, onDelta)` |
| `supabase/functions/arena-agent/index.ts` | multimodal: `sanitizeImages`, `imageParts`, `buildMessages({images})`, batas 6 MB |
| `supabase/functions/arena-agent/index.test.ts` | +3 tes gambar (valid, mime salah, terlalu besar) → **16 tes** |

Agent lain (`ideas`, `support`, `assets`, `admin`) memakai formulir teks/preset; tidak ada
perubahan skema database pada rilis ini.

## 4. Pengujian

```bash
node --experimental-strip-types --test supabase/functions/arena-agent/index.test.ts
# → 16 pass

node --experimental-strip-types --test supabase/functions/arena-admin/index.test.ts
# → 9 pass

node --test tools/test-update-manifest.mjs
# → pass

./gradlew :app:assembleDebug        # di CI
./gradlew :app:testDebugUnitTest    # ArenaParsingTest (10 tes)
```

CI `android-build.yml` menjalankan kompilasi APK debug + unit test, dan job Clip di
emulator. Hasil di HP: katalog tampil dengan kartu beraksen, formulir `story` menerima 3
foto, permintaan terkirim sebagai teks + `image_url` data-URI, dan jawaban muncul sebagai
kartu hasil dengan tombol salin / buka alat.

## 5. Deploy

```bash
supabase db push                       # sudah termasuk di rilis 0.5.95
supabase functions deploy arena-agent arena-admin
```

`arena-agent` **wajib** dideploy ulang pada rilis ini; versi lama menolak `images`
(kontrak lama tidak multimodal, sehingga foto akan diabaikan).
