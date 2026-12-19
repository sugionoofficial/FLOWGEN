# Clip Otomatis AI v2 (v0.5.87 — mesin viralitas berbasis transkrip)

Tool **Tools → Clip Otomatis dengan AI** ditulis ulang total mengikuti pendekatan
open-source **OpenClip Studio** (MIT, Copyright (c) 2026 paragbml): analisis tidak
lagi menebak momen dari 12 frame visual, melainkan membaca **transkrip ucapan**
video (Whisper, kata per kata berwaktu) lalu memindainya dengan **mesin skor
viralitas** deterministik — deteksi hook, batas kalimat utuh, skor emosi,
turn-taking, pacing, koherensi topik, dan payoff. Video tanpa ucapan **tidak**
menghasilkan saran klip (tidak ada teks yang dibuat-buat).

## Alur kerja baru

1. **Sumber video** — sama seperti sebelumnya: tempel link TikTok / Facebook /
   YouTube (unduh via WebView) atau pilih dari galeri.
2. **Transkripsi** — audio diekstrak per potongan 30 detik (MP3) dan dikirim ke
   `clip-transcribe` (Cloudflare Whisper large-v3-turbo). Respons kini memuat
   `words` (timing kata per kata; dipakai bila tersedia dari model, atau
   diinterpolasi proporsional di dalam segmen yang sudah tervalidasi).
3. **Discovery klip** — seluruh kata dikirim ke edge function baru
   `clip-discover` (tanpa API key, murni komputasi server):
   - kata dikelompokkan menjadi kalimat (tanda baca terminal, jeda > 850 ms,
     proteksi kata menggantung — dwibahasa ID/EN; transkrip tanpa tanda baca
     tetap aman lewat pemaksaan batas kalimat),
   - kalimat pembuka dipindai pola **hook** (Shocking Confession, Actionable
     Advice, Curiosity Gap, Pattern Interrupt, Contrarian Take, dll — versi
     Indonesia + Inggris),
   - window klip 5–60 detik dinilai multi-signal (emosi, turn-taking/Q&A,
     variasi pacing, koherensi topik, payoff, WPM, durasi ideal 32–42 dtk),
   - dihasilkan: ringkasan faktual, hook 10–30 detik, klip berperingkat
     (judul + caption + hashtag + skor 70–98 + alasan viral + hook type),
     subtitle ucapan asli, dan rencana **jump-cut** (jeda hening > 0,85 dtk).
4. **Hasil & ekspor** — kartu hook + kartu klip seperti sebelumnya (kini dengan
   alasan viral per klip), subtitle SRT/VTT asli, plus dua opsi baru:
   - **Smart jump-cut**: jeda hening pada rentang klip dibuang; klip diekspor
     sebagai komposisi multi-segmen Media3 (satu output MP4 utuh),
   - **Auto-reframe 9:16**: subjek dilacak (deteksi wajah pembicara via API
     platform, atau model ONNX opsional) lalu crop 9:16 bergerak halus
     mengikuti subjek lewat shader kustom (`CropTrackEffect`),
   - **Caption kinetik** 5 gaya baru: Hormozi, MrBeast, Minimal, Neon,
     Typewriter — sorotan kata berjalan berbasis timing kata per kata
     (gaya lama Clean/Bold Kuning/Pop tetap tersedia).

## Backend

- `supabase/functions/clip-discover/index.ts` — mesin discovery (port dari
  `viralityService.js` + `jumpCutService.js` OpenClip Studio, disesuaikan:
  satuan milidetik, bank kata/regex dwibahasa Indonesia+Inggris, tanpa LLM
  eksternal). Semua hasil diklem ke durasi video; hook 10–30 detik (atau
  sepanjang sumber bila video < 10 detik); klip 5–60 detik; dedupe overlap
  ≥ 90%. Keluaran: `summary, words, subtitles, hooks, clips, jump_cut`.
- `supabase/functions/clip-discover/index.test.ts` — 12 test offline:
  akses user, normalisasi kata, kalimat (ID+EN), deteksi hook dwibahasa,
  jump-cut, video pendek, peringkat engagement, tanpa-ucapan, judul, handler.
- `supabase/functions/clip-transcribe/index.ts` — menambah keluaran `words`
  (`normalizeWords` + `interpolateWords`); `normalizeSegments` tidak berubah.
- `supabase/functions/clip-analyze/` **dihapus** (digantikan `clip-discover`;
  analisis frame Vision tidak lagi dipakai).

## Aplikasi

- `ClipEngine.kt` — model data baru (`ClipWord`, `ClipRange`, `ClipJumpCut`,
  `ClipSuggestion.hookType/why`), parser respons `clip-discover`, `clipExportSpans`
  (gabung rentang kept jump-cut), `clipCaptionCues` (blok caption kinetik),
  `computeCropRect` (rect crop 9:16 mengikuti subjek, ternormalisasi).
- `ClipSubtitles.kt` — `ClipCaptionMode` + 5 gaya kinetik; `clipSubtitleEffects`
  mempertahankan perilaku LINE terverifikasi untuk gaya lama (instrumented test
  lama tetap berlaku) dan merender kata aktif untuk gaya kinetik;
  `transcribeClipAudio` kini mengembalikan `ClipTranscript(subtitles, words)`.
- `ClipReframe.kt` — `SubjectDetector` dengan `FaceSubjectDetector` (wajah via
  `android.media.FaceDetector`, nol dependensi baru) dan `OnnxSubjectDetector`
  opsional (`assets/clip/subject_tracker.onnx`, keluaran gaya YOLOv8 1×84×8400 /
  1×8400×84 atau [N,6]; kelas 0 = person) + `CropTrackEffect` (shader crop
  halus berbasis keyframe jalur subjek).
- `ClipExport.kt` — `exportClipSegmentsAccurate`: komposisi Media3
  (`EditedMediaItemSequence`) untuk multi-segmen (jump-cut/reframe) dengan
  verifikasi durasi hasil; ekspor tunggal tanpa reframe tetap memakai
  `trimVideoAccurate` yang terverifikasi.
- `ClipToolScreen.kt` — alur analisis baru (transkrip → discovery), opsi
  jump-cut & auto-reframe, pemilih gaya caption (FlowRow), alasan viral di
  kartu klip.
- `ClipEngineTest.kt` — 10 unit test untuk parser, jump-cut span, cue kinetik,
  crop rect, interpolasi kata, dan spannable kinetik.

## Catatan & batasan

- **Model detector subjek tidak dibundel.** Deteksi wajah platform menjadi
  default (cocok untuk konten talking-head). Slot `assets/clip/subject_tracker.onnx`
  menerima model deteksi person ONNX (mis. NanoDet-Plus berlisensi Apache-2.0
  dari rilis resminya, atau YOLOv8n — perhatikan lisensi AGPL Ultralytics
  sebelum memakai YOLOv8 di aplikasi komersial tertutup).
- Ekspor multi-segmen memakai timeline lokal per item dengan fallback lookup
  timeline komposisi untuk subtitle & crop track (kompatibel dengan kedua
  kemungkinan semantik timestamp media3).
- Mesin skor bersifat deterministik (tanpa LLM) sehingga tidak ada biaya API
  tambahan dan hasil dapat diuji offline; kualitas hook untuk bahasa daerah
  (Jawa/Sunda) mengikuti pola bahasa Indonesia.
- Tidak ada klip yang diekspor, diunggah, atau diproses provider nyata dalam
  pembuatan perubahan ini; seluruh bukti berupa test offline.

## Reproduksi test

```bash
node --experimental-strip-types --test supabase/functions/clip-discover/index.test.ts supabase/functions/clip-transcribe/index.test.ts
# 20 test (12 discovery + 8 transkripsi) — semua lulus.
# Unit test Kotlin: app/src/test/java/com/flowgen/ai/ClipEngineTest.kt (Robolectric).
# Regresi media Android: tools/run-clip-media-regression.sh (ClipMediaRangeInstrumentedTest).
```
