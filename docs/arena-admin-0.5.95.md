# Arena di Admin Center → Provider (0.5.95)

Sebelumnya API key Arena harus dimasukkan lewat SQL Editor. Mulai 0.5.95 semuanya
dari aplikasi: **Admin Center → Provider → Arena API**.

## Yang bisa dilakukan staff di sana

| Kontrol | Aksi |
|---|---|
| **Provider aktif** | Menyalakan/mematikan provider Arena. Ditolak bila belum ada key tersimpan (aplikasi tidak pernah menampilkan provider ON yang pasti gagal). |
| **API key Arena** | Tempel key (kolom password, bisa ditampilkan saat mengetik) lalu **SIMPAN KEY**. **HAPUS KEY** menghapus secret sekaligus mematikan provider. Key tidak pernah dikirim balik ke aplikasi — hanya 4 karakter terakhir. |
| **Base URL** | Default `https://api.arena.ai/v1`; hanya `https://` yang diterima. |
| **Kuota per agent** | Angka 0-1000 per hari (0 = tanpa batas) + **SET**. Ini pengaman biaya token, bukan batas langganan. |
| **Saklar per agent** | ON/OFF tiap agent; agent yang OFF tidak bisa dipakai pengguna walau saklarnya di aplikasi menyala. |
| **Pemakaian hari ini** | Jumlah pesan dan total token (prompt + completion) dari `arena_usage`. |

## Arsitektur

```
APK (staff) ──POST /functions/v1/arena-admin──▶ edge function
                                                ├─ verifikasi JWT + role owner/admin
                                                ├─ providers (is_active, config.base_url)
                                                ├─ provider_secrets (api_token, tulis saja)
                                                ├─ arena_agents (saklar, kuota, model)
                                                └─ arena_usage (ringkasan hari ini)
```

- Function baru: `supabase/functions/arena-admin/index.ts` (`verify_jwt: true`).
- Aplikasi: `arena/ArenaAdminRepository.kt`, `account/AdminArenaProviderSection.kt`
  (kartu `ArenaProviderBlock` di daftar provider), wiring satu baris di
  `AdminProviderSection.kt`.
- Aplikasi **tidak pernah** membaca `provider_secrets`; tabel itu tetap hanya
  untuk service role, jadi tidak ada jalur RLS baru yang perlu dibuka.

## Validasi yang dipaksakan server

| Input | Aturan |
|---|---|
| `api_key` | 8-200 karakter `[A-Za-z0-9._:-]`, tanpa spasi/newline; key tidak valid → 400 dan tidak ada yang ditulis |
| `base_url` | wajib `https://`, tanpa query string |
| `is_active` | hanya `true`/`false`; `true` tanpa key tersimpan → 400 |
| `code` agent | `^[a-z][a-z0-9_]{1,31}$` |
| `daily_message_limit` | dibulatkan & dijepit 0-1000 |
| `max_output_tokens` | dijepit 128-4096 |
| `model_preference` | `[A-Za-z0-9._:/-]{1,64}` |
| Field lain (`system_prompt`, dll.) | **diabaikan** — patch hanya boleh berisi kolom di atas |

Semua tulisan memakai service role di dalam function; urutan validasi → patch
dijalankan sebelum menyentuh `provider_secrets`, sehingga percobaan yang gagal
tidak meninggalkan status setengah jadi.

## Pengujian

- `supabase/functions/arena-admin/index.test.ts` — **9 kasus** offline (fetch
  dimock): sesi/role, key tidak bocor, key invalid, provider ON tanpa key,
  hapus key, base URL, penjepitan kuota, field terlarang, aksi tak dikenal.
- `app/src/test/.../arena/ArenaParsingTest.kt` — **10 kasus** (2 baru untuk
  parsing status admin), diverifikasi CI dengan ambang ≥ 10.
- Total uji offline Arena: 22 kasus (13 `arena-agent` + 9 `arena-admin`).

## Kalau perlu jalur darurat (SQL)

Masih bisa, dan hasilnya sama:

```sql
update public.provider_secrets s
   set api_token = '<KEY>', updated_at = now()
  from public.providers p
 where p.id = s.provider_id and p.code = 'arena';
update public.providers set is_active = true, updated_at = now() where code = 'arena';
```

Halaman di aplikasi akan menampilkan `ON · key ••••xxxx` setelah data itu ada.

## Belum dikerjakan

- Menyimpan transkrip per task supaya agent Clip tidak perlu tempel manual.
- Menyisipkan hasil agent langsung ke kolom Metadata/Generate (saat ini salin-tempel).
- Riwayat pemakaian per pengguna (halaman laporan 7/30 hari).
