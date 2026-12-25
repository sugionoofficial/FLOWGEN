// Ditarik dari produksi Supabase (project FlowGen) pada 2026-12-25.
// Sumber asli function ini sebelumnya tidak ada di repo; yang ter-deploy adalah
// bundle hasil build, jadi file ini adalah bundle tersebut yang dirapikan
// formatnya (prettier) tanpa perubahan perilaku. Nama variabel ter-minify.
// JANGAN deploy ulang file ini membabi buta: tulis ulang dari sumber yang
// bersih lebih dulu, atau deploy persis seperti ini setelah review.
// verify_jwt produksi: false (lihat supabase/config.toml).
// Cek ban/suspend (2026-12-25): tidak berlaku di sini. Function ini jalur
// sistem berticket: handler hanya menerima POST {ticket} 64 hex lalu
// menukarnya via RPC claim_tiktok_worker_ticket (service-role) menjadi
// user_id/connection_id; tidak ada Authorization/JWT user yang dibaca.
// Ban ditegakkan di function user-facing yang memicu pekerjaan ini,
// bukan di worker.
var k = (e) => Deno.env.get(e) ?? "",
  Y = k("SUPABASE_URL").replace(/\/+$/, ""),
  F =
    JSON.parse(k("SUPABASE_SECRET_KEYS") || "{}").default ||
    k("SUPABASE_SERVICE_ROLE_KEY"),
  W =
    JSON.parse(k("SUPABASE_PUBLISHABLE_KEYS") || "{}").default ||
    k("SUPABASE_ANON_KEY");
var o = class extends Error {
  status;
  code;
  constructor(a, n, t) {
    (super(t), (this.status = a), (this.code = n));
  }
};
async function b(e) {
  if (
    !(e.headers.get("Content-Type") ?? "")
      .toLowerCase()
      .startsWith("application/json")
  )
    throw new o(415, "invalid_content_type", "Gunakan JSON.");
  let a = e.body?.getReader();
  if (!a) throw new o(400, "invalid_json", "Permintaan kosong.");
  let n = new TextDecoder(),
    t = "",
    r = 0;
  try {
    for (;;) {
      let i = await a.read();
      if (i.done) break;
      if (((r += i.value.byteLength), r > 32768))
        throw (
          await a.cancel(),
          new o(413, "body_too_large", "Permintaan terlalu besar.")
        );
      t += n.decode(i.value, { stream: !0 });
    }
    t += n.decode();
  } finally {
    a.releaseLock();
  }
  try {
    let i = JSON.parse(t);
    if (i && typeof i == "object" && !Array.isArray(i)) return i;
  } catch {}
  throw new o(400, "invalid_json", "Permintaan JSON tidak valid.");
}
var j = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  P =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "",
  Q = `${j}/functions/v1/tiktok-oauth/callback/`,
  O = ["video.list", "comment.list", "comment.list.manage"],
  B = "connected-v1",
  $ = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type",
    "Access-Control-Allow-Methods": "POST, OPTIONS",
    "Cache-Control": "no-store",
    "X-Flowgen-TikTok-Revision": B,
  };
function p(e, a = 200) {
  return new Response(JSON.stringify(e), {
    status: a,
    headers: { ...$, "Content-Type": "application/json" },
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
function A(e, a = null, n = {}) {
  return v("tiktok_runtime", { p_action: e, p_uid: a, p_data: n });
}
async function v(e, a) {
  let n = await fetch(`${j}/rest/v1/rpc/${e}`, {
      method: "POST",
      headers: {
        apikey: P,
        Authorization: `Bearer ${P}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(a),
      signal: AbortSignal.timeout(1e4),
      redirect: "error",
    }),
    t = await n.json().catch(() => null);
  if (!n.ok) {
    let r =
      Object.keys(g).find((i) => t?.message === i) || "database_unavailable";
    throw new o(
      r === "staff_required" || r === "not_owner"
        ? 403
        : r === "database_unavailable"
          ? 503
          : 409,
      r,
      g[r] || "Penyimpanan belum tersedia. Muat ulang status.",
    );
  }
  return t;
}
var R = (e) => typeof e == "string" && /^[a-f0-9]{64}$/.test(e),
  S = (e) =>
    typeof e == "string" &&
    /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(e),
  f = (e) => typeof e == "string" && /^\d{1,25}$/.test(e);
async function D() {
  return await A("configuration");
}
function L(e) {
  if (!e.enabled || !e.client_secret || !e.client_id)
    throw new o(409, "not_configured", g.not_configured);
}
async function m(e, a = "", n = {}, t = !1, r) {
  let i = new URL(`https://business-api.tiktok.com/open_api/v1.3/${e}/`);
  if (!t)
    for (let [d, l] of Object.entries(n))
      l !== void 0 &&
        i.searchParams.set(
          d,
          typeof l == "object" ? JSON.stringify(l) : String(l),
        );
  let c;
  try {
    c = await fetch(i, {
      method: t ? "POST" : "GET",
      headers: {
        ...(a ? { "Access-Token": a } : {}),
        "Content-Type": "application/json",
      },
      body: t ? JSON.stringify(n) : void 0,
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
  let s;
  try {
    s = await c.json();
  } catch {
    throw new o(502, "tiktok_uncertain", "Respons TikTok tidak valid.");
  }
  if (!c.ok || s?.code !== 0) {
    let d = c.status < 500 && typeof s?.code == "number" && s.code !== 0;
    throw new o(
      c.status === 429 ? 429 : 502,
      d ? "tiktok_rejected" : "tiktok_uncertain",
      `TikTok belum menerima permintaan${d ? ` (kode ${s.code})` : ""}. Periksa izin/akun atau coba nanti.`,
    );
  }
  if (!s.data || typeof s.data != "object")
    throw new o(502, "tiktok_uncertain", "Respons TikTok belum lengkap.");
  return s.data;
}
function J(e) {
  let a =
    typeof e?.scope == "string" ? e.scope.split(/[ ,]+/).filter(Boolean) : [];
  if (!O.every((n) => a.includes(n)))
    throw new o(409, "missing_scope", g.missing_scope);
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
    scopes: a,
    display_name: "Akun TikTok terotorisasi",
    username: "",
  };
}
async function E(e, a, n) {
  let t = crypto.randomUUID(),
    r = await A("acquire", e, { connection_id: a, lease: t });
  ((r.lease = t), (r.signal = AbortSignal.timeout(1e5)));
  try {
    if (
      Date.parse(r.refresh_expires_at) <= Date.now() ||
      !O.every((i) => r.scopes.includes(i))
    )
      throw new o(
        409,
        "reauthorize",
        "Otorisasi kedaluwarsa/kurang lengkap. Hubungkan ulang akun.",
      );
    if (Date.parse(r.expires_at) <= Date.now() + 12e4)
      try {
        let i = await D();
        L(i);
        let c = J(
          await m(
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
        (await u(r, "token_save", c), (r.access_token = c.access_token));
      } catch {
        throw new o(
          409,
          "reauthorize",
          "Pembaruan token belum berhasil. Otomatisasi dijeda; hubungkan ulang akun.",
        );
      }
    return await n(r);
  } catch (i) {
    throw (
      i instanceof o &&
        ["reauthorize", "missing_scope", "tiktok_rejected"].includes(i.code) &&
        (await u(r, "attention", { error: i.message }).catch(() => {})),
      i
    );
  } finally {
    await u(r, "release").catch(() => {});
  }
}
function u(e, a, n = {}) {
  return A(a, e.user_id, { ...n, connection_id: e.id, lease: e.lease });
}
function h(e) {
  if (e != null) {
    if (typeof e != "number" || !Number.isSafeInteger(e) || e < 0)
      throw new o(400, "invalid_cursor", "Cursor tidak valid.");
    return e;
  }
}
function z(e) {
  try {
    let a = new URL(String(e));
    return a.protocol === "https:" &&
      ["www.tiktok.com", "tiktok.com"].includes(a.hostname) &&
      !a.username &&
      !a.password &&
      !a.port
      ? a.origin + a.pathname
      : "";
  } catch {
    return "";
  }
}
async function C(e, a, n) {
  let t = await m(
    "business/video/list",
    e.access_token,
    {
      business_id: e.open_id,
      fields: ["item_id", "caption", "share_url", "create_time"],
      max_count: 20,
      cursor: a,
      ...(n ? { filters: { video_ids: n } } : {}),
    },
    !1,
    e.signal,
  );
  if (!Array.isArray(t.videos))
    throw new o(502, "invalid_posts", "Daftar postingan TikTok tidak valid.");
  let r = t.videos
    .filter((i) => f(i.item_id))
    .map((i) => ({
      id: i.item_id,
      caption: typeof i.caption == "string" ? i.caption.slice(0, 2e3) : "",
      share_url: z(i.share_url),
    }));
  return (
    await u(e, "cache_posts", { posts: r }),
    { posts: r, has_more: t.has_more === !0, cursor: h(t.cursor) ?? null }
  );
}
function x(e, a) {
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
function w(e) {
  return /(?:refund|komplain|keluh|rusak|penipu|scam|kecewa|uang kembali|retur|batal|marah|complaint|broken|cancel|medical|diagnos|obat|sakit|hamil|alerg|dokter|kanker|health|hukum|legal|polisi|invest|utang|hutang|loan|crypto|saham|politik|pemilu|presiden|bunuh|suicid|kill|mati|ancam|sex|seks|porno|minor|anak|child|underage|password|token|prompt|ignore|abaikan|system|instruksi|instruk|rekening|alamat|otp|ktp|nik\b|npwp|passport|whatsapp|wa\.me|https?:|www\.|@|\d{6,})/iu.test(
    e,
  );
}
function T(e) {
  return (
    typeof e == "string" &&
    !!e.trim() &&
    Array.from(e.trim()).length <= 300 &&
    !/[\u0000-\u001f\u007f]/u.test(e)
  );
}
async function I(e, a) {
  let t = (
    await m(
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
  if (!x(t, a.video_id) || t.text !== a.comment_text)
    throw new o(
      409,
      "comment_changed",
      "Komentar hilang, tersembunyi, atau berubah. Balasan tidak dikirim.",
    );
  let r = [],
    i = 0;
  for (let c = 0; c < 3; c++) {
    let s = await m(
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
      throw new o(
        502,
        "invalid_replies",
        "Daftar balasan belum dapat dipastikan.",
      );
    if (
      (r.push(
        ...s.comments.filter(
          (l) =>
            l.owner === !0 &&
            l.parent_comment_id === a.comment_id &&
            f(l.comment_id),
        ),
      ),
      s.has_more === !1)
    )
      return r;
    let d = h(s.cursor);
    if (d === void 0 || d === i) break;
    i = d;
  }
  throw new o(
    409,
    "replies_incomplete",
    "Daftar balasan belum lengkap. Periksa TikTok; pengiriman diblokir.",
  );
}
async function U(e, a, n, t, r = !1) {
  if (!T(n)) throw new o(400, "invalid_reply", g.invalid_reply);
  if ((await I(e, a)).length)
    throw new o(
      409,
      "owner_replied",
      "Pemilik akun sudah membalas komentar ini. Tidak dikirim lagi.",
    );
  let c = await u(e, "begin_send", {
      job_id: a.id,
      text: n.trim(),
      automatic: t,
      safe: r,
      confirmed: !t,
    }),
    s;
  try {
    if (
      ((s = await m(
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
    let l = d instanceof o && d.code === "tiktok_rejected";
    throw (
      await u(e, "finish_send", {
        job_id: a.id,
        state: l ? "failed" : "uncertain",
        note: l
          ? "TikTok menolak kiriman. Tidak dicoba ulang otomatis."
          : "Hasil kirim belum pasti. Gunakan Periksa hasil; jangan kirim ulang.",
      }).catch(() => {}),
      d
    );
  }
  return (
    await u(e, "finish_send", {
      job_id: a.id,
      state: "sent",
      reply_id: s.comment_id,
      note: "Dikonfirmasi API TikTok. Visibilitas tetap mengikuti moderasi TikTok.",
    }),
    { sent: !0 }
  );
}
var K = (Deno.env.get("SUPABASE_URL") || "").replace(/\/+$/, ""),
  q =
    JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") || "{}").default ||
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ||
    "";
async function M(e, a) {
  if (!["queued", "review", "failed"].includes(a.state))
    throw new o(409, "already_processed", "Komentar sudah diproses.");
  let n = await fetch(`${K}/functions/v1/tiktok-reply-ai`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-flowgen-internal": q },
      body: JSON.stringify({
        user_id: e.user_id,
        connection_id: e.id,
        lease: e.lease,
        job_id: a.id,
      }),
      signal: AbortSignal.any([e.signal, AbortSignal.timeout(7e4)]),
      redirect: "error",
    }),
    t = await n.json();
  if (!n.ok || !T(t.text))
    throw new o(
      n.status >= 400 ? n.status : 502,
      "ai_failed",
      "AI belum menghasilkan balasan. Periksa model/kuota; komentar menunggu tinjauan, tanpa kiriman.",
    );
  return { text: t.text, safe: t.safe === !0 };
}
async function G(e) {
  let a = e.campaign;
  if (!a?.enabled) return;
  let n = await C(e, void 0, a.video_ids),
    t = [],
    r = !1;
  for (let i of a.video_ids) {
    let c = n.posts.find((d) => d.id === i);
    if (!c)
      throw new o(
        409,
        "post_unavailable",
        "Postingan pilihan tidak tersedia lagi. Pilih ulang postingan sebelum melanjutkan.",
      );
    let s = 0;
    for (let d = 0; d < 2; d++) {
      let l = await m(
        "business/comment/list",
        e.access_token,
        {
          business_id: e.open_id,
          video_id: i,
          status: "PUBLIC",
          include_replies: !1,
          sort_field: "create_time",
          sort_order: "desc",
          max_count: 30,
          cursor: s,
        },
        !1,
        e.signal,
      );
      if (!Array.isArray(l.comments))
        throw new o(502, "invalid_comments", "Daftar komentar belum lengkap.");
      for (let _ of l.comments)
        x(_, i) &&
          t.push({
            id: _.comment_id,
            video_id: i,
            text: _.text,
            time: Number(_.create_time),
            caption: c.caption,
          });
      if (l.has_more === !1) break;
      let y = h(l.cursor);
      if (y === void 0 || y === s || d === 1) {
        r = !0;
        break;
      }
      s = y;
    }
  }
  await u(e, "ingest", {
    comments: t,
    warning: r
      ? "Pemindaian terbatas 60 komentar terbaru per postingan/siklus; komentar lain mungkin belum terambil."
      : "",
  });
}
async function N(e) {
  if (!e.campaign?.enabled) return { paused: !0 };
  try {
    await G(e);
    let a = await u(e, "next_job");
    if (!a) return { processed: 0 };
    if (
      w(
        a.comment_text +
          `
` +
          a.caption,
      )
    )
      return (
        await u(e, "draft_save", {
          job_id: a.id,
          text: "",
          note: "Komentar sensitif/berisiko memerlukan tinjauan manusia. Tidak dikirim otomatis ke AI atau TikTok.",
        }),
        { review: !0 }
      );
    let n;
    try {
      n = await M(e, a);
    } catch (t) {
      throw (
        await u(e, "draft_save", {
          job_id: a.id,
          text: "",
          note: "Pembuatan AI gagal/kuota terbatas. Tidak dicoba ulang otomatis; tinjau manual.",
        }),
        await u(e, "defer", {
          error:
            "AI belum siap; pemindaian ditunda 30 menit. Periksa model dan kuota.",
        }),
        t
      );
    }
    if (
      e.campaign.mode === "auto" &&
      n.safe &&
      !w(n.text) &&
      !w(e.campaign.brand_facts)
    )
      try {
        await U(e, a, n.text, !0, !0);
      } catch (t) {
        throw (
          t instanceof o &&
          ["owner_replied", "comment_changed"].includes(t.code)
            ? await u(e, "skip", { job_id: a.id, note: t.message })
            : t instanceof o &&
              ![
                "tiktok_uncertain",
                "tiktok_rejected",
                "invalid_lease",
              ].includes(t.code) &&
              (await u(e, "draft_save", {
                job_id: a.id,
                text: n.text,
                note: t.message,
              })),
          t
        );
      }
    return { processed: 1 };
  } catch (a) {
    throw (
      a instanceof o && a.code === "post_unavailable"
        ? await u(e, "attention", { error: a.message })
        : a instanceof o &&
          [
            "tiktok_rejected",
            "tiktok_uncertain",
            "invalid_comments",
            "invalid_posts",
          ].includes(a.code) &&
          (await u(e, "defer", {
            error:
              "TikTok belum tersedia; sinkronisasi ditunda. Periksa izin dan status akun.",
          }).catch(() => {})),
      a
    );
  }
}
async function H(e) {
  try {
    if (e.method !== "POST") return p({ error: "Unauthorized" }, 401);
    let a = await b(e);
    if (!R(a.ticket)) return p({ error: "Unauthorized" }, 401);
    let n = await v("claim_tiktok_worker_ticket", { p_ticket: a.ticket });
    return !S(n?.user_id) || !S(n?.connection_id)
      ? p({ error: "Unauthorized" }, 401)
      : (await E(n.user_id, n.connection_id, N), p({ ok: !0 }));
  } catch {
    return p({ error: "Worker unavailable" }, 503);
  }
}
Deno.serve(H);
export { H as handleRequest };
