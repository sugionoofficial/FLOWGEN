// Ditarik dari produksi Supabase (project FlowGen) pada 2026-12-25.
// Sumber asli function ini sebelumnya tidak ada di repo; yang ter-deploy adalah
// bundle hasil build, jadi file ini adalah bundle tersebut yang dirapikan
// formatnya (prettier) tanpa perubahan perilaku. Nama variabel ter-minify.
// JANGAN deploy ulang file ini membabi buta: tulis ulang dari sumber yang
// bersih lebih dulu, atau deploy persis seperti ini setelah review.
// verify_jwt produksi: false (lihat supabase/config.toml).
// Cek ban/suspend (2026-12-25): tidak berlaku di sini. Function ini jalur
// publik callback OAuth (GET /start/ dan /callback/) tanpa JWT user:
// otorisasi memakai state + cookie HttpOnly __Host-flowgen-tiktok yang
// dicocokkan via RPC oauth_consume (state_hash/browser_hash), dan tidak
// ada header Authorization yang dibaca. Ban ditegakkan di function
// user-facing yang memicu alur ini (pembuatan state), bukan di callback.
var m = (e) => Deno.env.get(e) ?? "",
  L = m("SUPABASE_URL").replace(/\/+$/, ""),
  $ =
    JSON.parse(m("SUPABASE_SECRET_KEYS") || "{}").default ||
    m("SUPABASE_SERVICE_ROLE_KEY"),
  B =
    JSON.parse(m("SUPABASE_PUBLISHABLE_KEYS") || "{}").default ||
    m("SUPABASE_ANON_KEY");
var i = class extends Error {
  status;
  code;
  constructor(n, a, t) {
    (super(t), (this.status = n), (this.code = a));
  }
};
var v = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  S =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "",
  h = `${v}/functions/v1/tiktok-oauth/callback/`,
  x = ["video.list", "comment.list", "comment.list.manage"],
  E = "connected-v1",
  N = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Cache-Control": "no-store",
    "X-Flowgen-TikTok-Revision": E,
  };
function p(e, n = 200) {
  return new Response(JSON.stringify(e), {
    status: n,
    headers: { ...N, "Content-Type": "application/json" },
  });
}
var g = {
  staff_required: "Hanya Owner/Admin yang dapat mengatur integrasi FLOWGEN.",
  not_configured:
    "Integrasi belum aktif. Admin perlu mengatur app dan izin TikTok FLOWGEN.",
  not_connected: "Hubungkan akun TikTok terlebih dahulu.",
  not_owner: "Data ini bukan milik akun Anda.",
  busy: "Akun sedang diproses. Tunggu dua menit lalu coba lagi.",
  invalid_oauth_state:
    "Otorisasi tidak valid/kedaluwarsa. Hubungkan ulang dari perangkat semula.",
  missing_scope: "Izin postingan/komentar belum lengkap. Otorisasi ulang akun.",
  post_not_owned: "Postingan tidak terdaftar pada akun ini. Muat ulang daftar.",
  campaign_paused:
    "Otomatisasi dijeda atau pengaturan berubah. Muat ulang status.",
  send_limit: "Batas kirim tercapai: jeda 2 menit dan batas harian UTC.",
  duplicate_reply:
    "Teks sama dikirim dalam 24 jam. Ubah balasan; hindari spam.",
  already_processed: "Sudah diproses. Muat ulang; jangan kirim ulang.",
  invalid_lease:
    "Pekerjaan kedaluwarsa. Muat ulang status sebelum melanjutkan.",
  account_already_connected:
    "Akun TikTok ini sudah terhubung ke akun FLOWGEN lain.",
  disconnect_before_account_change:
    "Putuskan akun lama sebelum mengganti akun TikTok.",
  disconnect_before_app_change:
    "Putuskan semua koneksi sebelum mengganti App ID.",
  too_soon: "Tunggu satu menit sebelum meminta sinkronisasi lagi.",
  configuration_incomplete:
    "App ID, Secret, URL otorisasi resmi, dan konfirmasi izin wajib lengkap.",
  review_required: "Periksa dan konfirmasi isi balasan sebelum mengirim.",
  automatic_consent_required:
    "Otomatisasi memerlukan fakta produk dan persetujuan pengiriman otomatis.",
  invalid_campaign: "Pengaturan otomatisasi tidak valid.",
  invalid_reply: "Balasan wajib 1\u2013300 karakter.",
};
function T(e) {
  return e instanceof i
    ? p({ error: e.message, code: e.code }, e.status)
    : p(
        {
          error:
            "Layanan belum tersedia. Periksa status; jangan ulangi kiriman belum pasti.",
          code: "unavailable",
        },
        503,
      );
}
async function k(e, n = null, a = {}) {
  let t = await fetch(`${v}/rest/v1/rpc/tiktok_runtime`, {
      method: "POST",
      headers: {
        apikey: S,
        Authorization: `Bearer ${S}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ p_action: e, p_uid: n, p_data: a }),
      signal: AbortSignal.timeout(1e4),
      redirect: "error",
    }),
    o = await t.json().catch(() => null);
  if (!t.ok) {
    let r =
      Object.keys(g).find((c) => o?.message === c) || "database_unavailable";
    throw new i(
      r === "staff_required" || r === "not_owner"
        ? 403
        : r === "database_unavailable"
          ? 503
          : 409,
      r,
      g[r] || "Penyimpanan belum tersedia. Muat ulang status.",
    );
  }
  return o;
}
async function d(e) {
  return Array.from(
    new Uint8Array(
      await crypto.subtle.digest("SHA-256", new TextEncoder().encode(e)),
    ),
    (n) => n.toString(16).padStart(2, "0"),
  ).join("");
}
function w() {
  return Array.from(crypto.getRandomValues(new Uint8Array(32)), (e) =>
    e.toString(16).padStart(2, "0"),
  ).join("");
}
var f = (e) => typeof e == "string" && /^[a-f0-9]{64}$/.test(e);
function P(e, n) {
  try {
    if (
      typeof e != "string" ||
      e.length > 4096 ||
      typeof n != "string" ||
      !/^[a-zA-Z0-9_-]{1,100}$/.test(n)
    )
      throw 0;
    let a = new URL(e);
    if (
      a.protocol !== "https:" ||
      a.hostname !== "www.tiktok.com" ||
      !/^\/v2\/auth\/authorize\/?$/.test(a.pathname) ||
      a.username ||
      a.password ||
      a.port ||
      a.hash ||
      a.searchParams.getAll("redirect_uri").length !== 1 ||
      a.searchParams.get("redirect_uri") !== h ||
      ![
        a.searchParams.get("client_key"),
        a.searchParams.get("client_id"),
      ].includes(n) ||
      [...a.searchParams.keys()].some((t) =>
        /secret|token|code_verifier/i.test(t),
      )
    )
      throw 0;
    for (let t of x)
      if (!(a.searchParams.get("scope") || "").split(/[ ,]+/).includes(t))
        throw 0;
    return (a.searchParams.delete("state"), a);
  } catch {
    throw new i(
      400,
      "invalid_authorize_url",
      "Gunakan TikTok account holder authorization URL dari My Apps dengan App ID, scope, dan callback FLOWGEN yang sesuai.",
    );
  }
}
async function y() {
  return await k("configuration");
}
function b(e) {
  if (!e.enabled || !e.client_secret || !e.client_id)
    throw new i(409, "not_configured", g.not_configured);
}
async function R(e, n = "", a = {}, t = !1, o) {
  let r = new URL(`https://business-api.tiktok.com/open_api/v1.3/${e}/`);
  if (!t)
    for (let [l, u] of Object.entries(a))
      u !== void 0 &&
        r.searchParams.set(
          l,
          typeof u == "object" ? JSON.stringify(u) : String(u),
        );
  let c;
  try {
    c = await fetch(r, {
      method: t ? "POST" : "GET",
      headers: {
        ...(n ? { "Access-Token": n } : {}),
        "Content-Type": "application/json",
      },
      body: t ? JSON.stringify(a) : void 0,
      signal: o
        ? AbortSignal.any([o, AbortSignal.timeout(1e4)])
        : AbortSignal.timeout(1e4),
      redirect: "error",
    });
  } catch {
    throw new i(
      504,
      "tiktok_uncertain",
      "Respons TikTok belum terkonfirmasi. Periksa status sebelum mencoba kembali.",
    );
  }
  let s;
  try {
    s = await c.json();
  } catch {
    throw new i(502, "tiktok_uncertain", "Respons TikTok tidak valid.");
  }
  if (!c.ok || s?.code !== 0) {
    let l = c.status < 500 && typeof s?.code == "number" && s.code !== 0;
    throw new i(
      c.status === 429 ? 429 : 502,
      l ? "tiktok_rejected" : "tiktok_uncertain",
      `TikTok belum menerima permintaan${l ? ` (kode ${s.code})` : ""}. Periksa izin/akun atau coba nanti.`,
    );
  }
  if (!s.data || typeof s.data != "object")
    throw new i(502, "tiktok_uncertain", "Respons TikTok belum lengkap.");
  return s.data;
}
function j(e) {
  let n =
    typeof e?.scope == "string" ? e.scope.split(/[ ,]+/).filter(Boolean) : [];
  if (!x.every((a) => n.includes(a)))
    throw new i(409, "missing_scope", g.missing_scope);
  if (
    typeof e.open_id != "string" ||
    !e.open_id ||
    e.open_id.length > 200 ||
    typeof e.access_token != "string" ||
    !e.access_token ||
    typeof e.refresh_token != "string" ||
    !e.refresh_token ||
    !Number.isInteger(e.expires_in) ||
    e.expires_in < 1 ||
    !Number.isInteger(e.refresh_token_expires_in) ||
    e.refresh_token_expires_in < 1 ||
    e.token_type !== "Bearer"
  )
    throw new i(
      502,
      "invalid_token_response",
      "Data otorisasi TikTok belum lengkap.",
    );
  return {
    open_id: e.open_id,
    access_token: e.access_token,
    refresh_token: e.refresh_token,
    expires_in: e.expires_in,
    refresh_expires_in: e.refresh_token_expires_in,
    scopes: n,
    display_name: "Akun TikTok terotorisasi",
    username: "",
  };
}
var A = "__Host-flowgen-tiktok",
  C = (e, n = 600) =>
    `${A}=${e}; Path=/; Max-Age=${n}; HttpOnly; Secure; SameSite=Lax`;
function O(e = "", n = "") {
  let a = new URL("flowgen://tiktok/connected");
  return (
    e && a.searchParams.set("ticket", e),
    n && a.searchParams.set("error", n),
    new Response(null, {
      status: 303,
      headers: {
        Location: a.toString(),
        "Set-Cookie": C("", 0),
        "Cache-Control": "no-store",
        "Referrer-Policy": "no-referrer",
      },
    })
  );
}
async function U(e) {
  let n = new URL(e.url);
  if (n.pathname.endsWith("/start/")) {
    let a = n.searchParams.get("state");
    if (!f(a))
      throw new i(
        400,
        "invalid_oauth_state",
        "Mulai otorisasi dari aplikasi FLOWGEN.",
      );
    let t = await y();
    b(t);
    let o = P(t.authorize_url, t.client_id),
      r = w();
    return (
      await k("oauth_start", null, {
        state_hash: await d(a),
        browser_hash: await d(r),
      }),
      o.searchParams.set("state", a),
      o.searchParams.set("disable_auto_auth", "1"),
      new Response(null, {
        status: 303,
        headers: {
          Location: o.toString(),
          "Set-Cookie": C(r),
          "Cache-Control": "no-store",
          "Referrer-Policy": "no-referrer",
        },
      })
    );
  }
  if (!n.pathname.endsWith("/callback/"))
    return p({ error: "Method not allowed" }, 405);
  try {
    let a = n.searchParams.get("state"),
      t = (e.headers.get("Cookie") || "")
        .split(";")
        .map((_) => _.trim())
        .find((_) => _.startsWith(A + "="))
        ?.slice(A.length + 1);
    if (!f(a) || !f(t)) throw new Error("invalid state");
    let o = await d(a),
      r = await k("oauth_consume", null, {
        state_hash: o,
        browser_hash: await d(t),
      }),
      c = n.searchParams.get("auth_code") ?? n.searchParams.get("code");
    if (n.searchParams.has("error") || !c || c.length > 4096)
      throw new Error("denied");
    let s = await y();
    b(s);
    let l = j(
        await R(
          "tt_user/oauth2/token",
          "",
          {
            client_id: s.client_id,
            client_secret: s.client_secret,
            grant_type: "authorization_code",
            auth_code: c,
            redirect_uri: h,
          },
          !0,
        ),
      ),
      u = w();
    return (
      await k("oauth_stage", r.user_id, {
        state_hash: o,
        ticket_hash: await d(u),
        tokens: l,
      }),
      O(u)
    );
  } catch {
    return O("", "authorization_failed");
  }
}
async function I(e) {
  if (e.method !== "GET") return p({ error: "Method not allowed" }, 405);
  try {
    return await U(e);
  } catch (n) {
    return T(n);
  }
}
Deno.serve(I);
export { I as handleRequest };
