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

var l = (e) => Deno.env.get(e) ?? "",
  N = l("SUPABASE_URL").replace(/\/+$/, ""),
  v =
    JSON.parse(l("SUPABASE_SECRET_KEYS") || "{}").default ||
    l("SUPABASE_SERVICE_ROLE_KEY"),
  J =
    JSON.parse(l("SUPABASE_PUBLISHABLE_KEYS") || "{}").default ||
    l("SUPABASE_ANON_KEY");
var E = [
    "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
    "@cf/aisingapore/gemma-sea-lion-v4-27b-it",
    "@cf/meta/llama-4-scout-17b-16e-instruct",
  ],
  o = class extends Error {
    status;
    code;
    constructor(n, a, i) {
      (super(i), (this.status = n), (this.code = a));
    }
  };
async function b(e, n) {
  let a = await fetch(`${N}/rest/v1/${e}`, {
    method: n === void 0 ? "GET" : "POST",
    headers: {
      apikey: v,
      Authorization: `Bearer ${v}`,
      "Content-Type": "application/json",
    },
    body: n === void 0 ? void 0 : JSON.stringify(n),
    signal: AbortSignal.timeout(1e4),
  });
  if (!a.ok)
    throw new o(
      503,
      "database_unavailable",
      "Layanan draf belum tersedia. Coba lagi nanti.",
    );
  return await a.json();
}
async function A(e) {
  let n = e.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(n))
    throw new o(401, "login_required", "Login diperlukan.");
  let a = await fetch(`${N}/auth/v1/user`, {
    headers: { apikey: J || v, Authorization: n },
    signal: AbortSignal.timeout(1e4),
  });
  if (!a.ok)
    throw new o(
      a.status >= 500 ? 503 : 401,
      "invalid_session",
      "Sesi login tidak valid atau layanan login belum tersedia.",
    );
  let i = await a.json();
  if (typeof i?.id != "string" || !i.id)
    throw new o(401, "invalid_session", "Sesi login tidak valid.");
  return i.id;
}
async function S(e) {
  if (
    !(e.headers.get("Content-Type") ?? "")
      .toLowerCase()
      .startsWith("application/json")
  )
    throw new o(415, "invalid_content_type", "Gunakan JSON.");
  let n = e.body?.getReader();
  if (!n) throw new o(400, "invalid_json", "Permintaan kosong.");
  let a = new TextDecoder(),
    i = "",
    r = 0;
  try {
    for (;;) {
      let t = await n.read();
      if (t.done) break;
      if (((r += t.value.byteLength), r > 32768))
        throw (
          await n.cancel(),
          new o(413, "body_too_large", "Permintaan terlalu besar.")
        );
      i += a.decode(t.value, { stream: !0 });
    }
    i += a.decode();
  } finally {
    n.releaseLock();
  }
  try {
    let t = JSON.parse(i);
    if (t && typeof t == "object" && !Array.isArray(t)) return t;
  } catch {}
  throw new o(400, "invalid_json", "Permintaan JSON tidak valid.");
}
function D(e) {
  return e
    .filter(
      (n) =>
        typeof n.code == "string" &&
        n.code.startsWith("@cf/") &&
        n.config?.removed !== !0 &&
        (Array.isArray(n.config?.capabilities)
          ? n.config.capabilities
          : [n.category]
        ).includes("llm") &&
        !/guard|embedding|classifier|\blora\b|coder|phonellm/i.test(n.code),
    )
    .sort((n, a) => {
      let i = (r) => {
        let t = E.indexOf(r);
        return t < 0 ? E.length : t;
      };
      return i(n.code) - i(a.code) || n.code.localeCompare(a.code);
    })
    .map((n) => ({ code: n.code, name: n.name || n.code }));
}
async function I() {
  let e = (
    await b("providers?select=id,is_active,config&code=eq.cloudflare&limit=1")
  )?.[0];
  if (!e?.is_active)
    return {
      models: [],
      key: "",
      account: "",
      reason:
        "Provider Cloudflare belum aktif. Admin perlu mengaturnya di Admin Center \u2192 Provider.",
    };
  let n = String(e.config?.account_id ?? "").trim(),
    a = (
      await b(
        `provider_secrets?select=api_token&provider_id=eq.${encodeURIComponent(e.id)}&limit=1`,
      )
    )?.[0],
    i = String(a?.api_token ?? "").trim();
  if (!/^[a-f0-9]{32}$/i.test(n) || !i)
    return {
      models: [],
      key: "",
      account: "",
      reason: "Konfigurasi provider AI belum lengkap. Hubungi admin.",
    };
  let r = await b(
      `models?select=code,name,category,config&provider_id=eq.${encodeURIComponent(e.id)}&is_active=eq.true`,
    ),
    t = D(Array.isArray(r) ? r : []);
  return {
    models: t,
    key: i,
    account: n,
    reason: t.length
      ? ""
      : "Belum ada model LLM yang cocok dan ON di Admin Center \u2192 Provider.",
  };
}
var p = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  U =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "",
  z = `${p}/functions/v1/tiktok-oauth/callback/`,
  T = ["video.list", "comment.list", "comment.list.manage"],
  K = "connected-v1",
  x = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Cache-Control": "no-store",
    "X-Flowgen-TikTok-Revision": K,
  };
function u(e, n = 200) {
  return new Response(JSON.stringify(e), {
    status: n,
    headers: { ...x, "Content-Type": "application/json" },
  });
}
var f = {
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
function $(e) {
  return e instanceof o
    ? u({ error: e.message, code: e.code }, e.status)
    : u(
        {
          error:
            "Layanan belum tersedia. Periksa status; jangan ulangi kiriman belum pasti.",
          code: "unavailable",
        },
        503,
      );
}
async function c(e, n = null, a = {}) {
  let i = await fetch(`${p}/rest/v1/rpc/tiktok_runtime`, {
      method: "POST",
      headers: {
        apikey: U,
        Authorization: `Bearer ${U}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ p_action: e, p_uid: n, p_data: a }),
      signal: AbortSignal.timeout(1e4),
      redirect: "error",
    }),
    r = await i.json().catch(() => null);
  if (!i.ok) {
    let t =
      Object.keys(f).find((s) => r?.message === s) || "database_unavailable";
    throw new o(
      t === "staff_required" || t === "not_owner"
        ? 403
        : t === "database_unavailable"
          ? 503
          : 409,
      t,
      f[t] || "Penyimpanan belum tersedia. Muat ulang status.",
    );
  }
  return r;
}
async function _(e) {
  return Array.from(
    new Uint8Array(
      await crypto.subtle.digest("SHA-256", new TextEncoder().encode(e)),
    ),
    (n) => n.toString(16).padStart(2, "0"),
  ).join("");
}
function L() {
  return Array.from(crypto.getRandomValues(new Uint8Array(32)), (e) =>
    e.toString(16).padStart(2, "0"),
  ).join("");
}
var h = (e) => typeof e == "string" && /^[a-f0-9]{64}$/.test(e);
var P = (e) => typeof e == "string" && /^\d{1,25}$/.test(e);
function B(e, n) {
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
      a.searchParams.get("redirect_uri") !== z ||
      ![
        a.searchParams.get("client_key"),
        a.searchParams.get("client_id"),
      ].includes(n) ||
      [...a.searchParams.keys()].some((i) =>
        /secret|token|code_verifier/i.test(i),
      )
    )
      throw 0;
    for (let i of T)
      if (!(a.searchParams.get("scope") || "").split(/[ ,]+/).includes(i))
        throw 0;
    return (a.searchParams.delete("state"), a);
  } catch {
    throw new o(
      400,
      "invalid_authorize_url",
      "Gunakan TikTok account holder authorization URL dari My Apps dengan App ID, scope, dan callback FLOWGEN yang sesuai.",
    );
  }
}
async function w() {
  return await c("configuration");
}
function j(e) {
  if (!e.enabled || !e.client_secret || !e.client_id)
    throw new o(409, "not_configured", f.not_configured);
}
async function y(e, n = "", a = {}, i = !1, r) {
  let t = new URL(`https://business-api.tiktok.com/open_api/v1.3/${e}/`);
  if (!i)
    for (let [m, k] of Object.entries(a))
      k !== void 0 &&
        t.searchParams.set(
          m,
          typeof k == "object" ? JSON.stringify(k) : String(k),
        );
  let s;
  try {
    s = await fetch(t, {
      method: i ? "POST" : "GET",
      headers: {
        ...(n ? { "Access-Token": n } : {}),
        "Content-Type": "application/json",
      },
      body: i ? JSON.stringify(a) : void 0,
      signal: r
        ? AbortSignal.any([r, AbortSignal.timeout(1e4)])
        : AbortSignal.timeout(1e4),
      redirect: "error",
    });
  } catch {
    throw new o(
      504,
      "tiktok_uncertain",
      "Respons TikTok belum terkonfirmasi. Periksa status sebelum mencoba kembali.",
    );
  }
  let d;
  try {
    d = await s.json();
  } catch {
    throw new o(502, "tiktok_uncertain", "Respons TikTok tidak valid.");
  }
  if (!s.ok || d?.code !== 0) {
    let m = s.status < 500 && typeof d?.code == "number" && d.code !== 0;
    throw new o(
      s.status === 429 ? 429 : 502,
      m ? "tiktok_rejected" : "tiktok_uncertain",
      `TikTok belum menerima permintaan${m ? ` (kode ${d.code})` : ""}. Periksa izin/akun atau coba nanti.`,
    );
  }
  if (!d.data || typeof d.data != "object")
    throw new o(502, "tiktok_uncertain", "Respons TikTok belum lengkap.");
  return d.data;
}
function q(e) {
  let n =
    typeof e?.scope == "string" ? e.scope.split(/[ ,]+/).filter(Boolean) : [];
  if (!T.every((a) => n.includes(a)))
    throw new o(409, "missing_scope", f.missing_scope);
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
    throw new o(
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
async function O(e, n, a) {
  let i = crypto.randomUUID(),
    r = await c("acquire", e, { connection_id: n, lease: i });
  ((r.lease = i), (r.signal = AbortSignal.timeout(1e5)));
  try {
    if (
      Date.parse(r.refresh_expires_at) <= Date.now() ||
      !T.every((t) => r.scopes.includes(t))
    )
      throw new o(
        409,
        "reauthorize",
        "Otorisasi kedaluwarsa/kurang lengkap. Hubungkan ulang akun.",
      );
    if (Date.parse(r.expires_at) <= Date.now() + 12e4)
      try {
        let t = await w();
        j(t);
        let s = q(
          await y(
            "tt_user/oauth2/refresh_token",
            "",
            {
              client_id: t.client_id,
              client_secret: t.client_secret,
              grant_type: "refresh_token",
              refresh_token: r.refresh_token,
            },
            !0,
            r.signal,
          ),
        );
        if (s.open_id !== r.open_id) throw new Error("identity mismatch");
        (await g(r, "token_save", s), (r.access_token = s.access_token));
      } catch {
        throw new o(
          409,
          "reauthorize",
          "Pembaruan token belum berhasil. Otomatisasi dijeda; hubungkan ulang akun.",
        );
      }
    return await a(r);
  } catch (t) {
    throw (
      t instanceof o &&
        ["reauthorize", "missing_scope", "tiktok_rejected"].includes(t.code) &&
        (await g(r, "attention", { error: t.message }).catch(() => {})),
      t
    );
  } finally {
    await g(r, "release").catch(() => {});
  }
}
function g(e, n, a = {}) {
  return c(n, e.user_id, { ...a, connection_id: e.id, lease: e.lease });
}
function R(e) {
  if (e != null) {
    if (typeof e != "number" || !Number.isSafeInteger(e) || e < 0)
      throw new o(400, "invalid_cursor", "Cursor tidak valid.");
    return e;
  }
}
function M(e) {
  try {
    let n = new URL(String(e));
    return n.protocol === "https:" &&
      ["www.tiktok.com", "tiktok.com"].includes(n.hostname) &&
      !n.username &&
      !n.password &&
      !n.port
      ? n.origin + n.pathname
      : "";
  } catch {
    return "";
  }
}
async function C(e, n, a) {
  let i = await y(
    "business/video/list",
    e.access_token,
    {
      business_id: e.open_id,
      fields: ["item_id", "caption", "share_url", "create_time"],
      max_count: 20,
      cursor: n,
      ...(a ? { filters: { video_ids: a } } : {}),
    },
    !1,
    e.signal,
  );
  if (!Array.isArray(i.videos))
    throw new o(502, "invalid_posts", "Daftar postingan TikTok tidak valid.");
  let r = i.videos
    .filter((t) => P(t.item_id))
    .map((t) => ({
      id: t.item_id,
      caption: typeof t.caption == "string" ? t.caption.slice(0, 2e3) : "",
      share_url: M(t.share_url),
    }));
  return (
    await g(e, "cache_posts", { posts: r }),
    { posts: r, has_more: i.has_more === !0, cursor: R(i.cursor) ?? null }
  );
}
async function G(e) {
  if (e.method === "OPTIONS") return new Response("ok", { headers: x });
  try {
    if (!p) throw new o(503, "not_configured", "Layanan belum dikonfigurasi.");
    if (e.method !== "POST") return u({ error: "Method not allowed" }, 405);
    let n = await A(e);
    const blocked = await assertAccountActive(N, v, n, u);
    if (blocked) return blocked;
    let a = await S(e);
    switch (a.action) {
      case "status":
        return u({ ok: !0, ...(await c("status", n)) });
      case "connect_begin": {
        if (!h(a.proof_hash))
          throw new o(400, "invalid_proof", "Mulai dari FLOWGEN.");
        let i = await w();
        (j(i), B(i.authorize_url, i.client_id));
        let r = L();
        return (
          await c("oauth_create", n, {
            state_hash: await _(r),
            proof_hash: a.proof_hash,
          }),
          u({ ok: !0, url: `${p}/functions/v1/tiktok-oauth/start/?state=${r}` })
        );
      }
      case "connect_complete": {
        if (!h(a.ticket) || !h(a.proof))
          throw new o(
            400,
            "invalid_proof",
            "Selesaikan otorisasi dari perangkat semula.",
          );
        return (
          await c("oauth_complete", n, {
            ticket_hash: await _(a.ticket),
            proof_hash: await _(a.proof),
          }),
          u({ ok: !0 })
        );
      }
      case "disconnect": {
        if (a.confirmed !== !0)
          throw new o(
            400,
            "confirmation_required",
            "Konfirmasi putus koneksi.",
          );
        await c("pause", n);
        let i = await w(),
          r = await c("disconnect", n),
          t = !1;
        try {
          (await y(
            "tt_user/oauth2/revoke",
            "",
            {
              client_id: i.client_id,
              client_secret: i.client_secret,
              access_token: r.access_token,
            },
            !0,
          ),
            (t = !0));
        } catch {}
        return u({
          ok: !0,
          revoked: t,
          message: t
            ? "Koneksi dihapus dan otorisasi dicabut."
            : "Data lokal dihapus. Revoke belum pasti; cabut akses FLOWGEN di TikTok.",
        });
      }
      case "posts":
        return u({ ok: !0, ...(await O(n, null, (i) => C(i, R(a.cursor)))) });
      case "campaign_save": {
        if (
          !Array.isArray(a.video_ids) ||
          a.video_ids.length < 1 ||
          a.video_ids.length > 3 ||
          !a.video_ids.every(P) ||
          !["auto", "review"].includes(String(a.mode)) ||
          !["friendly", "casual", "professional"].includes(String(a.tone)) ||
          !["id", "en", "auto"].includes(String(a.language)) ||
          typeof a.brand_facts != "string" ||
          a.brand_facts.length > 3e3 ||
          !Number.isInteger(a.daily_limit) ||
          Number(a.daily_limit) < 1 ||
          Number(a.daily_limit) > 30 ||
          a.consent !== !0
        )
          throw new o(
            400,
            "invalid_campaign",
            "Lengkapi postingan, model, batas 1\u201330 dan persetujuan.",
          );
        if (
          a.mode === "auto" &&
          (a.auto_consent !== !0 || a.brand_facts.trim().length < 10)
        )
          throw new o(
            400,
            "automatic_consent_required",
            "Isi fakta produk dan setujui pengiriman otomatis.",
          );
        if (!(await I()).models.some((r) => r.code === a.model))
          throw new o(
            400,
            "model_not_allowed",
            "Pilih model AI aktif dari Provider.",
          );
        return (
          await O(n, null, async (r) => {
            let t = await C(r, void 0, a.video_ids);
            if (!a.video_ids.every((s) => t.posts.some((d) => d.id === s)))
              throw new o(
                403,
                "post_not_owned",
                "Postingan bukan milik akun ini.",
              );
            await c("campaign_save", n, { ...a, connection_id: r.id });
          }),
          u({ ok: !0 })
        );
      }
      case "pause":
      case "request_sync":
        return (await c(a.action, n), u({ ok: !0 }));
      case "skip": {
        if (typeof a.job_id != "string")
          throw new o(400, "invalid_job", "Komentar tidak valid.");
        return (await c("skip", n, { job_id: a.job_id }), u({ ok: !0 }));
      }
      default:
        throw new o(400, "unsupported_action", "Aksi tidak didukung.");
    }
  } catch (n) {
    return $(n);
  }
}
Deno.serve(G);
export { G as handleRequest };
