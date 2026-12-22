# Arena Workspace — status deployment & aktivasi

Diperbarui: 2026-12-22 (setelah rilis APK 0.5.94).

## Yang sudah aktif di project `oipycbtmsvundgkxqmuk`

| Komponen | Status | Bukti |
|---|---|---|
| Migration `20261221120000_arena_workspace.sql` | **diterapkan** | 8 baris `arena_agents`, 5 policy RLS, `arena_usage`/`arena_threads`/`arena_messages` ada |
| Provider `arena` | terdaftar, **OFF** | `providers.is_active = false` |
| Slot secret | ada, **kosong** | `provider_secrets.api_token` panjang 0 |
| Feature flag `arena` | **true** | `app_settings → feature_flags` |
| Edge function `arena-agent` | **ACTIVE** (versi 1, `verify_jwt: true`) | `list_edge_functions` |

Artinya: aplikasi 0.5.94 sudah bisa membuka tab Arena dan memuat katalog agent,
tetapi setiap permintaan model berhenti di pemeriksaan provider dengan pesan
"Arena sedang OFF di Admin Center." — bukan error mentah.

## Satu langkah tersisa: API key Arena

Key harus dibuat di akun Arena Anda sendiri (platform.arena.ai → API Keys) dan
**dimasukkan langsung oleh Anda** — jangan pernah menempelkan key ke chat atau
commit. Pilih salah satu:

### Opsi A — Supabase SQL Editor (paling cepat)

```sql
-- 1) Simpan key (ganti <KEY_ANDA>).
update public.provider_secrets s
   set api_token = '<KEY_ANDA>', updated_at = now()
  from public.providers p
 where p.id = s.provider_id and p.code = 'arena';

-- 2) Nyalakan provider.
update public.providers set is_active = true, updated_at = now() where code = 'arena';
```

Verifikasi tanpa membocorkan key:

```sql
select p.code, p.is_active, length(s.api_token) as token_length
  from public.providers p
  left join public.provider_secrets s on s.provider_id = p.id
 where p.code = 'arena';
-- harapan: is_active = true, token_length > 0
```

### Opsi B — lewat Admin Center

Halaman Admin Center → Provider saat ini hanya mengelola provider **Cloudflare**
(`ai-provider-admin`), jadi untuk Arena gunakan Opsi A sampai halaman provider
generik (fase 3) selesai.

## Setelah key terpasang

1. Buka aplikasi → tab **Arena** → nyalakan agent (mis. Prompt Engineer).
2. Kirim satu pesan pendek. Bila berhasil, `arena_usage` bertambah satu baris dan
   `arena_threads`/`arena_messages` menyimpan percakapan.
3. Cek biaya & kuota:

```sql
select agent_code, count(*) as pesan,
       sum(prompt_tokens) as token_masuk, sum(completion_tokens) as token_keluar
  from public.arena_usage
 where day >= current_date - 7
 group by agent_code order by pesan desc;
```

## Kalau perlu mematikan sementara

```sql
-- Sembunyikan tab Arena (tanpa rilis APK).
update public.app_settings
   set value = value || jsonb_build_object('arena', false), updated_at = now()
 where key = 'feature_flags';

-- Atau matikan provider saja (tab tetap ada, jawaban = pesan OFF).
update public.providers set is_active = false where code = 'arena';
```

## Catatan teknis

- Sumber kanonik function ada di repo: `supabase/functions/arena-agent/index.ts`.
  Versi yang ter-deploy identik secara perilaku; hanya kata kunci `export` pada
  beberapa fungsi yang dihapus karena dipakai unit test CI, bukan oleh runtime.
- `verify_jwt: true` di gateway; function tetap memverifikasi sesi sendiri lewat
  `auth/v1/user` sebelum menyentuh `provider_secrets`.
- Deploy ulang setelah mengubah function:
  `supabase functions deploy arena-agent` (atau melalui connector Supabase).
