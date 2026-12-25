// Ditarik dari produksi Supabase (project FlowGen) pada 2026-12-25.
// Sumber asli function ini sebelumnya tidak ada di repo; yang ter-deploy adalah
// bundle hasil build, jadi file ini adalah bundle tersebut yang dirapikan
// formatnya (prettier) tanpa perubahan perilaku. Nama variabel ter-minify.
// JANGAN deploy ulang file ini membabi buta: tulis ulang dari sumber yang
// bersih lebih dulu, atau deploy persis seperti ini setelah review.
// verify_jwt produksi: false (lihat supabase/config.toml).
// Cek ban/suspend ditambahkan 2026-12-25: handler ini ber-JWT user
// (Authorization Bearer divalidasi ke /auth/v1/user), jadi
// assertAccountActive dipanggil setelah autentikasi user, sebelum aksi
// generate/send/reconcile. Deploy menyertakan _shared/account-status.ts.
import { assertAccountActive } from "../_shared/account-status.ts";
var m = (e) => Deno.env.get(e) ?? "",
  N = m("SUPABASE_URL").replace(/\/+$/, ""),
  U =
    JSON.parse(m("SUPABASE_SECRET_KEYS") || "{}").default ||
    m("SUPABASE_SERVICE_ROLE_KEY"),
  B =
    JSON.parse(m("SUPABASE_PUBLISHABLE_KEYS") || "{}").default ||
    m("SUPABASE_ANON_KEY");
var t = class extends Error {
  status;
  code;
  constructor(a, n, o) {
    (super(o), (this.status = a), (this.code = n));
  }
};
async function h(e) {
  let a = e.headers.get("Authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(a))
    throw new t(401, "login_required", "Login diperlukan.");
  let n = await fetch(`${N}/auth/v1/user`, {
    headers: { apikey: B || U, Authorization: a },
    signal: AbortSignal.timeout(1e4),
  });
  if (!n.ok)
    throw new t(
      n.status >= 500 ? 503 : 401,
      "invalid_session",
      "Sesi login tidak valid atau layanan login belum tersedia.",
    );
  let o = await n.json();
  if (typeof o?.id != "string" || !o.id)
    throw new t(401, "invalid_session", "Sesi login tidak valid.");
  return o.id;
}
async function w(e) {
  if (
    !(e.headers.get("Content-Type") ?? "")
      .toLowerCase()
      .startsWith("application/json")
  )
    throw new t(415, "invalid_content_type", "Gunakan JSON.");
  let a = e.body?.getReader();
  if (!a) throw new t(400, "invalid_json", "Permintaan kosong.");
  let n = new TextDecoder(),
    o = "",
    r = 0;
  try {
    for (;;) {
      let i = await a.read();
      if (i.done) break;
      if (((r += i.value.byteLength), r > 32768))
        throw (
          await a.cancel(),
          new t(413, "body_too_large", "Permintaan terlalu besar.")
        );
      o += n.decode(i.value, { stream: !0 });
    }
    o += n.decode();
  } finally {
    a.releaseLock();
  }
  try {
    let i = JSON.parse(o);
    if (i && typeof i == "object" && !Array.isArray(i)) return i;
  } catch {}
  throw new t(400, "invalid_json", "Permintaan JSON tidak valid.");
}
var x = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  S =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "",
  H = `${x}/functions/v1/tiktok-oauth/callback/`,
  T = ["video.list", "comment.list", "comment.list.manage"],
  $ = "connected-v1",
  y = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Cache-Control": "no-store",
    "X-Flowgen-TikTok-Revision": $,
  };
function p(e, a = 200) {
  return new Response(JSON.stringify(e), {
    status: a,
    headers: { ...y, "Content-Type": "application/json" },
  });
}
var k = {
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
function P(e) {
  return e instanceof t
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
async function b(e, a = null, n = {}) {
  let o = await fetch(`${x}/rest/v1/rpc/tiktok_runtime`, {
      method: "POST",
      headers: {
        apikey: S,
        Authorization: `Bearer ${S}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ p_action: e, p_uid: a, p_data: n }),
      signal: AbortSignal.timeout(1e4),
      redirect: "error",
    }),
    r = await o.json().catch(() => null);
  if (!o.ok) {
    let i =
      Object.keys(k).find((c) => r?.message === c) || "database_unavailable";
    throw new t(
      i === "staff_required" || i === "not_owner"
        ? 403
        : i === "database_unavailable"
          ? 503
          : 409,
      i,
      k[i] || "Penyimpanan belum tersedia. Muat ulang status.",
    );
  }
  return r;
}
var j = (e) =>
    typeof e == "string" &&
    /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(e),
  f = (e) => typeof e == "string" && /^\d{1,25}$/.test(e);
async function D() {
  return await b("configuration");
}
function L(e) {
  if (!e.enabled || !e.client_secret || !e.client_id)
    throw new t(409, "not_configured", k.not_configured);
}
async function g(e, a = "", n = {}, o = !1, r) {
  let i = new URL(`https://business-api.tiktok.com/open_api/v1.3/${e}/`);
  if (!o)
    for (let [d, u] of Object.entries(n))
      u !== void 0 &&
        i.searchParams.set(
          d,
          typeof u == "object" ? JSON.stringify(u) : String(u),
        );
  let c;
  try {
    c = await fetch(i, {
      method: o ? "POST" : "GET",
      headers: {
        ...(a ? { "Access-Token": a } : {}),
        "Content-Type": "application/json",
      },
      body: o ? JSON.stringify(n) : void 0,
      signal: r
        ? AbortSignal.any([r, AbortSignal.timeout(1e4)])
        : AbortSignal.timeout(1e4),
      redirect: "error",
    });
  } catch {
    throw new t(
      504,
      "tiktok_uncertain",
      "Respons TikTok belum terkonfirmasi. Periksa status sebelum mencoba kembali.",
    );
  }
  let s;
  try {
    s = await c.json();
  } catch {
    throw new t(502, "tiktok_uncertain", "Respons TikTok tidak valid.");
  }
  if (!c.ok || s?.code !== 0) {
    let d = c.status < 500 && typeof s?.code == "number" && s.code !== 0;
    throw new t(
      c.status === 429 ? 429 : 502,
      d ? "tiktok_rejected" : "tiktok_uncertain",
      `TikTok belum menerima permintaan${d ? ` (kode ${s.code})` : ""}. Periksa izin/akun atau coba nanti.`,
    );
  }
  if (!s.data || typeof s.data != "object")
    throw new t(502, "tiktok_uncertain", "Respons TikTok belum lengkap.");
  return s.data;
}
function J(e) {
  let a =
    typeof e?.scope == "string" ? e.scope.split(/[ ,]+/).filter(Boolean) : [];
  if (!T.every((n) => a.includes(n)))
    throw new t(409, "missing_scope", k.missing_scope);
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
    throw new t(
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
    scopes: a,
    display_name: "Akun TikTok terotorisasi",
    username: "",
  };
}
async function O(e, a, n) {
  let o = crypto.randomUUID(),
    r = await b("acquire", e, { connection_id: a, lease: o });
  ((r.lease = o), (r.signal = AbortSignal.timeout(1e5)));
  try {
    if (
      Date.parse(r.refresh_expires_at) <= Date.now() ||
      !T.every((i) => r.scopes.includes(i))
    )
      throw new t(
        409,
        "reauthorize",
        "Otorisasi kedaluwarsa/kurang lengkap. Hubungkan ulang akun.",
      );
    if (Date.parse(r.expires_at) <= Date.now() + 12e4)
      try {
        let i = await D();
        L(i);
        let c = J(
          await g(
            "tt_user/oauth2/refresh_token",
            "",
            {
              client_id: i.client_id,
              client_secret: i.client_secret,
              grant_type: "refresh_token",
              refresh_token: r.refresh_token,
            },
            !0,
            r.signal,
          ),
        );
        if (c.open_id !== r.open_id) throw new Error("identity mismatch");
        (await l(r, "token_save", c), (r.access_token = c.access_token));
      } catch {
        throw new t(
          409,
          "reauthorize",
          "Pembaruan token belum berhasil. Otomatisasi dijeda; hubungkan ulang akun.",
        );
      }
    return await n(r);
  } catch (i) {
    throw (
      i instanceof t &&
        ["reauthorize", "missing_scope", "tiktok_rejected"].includes(i.code) &&
        (await l(r, "attention", { error: i.message }).catch(() => {})),
      i
    );
  } finally {
    await l(r, "release").catch(() => {});
  }
}
function l(e, a, n = {}) {
  return b(a, e.user_id, { ...n, connection_id: e.id, lease: e.lease });
}
function R(e) {
  if (e != null) {
    if (typeof e != "number" || !Number.isSafeInteger(e) || e < 0)
      throw new t(400, "invalid_cursor", "Cursor tidak valid.");
    return e;
  }
}
function E(e, a) {
  return (
    f(e?.comment_id) &&
    e.video_id === a &&
    !e.parent_comment_id &&
    e.owner === !1 &&
    e.status === "PUBLIC" &&
    typeof e.text == "string" &&
    e.text.trim().length > 0 &&
    e.text.length <= 2e3 &&
    /^\d{1,12}$/.test(String(e.create_time)) &&
    Number(e.create_time) > 0
  );
}
function _(e) {
  return (
    typeof e == "string" &&
    !!e.trim() &&
    Array.from(e.trim()).length <= 300 &&
    !/[\u0000-\u001f\u007f]/u.test(e)
  );
}
async function A(e, a) {
  let o = (
    await g(
      "business/comment/list",
      e.access_token,
      {
        business_id: e.open_id,
        video_id: a.video_id,
        comment_ids: [a.comment_id],
        status: "PUBLIC",
      },
      !1,
      e.signal,
    )
  ).comments?.find((c) => c.comment_id === a.comment_id);
  if (!E(o, a.video_id) || o.text !== a.comment_text)
    throw new t(
      409,
      "comment_changed",
      "Komentar hilang, tersembunyi, atau berubah. Balasan tidak dikirim.",
    );
  let r = [],
    i = 0;
  for (let c = 0; c < 3; c++) {
    let s = await g(
      "business/comment/reply/list",
      e.access_token,
      {
        business_id: e.open_id,
        video_id: a.video_id,
        comment_id: a.comment_id,
        status: "ALL",
        max_count: 30,
        cursor: i,
        sort_field: "create_time",
        sort_order: "desc",
      },
      !1,
      e.signal,
    );
    if (!Array.isArray(s.comments))
      throw new t(
        502,
        "invalid_replies",
        "Daftar balasan belum dapat dipastikan.",
      );
    if (
      (r.push(
        ...s.comments.filter(
          (u) =>
            u.owner === !0 &&
            u.parent_comment_id === a.comment_id &&
            f(u.comment_id),
        ),
      ),
      s.has_more === !1)
    )
      return r;
    let d = R(s.cursor);
    if (d === void 0 || d === i) break;
    i = d;
  }
  throw new t(
    409,
    "replies_incomplete",
    "Daftar balasan belum lengkap. Periksa TikTok; pengiriman diblokir.",
  );
}
async function v(e, a, n, o, r = !1) {
  if (!_(n)) throw new t(400, "invalid_reply", k.invalid_reply);
  if ((await A(e, a)).length)
    throw new t(
      409,
      "owner_replied",
      "Pemilik akun sudah membalas komentar ini. Tidak dikirim lagi.",
    );
  let c = await l(e, "begin_send", {
      job_id: a.id,
      text: n.trim(),
      automatic: o,
      safe: r,
      confirmed: !o,
    }),
    s;
  try {
    if (
      ((s = await g(
        "business/comment/reply/create",
        e.access_token,
        { business_id: e.open_id, ...c },
        !0,
        e.signal,
      )),
      !f(s.comment_id) ||
        s.parent_comment_id !== a.comment_id ||
        s.video_id !== a.video_id)
    )
      throw new Error("unconfirmed");
  } catch (d) {
    let u = d instanceof t && d.code === "tiktok_rejected";
    throw (
      await l(e, "finish_send", {
        job_id: a.id,
        state: u ? "failed" : "uncertain",
        note: u
          ? "TikTok menolak kiriman. Tidak dicoba ulang otomatis."
          : "Hasil kirim belum pasti. Gunakan Periksa hasil; jangan kirim ulang.",
      }).catch(() => {}),
      d
    );
  }
  return (
    await l(e, "finish_send", {
      job_id: a.id,
      state: "sent",
      reply_id: s.comment_id,
      note: "Dikonfirmasi API TikTok. Visibilitas tetap mengikuti moderasi TikTok.",
    }),
    { sent: !0 }
  );
}
var K = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  z =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "";
async function C(e, a) {
  if (!["queued", "review", "failed"].includes(a.state))
    throw new t(409, "already_processed", "Komentar sudah diproses.");
  let n = await fetch(`${K}/functions/v1/tiktok-reply-ai`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-flowgen-internal": z },
      body: JSON.stringify({
        user_id: e.user_id,
        connection_id: e.id,
        lease: e.lease,
        job_id: a.id,
      }),
      signal: AbortSignal.any([e.signal, AbortSignal.timeout(7e4)]),
      redirect: "error",
    }),
    o = await n.json();
  if (!n.ok || !_(o.text))
    throw new t(
      n.status >= 400 ? n.status : 502,
      "ai_failed",
      "AI belum menghasilkan balasan. Periksa model/kuota; komentar menunggu tinjauan, tanpa kiriman.",
    );
  return { text: o.text, safe: o.safe === !0 };
}
async function I(e, a) {
  if (a.state !== "uncertain")
    throw new t(
      409,
      "already_processed",
      "Hanya hasil belum pasti yang perlu diperiksa.",
    );
  let o = (await A(e, a)).find(
    (r) =>
      r.text === a.reply_text &&
      Number(r.create_time) >= Date.parse(a.send_started_at) / 1e3 - 10 &&
      f(r.comment_id),
  );
  return o
    ? (await l(e, "reconcile", { job_id: a.id, reply_id: o.comment_id }),
      { confirmed: !0 })
    : {
        confirmed: !1,
        message:
          "Belum ditemukan balasan yang cocok. Tidak dikirim ulang; periksa langsung di TikTok.",
      };
}
async function q(e) {
  if (e.method === "OPTIONS") return new Response("ok", { headers: y });
  if (e.method !== "POST") return p({ error: "Method not allowed" }, 405);
  try {
    let a = await h(e);
    const blocked = await assertAccountActive(N, U, a, p);
    if (blocked) return blocked;
    let n = await w(e);
    if (
      !j(n.job_id) ||
      !["generate", "send", "reconcile"].includes(String(n.action))
    )
      throw new t(400, "invalid_action", "Aksi atau komentar tidak valid.");
    if (n.action === "send" && (n.confirmed !== !0 || !_(n.text)))
      throw new t(
        400,
        "review_required",
        "Periksa dan konfirmasi balasan 1\u2013300 karakter.",
      );
    if (n.action === "generate" && n.consent !== !0)
      throw new t(
        400,
        "consent_required",
        "Setujui pemrosesan komentar oleh AI.",
      );
    let o = await O(a, null, async (r) => {
      let i = await l(r, "job_get", { job_id: n.job_id });
      return n.action === "generate"
        ? (await C(r, i), { generated: !0 })
        : n.action === "reconcile"
          ? await I(r, i)
          : await v(r, i, n.text.trim(), !1);
    });
    return p({ ok: !0, ...o });
  } catch (a) {
    return P(a);
  }
}
Deno.serve(q);
export { q as handleRequest };
