// Staff-only MaxAdz balance refresh. A balance check must never clear a held
// submit or overwrite its warning; only the explicit recovery action may do so.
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
const serviceKey = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const MX = "https://maxadz.com/api";
const ACCOUNT_FIELDS = "id,label,email,password_encrypted,access_token_encrypted,refresh_token_encrypted,token_expires_at,status,is_active";
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

class HttpError extends Error {
  status: number;
  constructor(message: string, status = 502) { super(message); this.status = status; }
}
type Account = {
  id: number; label: string; email: string; password_encrypted: string | null;
  access_token_encrypted: string | null; refresh_token_encrypted: string | null; token_expires_at: string | null;
  status: string; is_active: boolean;
};
type BalanceResult = { id: number; label: string; points: number | null; ok: boolean; error?: string; status?: number };

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json", "Cache-Control": "no-store" } });
}
const now = () => new Date().toISOString();
function serviceHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return { apikey: serviceKey, Authorization: `Bearer ${serviceKey}`, "Content-Type": "application/json", ...extra };
}
async function rest<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, { ...init, headers: { ...serviceHeaders(), ...(init.headers as Record<string, string> ?? {}) } });
  const text = await res.text();
  if (!res.ok) throw new HttpError("Gagal mengakses data akun MaxAdz di database.", 500);
  return (text ? JSON.parse(text) : null) as T;
}
async function patch(id: number, body: Record<string, unknown>) {
  return await rest(`maxadz_accounts?id=eq.${id}`, { method: "PATCH", headers: { Prefer: "return=minimal" }, body: JSON.stringify(body) });
}
async function staff(req: Request): Promise<Response | null> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(`${SUPABASE_URL}/auth/v1/user`, { headers: { apikey: anonKey || serviceKey, Authorization: auth } });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid. Silakan login kembali." }, 401);
  const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, user.id, json);
  if (blocked) return blocked;
  const roles = await rest<Array<{ role: string }>>(`user_roles?select=role&user_id=eq.${encodeURIComponent(user.id)}&role=in.(admin,owner)&limit=1`);
  return roles?.length ? null : json({ error: "Hanya admin." }, 403);
}

function providerMessage(raw: unknown): string {
  if (typeof raw !== "string") return "";
  const text = raw.trim();
  if (/bearer\s+\S+|access[_ -]?token|refresh[_ -]?token|password\s*[:=]/i.test(text)) return "";
  return text.slice(0, 160);
}
async function mx(path: string, opts: { method?: string; token?: string; body?: unknown; timeout?: number } = {}): Promise<unknown> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), opts.timeout ?? 20_000);
  try {
    const headers: Record<string, string> = { "Content-Type": "application/json", Accept: "application/json", "X-Region": "GLOBAL", "Accept-Language": "id-ID", "User-Agent": "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36" };
    if (opts.token) headers.Authorization = `Bearer ${opts.token}`;
    const res = await fetch(MX + path, { method: opts.method ?? (opts.body === undefined ? "GET" : "POST"), headers, body: opts.body === undefined ? undefined : JSON.stringify(opts.body), signal: controller.signal });
    const text = await res.text();
    let data: Record<string, unknown> | null = null;
    try { data = text ? JSON.parse(text) : null; } catch { data = null; }
    const code = typeof data?.code === "number" ? data.code : null;
    const msg = providerMessage(data?.msg ?? data?.message ?? data?.desc);
    if (res.ok && (code === 0 || code === 200)) return data?.data;
    if (res.ok && code === null && data && !("code" in data)) return data;
    if (res.status === 429 || code === 429 || /rate.?limit|too many requests|terlalu banyak permintaan/i.test(msg)) {
      throw new HttpError("MaxAdz sedang membatasi permintaan. Tunggu ±1 menit lalu coba lagi.", 429);
    }
    if (res.status === 401 || code === 401 || code === 1007) throw new HttpError("__AUTH__", 401);
    throw new HttpError(msg || `MaxAdz menolak pemeriksaan saldo (${res.status}).`, res.status >= 400 && res.status < 600 ? res.status : 502);
  } catch (e) {
    if (e instanceof HttpError) throw e;
    if ((e as Error).name === "AbortError") throw new HttpError("MaxAdz tidak merespon saat memeriksa saldo. Coba lagi.", 504);
    throw new HttpError("Gagal menghubungi MaxAdz untuk memeriksa saldo.", 502);
  } finally { clearTimeout(timer); }
}
async function saveTokens(id: number, data: Record<string, unknown>, previousRefresh: string | null) {
  const ttl = typeof data.expiresIn === "number" && data.expiresIn > 0 ? data.expiresIn * 1000 : 20 * 60 * 1000;
  await patch(id, { ...(await encryptedMaxAdzTokenFields(String(data.accessToken), typeof data.refreshToken === "string" && data.refreshToken ? data.refreshToken : previousRefresh)), token_expires_at: new Date(Date.now() + ttl).toISOString(), updated_at: now() });
}
async function token(acc: Account, force = false): Promise<string> {
  const fresh = (await rest<Account[]>(`maxadz_accounts?select=${ACCOUNT_FIELDS}&id=eq.${acc.id}&limit=1`))?.[0] ?? acc;
  const expiry = Date.parse(fresh.token_expires_at ?? "") || 0;
  const storedAccess = await resolveMaxAdzAccessToken(fresh);
  const storedRefresh = await resolveMaxAdzRefreshToken(fresh);
  if (!force && storedAccess && (expiry > Date.now() + 60_000 || !expiry || (!storedRefresh && !fresh.password_encrypted))) return storedAccess;
  if (storedRefresh) {
    try {
      const data = await mx("/auth/refresh", { method: "POST", body: { refreshToken: storedRefresh }, timeout: 30_000 }) as Record<string, unknown> | null;
      if (data && typeof data.accessToken === "string" && data.accessToken) { await saveTokens(fresh.id, data, storedRefresh); return data.accessToken; }
    } catch (e) { if (e instanceof HttpError && e.status === 429) throw e; }
  }
  const password = await resolveMaxAdzPassword(fresh);
  if (!password) throw new HttpError("Sesi MaxAdz kedaluwarsa. Login ulang akun ini di situs MaxAdz.", 401);
  try {
    const data = await mx("/auth/email/login", { method: "POST", body: { email: fresh.email, password }, timeout: 30_000 }) as Record<string, unknown> | null;
    if (!data || typeof data.accessToken !== "string" || !data.accessToken) throw new HttpError("Login MaxAdz gagal. Periksa email dan password akun.", 401);
    await saveTokens(fresh.id, data, storedRefresh);
    return data.accessToken;
  } catch (e) {
    if (e instanceof HttpError && e.message === "__AUTH__") throw new HttpError("Email/password MaxAdz ditolak. Login ulang akun ini di Admin Center.", 401);
    throw e;
  }
}
async function withToken(acc: Account, fn: (t: string) => Promise<unknown>): Promise<unknown> {
  try { return await fn(await token(acc)); }
  catch (e) { if (e instanceof HttpError && e.message === "__AUTH__") return await fn(await token(acc, true)); throw e; }
}
function points(data: unknown): number {
  const raw = typeof data === "object" && data !== null ? (data as Record<string, unknown>).balance : null;
  const value = typeof raw === "number" ? raw : typeof raw === "string" && /^\d+$/.test(raw.trim()) ? Number(raw.trim()) : NaN;
  if (!Number.isSafeInteger(value) || value < 0) throw new HttpError("MaxAdz tidak mengembalikan saldo yang valid. Saldo lama tidak diubah.", 502);
  return value;
}
async function balance(acc: Account): Promise<BalanceResult> {
  try {
    const data = await withToken(acc, (t) => mx("/points/balance", { token: t, timeout: 15_000 }));
    const value = points(data);
    await patch(acc.id, { points: value, updated_at: now() });
    return { id: acc.id, label: acc.label, points: value, ok: true };
  } catch (e) {
    const err = e instanceof HttpError ? e : new HttpError("Gagal memeriksa saldo MaxAdz.", 502);
    const message = err.message === "__AUTH__" ? "Sesi MaxAdz kedaluwarsa. Login ulang akun ini di Admin Center." : err.message;
    // Warnings (including submit_unknown) are never overwritten by a balance check.
    return { id: acc.id, label: acc.label, points: null, ok: false, error: message, status: err.status };
  }
}

export async function handle(req: Request): Promise<Response> {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "Method tidak didukung." }, 405);
  let body: Record<string, unknown>;
  try { body = await req.json(); } catch { return json({ error: "Body JSON tidak valid." }, 400); }
  if (String(body.action ?? "") !== "balance") return json({ error: "Aksi tidak dikenal." }, 400);
  try {
    const denied = await staff(req);
    if (denied) return denied;
    const id = body.id == null ? null : Number(body.id);
    if (id !== null && (!Number.isSafeInteger(id) || id <= 0)) return json({ error: "ID akun tidak valid." }, 400);
    const accounts = await rest<Account[]>(id !== null ? `maxadz_accounts?select=${ACCOUNT_FIELDS}&id=eq.${id}&limit=1` : `maxadz_accounts?select=${ACCOUNT_FIELDS}&is_active=eq.true&order=created_at.asc`);
    if (!accounts?.length) return json({ error: "Akun MaxAdz tidak ditemukan." }, 404);
    const results: BalanceResult[] = [];
    for (const acc of accounts) results.push(await balance(acc));
    if (id !== null && !results[0].ok) return json({ accounts: results, error: results[0].error }, results[0].status ?? 502);
    if (id === null && results.every((r) => !r.ok)) return json({ accounts: results, error: results[0].error }, results[0].status ?? 502);
    return json({ accounts: results });
  } catch (e) {
    const err = e instanceof HttpError ? e : new HttpError("Gagal memeriksa saldo MaxAdz.", 500);
    return json({ error: err.message }, err.status);
  }
}
Deno.serve(handle);
