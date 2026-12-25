// Shim `maxadz` — meneruskan setiap aksi ke fungsi yang menanganinya:
//   maxadz-gen   : submit, status, records, estimate
//   maxadz-tools : options, points, list, upload, video_info, video_frames,
//                  template_categories, templates, template_detail
//   maxadz-admin : accounts, create, send_code, save_session, set_active, delete
//   maxadz-balance : staff balance refresh (does not clear a held submit)
//
// App (versi rilis) memanggil satu URL `functions/v1/maxadz`; pemisahan fungsi
// di server tidak boleh mengubah kontrak itu. Body + header Authorization
// diteruskan apa adanya supaya verifikasi JWT tetap dilakukan fungsi tujuan.
// Shim sendiri juga memverifikasi JWT + status akun sebelum menyajikan
// cache atau meneruskan, supaya akun banned tidak menerima data cache.
//
// Anti-rate-limit — menanggapi keluhan "terlalu banyak permintaan" dari MaxAdz:
//   • action `list` (riwayat History) di-cache60 detik per kunci, `options` &
//     `template_categories`5 menit, `points`60 detik — membuka layar MaxAdz
//     tidak lagi meledak jadi puluhan request scan akun tiap kali
//   • cooldown hanya berlaku untuk aksi provider yang dikenal; aksi database/
//     admin (accounts/set_active/delete) meneruskan error tanpa label MaxAdz
//   • action ber-cache menyajikan cache terakhir selama cooldown
//   • action gen (submit/status/records/estimate) selalu diteruskan apa
//     adanya — polling status tidak boleh ditahan cache

import { assertAccountActive } from "../_shared/account-status.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

const GEN_ACTIONS = ["submit", "status", "records", "estimate"];
const TOOLS_ACTIONS = [
  "options",
  "points",
  "list",
  "upload",
  "video_info",
  "video_frames",
  "template_categories",
  "templates",
  "template_detail",
];
// Only known provider-backed actions participate in MaxAdz cooldowns. Unknown
// admin actions and database-only actions fail open, preserving downstream errors.
const ADMIN_PROVIDER_ACTIONS = new Set(["create", "send_code", "save_session", "balance"]);
const RATE_LIMIT_ACTIONS = new Set([...TOOLS_ACTIONS, ...ADMIN_PROVIDER_ACTIONS]);

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

/** Nama fungsi tujuan untuk sebuah aksi (default: admin, mis. akun & saldo). */
function targetFor(action: string): string {
  if (GEN_ACTIONS.includes(action)) return "maxadz-gen";
  if (TOOLS_ACTIONS.includes(action)) return "maxadz-tools";
  if (action === "balance") return "maxadz-balance";
  return "maxadz-admin";
}

// ------------------------------------------------------ anti rate-limit ----
const RATE_COOLDOWN_MS = 60_000;
const RATE_MSG =
  "MaxAdz sedang membatasi permintaan (rate limit). Tunggu ±1 menit, lalu coba lagi.";
const NO_READY_ACCOUNT = "Tidak ada akun MaxAdz siap. Periksa atau tambahkan akun di Admin Center → Provider; akun yang ditahan perlu dipulihkan admin.";
const OLD_NO_ACCOUNT = "Belum ada akun MaxAdz aktif. Mintalah admin menambahkan akun di Admin Center → Provider.";
// Kebijakan cache per action: `fresh` disajikan tanpa memanggil fungsi tujuan,
// `stale` masih boleh disajikan saat cooldown/gagal — membuka layar MaxAdz
// (options + points + list) tidak boleh meledak jadi puluhan request scan
// akun tiap kali, dan data statis (options/kategori) tidak kritis real-time.
const CACHE_POLICY: Record<string, { fresh: number; stale: number }> = {
  list: { fresh: 60_000, stale: 30 * 60_000 },
  options: { fresh: 5 * 60_000, stale: 60 * 60_000 },
  template_categories: { fresh: 5 * 60_000, stale: 60 * 60_000 },
  points: { fresh: 60_000, stale: 5 * 60_000 },
};
const bodyCache = new Map<string, { at: number; text: string }>();
const rateCooldownUntil = new Map<string, number>();

function isRateLimited(status: number, text: string): boolean {
  if (status === 429) return true;
  const t = text.toLowerCase();
  return (
    t.includes("rate limit") ||
    t.includes("too many requests") ||
    t.includes("terlalu banyak permintaan")
  );
}

function cacheKey(userId: string, action: string, body: Record<string, unknown>): string {
  // Per user: respons cache (mis. list/points) tidak boleh bocor ke akun lain.
  return userId + "\n" + action + "\n" + JSON.stringify(body);
}

function readCache(
  key: string,
  policy: { fresh: number; stale: number },
  allowStale: boolean,
): string | null {
  const hit = bodyCache.get(key);
  if (!hit) return null;
  const age = Date.now() - hit.at;
  if (age < policy.fresh) return hit.text;
  return allowStale && age < policy.stale ? hit.text : null;
}

function storeCache(key: string, text: string): void {
  // Sisipkan ulang → urutan Map jadi urutan akses (eviction LRU kasar).
  bodyCache.delete(key);
  bodyCache.set(key, { at: Date.now(), text });
  if (bodyCache.size > 12) {
    const oldest = bodyCache.keys().next().value;
    if (oldest !== undefined) bodyCache.delete(oldest);
  }
}

/** Ubah teks cache menjadi respons; null bila bukan JSON valid (dibuang). */
function cachedResponse(text: string | null): Response | null {
  if (!text) return null;
  try {
    return json(JSON.parse(text));
  } catch {
    return null;
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method tidak didukung." }, 405);

  let body: Record<string, unknown> = {};
  try {
    body = await req.json();
  } catch {
    return json({ error: "Body JSON tidak valid." }, 400);
  }

  // Verifikasi JWT + status akun SEBELUM cache/forward: shim tidak boleh
  // menyajikan data apa pun ke sesi tidak valid atau akun non-aktif,
  // termasuk dari cache. Fungsi tujuan tetap memverifikasi ulang.
  const auth = req.headers.get("authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const session = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  }).catch(() => null);
  if (!session?.ok) return json({ error: "Sesi login tidak valid." }, 401);
  const user = await session.json().catch(() => null) as { id?: string } | null;
  const userId = String(user?.id ?? "");
  if (!userId) return json({ error: "Sesi login tidak valid." }, 401);
  const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, userId, json);
  if (blocked) return blocked;

  const action = String(body?.action ?? "");
  const target = targetFor(action);
  const handlesProviderRateLimit = RATE_LIMIT_ACTIONS.has(action);
  const policy = CACHE_POLICY[action];
  const key = policy ? cacheKey(userId, action, body) : "";
  const cooldownKey = action === "balance" ? `balance:${body.id ?? "all"}` : action;

  if (handlesProviderRateLimit) {
    // Sedang cooldown karena MaxAdz membatasi → jangan panggil fungsi tujuan.
    if (Date.now() < (rateCooldownUntil.get(cooldownKey) ?? 0)) {
      // Action ber-cache: sajikan data stale (bila ada) supaya layar tetap terisi.
      if (policy) {
        const cached = cachedResponse(readCache(key, policy, true));
        if (cached) return cached;
      }
      return json({ error: RATE_MSG }, 429);
    }
    // Cache segar → cukup sajikan, tanpa memanggil fungsi tujuan.
    if (policy) {
      const fresh = cachedResponse(readCache(key, policy, false));
      if (fresh) return fresh;
    }
  }

  const res = await fetch(`${SUPABASE_URL}/functions/v1/${target}`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      apikey: anonKey || serviceKey,
      Authorization: req.headers.get("authorization") ?? "",
    },
    body: JSON.stringify(body),
  });
  const text = await res.text();

  if (handlesProviderRateLimit && isRateLimited(res.status, text)) {
    // Hanya respons aksi yang memanggil MaxAdz boleh mengaktifkan cooldown.
    rateCooldownUntil.set(cooldownKey, Date.now() + RATE_COOLDOWN_MS);
    if (policy) {
      const cached = cachedResponse(readCache(key, policy, true));
      if (cached) return cached;
    }
    return json({ error: RATE_MSG }, 429);
  }

  if (policy && res.ok) storeCache(key, text);

  // Older tools return this message when all accounts are quarantined, not
  // only when the pool is empty. Keep 409, but explain recovery in old APKs.
  if (res.status === 409) {
    let parsed: Record<string, unknown> | null = null;
    try { parsed = JSON.parse(text); } catch { /* preserve non-JSON errors */ }
    if (parsed?.error === OLD_NO_ACCOUNT) return json({ ...parsed, error: NO_READY_ACCOUNT }, res.status);
  }

  return new Response(text, {
    status: res.status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
});
