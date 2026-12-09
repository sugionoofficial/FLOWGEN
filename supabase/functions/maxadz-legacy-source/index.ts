// ARSIP SUMBER — bukan yang di-deploy.
//
// Aksi MaxAdz kini dipecah per fungsi di server Supabase:
//   maxadz        → shim (lihat ../maxadz-shim/index.ts), satu-satunya URL yang
//                   dipanggil app: functions/v1/maxadz
//   maxadz-gen    → submit, status, records, estimate
//   maxadz-tools  → options, points, list, upload, video_info, video_frames,
//                   template_*
//   maxadz-admin  → akun (accounts/create/send_code/save_session/set_active/
//                   delete/balance)
// Body ketiga fungsi itu adalah hasil minify dari file ini (plus kebijakan
// parameter non-VIP di bagian limitsOf/fitParams). Simpan file ini sebagai
// rujukan sumber yang mudah dibaca; bila mengubah perilaku, ubah di sini lalu
// deploy ulang ketiga fungsi tersebut.
//
// MaxAdz Video untuk FLOWGEN — generate video iklan AI via web app MaxAdz
// (https://maxadz.com) yang dijalankan di balik layar oleh server.
//
// POST JSON { action, ... } (Authorization: Bearer <JWT user FLOWGEN>):
//   Staff (owner/admin) — Admin Center → Provider → MaxAdz:
//     accounts                      → daftar akun (tanpa password/token)
//     create {label,email,password,verification_code?,purpose?,invite_code?}
//                                   → tanpa kode: uji login lalu simpan akun;
//                                     purpose=register + kode: daftar via OTP
//                                     (invite_code opsional);
//                                     purpose=reset + kode: reset password via
//                                     OTP lalu login (untuk akun lupa password)
//     send_code {email,purpose}     → kirim kode OTP email MaxAdz
//                                     (purpose: register | reset) → {ok}
//     save_session {label,email,access_token,refresh_token?}
//                                   → simpan sesi hasil login lewat WebView
//                                     situs resmi MaxAdz (token divalidasi
//                                     dulu ke /points/balance) → {id, points}
//     set_active {id, active}       → ON/OFF akun
//     delete {id}                   → hapus akun
//     balance {id?}                 → cek poin MaxAdz (satu / semua akun)
//   Pelanggan aktif / staff — halaman Generate → MaxAdz Video:
//     options                       → konfigurasi generate (model/rasio/durasi)
//     estimate {mode?,model_id?,ratio?,resolution?,duration?,ref_image_count?}
//                                   → estimasi poin
//     submit {prompt,model_id?,ratio?,resolution?,duration?,ref_images?}
//                                   → {record_id, task_id, account_id} (poin dibekukan);
//                                     ref_images = daftar URL http (maks 10) — dikirim ke
//                                     MaxAdz sebagai RefImageItem ({url,imageUrl,sortOrder,name})
//     status {record_id,account_id?}
//                                   → detail record (0=berjalan 1=sukses 2=gagal);
//                                     account_id = akun pemilik record (wajib saat multi-akun)
//     list {page_num?,page_size?,type?}
//                                   → riwayat DIGABUNG dari semua akun aktif;
//                                     type 1=gambar 2=video (default video)
//     template_categories           → kategori template → {categories}
//     templates {page_num?,page_size?,type?,category_id?,keyword?}
//                                   → daftar template terbit → {templates}
//     template_detail {template_id} → detail template (preset form) → {template}
//     upload {image_base64,mime?,name?} → upload gambar/video referensi → {url}
//                                     (non-gambar boleh: video referensi diunggah apa adanya)
//     video_info {file_base64,mime,name}      → durasi/resolusi video referensi → {info}
//     video_frames {file_base64,mime,name,timestamps[]} → frame detik ke-N → {frames:[{url,…}]}
//                                     (dipakai sebagai refImages — MaxAdz belum menerima video mentah)
//     points                        → saldo poin akun terpilih
//
// API MaxAdz (dibongkar dari frontend + OpenAPI /api/v3/api-docs):
//   base https://maxadz.com/api · envelope {code:0|200 = sukses, msg, data}
//   header: Authorization: Bearer <accessToken>, X-Region: GLOBAL,
//           Accept-Language: id-ID
//   POST /auth/email/login {email,password} → {accessToken,refreshToken,...}
//   POST /auth/refresh {refreshToken} → token baru
//   GET  /creation/options · POST /creation/points/calculate
//   POST /creation/submit → {recordId,taskId} · GET /creation/{recordId}
//   POST /creation/list · POST /file/upload (multipart) · GET /points/balance
//
// Kredensial & token MaxAdz hanya ada di tabel maxadz_accounts (RLS tertutup,
// service role) dan tidak pernah dikirim ke HP.

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const MX_BASE = "https://maxadz.com/api";
const MX_REGION = "GLOBAL";
const MX_LANG = "id-ID";
// Poin tidak cukup (multibahasa: zh/en/id) → pesan ramah di aplikasi.
const INSUFFICIENT_RE =
  /积分不足|credit\s*insufficient|insufficient\s+(credits?|points?|poin)|(credits?|points?|poin)\s+insufficient|kredit tidak cukup|poin tidak (?:cukup|mencukupi)|not enough (credits?|points?|poin)/i;

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

class HttpError extends Error {
  status: number;
  constructor(message: string, status = 502) {
    super(message);
    this.status = status;
  }
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

// ---------------------------------------------------------------- database --
function serviceHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return { apikey: serviceKey, Authorization: "Bearer " + serviceKey, "Content-Type": "application/json", ...extra };
}
async function restJson<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    ...init,
    headers: { ...serviceHeaders(), ...(init.headers as Record<string, string> ?? {}) },
  });
  const text = await res.text();
  if (!res.ok) throw new HttpError(`Database ${res.status}: ${text.slice(0, 200)}`, 500);
  return (text ? JSON.parse(text) : null) as T;
}
async function patch(table: string, filter: string, body: Record<string, unknown>, returnRows = false) {
  return await restJson<unknown[]>(`${table}?${filter}`, {
    method: "PATCH",
    headers: { Prefer: returnRows ? "return=representation" : "return=minimal" },
    body: JSON.stringify(body),
  });
}
async function insert<T>(table: string, body: Record<string, unknown>): Promise<T[]> {
  return await restJson<T[]>(table, {
    method: "POST",
    headers: { Prefer: "return=representation" },
    body: JSON.stringify(body),
  });
}
const nowIso = () => new Date().toISOString();

// -------------------------------------------------------------------- auth --
type Caller = { id: string; staff: boolean; subscriber: boolean };
async function requireUser(req: Request): Promise<Caller | Response> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  const uid = encodeURIComponent(user.id);
  const [roles, subs] = await Promise.all([
    restJson<Array<{ role: string }>>(`user_roles?select=role&user_id=eq.${uid}&role=in.(admin,owner)&limit=1`),
    restJson<Array<{ id: string }>>(
      `subscriptions?select=id&user_id=eq.${uid}&status=eq.active&expires_at=gt.${encodeURIComponent(nowIso())}&limit=1`,
    ),
  ]);
  return { id: user.id, staff: (roles?.length ?? 0) > 0, subscriber: (subs?.length ?? 0) > 0 };
}

// -------------------------------------------------------------- MaxAdz API --
type MxAccount = {
  id: number; label: string; email: string; password: string;
  access_token: string | null; refresh_token: string | null;
  token_expires_at: string | null;
  points: number | null; status: string; is_active: boolean;
  last_error: string | null; use_count: number | null; last_used_at: string | null;
};

function mxHeaders(token?: string): Record<string, string> {
  const h: Record<string, string> = {
    "Content-Type": "application/json",
    "X-Region": MX_REGION,
    "Accept-Language": MX_LANG,
    "Accept": "application/json",
  };
  if (token) h["Authorization"] = `Bearer ${token}`;
  return h;
}

/** Bungkus respons MaxAdz: envelope {code:0|200 = sukses}. */
async function mxCall(
  path: string,
  opts: { method?: string; body?: unknown; token?: string; form?: FormData; timeoutMs?: number } = {},
): Promise<unknown> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), opts.timeoutMs ?? 60_000);
  try {
    const res = await fetch(MX_BASE + path, {
      method: opts.method ?? (opts.form ? "POST" : "GET"),
      headers: opts.form
        ? { ...(opts.token ? { Authorization: `Bearer ${opts.token}` } : {}), "X-Region": MX_REGION, "Accept-Language": MX_LANG }
        : mxHeaders(opts.token),
      body: opts.form ? opts.form : (opts.body !== undefined ? JSON.stringify(opts.body) : undefined),
      signal: controller.signal,
    });
    const text = await res.text();
    let parsed: Record<string, unknown> | null = null;
    try { parsed = text ? JSON.parse(text) : null; } catch { parsed = null; }
    const code = typeof parsed?.code === "number" ? (parsed.code as number) : null;
    const msg = String(parsed?.msg ?? parsed?.message ?? parsed?.desc ?? "");
    if (res.ok && (code === 0 || code === 200)) return parsed?.data;
    if (res.ok && code === null && parsed && !("code" in parsed)) return parsed;
    if (INSUFFICIENT_RE.test(msg) || code === 3037) {
      throw new HttpError("Poin MaxAdz tidak cukup untuk generate ini. Isi ulang poin di maxadz.com.", 402);
    }
    if (code === 3038) throw new HttpError("Gambar referensi terlalu banyak (maksimal 10).", 400);
    if (res.status === 401 || code === 1007 || code === 401) throw new HttpError("__AUTH__", 401);
    throw new HttpError(msg || `MaxAdz menolak permintaan (${res.status}).`, res.status >= 400 && res.status < 600 ? res.status : 502);
  } catch (e) {
    if (e instanceof HttpError) throw e;
    if ((e as Error).name === "AbortError") throw new HttpError("MaxAdz tidak merespon (timeout).", 504);
    throw new HttpError(`Gagal menghubungi MaxAdz: ${(e as Error).message}`, 502);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * mxCall untuk aksi autentikasi MaxAdz (login/register/reset/kirim kode):
 * 401 di sini berarti kredensial/kode salah — bukan sesi FlowGEN kedaluwarsa,
 * jadi jangan diteruskan sebagai __AUTH__.
 */
async function mxCred(path: string, body: unknown, timeoutMs = 30_000): Promise<unknown> {
  try {
    return await mxCall(path, { method: "POST", body, timeoutMs });
  } catch (e) {
    if (e instanceof HttpError && e.message === "__AUTH__") {
      throw new HttpError("Email/password atau kode OTP salah. Periksa lalu coba lagi.", 401);
    }
    throw e;
  }
}

async function mxLogin(email: string, password: string): Promise<Record<string, unknown>> {
  const data = await mxCred("/auth/email/login", { email, password }) as Record<string, unknown> | null;
  if (!data || typeof data !== "object" || typeof data.accessToken !== "string") {
    throw new HttpError("Login MaxAdz gagal. Periksa email & password akun MaxAdz.", 401);
  }
  return data;
}

async function saveTokens(id: number, login: Record<string, unknown>): Promise<void> {
  const expiresIn = typeof login.expiresIn === "number" ? login.expiresIn : 0;
  // expiresIn = detik (OAuth standar); tanpa info → 20 menit, refresh saat 401.
  const ttlMs = expiresIn > 0 ? expiresIn * 1000 : 20 * 60 * 1000;
  await patch("maxadz_accounts", `id=eq.${id}`, {
    access_token: String(login.accessToken ?? ""),
    refresh_token: typeof login.refreshToken === "string" ? login.refreshToken : null,
    token_expires_at: new Date(Date.now() + ttlMs).toISOString(),
    status: "active", last_error: null, updated_at: nowIso(),
  });
}

/**
 * Token valid untuk akun; refresh (lalu login ulang) bila kedaluwarsa/401.
 * `forceRefresh` dipakai saat API menjawab 401 meski token masih kelihatan sah.
 */
async function ensureToken(acc: MxAccount, forceRefresh = false): Promise<string> {
  const fresh = await restJson<MxAccount[]>(
    `maxadz_accounts?select=*&id=eq.${acc.id}&limit=1`,
  ).then((r) => r?.[0] ?? acc);

  if (!forceRefresh && fresh.access_token) {
    const exp = Date.parse(fresh.token_expires_at ?? "") || 0;
    if (exp > Date.now() + 60_000) return fresh.access_token;
  }
  if (fresh.refresh_token) {
    try {
      const data = await mxCall("/auth/refresh", {
        method: "POST", body: { refreshToken: fresh.refresh_token }, timeoutMs: 30_000,
      }) as Record<string, unknown>;
      if (data && typeof data.accessToken === "string") {
        await saveTokens(fresh.id, data);
        return String(data.accessToken);
      }
    } catch { /* jatuh ke login email di bawah */ }
  }
  const login = await mxLogin(fresh.email, fresh.password);
  await saveTokens(fresh.id, login);
  return String(login.accessToken);
}

/** Jalankan panggilan MaxAdz dengan token akun; retry sekali saat sesi kedaluwarsa. */
async function withToken<T>(
  acc: MxAccount,
  fn: (token: string) => Promise<T>,
): Promise<T> {
  try {
    return await fn(await ensureToken(acc));
  } catch (e) {
    if (e instanceof HttpError && e.message === "__AUTH__") {
      return await fn(await ensureToken(acc, true));
    }
    throw e;
  }
}

/** Akun aktif paling lama tidak dipakai (dipakai bergiliran). */
async function pickAccount(): Promise<MxAccount> {
  const rows = await restJson<MxAccount[]>(
    "maxadz_accounts?select=*&is_active=eq.true&status=eq.active&order=last_used_at.asc.nullsfirst&limit=1",
  );
  const acc = rows?.[0];
  if (!acc) throw new HttpError("Belum ada akun MaxAdz aktif. Mintalah admin menambahkan akun di Admin Center → Provider.", 409);
  await patch("maxadz_accounts", `id=eq.${acc.id}`, {
    last_used_at: nowIso(), use_count: (acc.use_count ?? 0) + 1, updated_at: nowIso(),
  });
  return acc;
}

async function touchPoints(id: number, balance: unknown): Promise<void> {
  const b = typeof balance === "object" && balance !== null ? (balance as Record<string, unknown>) : null;
  const raw = b?.balance;
  const points = typeof raw === "number" ? raw : typeof raw === "string" && raw.trim() ? Number(raw) : null;
  if (points !== null && Number.isFinite(points)) {
    await patch("maxadz_accounts", `id=eq.${id}`, { points, updated_at: nowIso() });
  }
}

function requireStr(v: unknown, name: string, max = 4000): string {
  const s = typeof v === "string" ? v.trim() : "";
  if (!s) throw new HttpError(`${name} wajib diisi.`, 400);
  return s.slice(0, max);
}

// ------------------------------------------------------------------ actions --
async function adminAccounts(): Promise<unknown> {
  const rows = await restJson<MxAccount[]>(
    "maxadz_accounts?select=id,label,email,points,status,is_active,last_error,use_count,last_used_at,created_at&order=created_at.asc",
  );
  return {
    accounts: (rows ?? []).map((r) => ({
      id: r.id, label: r.label, email: r.email, points: r.points,
      status: r.status, is_active: r.is_active, last_error: r.last_error,
      use_count: r.use_count ?? 0, last_used_at: r.last_used_at ?? null,
    })),
  };
}

/**
 * Tambah akun MaxAdz.
 * - Tanpa kode: login email+password dulu (uji) — gagal = tidak disimpan.
 * - purpose=register + kode: daftar via OTP /auth/email/register → langsung token.
 * - purpose=reset + kode: reset password via OTP lalu login (akun lupa password).
 */
async function adminCreate(body: Record<string, unknown>): Promise<unknown> {
  const label = requireStr(body.label, "Label akun", 80);
  const email = requireStr(body.email, "Email", 320);
  const password = requireStr(body.password, "Password", 200);
    const code = typeof body.verification_code === "string" ? body.verification_code.trim() : "";
  const purpose = body.purpose === "register" ? "register" : "reset";
  const inviteCode = typeof body.invite_code === "string" ? body.invite_code.trim() : "";

  let login: Record<string, unknown>;
  if (code) {
    if (purpose === "register") {
      const reg: Record<string, unknown> = { email, password, verificationCode: code };
      if (inviteCode) reg.inviteCode = inviteCode;
      login = await mxCred("/auth/email/register", reg, 60_000) as Record<string, unknown>;
    } else {
      await mxCred("/auth/email/password/reset", { email, verificationCode: code, newPassword: password }, 60_000);
      login = await mxLogin(email, password);
    }
    if (!login || typeof login.accessToken !== "string") {
      throw new HttpError("Verifikasi OTP berhasil tetapi login MaxAdz gagal. Coba lagi.", 401);
    }
  } else {
    login = await mxLogin(email, password); // uji dulu — gagal = tidak disimpan
  }
  const expiresIn = typeof login.expiresIn === "number" ? login.expiresIn : 0;
  const rows = await insert<MxAccount>("maxadz_accounts", {
    label, email, password, status: "active", is_active: true,
    access_token: String(login.accessToken ?? ""),
    refresh_token: typeof login.refreshToken === "string" ? login.refreshToken : null,
    token_expires_at: new Date(Date.now() + (expiresIn > 0 ? expiresIn * 1000 : 20 * 60 * 1000)).toISOString(),
  });
  const acc = rows?.[0];
  if (!acc) throw new HttpError("Gagal menyimpan akun MaxAdz.", 500);
  // Ambil saldo poin awal (bila gagal, biarkan null — bukan penghalang).
  try {
    const bal = await withToken(acc, (t) => mxCall("/points/balance", { token: t }));
    await touchPoints(acc.id, bal);
  } catch { /* saldo menyusul */ }
  return { id: acc.id };
}

/** Kirim kode OTP email MaxAdz: register (akun baru) atau reset (lupa password). */
async function adminSendCode(body: Record<string, unknown>): Promise<unknown> {
  const email = requireStr(body.email, "Email", 320);
  const purpose = body.purpose === "register" ? "register" : "reset";
  const path = purpose === "register" ? "/auth/email/send-code" : "/auth/email/password/send-code";
  await mxCred(path, { email }, 120_000);
  return { ok: true, purpose };
}

/**
 * Simpan sesi MaxAdz hasil login di situs resmi (WebView admin).
 * Token divalidasi dulu ke MaxAdz; email sama → update token (upsert),
 * selain itu → buat baris baru. password dikosongkan (tak diketahui);
 * perpanjangan sesi memakai refresh_token.
 */
async function adminSaveSession(body: Record<string, unknown>): Promise<unknown> {
  const label = requireStr(body.label, "Label akun", 80);
  const email = requireStr(body.email, "Email", 320);
  const accessToken = requireStr(body.access_token, "access_token", 8192);
  const refreshToken = typeof body.refresh_token === "string" ? body.refresh_token.slice(0, 4096) : "";

  let bal: unknown;
  try {
    bal = await mxCall("/points/balance", { token: accessToken, timeoutMs: 30_000 });
  } catch (e) {
    if (e instanceof HttpError && (e.message === "__AUTH__" || e.status === 401)) {
      throw new HttpError("Token dari situs MaxAdz tidak valid atau kedaluwarsa. Login ulang, lalu simpan lagi.", 401);
    }
    throw e;
  }
  const b = typeof bal === "object" && bal !== null ? (bal as Record<string, unknown>) : {};
  const raw = b.balance;
  const points = typeof raw === "number" ? raw : typeof raw === "string" && raw.trim() ? Number(raw) : null;
  const validPoints = points !== null && Number.isFinite(points) ? points : undefined;
  // Kedaluwarsa konservatif — perpanjangan lewat refresh_token saat dipakai.
  const tokenExpires = new Date(Date.now() + 60 * 60 * 1000).toISOString();

  const existing = await restJson<Array<{ id: number }>>(
    `maxadz_accounts?select=id&email=eq.${encodeURIComponent(email)}&limit=1`,
  );
  if (existing?.length) {
    const id = existing[0].id;
    await patch("maxadz_accounts", `id=eq.${id}`, {
      label, access_token: accessToken, refresh_token: refreshToken,
      token_expires_at: tokenExpires,
      ...(validPoints !== undefined ? { points: validPoints } : {}),
      status: "active", last_error: null, updated_at: nowIso(),
    });
    return { id, points: validPoints ?? null, updated: true };
  }
  const rows = await insert<MxAccount>("maxadz_accounts", {
    label, email, password: "",
    access_token: accessToken, refresh_token: refreshToken,
    token_expires_at: tokenExpires,
    ...(validPoints !== undefined ? { points: validPoints } : {}),
    status: "active", is_active: true,
  });
  const acc = rows?.[0];
  if (!acc) throw new HttpError("Gagal menyimpan sesi MaxAdz.", 500);
  return { id: acc.id, points: validPoints ?? null, updated: false };
}

async function adminBalance(id?: number): Promise<unknown> {
  const rows = id
    ? await restJson<MxAccount[]>(`maxadz_accounts?select=*&id=eq.${id}&limit=1`)
    : await restJson<MxAccount[]>("maxadz_accounts?select=*&is_active=eq.true&order=created_at.asc");
  const list = rows ?? [];
  if (!list.length) throw new HttpError("Akun MaxAdz tidak ditemukan.", 404);
  const out = [];
  for (const acc of list) {
    try {
      const bal = await withToken(acc, (t) => mxCall("/points/balance", { token: t }));
      await touchPoints(acc.id, bal);
      const b = typeof bal === "object" && bal !== null ? (bal as Record<string, unknown>) : {};
      out.push({ id: acc.id, label: acc.label, points: b.balance ?? null, ok: true });
    } catch (e) {
      out.push({ id: acc.id, label: acc.label, points: null, ok: false, error: (e as Error).message });
      await patch("maxadz_accounts", `id=eq.${acc.id}`, {
        last_error: (e as Error).message.slice(0, 300), updated_at: nowIso(),
      });
    }
  }
  return { accounts: out };
}

/** Batasan satu model dari /creation/options; null bila tidak ditemukan. */
type ModelLimits = {
  ratios: string[];
  resolutions: string[];
  qualities: string[];
  durations: number[];
  maxRefImages: number;
};

function limitsOf(options: Record<string, unknown>, modelId: string, video: boolean): ModelLimits | null {
  const list = (video ? options.videoModels : options.imageModels) as unknown;
  if (!Array.isArray(list) || !list.length) return null;
  const models = list.filter((m): m is Record<string, unknown> => typeof m === "object" && m !== null);
  const target = models.find((m) => String(m.modelId ?? "") === modelId) ?? models[0];
  if (!target) return null;
  const out: ModelLimits = { ratios: [], resolutions: [], qualities: [], durations: [], maxRefImages: 0 };

  const readSchemes = (schemes: unknown) => {
    if (!Array.isArray(schemes)) return;
    for (const raw of schemes) {
      if (typeof raw !== "object" || raw === null) continue;
      const s = raw as Record<string, unknown>;
      const c = (typeof s.constraints === "object" && s.constraints !== null ? s.constraints : {}) as Record<string, unknown>;
      const arr = (key: string): string[] =>
        Array.isArray(c[key]) ? (c[key] as unknown[]).map((v) => String(v)).filter((v) => v.trim() !== "") : [];
      if (video) {
        out.ratios.push(...arr("ratio"));
        out.resolutions.push(...arr("resolution").map((v) => v.toLowerCase()));
      } else {
        out.ratios.push(...(arr("size").length ? arr("size") : arr("ratio")));
        out.qualities.push(...arr("quality"));
      }
      const dr = typeof s.durationRange === "object" && s.durationRange !== null ? s.durationRange as Record<string, unknown> : null;
      if (dr) {
        for (const key of ["min", "max"]) {
          const v = Number(dr[key]);
          if (Number.isFinite(v) && v >= 1 && v <= 120) out.durations.push(v);
        }
      }
      if (Array.isArray(s.skus)) {
        for (const sku of s.skus as unknown[]) {
          if (typeof sku !== "object" || sku === null) continue;
          for (const key of ["min_duration", "max_duration", "duration"]) {
            const v = Number((sku as Record<string, unknown>)[key]);
            if (Number.isFinite(v) && v >= 1 && v <= 120) out.durations.push(v);
          }
        }
      }
    }
  };

  readSchemes(target.schemes);
  const byMode = target.schemesByMode;
  if (!video && typeof byMode === "object" && byMode !== null) {
    for (const key of Object.keys(byMode as Record<string, unknown>)) {
      readSchemes((byMode as Record<string, unknown>)[key]);
    }
  }
  const cap = Number(target.maxRefImages);
  out.maxRefImages = Number.isFinite(cap) && cap >= 1 && cap <= 10 ? cap : 0;
  out.ratios = [...new Set(out.ratios)];
  out.resolutions = [...new Set(out.resolutions)];
  out.qualities = [...new Set(out.qualities)];
  out.durations = [...new Set(out.durations)].sort((a, b) => a - b);
  return out;
}

/**
 * Rapikan parameter generate agar cocok dengan model yang dipilih. MaxAdz
 * memvalidasi ratio/resolution/quality/duration terhadap SKU model; nilai yang
 * tidak ada di daftar membuat server jatuh ke default atau menolak (3038 dsb).
 */
function fitParams(
  options: Record<string, unknown>,
  modelId: string,
  video: boolean,
  input: { ratio?: string; resolution?: string; quality?: string; duration?: number; refCount?: number },
): { ratio?: string; resolution?: string; quality?: string; duration?: number; maxRefImages: number; notes: string[] } {
  const lim = limitsOf(options, modelId, video);
  const notes: string[] = [];
  const pick = (value: string | undefined, allowed: string[], label: string): string | undefined => {
    const v = (value ?? "").trim();
    if (!allowed.length) return v || undefined;
    if (v && allowed.some((a) => a.toLowerCase() === v.toLowerCase())) {
      return allowed.find((a) => a.toLowerCase() === v.toLowerCase());
    }
    if (v) notes.push(`${label} "${v}" tidak tersedia untuk model ini → dipakai ${allowed[0]}`);
    return allowed[0];
  };
  const ratio = pick(input.ratio, lim?.ratios ?? [], "rasio");
  const resolution = video ? pick(input.resolution, lim?.resolutions ?? [], "resolusi") : undefined;
  const quality = video ? undefined : pick(input.quality, lim?.qualities ?? [], "kualitas");
  let duration: number | undefined;
  if (video) {
    const allowed = lim?.durations ?? [];
    const want = Number(input.duration);
    if (allowed.length) {
      duration = Number.isFinite(want) && want > 0
        ? allowed.reduce((best, d) => (Math.abs(d - want) < Math.abs(best - want) ? d : best), allowed[0])
        : allowed[0];
      if (Number.isFinite(want) && want > 0 && duration !== want) {
        notes.push(`durasi ${want} dtk tidak tersedia untuk model ini → dipakai ${duration} dtk`);
      }
    } else if (Number.isFinite(want) && want > 0) {
      duration = want;
    }
  }
  const maxRef = lim?.maxRefImages && lim.maxRefImages >= 1 ? lim.maxRefImages : 10;
  return { ratio, resolution, quality, duration, maxRefImages: maxRef, notes };
}

/** Opsi generate dari akun round-robin (dipakai untuk memvalidasi parameter). */
async function loadOptions(acc: MxAccount): Promise<Record<string, unknown>> {
  const data = await withToken(acc, (t) => mxCall("/creation/options", { token: t }));
  return (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
}

async function userOptions(): Promise<unknown> {
  const acc = await pickAccount();
  const data = await withToken(acc, (t) => mxCall("/creation/options", { token: t }));
  return { options: data ?? {}, provider_ready: true };
}

async function userPoints(): Promise<unknown> {
  const acc = await pickAccount();
  const bal = await withToken(acc, (t) => mxCall("/points/balance", { token: t }));
  await touchPoints(acc.id, bal);
  const b = typeof bal === "object" && bal !== null ? (bal as Record<string, unknown>) : {};
  return { balance: b.balance ?? 0 };
}

async function userEstimate(body: Record<string, unknown>): Promise<unknown> {
  const acc = await pickAccount();
  const mode = Number(body.mode ?? 2);
  const video = mode !== 1;
  const modelId = body.model_id ? String(body.model_id) : "";
  // Estimasi harus memakai parameter yang sama dengan submit (kontrol).
  let fitted = { ratio: body.ratio ? String(body.ratio) : undefined, resolution: body.resolution ? String(body.resolution) : undefined,
    quality: body.quality ? String(body.quality) : undefined, duration: body.duration != null ? Number(body.duration) : undefined,
    maxRefImages: 10, notes: [] as string[] };
  try {
    fitted = fitParams(await loadOptions(acc), modelId, video, fitted);
  } catch { /* biarkan apa adanya */ }

  const payload: Record<string, unknown> = { mode };
  if (modelId) payload.modelId = modelId;
  if (fitted.ratio) payload.ratio = fitted.ratio;
  if (!video && fitted.quality) payload.quality = fitted.quality;
  if (video && fitted.resolution) payload.resolution = fitted.resolution;
  if (video && fitted.duration != null) payload.duration = fitted.duration;
  // refImageCount hanya bermakna di mode gambar (0 = teks→gambar); video mengabaikan.
  if (!video && body.ref_image_count != null) {
    payload.refImageCount = Math.max(0, Math.min(fitted.maxRefImages, Number(body.ref_image_count) || 0));
  }
  const data = await withToken(acc, (t) =>
    mxCall("/creation/points/calculate", { method: "POST", body: payload, token: t }));
  return { estimate: data ?? {} };
}

async function userSubmit(body: Record<string, unknown>): Promise<unknown> {
  const prompt = requireStr(body.prompt, "Prompt", 4000);
  const acc = await pickAccount();
  const mode = Number(body.mode ?? 2);
  const video = mode !== 1;
  const modelId = body.model_id ? String(body.model_id) : "";

  // Parameter disesuaikan dulu dengan batasan model (ratio/resolution/quality/
  // durasi + batas referensi). Tanpa ini MaxAdz memakai default diam-diam atau
  // menolak permintaan saat nilainya tidak ada di SKU model.
  let fitted = { ratio: body.ratio ? String(body.ratio) : undefined, resolution: body.resolution ? String(body.resolution) : undefined,
    quality: body.quality ? String(body.quality) : undefined, duration: body.duration != null ? Number(body.duration) : undefined,
    maxRefImages: 10, notes: [] as string[] };
  try {
    const options = await loadOptions(acc);
    fitted = fitParams(options, modelId, video, fitted);
  } catch { /* /creation/options gagal → kirim apa adanya, MaxAdz tetap memvalidasi */ }

  const refCap = fitted.maxRefImages;
  if (Array.isArray(body.ref_images) && body.ref_images.length > refCap) {
    throw new HttpError(`Model ini menerima maksimal ${refCap} gambar referensi (dikirim ${body.ref_images.length}).`, 400);
  }

  const payload: Record<string, unknown> = { mode, prompt };
  if (modelId) payload.modelId = modelId;
  if (fitted.ratio) payload.ratio = fitted.ratio;
  if (!video && fitted.quality) payload.quality = fitted.quality;
  if (video && fitted.resolution) payload.resolution = fitted.resolution;
  if (video && fitted.duration != null) payload.duration = fitted.duration;
  if (body.template_id) payload.templateId = String(body.template_id);
  // RefImageItem: skema OpenAPI memakai imageUrl, tetapi validator /creation/submit
  // (Bean Validation @NotBlank pada field `url`) menagih `url`. Kirim keduanya agar
  // lolos validasi sekaligus tetap sah menurut skema. Item tanpa URL valid dibuang —
  // kalau tidak, satu entri kosong menggagalkan SELURUH submit.
  if (Array.isArray(body.ref_images) && body.ref_images.length) {
    const urls = body.ref_images
      .map((u) => (typeof u === "string" ? u.trim() : ""))
      .filter((u) => /^https?:\/\//i.test(u))
      .slice(0, refCap);
    if (urls.length) {
      payload.refImages = urls.map((u, i) => ({
        url: u,
        imageUrl: u,
        sortOrder: i,
        label: `Gambar ${i + 1}`,
        name: `Gambar ${i + 1}`,
      }));
    }
  }
  try {
    const data = await withToken(acc, (t) =>
      mxCall("/creation/submit", { method: "POST", body: payload, token: t, timeoutMs: 90_000 })) as Record<string, unknown>;
    const recordId = String(data?.recordId ?? data?.record_id ?? "");
    if (!recordId) throw new HttpError("MaxAdz tidak mengembalikan ID hasil generate.", 502);
    // account_id = pemilik record — klien wajib mengirimnya saat poll status.
    return { record_id: recordId, task_id: String(data?.taskId ?? data?.task_id ?? ""), account_id: acc.id };
  } catch (e) {
    if (e instanceof HttpError && e.status !== 401 && e.message !== "__AUTH__") {
      await patch("maxadz_accounts", `id=eq.${acc.id}`, {
        last_error: e.message.slice(0, 300), updated_at: nowIso(),
      });
    }
    throw e;
  }
}

async function userStatus(body: Record<string, unknown>): Promise<unknown> {
  const recordId = requireStr(body.record_id, "record_id", 64);
  // Record dimiliki akun yang menjalankan submit — wajib akun yang sama.
  // account_id dikirim klien (dari submit/list); tanpa itu → akun round-robin.
  const wantedId = Number(body.account_id);
  let acc: MxAccount;
  if (Number.isFinite(wantedId) && wantedId > 0) {
    const rows = await restJson<MxAccount[]>(`maxadz_accounts?select=*&id=eq.${wantedId}&limit=1`);
    acc = rows?.[0];
    if (!acc) throw new HttpError("Akun MaxAdz pemilik record ini tidak ditemukan.", 404);
  } else {
    acc = await pickAccount();
  }
  const data = await withToken(acc, (t) => mxCall(`/creation/${encodeURIComponent(recordId)}`, { token: t }));
  const r = (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
  // Normalisasi snake_case agar klien tidak menebak.
  const pick = (...keys: string[]): unknown => {
    for (const k of keys) if (r[k] !== undefined && r[k] !== null) return r[k];
    return null;
  };
  const statusRaw = pick("status");
  const status = typeof statusRaw === "number" ? statusRaw : Number(statusRaw ?? -1);
  return {
    record: {
      id: String(pick("id", "recordId") ?? recordId),
      account_id: acc.id,
      type: typeof r.type === "number" ? r.type : 2,
      status: Number.isFinite(status) ? status : 0,
      prompt: String(pick("prompt") ?? ""),
      result_url: pick("resultUrl", "result_url", "videoUrl"),
      cover_url: pick("coverUrl", "cover_url", "thumbnailUrl"),
      error_msg: pick("errorMsg", "error_msg", "errorMessage"),
      model_name: pick("modelName", "model_name"),
      ratio: pick("ratio"),
      quality: pick("quality"),
      resolution: pick("resolution"),
      duration: pick("duration"),
      created_at: pick("createdAt", "created_at"),
    },
  };
}

async function userList(body: Record<string, unknown>): Promise<unknown> {
  const pageSize = Math.min(100, Math.max(1, Number(body.page_size ?? 20) || 20));
  const payload: Record<string, unknown> = {
    pageNum: Math.max(1, Number(body.page_num ?? 1) || 1),
    pageSize,
    // type: 1=gambar 2=video; tanpa kiriman → default video (kompatibel lama).
    type: body.type != null ? Number(body.type) : 2,
  };
  if (body.status != null) payload.status = Number(body.status);
  // Riwayat = gabungan SEMUA akun aktif (record bersifat per-akun di MaxAdz).
  const accounts = await restJson<MxAccount[]>(
    "maxadz_accounts?select=*&is_active=eq.true&status=eq.active&order=created_at.asc",
  );
  const list = accounts ?? [];
  if (!list.length) throw new HttpError("Belum ada akun MaxAdz aktif. Mintalah admin menambahkan akun di Admin Center → Provider.", 409);

  const all: Array<Record<string, unknown>> = [];
  const failed: Array<{ id: number; error: string }> = [];
  for (const acc of list) {
    try {
      const data = await withToken(acc, (t) =>
        mxCall("/creation/list", { method: "POST", body: payload, token: t })) as Record<string, unknown> | null;
      const records = Array.isArray(data?.records) ? data!.records : [];
      for (const raw of records) {
        const r = (typeof raw === "object" && raw !== null ? raw : {}) as Record<string, unknown>;
        const pick = (...keys: string[]): unknown => {
          for (const k of keys) if (r[k] !== undefined && r[k] !== null) return r[k];
          return null;
        };
        const statusRaw = pick("status");
        all.push({
          id: String(pick("id") ?? ""),
          account_id: acc.id,
          type: typeof r.type === "number" ? r.type : 2,
          status: typeof statusRaw === "number" ? statusRaw : Number(statusRaw ?? 0),
          prompt: String(pick("prompt") ?? ""),
          result_url: pick("resultUrl", "result_url"),
          cover_url: pick("coverUrl", "cover_url"),
          error_msg: pick("errorMsg", "error_msg"),
          model_name: pick("modelName", "model_name"),
          ratio: pick("ratio"),
          quality: pick("quality"),
          resolution: pick("resolution"),
          duration: pick("duration"),
          created_at: pick("createdAt", "created_at"),
        });
      }
    } catch (e) {
      failed.push({ id: acc.id, error: (e as Error).message.slice(0, 200) });
    }
  }
  if (!all.length && failed.length === list.length) {
    throw new HttpError(failed[0].error || "Gagal mengambil riwayat MaxAdz.", 502);
  }
  // ISO-8601 → urut menurun (terbaru dulu).
  all.sort((a, b) => String(b.created_at ?? "").localeCompare(String(a.created_at ?? "")));
  return {
    records: all.slice(0, pageSize),
    total: all.length,
    pages: 1,
    ...(failed.length ? { account_errors: failed } : {}),
  };
}

async function userUpload(body: Record<string, unknown>): Promise<unknown> {
  const b64 = requireStr(body.image_base64, "image_base64", 40_000_000);
  const declared = typeof body.mime === "string" ? body.mime.trim().toLowerCase() : "";
  // Selain gambar (mis. video referensi) tetap boleh diunggah — MaxAdz menyimpan
  // non-gambar apa adanya. Hanya MIME berbahaya yang ditolak.
  const mime = /^[a-z0-9.+-]+\/[a-z0-9.+-]+$/.test(declared) && declared.length <= 100
    && !/^text\/html|^application\/(javascript|xhtml)/.test(declared)
    ? declared
    : "image/jpeg";
  const isImage = mime.startsWith("image/");
  let bytes: Uint8Array;
  try {
    bytes = Uint8Array.from(atob(b64.replace(/^data:[^,]+,/, "")), (c) => c.charCodeAt(0));
  } catch {
    throw new HttpError("Berkas referensi tidak valid.", 400);
  }
  // Video jauh lebih besar dari gambar (video iklan 5–10 detik bisa >20 MB).
  const limit = isImage ? 8 * 1024 * 1024 : 60 * 1024 * 1024;
  if (bytes.length > limit) {
    throw new HttpError(
      isImage ? "Gambar referensi terlalu besar (maks 8 MB)." : "Video referensi terlalu besar (maks 60 MB).",
      400,
    );
  }
  const ext = (() => {
    const m = mime.match(/^[a-z]+\/([a-z0-9.+-]+)$/);
    const sub = (m?.[1] ?? "").replace("mpeg", "mp4").replace("quicktime", "mov");
    return sub && sub.length <= 5 ? sub : (isImage ? "jpg" : "mp4");
  })();
  const fileName = (() => {
    const name = typeof body.name === "string" ? body.name.trim() : "";
    return name && /^[\w.\-]{1,80}$/.test(name) ? name : `ref-${Date.now().toString(36)}.${ext}`;
  })();
  const acc = await pickAccount();
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mime }), fileName);
  const data = await withToken(acc, (t) =>
    mxCall("/file/upload", { form, token: t, timeoutMs: 120_000 })) as Record<string, unknown> | null;
  const url = String(data?.url ?? "");
  if (!url.startsWith("http")) throw new HttpError("Upload referensi gagal.", 502);
  return { url };
}

// ---- Referensi video: info + ambil frame (FFmpeg MaxAdz) ----
/** Decode payload base64 klien (dipakai upload gambar/video referensi). */
function decodeBase64Payload(body: Record<string, unknown>, maxBytes: number): { bytes: Uint8Array; mime: string; name: string } {
  const b64 = requireStr(body.file_base64 ?? body.image_base64, "file_base64", 90_000_000);
  const declared = typeof body.mime === "string" ? body.mime.trim().toLowerCase() : "";
  const mime = /^[a-z0-9.+-]+\/[a-z0-9.+-]+$/.test(declared) && declared.length <= 100
    ? declared
    : "video/mp4";
  let bytes: Uint8Array;
  try {
    bytes = Uint8Array.from(atob(b64.replace(/^data:[^,]+,/, "")), (c) => c.charCodeAt(0));
  } catch {
    throw new HttpError("Berkas referensi tidak valid.", 400);
  }
  if (bytes.length > maxBytes) {
    throw new HttpError(`Berkas referensi terlalu besar (${Math.round(bytes.length / 1048576)} MB, maks ${Math.round(maxBytes / 1048576)} MB).`, 400);
  }
  const rawName = typeof body.name === "string" ? body.name.trim() : "";
  const name = rawName && /^[\w.\- ]{1,120}$/.test(rawName) ? rawName : `ref-${Date.now().toString(36)}.mp4`;
  return { bytes, mime, name };
}

/** Durasi/resolusi video referensi (draft dulu, lalu /ffmpeg/videos/info). */
async function userVideoInfo(body: Record<string, unknown>): Promise<unknown> {
  const { bytes, mime, name } = decodeBase64Payload(body, 60 * 1024 * 1024);
  const acc = await pickAccount();
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mime }), name);
  form.append("params", new Blob([JSON.stringify({})], { type: "application/json" }));
  const data = await withToken(acc, (t) =>
    mxCall("/ffmpeg/videos/info", { form, token: t, timeoutMs: 180_000 })) as Record<string, unknown> | null;
  return { info: data ?? {} };
}

/** Frame video referensi pada detik tertentu → URL gambar (dipakai sebagai refImages). */
async function userVideoFrames(body: Record<string, unknown>): Promise<unknown> {
  const { bytes, mime, name } = decodeBase64Payload(body, 60 * 1024 * 1024);
  const tsRaw = Array.isArray(body.timestamps) ? body.timestamps : [];
  const timestamps = tsRaw
    .map((t) => Number(t))
    .filter((t) => Number.isFinite(t) && t >= 0 && t <= 600)
    .slice(0, 4);
  if (!timestamps.length) throw new HttpError("Timestamp frame tidak valid.", 400);
  const acc = await pickAccount();
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mime }), name);
  form.append("params", new Blob([JSON.stringify({ timestamps })], { type: "application/json" }));
  const data = await withToken(acc, (t) =>
    mxCall("/ffmpeg/frames/extract", { form, token: t, timeoutMs: 240_000 }));
  const rawFrames = Array.isArray(data) ? data : [];
  if (!rawFrames.length) {
    // FFmpeg MaxAdz menjawab {url} tunggal untuk frame pertama; format lain (mis.
    // {frames:[...]}) tetap ditangani supaya tidak rapuh.
    const single = (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
    const nested = Array.isArray(single.frames) ? single.frames as unknown[] : [];
    rawFrames.push(...nested, single);
  }
  const frames = rawFrames.map((raw) => {
    const f = (typeof raw === "object" && raw !== null ? raw : {}) as Record<string, unknown>;
    const url = String(f.url ?? f.imageUrl ?? "");
    // Bentuk respons tidak dijanjikan stabil: durasi/timestamp bisa dalam
    // detik (timestampSec) atau milidetik (timestampMs / *Millis).
    const sec = f.timestampSec ?? f.timestamp_sec;
    const ms = f.timestampMs ?? f.timestamp_ms ?? f.timeMillis ?? f.timestampMillis ?? f.timeMs;
    const timestamp_sec = typeof sec === "number"
      ? sec
      : typeof ms === "number" ? ms / 1000 : 0;
    return { url, timestamp_sec };
  }).filter((f) => f.url.startsWith("http"));
  if (!frames.length) {
    throw new HttpError(
      "Frame video referensi tidak bisa diambil. Pastikan videonya MP4 sehat (< 60 MB, ada gambar bergerak).",
      422,
    );
  }
  return { frames };
}

// ---- Template (创作模板: kategori, daftar, detail) ----
/** Kategori template — endpoint publik, tanpa token. */
async function userTemplateCategories(): Promise<unknown> {
  const data = await mxCall("/creation/template/category/list", { timeoutMs: 30_000 });
  return { categories: Array.isArray(data) ? data : [] };
}

/** Daftar template terbit (type: 1=gambar 2=video, categoryId?, keyword?). */
async function userTemplates(body: Record<string, unknown>): Promise<unknown> {
  const payload: Record<string, unknown> = {
    pageNum: Math.max(1, Number(body.page_num ?? 1) || 1),
    pageSize: Math.min(100, Math.max(1, Number(body.page_size ?? 24) || 24)),
  };
  if (body.type != null) payload.type = Number(body.type);
  if (body.category_id != null) payload.categoryId = Number(body.category_id);
  if (typeof body.keyword === "string" && body.keyword.trim()) payload.keyword = body.keyword.trim();
  const acc = await pickAccount();
  const data = await withToken(acc, (t) =>
    mxCall("/creation/template/list", { method: "POST", body: payload, token: t, timeoutMs: 30_000 }));
  return { templates: data ?? {} };
}

/** Detail template (preset prompt/model/ratio/duration — diisi ke form generate). */
async function userTemplateDetail(body: Record<string, unknown>): Promise<unknown> {
  const id = requireStr(body.template_id, "template_id", 64);
  const acc = await pickAccount();
  const data = await withToken(acc, (t) =>
    mxCall(`/creation/template/${encodeURIComponent(id)}`, { token: t, timeoutMs: 30_000 }));
  return { template: data ?? {} };
}

// ------------------------------------------------------------------- entry ---
async function handle(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method tidak didukung." }, 405);

  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "Body JSON tidak valid." }, 400); }
  const action = String(body.action ?? "");

  const caller = await requireUser(req);
  if (caller instanceof Response) return caller;
  const canGenerate = caller.staff || caller.subscriber;

  try {
    switch (action) {
      // ---- Admin Center → Provider → MaxAdz (staff only) ----
      case "accounts":
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        return json(await adminAccounts());
      case "create": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        return json(await adminCreate(body));
      }
      case "send_code": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        return json(await adminSendCode(body));
      }
      case "save_session": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        return json(await adminSaveSession(body));
      }
      case "set_active": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        const id = Number(body.id);
        if (!Number.isFinite(id)) return json({ error: "ID akun tidak valid." }, 400);
        await patch("maxadz_accounts", `id=eq.${id}`, {
          is_active: !!body.active, updated_at: nowIso(),
        });
        return json({ ok: true });
      }
      case "delete": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        const id = Number(body.id);
        if (!Number.isFinite(id)) return json({ error: "ID akun tidak valid." }, 400);
        await restJson(`maxadz_accounts?id=eq.${id}`, { method: "DELETE" });
        return json({ ok: true });
      }
      case "balance": {
        if (!caller.staff) return json({ error: "Hanya admin." }, 403);
        return json(await adminBalance(body.id != null ? Number(body.id) : undefined));
      }

      // ---- Generate → MaxAdz Video ----
      case "options":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userOptions());
      case "points":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userPoints());
      case "estimate":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userEstimate(body));
      case "submit":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userSubmit(body));
      case "status":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userStatus(body));
      case "list":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userList(body));
      case "upload":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userUpload(body));
      case "video_info":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userVideoInfo(body));
      case "video_frames":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userVideoFrames(body));
      case "template_categories":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userTemplateCategories());
      case "templates":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userTemplates(body));
      case "template_detail":
        if (!canGenerate) return json({ error: "Fitur ini untuk pelanggan aktif." }, 403);
        return json(await userTemplateDetail(body));
      default:
        return json({ error: `Aksi tidak dikenal: ${action || "(kosong)"}` }, 400);
    }
  } catch (e) {
    const err = e as HttpError;
    const status = typeof err.status === "number" ? err.status : 500;
    const message = err.message === "__AUTH__"
      ? "Sesi MaxAdz kedaluwarsa dan gagal diperbarui. Coba lagi, atau periksa akun di Admin Center."
      : (err.message || "Terjadi kesalahan pada server MaxAdz.");
    return json({ error: message }, status);
  }
}

Deno.serve(handle);
