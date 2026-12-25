// Ditarik dari produksi Supabase (project FlowGen) pada 2026-12-25.
// Sumber asli function ini sebelumnya tidak ada di repo; yang ter-deploy adalah
// bundle hasil build, jadi file ini adalah bundle tersebut yang dirapikan
// formatnya (prettier). Nama variabel ter-minify.
// 2026-12-25: cek ban/suspend ditambahkan setelah autentikasi user
// (assertAccountActive dari ../_shared/account-status.ts); perilaku lain
// tidak berubah. File ini kini sumber yang di-deploy, bukan sekadar bundle
// tarikan: deploy dari file ini menyertakan _shared/account-status.ts
// (import relatif di bawah ikut ter-bundle).
// verify_jwt produksi: false (lihat supabase/config.toml).

import { assertAccountActive } from "../_shared/account-status.ts";

var c = (a) => Deno.env.get(a) ?? "",
  y = c("SUPABASE_URL").replace(/\/+$/, ""),
  b =
    JSON.parse(c("SUPABASE_SECRET_KEYS") || "{}").default ||
    c("SUPABASE_SERVICE_ROLE_KEY"),
  A =
    JSON.parse(c("SUPABASE_PUBLISHABLE_KEYS") || "{}").default ||
    c("SUPABASE_ANON_KEY");
var r = class extends Error {
  status;
  code;
  constructor(n, e, t) {
    (super(t), (this.status = n), (this.code = e));
  }
};
async function l(a) {
  let n = a.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(n))
    throw new r(401, "login_required", "Login diperlukan.");
  let e = await fetch(`${y}/auth/v1/user`, {
    headers: { apikey: A || b, Authorization: n },
    signal: AbortSignal.timeout(1e4),
  });
  if (!e.ok)
    throw new r(
      e.status >= 500 ? 503 : 401,
      "invalid_session",
      "Sesi login tidak valid atau layanan login belum tersedia.",
    );
  let t = await e.json();
  if (typeof t?.id != "string" || !t.id)
    throw new r(401, "invalid_session", "Sesi login tidak valid.");
  return t.id;
}
async function p(a) {
  if (
    !(a.headers.get("Content-Type") ?? "")
      .toLowerCase()
      .startsWith("application/json")
  )
    throw new r(415, "invalid_content_type", "Gunakan JSON.");
  let n = a.body?.getReader();
  if (!n) throw new r(400, "invalid_json", "Permintaan kosong.");
  let e = new TextDecoder(),
    t = "",
    o = 0;
  try {
    for (;;) {
      let i = await n.read();
      if (i.done) break;
      if (((o += i.value.byteLength), o > 32768))
        throw (
          await n.cancel(),
          new r(413, "body_too_large", "Permintaan terlalu besar.")
        );
      t += e.decode(i.value, { stream: !0 });
    }
    t += e.decode();
  } finally {
    n.releaseLock();
  }
  try {
    let i = JSON.parse(t);
    if (i && typeof i == "object" && !Array.isArray(i)) return i;
  } catch {}
  throw new r(400, "invalid_json", "Permintaan JSON tidak valid.");
}
var f = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  k =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "",
  u = `${f}/functions/v1/tiktok-oauth/callback/`,
  v = ["video.list", "comment.list", "comment.list.manage"],
  S = "connected-v1",
  m = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Cache-Control": "no-store",
    "X-Flowgen-TikTok-Revision": S,
  };
function s(a, n = 200) {
  return new Response(JSON.stringify(a), {
    status: n,
    headers: { ...m, "Content-Type": "application/json" },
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
function _(a) {
  return a instanceof r
    ? s({ error: a.message, code: a.code }, a.status)
    : s(
        {
          error:
            "Layanan belum tersedia. Periksa status; jangan ulangi kiriman belum pasti.",
          code: "unavailable",
        },
        503,
      );
}
async function d(a, n = null, e = {}) {
  let t = await fetch(`${f}/rest/v1/rpc/tiktok_runtime`, {
      method: "POST",
      headers: {
        apikey: k,
        Authorization: `Bearer ${k}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ p_action: a, p_uid: n, p_data: e }),
      signal: AbortSignal.timeout(1e4),
      redirect: "error",
    }),
    o = await t.json().catch(() => null);
  if (!t.ok) {
    let i =
      Object.keys(g).find((w) => o?.message === w) || "database_unavailable";
    throw new r(
      i === "staff_required" || i === "not_owner"
        ? 403
        : i === "database_unavailable"
          ? 503
          : 409,
      i,
      g[i] || "Penyimpanan belum tersedia. Muat ulang status.",
    );
  }
  return o;
}
function h(a, n) {
  try {
    if (
      typeof a != "string" ||
      a.length > 4096 ||
      typeof n != "string" ||
      !/^[a-zA-Z0-9_-]{1,100}$/.test(n)
    )
      throw 0;
    let e = new URL(a);
    if (
      e.protocol !== "https:" ||
      e.hostname !== "www.tiktok.com" ||
      !/^\/v2\/auth\/authorize\/?$/.test(e.pathname) ||
      e.username ||
      e.password ||
      e.port ||
      e.hash ||
      e.searchParams.getAll("redirect_uri").length !== 1 ||
      e.searchParams.get("redirect_uri") !== u ||
      ![
        e.searchParams.get("client_key"),
        e.searchParams.get("client_id"),
      ].includes(n) ||
      [...e.searchParams.keys()].some((t) =>
        /secret|token|code_verifier/i.test(t),
      )
    )
      throw 0;
    for (let t of v)
      if (!(e.searchParams.get("scope") || "").split(/[ ,]+/).includes(t))
        throw 0;
    return (e.searchParams.delete("state"), e);
  } catch {
    throw new r(
      400,
      "invalid_authorize_url",
      "Gunakan TikTok account holder authorization URL dari My Apps dengan App ID, scope, dan callback FLOWGEN yang sesuai.",
    );
  }
}
async function T(a) {
  if (a.method === "OPTIONS") return new Response("ok", { headers: m });
  if (a.method !== "POST") return s({ error: "Method not allowed" }, 405);
  try {
    let n = await l(a);
    const blocked = await assertAccountActive(y, b, n, s);
    if (blocked) return blocked;
    let e = await p(a);
    switch (e.action) {
      case "admin_read":
        return s({ ok: !0, ...(await d("admin_read", n)), callback: u });
      case "admin_save": {
        await d("admin_read", n);
        let t = e.enabled === !0,
          o = typeof e.client_id == "string" ? e.client_id.trim() : "",
          i = typeof e.authorize_url == "string" ? e.authorize_url.trim() : "";
        if (((t || i) && h(i, o), o && !/^[a-zA-Z0-9_-]{1,100}$/.test(o)))
          throw new r(400, "invalid_app", "App ID tidak valid.");
        if (
          e.client_secret !== void 0 &&
          (typeof e.client_secret != "string" ||
            e.client_secret.length > 1e3 ||
            /\s/.test(e.client_secret))
        )
          throw new r(400, "invalid_secret", "Secret tidak valid.");
        return s({
          ok: !0,
          ...(await d("admin_save", n, {
            enabled: t,
            client_id: o,
            authorize_url: i,
            client_secret: e.client_secret || "",
            approved: e.approved === !0,
          })),
          callback: u,
        });
      }
      default:
        return s({ error: "Unsupported action" }, 400);
    }
  } catch (n) {
    return _(n);
  }
}
Deno.serve(T);
export { T as handleRequest };
