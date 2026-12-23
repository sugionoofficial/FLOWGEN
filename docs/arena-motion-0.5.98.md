# 0.5.98 (211) — Bedah Video menerima link TikTok / Facebook / YouTube

Pertanyaan yang memicu rilis ini: *"di Arena tidak support ambil URL dari FB dan TikTok?"*
Jawaban sebelum rilis ini: **benar, belum** — agent `motion` hanya menerima video dari
galeri. Padahal FLOWGEN sudah punya mesin impor link sejak lama
(`MotionUrlSource` + `VideoUrlImportRow` + `MotionUrlDownloadDialog`) yang dipakai di
Tools (Potong Video & Ambil Gambar, Ambil Audio), yaitu:

| Platform | Situs unduh yang dipakai | Status |
|---|---|---|
| TikTok (`tiktok.com`, `vt.`, `m.`) | ssstik.io | sudah ada, kini dipakai Arena |
| Facebook (`facebook.com`, `fb.watch`, `fb.com`, `web.`) | fdownloader.net | sudah ada, kini dipakai Arena |
| YouTube (`watch`, `shorts`, `youtu.be`, `embed`, `live`) | snapany.com | sudah ada, kini dipakai Arena |
| Link `.mp4` langsung | langsung | sudah ada |

## 1. Yang berubah di layar

Di workspace **Bedah Video → Prompt**, saat belum ada video terpilih:

1. Tile besar **PILIH VIDEO · 6 FRAME OTOMATIS** (galeri) — tetap ada.
2. Di bawahnya baris aksen **…ATAU TEMPEL LINK TIKTOK / FB / YOUTUBE** → bila diketuk
   terbuka `VideoUrlImportRow`: kolom link + tombol **UNDUH** dan label deteksi
   ("Terdeteksi: TikTok • ssstik.io").
3. Setelah unduhan selesai, **otomatis** diambil 6 frame → contact sheet, sama seperti
   video dari galeri. Tombol berubah jadi **…TUTUP IMPORT LINK**.

Tidak ada perubahan pada agent lain, dan tidak ada perubahan kontrak backend: video
tetap tidak diunggah, hanya contact sheet 6 frame yang dikirim (sekali pakai).

## 2. Berkas

| Berkas | Perubahan |
|---|---|
| `app/src/main/java/com/flowgen/ai/ArenaScreen.kt` | `showVideoLink` + `loadVideoSheet(uri)` (dipakai galeri **dan** impor link), baris toggle + `VideoUrlImportRow` |
| `app/src/test/java/com/flowgen/ai/MotionUrlSourceTest.kt` | tes baru: link TikTok/Facebook dikenali, link asing `null` |
| `app/build.gradle.kts`, `update/update.json`, `README.md` | versi **0.5.98 (211)** + catatan rilis |

`VideoUrlImportRow` dan `MotionUrlSource` **tidak diubah** — hanya dipakai ulang, jadi
perilaku unduh (dialog, deteksi platform, kanonikalisasi link YouTube, fallback situs
cadangan) identik dengan yang sudah terbukti di Tools.

## 3. Batasan yang perlu diketahui

- Unduhan bergantung pada situs pihak ketiga (ssstik.io / fdownloader.net / snapany.com).
  Bila situs itu berubah, unduhan bisa gagal — pesan galatnya muncul di kartu formulir,
  dan alternatifnya tetap **pilih video dari galeri** (unduh manual lalu pilih).
- Video privat / butuh login tidak bisa diambil.
- Yang dikirim ke model tetap hanya 6 frame (contact sheet), bukan videonya.
- Kuota agent `motion` tetap **20 pesan/hari**, gratis.

## 4. Pengujian

```bash
node --test tools/test-update-manifest.mjs                                            # 4 pass
node --experimental-strip-types --test supabase/functions/arena-agent/index.test.ts     # 16 pass
./gradlew :app:testDebugUnitTest   # MotionUrlSourceTest +1 tes, ArenaParsingTest tetap
./gradlew :app:assembleDebug       # CI
```

## 5. Catatan rilis

- Versi **0.5.98 (211)**. Tidak perlu deploy ulang edge function maupun mengubah database:
  perubahan hanya di aplikasi.
- Alur uji cepat: Arena → Bedah Video → **…ATAU TEMPEL LINK TIKTOK / FB / YOUTUBE** →
  tempel link TikTok → **UNDUH** → tunggu sheet muncul → **BEDAH GERAKAN**.
