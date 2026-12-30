// Penegakan status akun (ban/suspend/delete) untuk edge functions.
//
// JWT yang sudah terbit tidak dicabut saat akun di-ban, jadi setiap fungsi
// yang melayani user harus memeriksa profiles.status sendiri setelah
// autentikasi. Helper ini adalah satu-satunya implementasinya:
//
//   const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, userId, json);
//   if (blocked) return blocked;
//
// Kontrak (konsisten dengan private.is_account_active() di migrasi
// 20261225140000_ban_owner_enforcement.sql):
//   * status 'active'          -> null (boleh lanjut)
//   * baris profiles tidak ada -> null (akun legacy, dianggap aktif)
//   * status lain              -> Response 403 { error: 'account_not_active' }
//   * query status gagal (jaringan/HTTP) -> null (fail-open terbatas):
//     ban yang tercatat tetap ditolak; hanya kegagalan membaca status yang
//     tidak mengunci semua user saat database terganggu. Fungsi yang butuh
//     database akan gagal di query berikutnya juga.
//
// `apiKey` adalah service-role key (query melewati RLS).
// Catatan: file ini ikut ter-bundle ke maxadz-gen (limit deploy 15 KB),
// jadi implementasinya sengaja ramping.

export type JsonResponder = (body: unknown, status?: number) => Response;

/** `supabaseUrl` tanpa trailing slash; `apiKey` service-role key. */
export async function assertAccountActive(
  supabaseUrl: string,
  apiKey: string,
  userId: string,
  json: JsonResponder,
): Promise<Response | null> {
  if (!supabaseUrl || !userId) return null;
  let status: unknown;
  try {
    const res = await fetch(
      `${supabaseUrl}/rest/v1/profiles?select=status&id=eq.${encodeURIComponent(userId)}&limit=1`,
      { headers: { apikey: apiKey, Authorization: `Bearer ${apiKey}` }, signal: AbortSignal.timeout(5e3) },
    );
    if (!res.ok) return null;
    status = (await res.json().catch(() => null))?.[0]?.status;
  } catch {
    return null;
  }
  return !status || status === "active" ? null : json({ error: "account_not_active" }, 403);
}
