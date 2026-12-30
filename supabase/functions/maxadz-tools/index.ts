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
import { resolveMaxAdzPassword } from "../_shared/maxadz-password.ts";
import {
  encryptedMaxAdzTokenFields,
  resolveMaxAdzAccessToken,
  resolveMaxAdzRefreshToken,
} from "../_shared/maxadz-token.ts";

var M = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, ""),
  j = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}"),
  q = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}"),
  b = j.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
  D = q.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "",
  I = "https://maxadz.com/api",
  P = "GLOBAL",
  v = "id-ID",
  T = "Mozilla/5.0 (Linux; Android 14) Mobile Safari/537.36",
  L =
    /积分不足|insufficient\s+(credits?|points?|poin)|(credits?|points?|poin)\s+insufficient|poin tidak (?:cukup|mencukupi)|not enough/i,
  C = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers":
      "authorization, x-client-info, apikey, content-type",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  };
function g(e, t = 200) {
  return new Response(JSON.stringify(e), {
    status: t,
    headers: {
      ...C,
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}
var u = class extends Error {
  status;
  constructor(t, n = 502) {
    (super(t), (this.status = n));
  }
};
async function k(e, t = {}) {
  let n = await fetch(M + "/rest/v1/" + e, {
      ...t,
      headers: {
        apikey: b,
        Authorization: "Bearer " + b,
        "Content-Type": "application/json",
        ...(t.headers ?? {}),
      },
    }),
    r = await n.text();
  if (!n.ok) throw new u(`Database ${n.status}: ${r.slice(0, 200)}`, 500);
  return r ? JSON.parse(r) : null;
}
var A = (e, t, n) =>
  k(`${e}?${t}`, {
    method: "PATCH",
    headers: { Prefer: "return=minimal" },
    body: JSON.stringify(n),
  });
var h = () => new Date().toISOString();
async function J(e) {
  let t = e.headers.get("Authorization") ?? "";
  if (!t.toLowerCase().startsWith("bearer "))
    return g({ error: "Login diperlukan." }, 401);
  let n = await fetch(M + "/auth/v1/user", {
    headers: { apikey: D || b, Authorization: t },
  });
  if (!n.ok)
    return g({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  let r = await n.json();
  if (!r?.id) return g({ error: "Sesi login tidak valid." }, 401);
  const blocked = await assertAccountActive(M, b, r.id, g);
  if (blocked) return blocked;
  let a = encodeURIComponent(r.id),
    [o, i] = await Promise.all([
      k(`user_roles?select=role&user_id=eq.${a}&role=in.(admin,owner)&limit=1`),
      k(
        `subscriptions?select=id&user_id=eq.${a}&status=eq.active&expires_at=gt.${encodeURIComponent(h())}&limit=1`,
      ),
    ]);
  return {
    id: r.id,
    staff: (o?.length ?? 0) > 0,
    subscriber: (i?.length ?? 0) > 0,
  };
}
async function f(e, t = {}) {
  let n = new AbortController(),
    r = setTimeout(() => n.abort(), t.timeoutMs ?? 6e4);
  try {
    let a = t.form
      ? { "X-Region": P, "Accept-Language": v, "User-Agent": T }
      : {
          "Content-Type": "application/json",
          "X-Region": P,
          "Accept-Language": v,
          Accept: "application/json",
          "User-Agent": T,
        };
    (t.token && (a.Authorization = `Bearer ${t.token}`),
      t.form || (a["Content-Type"] = "application/json"));
    let o = await fetch(I + e, {
        method: t.method ?? (t.form ? "POST" : "GET"),
        headers: a,
        body: t.form
          ? t.form
          : t.body !== void 0
            ? JSON.stringify(t.body)
            : void 0,
        signal: n.signal,
      }),
      i = await o.text(),
      c = null;
    try {
      c = i ? JSON.parse(i) : null;
    } catch {
      c = null;
    }
    let l = typeof c?.code == "number" ? c.code : null,
      p = String(c?.msg ?? c?.message ?? c?.desc ?? "");
    if (o.ok && (l === 0 || l === 200)) return c?.data;
    if (o.ok && l === null && c && !("code" in c)) return c;
    throw L.test(p) || l === 3037
      ? new u(
          "Poin MaxAdz tidak cukup untuk generate ini. Isi ulang poin di maxadz.com.",
          402,
        )
      : l === 3038
        ? new u("Gambar referensi terlalu banyak (maksimal 10).", 400)
        : o.status === 401 || l === 1007 || l === 401
          ? new u("__AUTH__", 401)
          : new u(
              p || `MaxAdz menolak permintaan (${o.status}).`,
              o.status >= 400 && o.status < 600 ? o.status : 502,
            );
  } catch (a) {
    throw a instanceof u
      ? a
      : a.name === "AbortError"
        ? new u("MaxAdz tidak merespon (timeout).", 504)
        : new u(`Gagal menghubungi MaxAdz: ${a.message}`, 502);
  } finally {
    clearTimeout(r);
  }
}
async function F(e, t, n = 3e4) {
  try {
    return await f(e, { method: "POST", body: t, timeoutMs: n });
  } catch (r) {
    throw r instanceof u && r.message === "__AUTH__"
      ? new u(
          "Email/password atau kode OTP salah. Periksa lalu coba lagi.",
          401,
        )
      : r;
  }
}
async function H(e, t) {
  let n = await F("/auth/email/login", { email: e, password: t });
  if (!n || typeof n != "object" || typeof n.accessToken != "string")
    throw new u(
      "Login MaxAdz gagal. Periksa email & password akun MaxAdz.",
      401,
    );
  return n;
}
async function B(e, t) {
  let n = typeof t.expiresIn == "number" ? t.expiresIn : 0;
  await A("maxadz_accounts", `id=eq.${e}`, {
    ...(await encryptedMaxAdzTokenFields(
      String(t.accessToken ?? ""),
      typeof t.refreshToken == "string" ? t.refreshToken : null,
    )),
    token_expires_at: new Date(
      Date.now() + (n > 0 ? n * 1e3 : 20 * 60 * 1e3),
    ).toISOString(),
    updated_at: h(),
  });
}
async function R(e, t = !1) {
  let n = await k(`maxadz_accounts?select=*&id=eq.${e.id}&limit=1`).then(
    (a) => a?.[0] ?? e,
  );
  let storedAccess = await resolveMaxAdzAccessToken(n),
    storedRefresh = await resolveMaxAdzRefreshToken(n);
  if (
    !t &&
    storedAccess &&
    (Date.parse(n.token_expires_at ?? "") || 0) > Date.now() + 6e4
  )
    return storedAccess;
  if (storedRefresh)
    try {
      let a = await f("/auth/refresh", {
        method: "POST",
        body: { refreshToken: storedRefresh },
        timeoutMs: 3e4,
      });
      if (a && typeof a.accessToken == "string")
        return (await B(n.id, a), String(a.accessToken));
    } catch {}
  let r = await H(n.email, await resolveMaxAdzPassword(n));
  return (await B(n.id, r), String(r.accessToken));
}
async function y(e, t) {
  try {
    return await t(await R(e));
  } catch (n) {
    if (n instanceof u && n.message === "__AUTH__")
      return await t(await R(e, !0));
    throw n;
  }
}
var N =
  "Belum ada akun MaxAdz aktif. Mintalah admin menambahkan akun di Admin Center \u2192 Provider.";
async function w() {
  let t = (
    await k(
      "maxadz_accounts?select=*&is_active=eq.true&status=eq.active&order=last_used_at.asc.nullsfirst&limit=1",
    )
  )?.[0];
  if (!t) throw new u(N, 409);
  return (
    await A("maxadz_accounts", `id=eq.${t.id}`, {
      last_used_at: h(),
      use_count: (t.use_count ?? 0) + 1,
      updated_at: h(),
    }),
    t
  );
}
async function O() {
  let e = await k(
    "maxadz_accounts?select=*&is_active=eq.true&status=eq.active&order=created_at.asc",
  );
  if (!e?.length) throw new u(N, 409);
  return e;
}
async function z(e, t) {
  let r = (typeof t == "object" && t !== null ? t : null)?.balance,
    a =
      typeof r == "number"
        ? r
        : typeof r == "string" && r.trim()
          ? Number(r)
          : null;
  a !== null &&
    Number.isFinite(a) &&
    (await A("maxadz_accounts", `id=eq.${e}`, { points: a, updated_at: h() }));
}
function _(e, t, n = 4e3) {
  let r = typeof e == "string" ? e.trim() : "";
  if (!r) throw new u(`${t} wajib diisi.`, 400);
  return r.slice(0, n);
}
function U(e) {
  return (...t) => {
    for (let n of t) if (e[n] !== void 0 && e[n] !== null) return e[n];
    return null;
  };
}
function G(e) {
  let t = e,
    n = typeof t.status == "number" ? t.status : 500,
    r =
      t.message === "__AUTH__"
        ? "Sesi MaxAdz kedaluwarsa dan gagal diperbarui. Coba lagi, atau periksa akun di Admin Center."
        : t.message || "Terjadi kesalahan pada server MaxAdz.";
  return g({ error: r }, n);
}
async function $(e, t, n, r) {
  if (e.method === "OPTIONS") return new Response("ok", { headers: C });
  if (e.method !== "POST") return g({ error: "Method tidak didukung." }, 405);
  let a;
  try {
    a = await e.json();
  } catch {
    return g({ error: "Body JSON tidak valid." }, 400);
  }
  let o = String(a.action ?? ""),
    i = await J(e);
  if (i instanceof Response) return i;
  let c = t[o];
  if (!c)
    return r
      ? await r(e, a)
      : g({ error: `Aksi tidak dikenal: ${o || "(kosong)"}` }, 400);
  if (n.includes(o) && !(i.staff || i.subscriber))
    return g({ error: "Fitur ini untuk pelanggan aktif." }, 403);
  try {
    return g(await c(i, a, e));
  } catch (l) {
    return G(l);
  }
}
var K = [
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
async function Y() {
  let e = await w();
  return {
    options: (await y(e, (n) => f("/creation/options", { token: n }))) ?? {},
    provider_ready: !0,
  };
}
async function W() {
  let e = await w(),
    t = await y(e, (r) => f("/points/balance", { token: r }));
  return (
    await z(e.id, t),
    { balance: (typeof t == "object" && t !== null ? t : {}).balance ?? 0 }
  );
}
async function X(caller, e) {
  // Riwayat hanya record milik caller; pool bersama tidak mengekspos
  // prompt/hasil pengguna lain.
  let own = new Set(
    ((await k(
      `maxadz_records?select=record_id&user_id=eq.${encodeURIComponent(caller.id)}&order=created_at.desc&limit=200`,
    )) ?? []).map((r) => String(r.record_id)),
  );
  if (!own.size) return { records: [], total: 0, pages: 1 };
  let t = Math.min(100, Math.max(1, Number(e.page_size ?? 20) || 20)),
    n = {
      pageNum: Math.max(1, Number(e.page_num ?? 1) || 1),
      pageSize: t,
      type: e.type != null ? Number(e.type) : 2,
    };
  e.status != null && (n.status = Number(e.status));
  let r = [],
    a = [];
  for (let o of await O())
    try {
      let i = await y(o, (l) =>
          f("/creation/list", { method: "POST", body: n, token: l }),
        ),
        c = Array.isArray(i?.records) ? i.records : [];
      for (let l of c) {
        if (!own.has(String(l?.id ?? l?.recordId ?? ""))) continue;
        let p = typeof l == "object" && l !== null ? l : {},
          s = U(p),
          m = s("status");
        r.push({
          id: String(s("id") ?? ""),
          account_id: o.id,
          type: typeof p.type == "number" ? p.type : 2,
          status: typeof m == "number" ? m : Number(m ?? 0),
          prompt: String(s("prompt") ?? ""),
          result_url: s("resultUrl", "result_url"),
          cover_url: s("coverUrl", "cover_url"),
          error_msg: s("errorMsg", "error_msg"),
          model_name: s("modelName", "model_name"),
          ratio: s("ratio"),
          quality: s("quality"),
          resolution: s("resolution"),
          duration: s("duration"),
          created_at: s("createdAt", "created_at"),
        });
      }
    } catch (i) {
      a.push({ id: o.id, error: i.message.slice(0, 200) });
    }
  if (!r.length && a.length)
    throw new u(a[0].error || "Gagal mengambil riwayat MaxAdz.", 502);
  return (
    r.sort((o, i) =>
      String(i.created_at ?? "").localeCompare(String(o.created_at ?? "")),
    ),
    {
      records: r.slice(0, t),
      total: r.length,
      pages: 1,
      ...(a.length ? { account_errors: a } : {}),
    }
  );
}
async function V(e) {
  let t = _(e.image_base64, "image_base64", 4e7),
    n = typeof e.mime == "string" ? e.mime.trim().toLowerCase() : "",
    r =
      /^[a-z0-9.+-]+\/[a-z0-9.+-]+$/.test(n) &&
      n.length <= 100 &&
      !/^text\/html|^application\/(javascript|xhtml)/.test(n)
        ? n
        : "image/jpeg",
    a = r.startsWith("image/"),
    o;
  try {
    o = Uint8Array.from(atob(t.replace(/^data:[^,]+,/, "")), (d) =>
      d.charCodeAt(0),
    );
  } catch {
    throw new u("Berkas referensi tidak valid.", 400);
  }
  if (o.length > (a ? 8 * 1024 * 1024 : 60 * 1024 * 1024))
    throw new u(
      a
        ? "Gambar referensi terlalu besar (maks 8 MB)."
        : "Video referensi terlalu besar (maks 60 MB).",
      400,
    );
  let i = (() => {
      let d = (r.match(/^[a-z]+\/([a-z0-9.+-]+)$/)?.[1] ?? "")
        .replace("mpeg", "mp4")
        .replace("quicktime", "mov");
      return d && d.length <= 5 ? d : a ? "jpg" : "mp4";
    })(),
    c = (() => {
      let d = typeof e.name == "string" ? e.name.trim() : "";
      return d && /^[\w.\-]{1,80}$/.test(d)
        ? d
        : `ref-${Date.now().toString(36)}.${i}`;
    })(),
    l = await w(),
    p = new FormData();
  p.append("file", new Blob([o], { type: r }), c);
  let s = await y(l, (d) =>
      f("/file/upload", { form: p, token: d, timeoutMs: 12e4 }),
    ),
    m = String(s?.url ?? "");
  if (!m.startsWith("http")) throw new u("Upload referensi gagal.", 502);
  return { url: m };
}
function E(e, t) {
  let n = _(e.file_base64 ?? e.image_base64, "file_base64", 9e7),
    r = typeof e.mime == "string" ? e.mime.trim().toLowerCase() : "",
    a =
      /^[a-z0-9.+-]+\/[a-z0-9.+-]+$/.test(r) && r.length <= 100
        ? r
        : "video/mp4",
    o;
  try {
    o = Uint8Array.from(atob(n.replace(/^data:[^,]+,/, "")), (c) =>
      c.charCodeAt(0),
    );
  } catch {
    throw new u("Berkas referensi tidak valid.", 400);
  }
  if (o.length > t)
    throw new u(
      `Berkas referensi terlalu besar (${Math.round(o.length / 1048576)} MB, maks ${Math.round(t / 1048576)} MB).`,
      400,
    );
  let i = typeof e.name == "string" ? e.name.trim() : "";
  return {
    bytes: o,
    mime: a,
    name:
      i && /^[\w.\- ]{1,120}$/.test(i)
        ? i
        : `ref-${Date.now().toString(36)}.mp4`,
  };
}
async function Q(e) {
  let { bytes: t, mime: n, name: r } = E(e, 62914560),
    a = await w(),
    o = new FormData();
  return (
    o.append("file", new Blob([t], { type: n }), r),
    o.append(
      "params",
      new Blob([JSON.stringify({})], { type: "application/json" }),
    ),
    {
      info:
        (await y(a, (c) =>
          f("/ffmpeg/videos/info", { form: o, token: c, timeoutMs: 18e4 }),
        )) ?? {},
    }
  );
}
async function Z(e) {
  let { bytes: t, mime: n, name: r } = E(e, 62914560),
    a = (Array.isArray(e.timestamps) ? e.timestamps : [])
      .map((s) => Number(s))
      .filter((s) => Number.isFinite(s) && s >= 0 && s <= 600)
      .slice(0, 4);
  if (!a.length) throw new u("Timestamp frame tidak valid.", 400);
  let o = await w(),
    i = new FormData();
  (i.append("file", new Blob([t], { type: n }), r),
    i.append(
      "params",
      new Blob([JSON.stringify({ timestamps: a })], {
        type: "application/json",
      }),
    ));
  let c = await y(o, (s) =>
      f("/ffmpeg/frames/extract", { form: i, token: s, timeoutMs: 24e4 }),
    ),
    l = Array.isArray(c) ? c : [];
  if (!l.length && c && typeof c == "object") {
    let s = c;
    Array.isArray(s.frames) && l.push(...s.frames);
  }
  let p = l
    .map((s) => {
      let m = typeof s == "object" && s !== null ? s : {},
        d = String(m.url ?? m.imageUrl ?? ""),
        x = m.timestampSec ?? m.timestamp_sec,
        S =
          m.timestampMs ??
          m.timestamp_ms ??
          m.timeMillis ??
          m.timestampMillis ??
          m.timeMs;
      return {
        url: d,
        timestamp_sec:
          typeof x == "number" ? x : typeof S == "number" ? S / 1e3 : 0,
      };
    })
    .filter((s) => s.url.startsWith("http"));
  if (!p.length)
    throw new u(
      "Frame video referensi tidak bisa diambil. Pastikan videonya MP4 sehat (< 60 MB, ada gambar bergerak).",
      422,
    );
  return { frames: p };
}
async function ee() {
  let e = await f("/creation/template/category/list", { timeoutMs: 3e4 });
  return { categories: Array.isArray(e) ? e : [] };
}
async function te(e) {
  let t = {
    pageNum: Math.max(1, Number(e.page_num ?? 1) || 1),
    pageSize: Math.min(100, Math.max(1, Number(e.page_size ?? 24) || 24)),
  };
  (e.type != null && (t.type = Number(e.type)),
    e.category_id != null && (t.categoryId = Number(e.category_id)),
    typeof e.keyword == "string" &&
      e.keyword.trim() &&
      (t.keyword = e.keyword.trim()));
  let n = await w();
  return {
    templates:
      (await y(n, (a) =>
        f("/creation/template/list", {
          method: "POST",
          body: t,
          token: a,
          timeoutMs: 3e4,
        }),
      )) ?? {},
  };
}
async function ne(e) {
  let t = _(e.template_id, "template_id", 64),
    n = await w();
  return {
    template:
      (await y(n, (a) =>
        f(`/creation/template/${encodeURIComponent(t)}`, {
          token: a,
          timeoutMs: 3e4,
        }),
      )) ?? {},
  };
}
Deno.serve((e) =>
  $(
    e,
    {
      options: () => Y(),
      points: () => W(),
      list: (t, n) => X(t, n),
      upload: (t, n) => V(n),
      video_info: (t, n) => Q(n),
      video_frames: (t, n) => Z(n),
      template_categories: () => ee(),
      templates: (t, n) => te(n),
      template_detail: (t, n) => ne(n),
    },
    K,
    () =>
      Promise.resolve(
        g({ error: "Aksi ini bukan bagian alat bantu MaxAdz." }, 400),
      ),
  ),
);
