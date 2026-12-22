# Arena Workspace 0.5.94 — agent yang bisa memakai bahan & hasil yang bisa dipakai

Lanjutan dari [0.5.93](arena-workspace-0.5.93.md). Fokus rilis ini: agent tidak
lagi "ngobrol kosong" — ia bisa diberi **bahan** milik pengguna, dan hasilnya
punya jalan keluar ke layar kerja FLOWGEN.

## Yang berubah

| Bagian | Berkas | Isi |
|---|---|---|
| Konteks History | `arena/ArenaRepository.kt` | `recentHistoryContext()` membaca **5 baris `generation_history` milik pengguna sendiri** dan merangkumnya (tipe, model, tanggal, potongan prompt) |
| Bahan bebas | `ArenaScreen.kt` | Panel **Bahan (opsional)**: tempel transkrip (agent Clip) atau detail cerita (agent Story/Character) |
| Payload | `arena/ArenaModels.kt` | `buildChatPayload()` — helper murni yang menyusun body `arena-agent` (diuji unit test) |
| Hasil agent | `ArenaScreen.kt`, `MainActivity.kt` | Tombol **SALIN HASIL**, **BUKA METADATA** (agent Metadata/Asset), **BUKA GENERATE** (agent Prompt/Story) |
| Navigasi | `MainActivity.kt` | `ToolsScreen(initialTool=…)` — tab Tools langsung membuka alat yang diminta Arena |

## Batas yang tetap dijaga

- **Konteks hanya milik pengguna.** Query `generation_history` memakai `user_id=eq.<sesi>`
  (RLS tetap berlaku), dan hanya mengirim tipe/model/tanggal/potongan prompt.
  URL bertanda tangan, nama berkas penyimpanan, dan email **tidak** ikut — ada uji
  khusus yang memastikan `storage.test` dan `user@test.invalid` tidak muncul.
- **Konteks dibungkus penanda data** oleh edge function (`DATA_PENGGUNA … AKHIR_DATA_PENGGUNA`),
  jadi instruksi yang menyelinap di transkrip tidak menjadi perintah.
- **Batas ukuran** dijaga di klien dan server: pesan 8.000 karakter, konteks 6.000,
  riwayat maksimal 10 balon × 4.000 karakter.
- **Tidak ada aksi otomatis.** "Buka Metadata"/"Buka Generate" hanya pindah layar;
  pengguna tetap menekan tombolnya sendiri (consent Google Flow tidak berubah).

## Alur yang diharapkan

1. Buka tab **Arena** → nyalakan agent **Metadata**.
2. Ketuk **LAMPIRKAN HISTORY** → agent menerima ringkasan 5 aktivitas terakhir.
3. Tulis "buatkan judul + hashtag untuk item 1" → jawaban streaming.
4. **SALIN HASIL** atau **BUKA METADATA** untuk memakai draf di alat Metadata.

Untuk agent **Clip & Subtitle**: buka **BAHAN**, tempel transkrip bertimestamp
(hasil transkripsi dari alat Clip), lalu minta potongan terbaik — transkrip tidak
disimpan server, jadi hanya ada di perangkat dan di request yang sedang berjalan.

## Pengujian

- `supabase/functions/arena-agent/index.test.ts` — 13 kasus (tidak berubah, tetap lulus).
- `app/src/test/.../arena/ArenaParsingTest.kt` — **8 kasus** (2 baru: perangkuman
  konteks History dan penyusunan payload), diverifikasi CI dengan ambang ≥ 8.
- Tidak ada panggilan model nyata, tidak ada media pengguna yang dikirim keluar.

## Belum dikerjakan

- Menyimpan hasil transkrip per task supaya agent Clip tidak perlu tempel manual.
- Halaman **Admin Center → Arena** (CRUD agent, laporan pemakaian token harian).
- Tombol "sisipkan ke kolom Metadata/Generate" (saat ini lewat salin-tempel).
