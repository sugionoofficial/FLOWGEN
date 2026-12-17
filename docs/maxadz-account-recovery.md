# MaxAdz: akun terlihat aktif tetapi generate tidak siap

`maxadz_accounts.is_active` bukan satu-satunya syarat. Pemilihan akun untuk opsi, estimasi, upload referensi, dan submit juga memeriksa `status = 'active'`. Akun dengan `status = 'submit_unknown'` ditahan agar permintaan yang statusnya belum pasti tidak memicu generate ganda. Saldo tersimpan di atas 50 tidak mengubah status tersebut; submit tetap memverifikasi saldo baru di provider.

## Penyebab yang ditemukan di hosted Supabase

- `service_role` tidak memiliki `SELECT`, `INSERT`, atau `UPDATE` pada `public.maxadz_records` dan tidak memiliki `USAGE` pada `maxadz_records_id_seq`.
- Edge `maxadz-gen` menyimpan riwayat setelah MaxAdz mengembalikan `record_id`. Sebelumnya, kegagalan penyimpanan ini dianggap `submit_unknown`, sehingga `maxadz_release_generation` menonaktifkan akun. Jika admin kemudian hanya mengubah `is_active` menjadi true, status tetap `submit_unknown` dan akun tetap tidak dipilih.
- Android mengunggah foto referensi sebelum memanggil submit. `maxadz-tools` memakai picker yang sama dan dapat mengembalikan pesan “Belum ada akun MaxAdz aktif…” saat upload atau pemuatan riwayat. Estimasi 45 poin tidak membuktikan akun masih siap saat tombol Generate ditekan; estimasi dapat berasal dari panggilan sebelumnya, dan Android menyimpan hasilnya secara terpisah.

## Perbaikan

- Migrasi `20261216020000_maxadz_record_recovery.sql` memberi `service_role` hak minimal untuk membaca, menambahkan, dan memperbarui riwayat serta memakai sequence; hak tulis pengguna tetap tertutup. Migrasi tidak mengubah status akun yang sudah ada.
- `maxadz-gen` tidak mengkarantina akun ketika provider sudah mengembalikan `record_id` tetapi penyimpanan riwayat gagal. Submit tidak diulang. Timeout/5xx provider atau respons sukses tanpa ID tetap dianggap belum pasti. Refresh token pada jalur generate/polling status tidak menghapus status ditahan.
- Staff dapat membuka **Admin Center → Provider → MaxAdz → PULIHKAN AKUN**. Periksa riwayat dan saldo akun di MaxAdz terlebih dahulu; pemulihan membutuhkan centang konfirmasi. RPC hanya untuk staff dan tidak menerima atau mengembalikan kredensial. Akun dengan lease aktif atau kredit yang sedang dipensiunkan tidak dapat dipulihkan.
- Shim memberi pesan yang lebih tepat kepada APK lama jika semua akun ditahan: admin perlu memeriksa atau memulihkan akun, bukan sekadar menambah akun.

## Refresh saldo (ikon oranye)

- `maxadz-admin` v1 sebelumnya mengembalikan HTTP 200 meski saldo akun gagal (`accounts[].ok=false`), lalu Android mengabaikan isi respons dan menampilkan “Saldo MaxAdz diperbarui.” Token yang diperbarui oleh admin lama juga dapat menghapus status ditahan dan peringatannya.
- Shim `maxadz` sekarang mengarahkan `balance` ke `maxadz-balance`, tanpa mengubah fungsi admin lainnya. Fungsi khusus hanya untuk staff: memperbarui token bila perlu dan saldo hanya jika provider mengembalikan integer non-negatif (termasuk 0). Gagal pada satu akun mengembalikan HTTP non-2xx; tidak menulis `status`, `is_active`, atau `last_error`, dan tidak mengubah saldo tersimpan saat gagal.
- Android membaca `ok`, ID, poin, dan pesan per akun. Jika gagal, saldo tersimpan dan peringatan ditahan tetap terlihat; pesan kegagalan tampil di kartu akun. Ikon tidak diblokir oleh polling daftar, dan hanya satu pemeriksaan saldo berjalan sekaligus. Polling 15 detik hanya memuat daftar tersimpan, bukan memanggil MaxAdz.
- `maxadz-balance` v1 dan shim v35 aktif di Supabase. Pengujian offline tidak melakukan refresh saldo nyata, generate, impor ulang, atau pemulihan akun produksi.

## Verifikasi offline

- `node tools/test-maxadz-records.mjs` — hak tabel/sequence, RLS, upsert riwayat, dan pemulihan staff/konfirmasi/lease.
- `node tools/test-maxadz-credit.mjs` — karantina provider, lease, dan proteksi tugas berjalan.
- `node --experimental-strip-types --test supabase/functions/maxadz-gen/index.test.ts supabase/functions/maxadz-shim/index.test.ts` — kegagalan riwayat setelah provider menerima submit, tanpa retry/karantina; pesan akun ditahan dan refresh token.
- `node --test tools/test-maxadz-recovery-ui.mjs tools/test-maxadz-balance-ui.mjs` — wiring Android, konfirmasi eksplisit, dan hasil cek saldo.
- `bash tools/build-maxadz-balance.sh` lalu `MAXADZ_BALANCE_BUNDLE="$PWD/.cache/maxadz-balance.mjs" MAXADZ_SHIM_BUNDLE="$PWD/.cache/maxadz-shim.mjs" node --experimental-strip-types --test supabase/functions/maxadz-balance/index.test.ts supabase/functions/maxadz-shim/index.test.ts` — autentikasi staff, saldo valid/nol, kegagalan, rate limit, dan proteksi akun ditahan dengan fetch tiruan.

Tidak ada refresh saldo nyata, generate, impor ulang, atau perubahan status akun produksi yang dijalankan oleh pengujian ini.
