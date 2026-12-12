// Shim `maxadz` — meneruskan setiap aksi ke fungsi yang menanganinya:
//   maxadz-gen   : submit, status, records, estimate
//   maxadz-tools : options, points, list, upload, video_info, video_frames,
//                  template_categories, templates, template_detail
//   maxadz-admin : accounts, create, send_code, save_session, set_active,
//                  delete, balance
//
// App (versi rilis) memanggil satu URL `functions/v1/maxadz`; pemisahan fungsi
// di server tidak boleh mengubah kontrak itu. Body + header Authorization
// diteruskan apa adanya supaya verifikasi JWT tetap dilakukan fungsi tujuan.
//
// Anti-rate-limit — menanggapi keluhan "terlalu banyak permintaan" dari MaxAdz:
//   • action `list` (panggilan riwayat History) di-cache60 detik per kunci,
//     sehingga auto-refresh History tidak memanggil maxadz-tools tiap10 detik
//   • respons membatasi (429 / pesan rate limit) dari fungsi tujuan →
//     cooldown60 detik per action; selama cooldown `list` menyajikan cache
//     terakhir (maks.5 menit) dan action lain membalas {error} tanpa
//     menyentuh MaxAdz sama sekali
//   • action gen (submit/status/records/estimate) selalu diteruskan apa
//     adanya — polling status tidak boleh ditahan cache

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
  return "maxadz-admin";
}

// ------------------------------------------------------ anti rate-limit ----
const LIST_CACHE_TTL_MS = 60_000;
const LIST_STALE_MAX_MS = 300_000;
const RATE_COOLDOWN_MS = 60_000;
const RATE_MSG =
  "MaxAdz sedang membatasi permintaan (rate limit). Tunggu ±1 menit, lalu coba lagi.";
const listCache = new Map<string, { at: number; text: string }>();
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

function cachedList(key: string, allowStale: boolean): string | null {
  const hit = listCache.get(key);
  if (!hit) return null;
  const age = Date.now() - hit.at;
  if (age < LIST_CACHE_TTL_MS) return hit.text;
  return allowStale && age < LIST_STALE_MAX_MS ? hit.text : null;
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

  const action = String(body?.action ?? "");
  const target = targetFor(action);
  const isGen = target === "maxadz-gen";
  const isList = action === "list";
  const listKey = isList ? JSON.stringify(body) : "";

  if (!isGen) {
    // Sedang cooldown karena MaxAdz membatasi → jangan panggil fungsi tujuan.
    if (Date.now() < (rateCooldownUntil.get(action) ?? 0)) {
      if (isList) {
        const cached = cachedResponse(cachedList(listKey, true));
        if (cached) return cached;
      }
      return json({ error: RATE_MSG }, 429);
    }
    // Cache segar untuk `list` → cukup sajikan, tanpa memindai akun.
    if (isList) {
      const cached = cachedResponse(cachedList(listKey, false));
      if (cached) return cached;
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

  if (!isGen && isRateLimited(res.status, text)) {
    // MaxAdz membatasi → aktifkan cooldown dan sajikan cache bila ada.
    rateCooldownUntil.set(action, Date.now() + RATE_COOLDOWN_MS);
    if (isList) {
      const cached = cachedResponse(cachedList(listKey, true));
      if (cached) return cached;
    }
    return json({ error: RATE_MSG }, 429);
  }

  if (isList && res.ok) {
    listCache.set(listKey, { at: Date.now(), text });
    if (listCache.size > 8) {
      const oldest = listCache.keys().next().value;
      if (oldest !== undefined) listCache.delete(oldest);
    }
  }

  return new Response(text, {
    status: res.status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
});
