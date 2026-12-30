// Deploy this entrypoint as maxadz-gen (bundle with tools/build-maxadz-gen.sh).
// Restored from the deployed gen handler; account/auth/status contracts stay intact.
import { generationParams } from "../_shared/maxadz-params.ts";

import { assertAccountActive } from "../_shared/account-status.ts";
import { resolveMaxAdzPassword } from "../_shared/maxadz-password.ts";
import {
  encryptedMaxAdzTokenFields,
  resolveMaxAdzAccessToken,
  resolveMaxAdzRefreshToken,
} from "../_shared/maxadz-token.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const MX_BASE = "https://maxadz.com/api";
const MX_REGION = "GLOBAL";
const MX_LANG = "id-ID";
const MX_UA = "Mozilla/5.0 (Linux; Android 14) Mobile Safari/537.36";
// Poin tidak cukup (multibahasa: zh/en/id) → pesan ramah di aplikasi.
const INSUFFICIENT_RE =
  /积分不足|credit\s*insufficient|insufficient\s+(credits?|points?|poin)|(credits?|points?|poin)\s+insufficient|kredit tidak cukup|poin tidak (?:cukup|mencukupi)|not enough (credits?|points?|poin)/i;

const corsHeaders: Record<string, string> = {
  "X-Flowgen-MaxAdz-Revision": "credit-failover-v4",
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
async function patch(table: string, filter: string, body: Record<string, unknown>) {
  return await restJson<unknown[]>(`${table}?${filter}`, {
    method: "PATCH",
    headers: { Prefer: "return=minimal" },
    body: JSON.stringify(body),
  });
}
const nowIso = () => new Date().toISOString();

// -------------------------------------------------------------------- auth --
type Caller = { id: string };
async function requireUser(req: Request): Promise<Caller | Response> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, user.id, json);
  if (blocked) return blocked;
  // FLOWGEN gratis untuk semua — tanpa gerbang langganan/role di jalur ini.
  return { id: user.id };
}

// -------------------------------------------------------------- MaxAdz API --
type MxAccount = {
  id: number; label: string; email: string; password?: string | null;
  password_encrypted?: string | null;
  access_token?: string | null; refresh_token?: string | null;
  access_token_encrypted?: string | null; refresh_token_encrypted?: string | null;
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
    "User-Agent": MX_UA,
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
        ? { ...(opts.token ? { Authorization: `Bearer ${opts.token}` } : {}), "X-Region": MX_REGION, "Accept-Language": MX_LANG, "User-Agent": MX_UA }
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
    ...(await encryptedMaxAdzTokenFields(
      String(login.accessToken ?? ""),
      typeof login.refreshToken === "string" ? login.refreshToken : null,
    )),
    token_expires_at: new Date(Date.now() + ttlMs).toISOString(), updated_at: nowIso(),
  });
  // A token refresh is not evidence that an ambiguous submit was checked. Do
  // not clear a quarantine (or a concurrent quarantine) during status polling.
  await patch("maxadz_accounts", `id=eq.${id}&status=eq.active`, { last_error: "" });
}

/**
 * Token valid untuk akun; refresh (lalu login ulang) bila kedaluwarsa/401.
 * `forceRefresh` dipakai saat API menjawab 401 meski token masih kelihatan sah.
 */
async function ensureToken(acc: MxAccount, forceRefresh = false): Promise<string> {
  const fresh = await restJson<MxAccount[]>(
    `maxadz_accounts?select=*&id=eq.${acc.id}&limit=1`,
  ).then((r) => r?.[0] ?? acc);

  const storedAccess = await resolveMaxAdzAccessToken(fresh);
  const storedRefresh = await resolveMaxAdzRefreshToken(fresh);
  if (!forceRefresh && storedAccess) {
    const exp = Date.parse(fresh.token_expires_at ?? "") || 0;
    if (exp > Date.now() + 60_000) return storedAccess;
  }
  if (storedRefresh) {
    try {
      const data = await mxCall("/auth/refresh", {
        method: "POST", body: { refreshToken: storedRefresh }, timeoutMs: 30_000,
      }) as Record<string, unknown>;
      if (data && typeof data.accessToken === "string") {
        await saveTokens(fresh.id, data);
        return String(data.accessToken);
      }
    } catch { /* jatuh ke login email di bawah */ }
  }
  const login = await mxLogin(fresh.email, await resolveMaxAdzPassword(fresh));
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
  if (!acc) throw new HttpError("Tidak ada akun MaxAdz siap. Periksa atau tambahkan akun di Admin Center → Provider; akun yang ditahan perlu dipulihkan admin.", 409);
  await patch("maxadz_accounts", `id=eq.${acc.id}`, {
    last_used_at: nowIso(), use_count: (acc.use_count ?? 0) + 1, updated_at: nowIso(),
  });
  return acc;
}


function requireStr(v: unknown, name: string, max = 4000): string {
  const s = typeof v === "string" ? v.trim() : "";
  if (!s) throw new HttpError(`${name} wajib diisi.`, 400);
  return s.slice(0, max);
}

const pickFrom = (data: Record<string, unknown>) => (...keys: string[]): unknown => {
  for (const key of keys) if (data[key] !== undefined && data[key] !== null) return data[key];
  return null;
};

async function persistSubmitted(record: Record<string, unknown>): Promise<boolean> {
  // Keep the deployed best-effort persistence contract: a successful provider
  // submission must not be reported as failed just because storage is down.
  return await restJson("maxadz_records?on_conflict=record_id", {
    method: "POST",
    headers: { Prefer: "resolution=merge-duplicates,return=minimal" },
    body: JSON.stringify({ ...record, updated_at: nowIso() }),
  }).then(() => true).catch(() => false);
}

async function persistStatus(callerId: string, recordId: string, status: number, data: Record<string, unknown>): Promise<void> {
  const pick = pickFrom(data);
  const text = (v: unknown) => typeof v === "string" && v.trim() ? v.trim().slice(0, 2000) : null;
  await patch("maxadz_records", `record_id=eq.${encodeURIComponent(recordId)}&user_id=eq.${callerId}`, {
    status: Number.isFinite(status) ? status : 0,
    result_url: text(pick("resultUrl", "result_url", "videoUrl")),
    cover_url: text(pick("coverUrl", "cover_url", "thumbnailUrl")),
    error_msg: text(pick("errorMsg", "error_msg", "errorMessage", "failReason", "reason")),
    updated_at: nowIso(),
  }).catch(() => {});
}

async function loadOptions(acc: MxAccount): Promise<Record<string, unknown>> {
  const data = await withToken(acc, (token) => mxCall("/creation/options", { token }));
  return (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
}

async function paramsFor(acc: MxAccount, body: Record<string, unknown>) {
  // Only the options fetch may fail open. Normalization must run OUTSIDE the
  // catch so provider failures cannot bypass the ten-second account limit.
  const options = await loadOptions(acc).catch(() => ({}));
  return generationParams(options, body);
}

async function userEstimate(body: Record<string, unknown>): Promise<unknown> {
  const acc = await pickAccount();
  const { payload, fitted } = await paramsFor(acc, body);
  if (payload.mode === 1 && body.ref_image_count != null) {
    payload.refImageCount = Math.max(0, Math.min(fitted.maxRefImages, Number(body.ref_image_count) || 0));
  }
  const data = await withToken(acc, (token) =>
    mxCall("/creation/points/calculate", { method: "POST", body: payload, token }));
  return { estimate: data ?? {} };
}

const rpc = <T>(name: string, body: unknown) => restJson<T>(`rpc/${name}`, { method: "POST", body: JSON.stringify(body) });
type Claim = { account: MxAccount; lease: string };
async function verifyCredit(claim: Claim): Promise<number> {
  const data = await withToken(claim.account, (token) => mxCall("/points/balance", { token, timeoutMs: 6000 })) as Record<string, unknown> | null;
  const raw = data?.balance;
  const points = typeof raw === "number" ? raw : typeof raw === "string" && /^[0-9]+$/.test(raw.trim()) ? Number(raw) : NaN;
  if (!Number.isSafeInteger(points) || points < 0) throw new HttpError("Saldo MaxAdz tidak dapat diverifikasi. Akun tidak dihapus.", 503);
  await rpc("maxadz_generation_credit", { p_id: claim.account.id, p_lease: claim.lease, p_points: points });
  return points;
}

async function userSubmit(caller: Caller, body: Record<string, unknown>): Promise<unknown> {
  requireStr(body.prompt, "Prompt", 4000);
  const excluded: number[] = [];
  const deadline = Date.now() + 20_000;
  let verified = false;
  while (excluded.length < 12 && Date.now() < deadline) {
    const claim = await rpc<Claim | null>("maxadz_claim_generation", { p_excluded: excluded });
    if (!claim) break;
    excluded.push(claim.account.id);
    let uncertain = false;
    try {
      let points: number;
      try { points = await verifyCredit(claim); }
      catch { continue; } // Unknown/failed balance is never treated as zero.
      verified = true;
      if (points < 50) continue; // Release atomically deletes, or drains existing tasks first.
      try {
        const { history_saved, ...submitted } = await submitWithAccount(caller, body, claim.account);
        // A provider record ID proves acceptance. A database history outage is
        // not provider uncertainty; never retry or quarantine the whole account.
        // Skip post-credit retirement when history could not track the task.
        if (history_saved) await verifyCredit(claim).catch(() => {});
        return submitted;
      } catch (e) {
        if (e instanceof HttpError && e.status === 402) {
          // Definitive rejection: safely rotate; delete ONLY if a fresh balance is <50.
          await verifyCredit(claim).catch(() => {});
          continue;
        }
        uncertain = e instanceof HttpError && e.status >= 500;
        throw e; // Timeout/5xx/missing record ID must not create a duplicate on another account.
      }
    } finally {
      await rpc("maxadz_release_generation", { p_id: claim.account.id, p_lease: claim.lease, p_uncertain: uncertain }).catch(() => {});
    }
  }
  throw new HttpError(verified
    ? "Tidak ada akun MaxAdz siap dengan kredit minimal 50 atau cukup untuk permintaan ini. Tambahkan akun lain."
    : "Akun MaxAdz belum siap atau saldo belum terverifikasi. Coba lagi atau periksa Admin Center → Provider.", verified ? 402 : 503);
}

async function submitWithAccount(caller: Caller, body: Record<string, unknown>, acc: MxAccount) {
  const prompt = requireStr(body.prompt, "Prompt", 4000);
  const { payload, fitted } = await paramsFor(acc, body);
  const video = payload.mode !== 1;
  const refs = Array.isArray(body.ref_images)
    ? body.ref_images.map((u) => typeof u === "string" ? u.trim() : "").filter((u) => /^https?:\/\//i.test(u)) : [];
  if (refs.length > fitted.maxRefImages) {
    throw new HttpError(`Model ini menerima maksimal ${fitted.maxRefImages} gambar referensi (dikirim ${refs.length}).`, 400);
  }
  payload.prompt = prompt;
  if (body.template_id) payload.templateId = String(body.template_id);
  if (refs.length) payload.refImages = refs.map((url, i) => ({
    url, imageUrl: url, sortOrder: i, label: `Gambar ${i + 1}`, name: `Gambar ${i + 1}`,
  }));
  try {
    const data = await withToken(acc, (token) =>
      mxCall("/creation/submit", { method: "POST", body: payload, token, timeoutMs: 90_000 })) as Record<string, unknown>;
    const recordId = String(data?.recordId ?? data?.record_id ?? "");
    if (!recordId) throw new HttpError("MaxAdz tidak mengembalikan ID hasil generate.", 502);
    const history_saved = await persistSubmitted({
      prompt, user_id: caller.id, record_id: recordId, account_id: acc.id, mode: payload.mode, status: 0,
      model_id: payload.modelId || null,
      ratio: fitted.ratio ?? null, resolution: video ? fitted.resolution ?? null : null,
      quality: video ? null : fitted.quality ?? null, duration: video ? fitted.duration ?? null : null,
      template_id: body.template_id ? String(body.template_id) : null,
      ref_count: refs.length, ref_urls: refs, error_msg: null,
    });
    return { record_id: recordId, task_id: String(data?.taskId ?? data?.task_id ?? ""), account_id: acc.id, history_saved };
  } catch (e) {
    if (e instanceof HttpError && e.status !== 401 && e.message !== "__AUTH__") {
      await patch("maxadz_accounts", `id=eq.${acc.id}`, {
        last_error: e.message.slice(0, 300), updated_at: nowIso(),
      }).catch(() => {});
    }
    throw e;
  }
}

async function userStatus(caller: Caller, body: Record<string, unknown>): Promise<unknown> {
  const recordId = requireStr(body.record_id, "record_id", 64);
  // Kepemilikan dari record lokal caller; account_id body tidak dipercaya.
  const records = await restJson<Array<Record<string, unknown>>>(
    `maxadz_records?select=*&record_id=eq.${encodeURIComponent(recordId)}&user_id=eq.${caller.id}`);
  const saved = records?.[0];
  if (!saved) throw new HttpError("Tidak ada.", 404);
  const accountId = +saved.account_id;
  const acc = accountId > 0
    ? (await restJson<MxAccount[]>(`maxadz_accounts?select=*&id=eq.${accountId}`))?.[0] : undefined;
  if (!acc) {
    if (+saved.status === 1 || +saved.status === 2) return { record: { ...saved, id: saved.record_id, type: saved.mode } };
    throw new HttpError("Akun pemilik record tidak ditemukan.", 404);
  }
  const data = await withToken(acc, (token) => mxCall(`/creation/${encodeURIComponent(recordId)}`, { token }));
  const r = (typeof data === "object" && data !== null ? data : {}) as Record<string, unknown>;
  const pick = pickFrom(r);
  const statusRaw = pick("status");
  const status = typeof statusRaw === "number" ? statusRaw : Number(statusRaw ?? -1);
  await persistStatus(caller.id, recordId, status, r);
  return { record: {
    id: String(pick("id", "recordId") ?? recordId), account_id: acc.id,
    type: typeof r.type === "number" ? r.type : 2, status: Number.isFinite(status) ? status : 0,
    prompt: String(pick("prompt") ?? ""),
    result_url: pick("resultUrl", "result_url", "videoUrl"),
    cover_url: pick("coverUrl", "cover_url", "thumbnailUrl"),
    error_msg: pick("errorMsg", "error_msg", "errorMessage"),
    model_name: pick("modelName", "model_name"), ratio: pick("ratio"), quality: pick("quality"),
    resolution: pick("resolution"), duration: pick("duration"), created_at: pick("createdAt", "created_at"),
  } };
}

async function userRecords(caller: Caller): Promise<unknown> {
  const columns = "record_id,account_id,mode,status,model_id,model_name,prompt,ratio,resolution,quality,duration,template_id,ref_count,ref_urls,result_url,cover_url,error_msg,created_at,updated_at";
  return { records: await restJson(`maxadz_records?select=${columns}&user_id=eq.${encodeURIComponent(caller.id)}&order=created_at.desc&limit=50`) ?? [] };
}

const ACTIONS = ["submit", "status", "records", "estimate"];
export async function handle(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method tidak didukung." }, 405);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "Body JSON tidak valid." }, 400); }
  try {
    const caller = await requireUser(req);
    if (caller instanceof Response) return caller;
    const action = String(body.action ?? "");
    if (!ACTIONS.includes(action)) return json({ error: "Aksi ini bukan bagian generate MaxAdz." }, 400);
    switch (action) {
      case "submit": return json(await userSubmit(caller, body));
      case "estimate": return json(await userEstimate(body));
      case "status": return json(await userStatus(caller, body));
      default: return json(await userRecords(caller));
    }
  } catch (e) {
    const err = e as HttpError;
    const message = err.message === "__AUTH__"
      ? "Sesi MaxAdz kedaluwarsa dan gagal diperbarui. Coba lagi, atau periksa akun di Admin Center."
      : err.message || "Terjadi kesalahan pada server MaxAdz.";
    return json({ error: message }, typeof err.status === "number" ? err.status : 500);
  }
}

Deno.serve(handle);
