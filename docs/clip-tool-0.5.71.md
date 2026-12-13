# Clip Otomatis AI (v0.5.71 — rentang hook & ekspor akurat)

Tool baru di tab **Tools → Clip Otomatis AI**: ambil video dari link
TikTok / Facebook / YouTube (atau pilih dari galeri), lalu model AI
menonton frame-frame video untuk mencari hook terbaik, menyarankan
klip pendek siap posting (rentang waktu + judul + caption + hashtag +
skor), dan membuat subtitle/caption visual berstempel waktu yang bisa
langsung disalin atau disimpan sebagai berkas SRT/VTT. Analisis ini
mengirim frame, bukan audio, jadi subtitle bukan transkrip ucapan.

## Alur kerja

1. **Sumber video** — tempel link TikTok / Facebook / YouTube lalu
   ketuk UNDUH (otomasi WebView layanan unduh yang sama dengan
   Potong Video & Ambil Audio), atau pilih video dari galeri.
2. **Pratinjau & opsi** — putar video, atur platform tujuan
   (TikTok / Reels / Shorts / Umum), bahasa subtitle, dan jumlah klip.
3. **Analisis AI** — aplikasi mengambil hingga 12 frame merata dari
   video (diperkecil maks. 512 px, JPEG base64) dan mengirimnya ke
   edge function `clip-analyze`. Model Vision Cloudflare yang ON di
   Admin Center → Provider membaca frame dan mengembalikan JSON:
   ringkasan, hook (rentang waktu + alasan), saran klip, dan subtitle.
4. **Hasil** — kartu hook dengan thumbnail, kartu klip dengan skor
   AI + caption + hashtag (tombol SALIN CAPTION), dan panel subtitle
   SRT/VTT (tombol SALIN SUBTITLE / SIMPAN ke Downloads/FLOWGEN pada
   Android 10+). Setiap saran menampilkan timestamp sumbernya. Tombol
   **POTONG & SIMPAN SEMUA** mengekspor semua saran sebagai video
   terpisah; tiap kartu juga dapat dipotong sendiri. Ekspor Clip memakai
   Media3 Transformer agar potongan non-keyframe dimulai/berakhir pada
   timestamp yang dipilih AI, lalu menyimpan MP4 ke galeri `Movies/FLOWGEN`.

## Perbaikan v0.5.71

- Hook AI wajib berdurasi **10–30 detik**. Rentang yang lebih pendek
  ditolak, rentang yang lebih panjang dipangkas ke 30 detik, dan prompt
  meminta model mengembalikan hook dalam batas yang sama.
- Prompt AI tidak lagi berisi contoh rentang `0–30 detik` yang bisa
  ditiru sebagai default. Timestamp frame dikirim berpasangan dengan
  gambarnya, termasuk pada fallback satu frame.
- Model diminta mencari momen di seluruh timeline dan menghindari
  saran klip duplikat; server tetap membatasi saran klip hingga 60 detik.
- Ekspor Clip menggunakan Media3 Transformer dengan timestamp mulai dan
  akhir dari AI. Ini menghindari perilaku MediaExtractor yang dapat
  mundur ke keyframe sebelumnya pada rentang non-keyframe. Durasi hasil
  diverifikasi sebelum file disimpan.
- **POTONG & SIMPAN SEMUA** mengekspor saran klip secara berurutan.

## Backend

- `supabase/functions/clip-analyze/index.ts` — pola sama seperti
  `metadata-scan`: `requireUser` untuk semua akun login (Tools gratis,
  tanpa gate langganan), model vision dimuat dari tabel `models`
  (capability `vision`, urutan prioritas sama), rantai model dengan
  fallback 1-frame dan deteksi kuota, lalu normalisasi hasil:
  semua stempel waktu dijepit ke durasi video, rentang tidak valid
  dibuang, klip diurutkan berdasarkan skor, subtitle yang tumpang
  tindih dibuang.
- `supabase/functions/clip-analyze/access.test.ts` — 10 test offline,
  termasuk validasi hook 10–30 detik, normalisasi rentang klip, prompt,
  pasangan frame/timestamp, akses user, parser JSON, dan `clampMs`.
  Dijalankan dengan `node --experimental-strip-types --test`.
- `ClipMediaRangeInstrumentedTest` membuat video sumber bertanda waktu,
  memotong rentang nonzero yang tidak dimulai pada keyframe, lalu memeriksa
  durasi serta frame awal/akhir terhadap penanda timeline pada emulator Android.

## Dukungan YouTube

`MotionUrlSource.Service` kini mencakup `YOUTUBE`
(`youtube.com` / `youtu.be` → layanan ssyoutube.com). Otomasi
halaman layanan bersifat generik (isi kotak link → tekan tombol
unduh → ambil link kualitas), jadi YouTube memakai jalur yang sama
dengan TikTok/Facebook, termasuk mode browser terlihat untuk
staff. Placeholder kolom link di semua tool ikut diperbarui.

## Batasan yang diketahui

- Analisis AI bergantung pada model Vision Cloudflare yang ON di
  Admin Center → Provider. Jika semua model gagal/kuota habis,
  aplikasi menampilkan alasan dari server dan tidak memotong apa pun.
- Frame yang dikirim dibatasi 12 frame dan 750 KB per frame; video
  sangat panjang (> 10 menit) tetap dianalisis dari frame merata,
  jadi ketepatan stempel waktu hook bersifat perkiraan.
- Ekspor di Clip sengaja encode ulang H.264/AAC untuk menjaga batas waktu
  non-keyframe. Jika codec perangkat gagal, aplikasi menampilkan kegagalan
  dan tidak menyimpan hasil yang rentangnya tidak lolos verifikasi durasi.
  Tool Potong Video umum di tab yang sama masih menggunakan potong lossless
  berbasis keyframe.
- Tidak ada pengujian unduhan YouTube live di lingkungan ini;
  otomasi mengikuti pola layanan unduh yang sama dengan
  TikTok/Facebook dan perlu verifikasi di perangkat.
