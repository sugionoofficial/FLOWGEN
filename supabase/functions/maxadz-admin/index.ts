// Ditarik dari produksi Supabase (project FlowGen) pada 2026-12-25.
// Sumber asli function ini sebelumnya tidak ada di repo; yang ter-deploy adalah
// bundle hasil build, jadi file ini adalah bundle tersebut yang dirapikan
// formatnya (prettier). Nama variabel ter-minify.
// 2026-12-25: cek ban/suspend ditambahkan setelah autentikasi user
// (assertAccountActive dari ../_shared/account-status.ts); perilaku lain
// tidak berubah.
// 2026-12-25 (lanjutan): aksi pengelola pool memang sudah staff-only, tapi
// action tak dikenal sebelumnya di-proxy ke function `maxadz` hanya dengan
// syarat login+aktif. Sekarang fail-closed: hanya aksi pengguna bersama
// yang dikenal (generate/list/points/dll, MaxAdz memang akun bersama) yang
// diteruskan; sisanya 403 untuk user biasa dan 400 untuk staff (proxy
// action tak dikenal hanya akan berputar maxadz-admin -> maxadz -> sini).
// File ini kini sumber yang di-deploy, bukan sekadar bundle
// tarikan: deploy dari file ini menyertakan _shared/account-status.ts
// (import relatif di bawah ikut ter-bundle).
// verify_jwt produksi: false (lihat supabase/config.toml).

import { assertAccountActive } from "../_shared/account-status.ts";
import {
  encryptedMaxAdzPasswordFields,
  resolveMaxAdzPassword,
} from "../_shared/maxadz-password.ts";
import {
  encryptedMaxAdzTokenFields,
  resolveMaxAdzAccessToken,
  resolveMaxAdzRefreshToken,
} from "../_shared/maxadz-token.ts";

var R = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, ""),
  U = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}"),
  j = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}"),
  x = U.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
  q = j.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "",
  D = "https://maxadz.com/api",
  E = "GLOBAL",
  M = "id-ID",
  B =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
  F =
    /积分不足|credit\s*insufficient|insufficient\s+(credits?|points?|poin)|(credits?|points?|poin)\s+insufficient|kredit tidak cukup|poin tidak (?:cukup|mencukupi)|not enough (credits?|points?|poin)/i,
  S = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers":
      "authorization, x-client-info, apikey, content-type",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  };
function m(n, e = 200) {
  return new Response(JSON.stringify(n), {
    status: e,
    headers: {
      ...S,
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    },
  });
}
var i = class extends Error {
  status;
  constructor(e, t = 502) {
    (super(e), (this.status = t));
  }
};
function H(n = {}) {
  return {
    apikey: x,
    Authorization: "Bearer " + x,
    "Content-Type": "application/json",
    ...n,
  };
}
async function d(n, e = {}) {
  let t = await fetch(R + "/rest/v1/" + n, {
      ...e,
      headers: { ...H(), ...(e.headers ?? {}) },
    }),
    s = await t.text();
  if (!t.ok) throw new i(`Database ${t.status}: ${s.slice(0, 200)}`, 500);
  return s ? JSON.parse(s) : null;
}
var h = (n, e, t) =>
    d(`${n}?${e}`, {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify(t),
    }),
  P = (n, e) =>
    d(n, {
      method: "POST",
      headers: { Prefer: "return=representation" },
      body: JSON.stringify(e),
    }),
  _ = () => new Date().toISOString();
async function J(n) {
  let e = n.headers.get("Authorization") ?? "";
  if (!e.toLowerCase().startsWith("bearer "))
    return m({ error: "Login diperlukan." }, 401);
  let t = await fetch(R + "/auth/v1/user", {
    headers: { apikey: q || x, Authorization: e },
  });
  if (!t.ok)
    return m({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  let s = await t.json();
  if (!s?.id) return m({ error: "Sesi login tidak valid." }, 401);
  const blocked = await assertAccountActive(R, x, s.id, m);
  if (blocked) return blocked;
  let r = encodeURIComponent(s.id),
    [c, a] = await Promise.all([
      d(`user_roles?select=role&user_id=eq.${r}&role=in.(admin,owner)&limit=1`),
      d(
        `subscriptions?select=id&user_id=eq.${r}&status=eq.active&expires_at=gt.${encodeURIComponent(_())}&limit=1`,
      ),
    ]);
  return {
    id: s.id,
    staff: (c?.length ?? 0) > 0,
    subscriber: (a?.length ?? 0) > 0,
  };
}
function G(n) {
  let e = {
    "Content-Type": "application/json",
    "X-Region": E,
    "Accept-Language": M,
    Accept: "application/json",
    "User-Agent": B,
  };
  return (n && (e.Authorization = `Bearer ${n}`), e);
}
async function y(n, e = {}) {
  let t = new AbortController(),
    s = setTimeout(() => t.abort(), e.timeoutMs ?? 6e4);
  try {
    let r = await fetch(D + n, {
        method: e.method ?? (e.form ? "POST" : "GET"),
        headers: e.form
          ? {
              ...(e.token ? { Authorization: `Bearer ${e.token}` } : {}),
              "X-Region": E,
              "Accept-Language": M,
              "User-Agent": B,
            }
          : G(e.token),
        body: e.form
          ? e.form
          : e.body !== void 0
            ? JSON.stringify(e.body)
            : void 0,
        signal: t.signal,
      }),
      c = await r.text(),
      a = null;
    try {
      a = c ? JSON.parse(c) : null;
    } catch {
      a = null;
    }
    let o = typeof a?.code == "number" ? a.code : null,
      u = String(a?.msg ?? a?.message ?? a?.desc ?? "");
    if (r.ok && (o === 0 || o === 200)) return a?.data;
    if (r.ok && o === null && a && !("code" in a)) return a;
    throw F.test(u) || o === 3037
      ? new i(
          "Poin MaxAdz tidak cukup untuk generate ini. Isi ulang poin di maxadz.com.",
          402,
        )
      : o === 3038
        ? new i("Gambar referensi terlalu banyak (maksimal 10).", 400)
        : r.status === 401 || o === 1007 || o === 401
          ? new i("__AUTH__", 401)
          : new i(
              u || `MaxAdz menolak permintaan (${r.status}).`,
              r.status >= 400 && r.status < 600 ? r.status : 502,
            );
  } catch (r) {
    throw r instanceof i
      ? r
      : r.name === "AbortError"
        ? new i("MaxAdz tidak merespon (timeout).", 504)
        : new i(`Gagal menghubungi MaxAdz: ${r.message}`, 502);
  } finally {
    clearTimeout(s);
  }
}
async function b(n, e, t = 3e4) {
  try {
    return await y(n, { method: "POST", body: e, timeoutMs: t });
  } catch (s) {
    throw s instanceof i && s.message === "__AUTH__"
      ? new i(
          "Email/password atau kode OTP salah. Periksa lalu coba lagi.",
          401,
        )
      : s;
  }
}
async function A(n, e) {
  let t = await b("/auth/email/login", { email: n, password: e });
  if (!t || typeof t != "object" || typeof t.accessToken != "string")
    throw new i(
      "Login MaxAdz gagal. Periksa email & password akun MaxAdz.",
      401,
    );
  return t;
}
async function N(n, e) {
  let t = typeof e.expiresIn == "number" ? e.expiresIn : 0;
  await h("maxadz_accounts", `id=eq.${n}`, {
    ...(await encryptedMaxAdzTokenFields(
      String(e.accessToken ?? ""),
      typeof e.refreshToken == "string" ? e.refreshToken : null,
    )),
    token_expires_at: new Date(
      Date.now() + (t > 0 ? t * 1e3 : 20 * 60 * 1e3),
    ).toISOString(),
    status: "active",
    last_error: null,
    updated_at: _(),
  });
}
async function I(n, e = !1) {
  let t = await d(`maxadz_accounts?select=*&id=eq.${n.id}&limit=1`).then(
    (r) => r?.[0] ?? n,
  );
  let storedAccess = await resolveMaxAdzAccessToken(t),
    storedRefresh = await resolveMaxAdzRefreshToken(t);
  if (
    !e &&
    storedAccess &&
    (Date.parse(t.token_expires_at ?? "") || 0) > Date.now() + 6e4
  )
    return storedAccess;
  if (storedRefresh)
    try {
      let r = await y("/auth/refresh", {
        method: "POST",
        body: { refreshToken: storedRefresh },
        timeoutMs: 3e4,
      });
      if (r && typeof r.accessToken == "string")
        return (await N(t.id, r), String(r.accessToken));
    } catch {}
  let s = await A(t.email, await resolveMaxAdzPassword(t));
  return (await N(t.id, s), String(s.accessToken));
}
async function v(n, e) {
  try {
    return await e(await I(n));
  } catch (t) {
    if (t instanceof i && t.message === "__AUTH__")
      return await e(await I(n, !0));
    throw t;
  }
}
async function T(n, e) {
  let s = (typeof e == "object" && e !== null ? e : null)?.balance,
    r =
      typeof s == "number"
        ? s
        : typeof s == "string" && s.trim()
          ? Number(s)
          : null;
  r !== null &&
    Number.isFinite(r) &&
    (await h("maxadz_accounts", `id=eq.${n}`, { points: r, updated_at: _() }));
}
function f(n, e, t = 4e3) {
  let s = typeof n == "string" ? n.trim() : "";
  if (!s) throw new i(`${e} wajib diisi.`, 400);
  return s.slice(0, t);
}
function C(n) {
  return (...e) => {
    for (let t of e) if (n[t] !== void 0 && n[t] !== null) return n[t];
    return null;
  };
}
async function $(n, e, t) {
  let s = await fetch(`${R}/functions/v1/${e}`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        apikey: q || x,
        Authorization: n.headers.get("authorization") ?? "",
      },
      body: JSON.stringify(t),
    }),
    r = await s.text();
  return new Response(r, {
    status: s.status,
    headers: { ...S, "Content-Type": "application/json" },
  });
}
function K(n) {
  let e = n,
    t = typeof e.status == "number" ? e.status : 500,
    s =
      e.message === "__AUTH__"
        ? "Sesi MaxAdz kedaluwarsa dan gagal diperbarui. Coba lagi, atau periksa akun di Admin Center."
        : e.message || "Terjadi kesalahan pada server MaxAdz.";
  return m({ error: s }, t);
}
async function L(n, e, t, s) {
  if (n.method === "OPTIONS") return new Response("ok", { headers: S });
  if (n.method !== "POST") return m({ error: "Method tidak didukung." }, 405);
  let r;
  try {
    r = await n.json();
  } catch {
    return m({ error: "Body JSON tidak valid." }, 400);
  }
  let c = String(r.action ?? ""),
    a = await J(n);
  if (a instanceof Response) return a;
  let o = a.staff || a.subscriber,
    u = e[c];
  if (!u)
    return s
      ? await s(n, r, a)
      : m({ error: `Aksi tidak dikenal: ${c || "(kosong)"}` }, 400);
  if (t.includes(c) && !o)
    return m({ error: "Fitur ini untuk pelanggan aktif." }, 403);
  try {
    return m(await u(a, r, n));
  } catch (l) {
    return K(l);
  }
}
function p(n) {
  if (!n.staff) throw new i("Hanya admin.", 403);
}
async function Y() {
  return {
    accounts: (
      (await d(
        "maxadz_accounts?select=id,label,email,points,status,is_active,last_error,use_count,last_used_at,created_at&order=created_at.asc",
      )) ?? []
    ).map((e) => ({
      id: e.id,
      label: e.label,
      email: e.email,
      points: e.points,
      status: e.status,
      is_active: e.is_active,
      last_error: e.last_error,
      use_count: e.use_count ?? 0,
      last_used_at: e.last_used_at ?? null,
    })),
  };
}
async function X(n) {
  let e = f(n.label, "Label akun", 80),
    t = f(n.email, "Email", 320),
    s = f(n.password, "Password", 200),
    r =
      typeof n.verification_code == "string" ? n.verification_code.trim() : "",
    c = n.purpose === "register" ? "register" : "reset",
    a = typeof n.invite_code == "string" ? n.invite_code.trim() : "",
    o;
  if (r) {
    if (c === "register") {
      let w = { email: t, password: s, verificationCode: r };
      (a && (w.inviteCode = a), (o = await b("/auth/email/register", w, 6e4)));
    } else
      (await b(
        "/auth/email/password/reset",
        { email: t, verificationCode: r, newPassword: s },
        6e4,
      ),
        (o = await A(t, s)));
    if (!o || typeof o.accessToken != "string")
      throw new i(
        "Verifikasi OTP berhasil tetapi login MaxAdz gagal. Coba lagi.",
        401,
      );
  } else o = await A(t, s);
  let u = typeof o.expiresIn == "number" ? o.expiresIn : 0,
    g = (
      await P("maxadz_accounts", {
        label: e,
        email: t,
        ...(await encryptedMaxAdzPasswordFields(s)),
        status: "active",
        is_active: !0,
        ...(await encryptedMaxAdzTokenFields(
          String(o.accessToken ?? ""),
          typeof o.refreshToken == "string" ? o.refreshToken : null,
        )),
        token_expires_at: new Date(
          Date.now() + (u > 0 ? u * 1e3 : 20 * 60 * 1e3),
        ).toISOString(),
      })
    )?.[0];
  if (!g) throw new i("Gagal menyimpan akun MaxAdz.", 500);
  try {
    let w = await v(g, (z) => y("/points/balance", { token: z }));
    await T(g.id, w);
  } catch {}
  return { id: g.id };
}
async function V(n) {
  let e = f(n.email, "Email", 320),
    t = n.purpose === "register" ? "register" : "reset";
  return (
    await b(
      t === "register"
        ? "/auth/email/send-code"
        : "/auth/email/password/send-code",
      { email: e },
      12e4,
    ),
    { ok: !0, purpose: t }
  );
}
async function W(n) {
  let e = f(n.label, "Label akun", 80),
    t = f(n.email, "Email", 320),
    s = f(n.access_token, "access_token", 8192),
    r =
      typeof n.refresh_token == "string" ? n.refresh_token.slice(0, 4096) : "",
    c;
  try {
    c = await y("/points/balance", { token: s, timeoutMs: 3e4 });
  } catch (k) {
    throw k instanceof i && (k.message === "__AUTH__" || k.status === 401)
      ? new i(
          "Token dari situs MaxAdz tidak valid atau kedaluwarsa. Login ulang, lalu simpan lagi.",
          401,
        )
      : k;
  }
  let o = C(typeof c == "object" && c !== null ? c : {})("balance"),
    u =
      typeof o == "number"
        ? o
        : typeof o == "string" && o.trim()
          ? Number(o)
          : null,
    l = u !== null && Number.isFinite(u) ? u : void 0,
    g = new Date(Date.now() + 60 * 60 * 1e3).toISOString(),
    w = await d(
      `maxadz_accounts?select=id&email=eq.${encodeURIComponent(t)}&limit=1`,
    );
  if (w?.length) {
    let k = w[0].id;
    return (
      await h("maxadz_accounts", `id=eq.${k}`, {
        label: e,
        ...(await encryptedMaxAdzTokenFields(s, r)),
        token_expires_at: g,
        ...(l !== void 0 ? { points: l } : {}),
        status: "active",
        last_error: null,
        updated_at: _(),
      }),
      { id: k, points: l ?? null, updated: !0 }
    );
  }
  let O = (
    await P("maxadz_accounts", {
      label: e,
      email: t,
      password_encrypted: "",
      password_fingerprint: "",
      ...(await encryptedMaxAdzTokenFields(s, r)),
      token_expires_at: g,
      ...(l !== void 0 ? { points: l } : {}),
      status: "active",
      is_active: !0,
    })
  )?.[0];
  if (!O) throw new i("Gagal menyimpan sesi MaxAdz.", 500);
  return { id: O.id, points: l ?? null, updated: !1 };
}
async function Q(n) {
  let t =
    (n
      ? await d(`maxadz_accounts?select=*&id=eq.${n}&limit=1`)
      : await d(
          "maxadz_accounts?select=*&is_active=eq.true&order=created_at.asc",
        )) ?? [];
  if (!t.length) throw new i("Akun MaxAdz tidak ditemukan.", 404);
  let s = [];
  for (let r of t)
    try {
      let c = await v(r, (o) => y("/points/balance", { token: o }));
      await T(r.id, c);
      let a = C(typeof c == "object" && c !== null ? c : {});
      s.push({ id: r.id, label: r.label, points: a("balance"), ok: !0 });
    } catch (c) {
      (s.push({
        id: r.id,
        label: r.label,
        points: null,
        ok: !1,
        error: c.message,
      }),
        await h("maxadz_accounts", `id=eq.${r.id}`, {
          last_error: c.message.slice(0, 300),
          updated_at: _(),
        }));
    }
  return { accounts: s };
}
async function Z(n) {
  let e = Number(n.id);
  if (!Number.isFinite(e)) throw new i("ID akun tidak valid.", 400);
  return (
    await h("maxadz_accounts", `id=eq.${e}`, {
      is_active: !!n.active,
      updated_at: _(),
    }),
    { ok: !0 }
  );
}
async function ee(n) {
  let e = Number(n.id);
  if (!Number.isFinite(e)) throw new i("ID akun tidak valid.", 400);
  return (
    await d(`maxadz_accounts?id=eq.${e}`, { method: "DELETE" }),
    { ok: !0 }
  );
}
var te = [
  "accounts",
  "create",
  "send_code",
  "save_session",
  "set_active",
  "delete",
  "balance",
];
// Aksi pengguna bersama yang boleh diteruskan ke function `maxadz` bila
// masuk langsung ke sini (jalur normal aplikasi lewat shim `maxadz` tidak
// pernah sampai ke fallback ini). Daftar sama dengan GEN_ACTIONS +
// TOOLS_ACTIONS di maxadz-shim. Di luar daftar ini fail-closed.
var ue = [
  "submit",
  "status",
  "records",
  "estimate",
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
Deno.serve(
  async (n) =>
    await L(
      n,
      {
        accounts: (t) => (p(t), Y()),
        create: (t, s) => (p(t), X(s)),
        send_code: (t, s) => (p(t), V(s)),
        save_session: (t, s) => (p(t), W(s)),
        set_active: (t, s) => (p(t), Z(s)),
        delete: (t, s) => (p(t), ee(s)),
        balance: (t, s) => (p(t), Q(s.id != null ? Number(s.id) : void 0)),
      },
      [],
      async (t, s, a) => {
        let c = String(s.action ?? "");
        if (ue.includes(c)) return await $(t, "maxadz", s);
        if (!a.staff) return m({ error: "Hanya admin." }, 403);
        return m({ error: `Aksi tidak dikenal: ${c || "(kosong)"}` }, 400);
      },
    ),
);
