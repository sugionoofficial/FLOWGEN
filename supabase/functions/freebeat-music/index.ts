// Freebeat Music untuk FLOWGEN (v0.5.17) — porting sistem Freebeat MCP BLEA-AI.
//
// POST JSON { action, ... } (Authorization: Bearer <JWT user FLOWGEN>):
//   Staff (owner/admin) — Admin Center → Provider → Freebeat:
//     accounts                      → daftar akun (tanpa token)
//     create {label}                → kartu akun baru (status pending) → {id}
//     oauth_start {account_id}      → registrasi klien OAuth dinamis + PKCE → {authorize_url, state, redirect_uri}
//     oauth_result {state}          → hasil callback OAuth {result, message, email}
//     set_active {id, active}       → ON/OFF akun
//     delete {id}                   → hapus akun
//     balance {id?}                 → cek saldo kredit Freebeat (satu / semua akun)
//   Pelanggan aktif / staff — halaman Generate → Freebeat Music:
//     config                        → model musik (bawaan + katalog live) & status provider
//     generate {model_id, prompt, lyrics?, instrumental?, duration_seconds?}
//                                   → baris generation_history (music, processing) → {id}
//     status {id}                   → poll task Freebeat; selesai → result_urls audio + cover
//     refresh {id}                  → URL audio baru (URL CDN Freebeat bisa kedaluwarsa)
//
// GET /freebeat-music/callback?code&state → redirect OAuth Freebeat. Kode ditukar di
// server memakai verifier PKCE yang tersimpan, token disimpan di freebeat_accounts.
//
// Token Freebeat hanya ada di tabel freebeat_accounts (RLS tertutup, service role).

import { assertAccountActive } from "../_shared/account-status.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const FB_ENDPOINT = "https://freebeat.ai/api/mcp";
const FB_REGISTER = "https://freebeat.ai/oauth/register";
const FB_AUTH = "https://freebeat.ai/oauth/authorize";
const FB_TOKEN = "https://freebeat.ai/oauth/token";
const READ_SCOPE = "freebeat:read";
const GEN_SCOPE = "freebeat:generate";
// Freebeat (WAF) menolak request tanpa User-Agent → 403 / server_error.
const UA = "Mozilla/5.0 (compatible; FLOWGEN/1.0; +https://github.com/sugionoofficial/FLOWGEN)";
const REFRESH_WINDOW_MS = 5 * 60 * 1000;
const TASK_ID = /^[A-Za-z0-9_.:-]{1,256}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const MAX_ACTIVE_PER_USER = 3;
// Freebeat memverifikasi "connection" OAuth-nya sendiri di sisi mereka. Koneksi
// bisa dicabut dari akun Freebeat / kedaluwarsa walau access token kita masih
// berlaku — gejalanya: handshake MCP sukses, tapi setiap tool call ditolak
// "connection could not be verified". Setelah reconnect yang sukses, koneksi
// baru pulih; akun dengan error ini ditandai perlu login ulang (tidak di-failover
// diam-diam karena generate selalu berakhir di akun yang sama).
const CONNECTION_LOST_RE = /could not be verified|connection (?:has )?(?:expired|revoked|invalid)|reconnect (?:your|the) account|unauthori[sz]ed|access[ _-]denied|permission[ _-]denied|invalid[ _-](?:access[ _-])?token|(?:expired|revoked)[ _-](?:access[ _-])?token|token[ _-](?:expired|invalid|revoked)|not[ _-](?:authenticated|logged[ _-]in)/i;
const MAX_PROVIDER_CREDITS = Number(Deno.env.get("FREEBEAT_MUSIC_MAX_PROVIDER_CREDITS") ?? "") || 5000;

const BUILTIN_MODELS = [
  { model_id: 129, name: "Lyria 3 Pro" },
  { model_id: 194, name: "Suno v6" },
  { model_id: 195, name: "Suno v6 Wild" },
  { model_id: 196, name: "Suno v6 Mini" },
  { model_id: 193, name: "Lyria 3.5" },
  { model_id: 130, name: "MiniMax Music 3" },
  { model_id: 185, name: "Mureka V9.5" },
];

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

class HttpError extends Error {
  status: number;
  httpStatus?: number;
  balanceExhausted?: boolean;
  failover?: boolean;
  constructor(message: string, status = 502, extra: Partial<HttpError> = {}) {
    super(message);
    this.status = status;
    Object.assign(this, extra);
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
  // requireUser hanya dipanggil jalur POST; callback OAuth (GET) tidak
  // melewati sini dan tidak boleh diblokir status akun.
  const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, user.id, json);
  if (blocked) return blocked;
  const uid = encodeURIComponent(user.id);
  const roles = await restJson<Array<{ role: string }>>(`user_roles?select=role&user_id=eq.${uid}&role=in.(admin,owner)&limit=1`);
  // FLOWGEN kini gratis untuk semua — tanpa gerbang langganan.
  return { id: user.id, staff: (roles?.length ?? 0) > 0, subscriber: true };
}

// ------------------------------------------------------------------ crypto --
function b64url(bytes: ArrayBuffer | Uint8Array): string {
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let s = "";
  for (const b of arr) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
function randomToken(): string {
  return b64url(crypto.getRandomValues(new Uint8Array(32)));
}
function decodeJwtClaims(token: unknown): Record<string, unknown> | null {
  try {
    const parts = String(token ?? "").split(".");
    if (parts.length !== 3 || !parts[1]) return null;
    const s = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const txt = new TextDecoder().decode(
      Uint8Array.from(atob(s + "=".repeat((4 - s.length % 4) % 4)), (c) => c.charCodeAt(0)),
    );
    const o = JSON.parse(txt);
    return o && typeof o === "object" && !Array.isArray(o) ? o : null;
  } catch {
    return null;
  }
}
// deno-lint-ignore no-explicit-any
function emailFrom(obj: any): string {
  if (!obj || typeof obj !== "object") return "";
  for (const c of [obj.email, obj.user_email, obj.account_email, obj.primary_email, obj.mail, obj.preferred_username,
    obj.upn, obj.username, obj.user?.email, obj.account?.email, obj.profile?.email, obj.data?.email, obj.data?.user?.email]) {
    if (typeof c === "string") {
      const v = c.trim().slice(0, 320);
      if (EMAIL_RE.test(v)) return v;
    }
  }
  return "";
}
// deno-lint-ignore no-explicit-any
function subjectFrom(obj: any): string {
  if (!obj || typeof obj !== "object") return "";
  for (const c of [obj.sub, obj.user_id, obj.account_id, obj.uid, obj.id, obj.user?.id, obj.data?.id]) {
    if ((typeof c === "string" && c.trim()) || (typeof c === "number" && Number.isFinite(c))) return String(c).trim().slice(0, 128);
  }
  return "";
}

// ------------------------------------------------------------------- OAuth --
function redirectUri(): string {
  return `${SUPABASE_URL}/functions/v1/freebeat-music/callback`;
}
// deno-lint-ignore no-explicit-any
async function oauthJson(url: string, init: RequestInit, stage: string): Promise<any> {
  let res: Response;
  try {
    res = await fetch(url, { ...init, redirect: "manual", signal: AbortSignal.timeout(20000) });
  } catch (e) {
    throw new HttpError(`OAuth Freebeat (${stage}) tidak dapat dihubungi: ${String((e as Error)?.message ?? e).slice(0, 120)}`, 502);
  }
  const text = await res.text();
  // deno-lint-ignore no-explicit-any
  let data: any = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  if (!res.ok) {
    const code = typeof data?.error === "string" ? data.error : "";
    const desc = typeof data?.error_description === "string" ? data.error_description.slice(0, 200) : "";
    throw Object.assign(new HttpError(`OAuth Freebeat (${stage}) ditolak (HTTP ${res.status}${code ? ` ${code}` : ""})${desc ? `: ${desc}` : ""}.`, res.status === 401 ? 401 : 502, { httpStatus: res.status }), { oauthCode: code });
  }
  if (!data || typeof data !== "object") throw new HttpError(`Respons OAuth Freebeat (${stage}) tidak valid.`, 502);
  return data;
}

async function registerClient(redirect: string): Promise<string> {
  const headers = { "content-type": "application/json", accept: "application/json", "user-agent": UA };
  const base = {
    client_name: "FLOWGEN Freebeat Music",
    redirect_uris: [redirect],
    token_endpoint_auth_method: "none",
    response_types: ["code"],
    scope: `${READ_SCOPE} ${GEN_SCOPE}`,
  };
  const attempts = [
    { grant_types: ["authorization_code", "refresh_token"], delay: 0 },
    { grant_types: ["authorization_code", "refresh_token"], delay: 400 },
    { grant_types: ["authorization_code"], delay: 0 },
  ];
  let last: unknown = null;
  for (const a of attempts) {
    if (a.delay) await new Promise((r) => setTimeout(r, a.delay));
    try {
      const reg = await oauthJson(FB_REGISTER, { method: "POST", headers, body: JSON.stringify({ ...base, grant_types: a.grant_types }) }, "register");
      if (typeof reg.client_id !== "string" || !reg.client_id || reg.client_id.length > 500) {
        throw new HttpError("Registrasi klien Freebeat tidak mengembalikan client ID.", 502);
      }
      return reg.client_id;
    } catch (e) {
      last = e;
      // deno-lint-ignore no-explicit-any
      if ((e as any)?.oauthCode !== "server_error") throw e;
    }
  }
  throw last;
}

async function resolveIdentity(tokens: Record<string, unknown>): Promise<{ email: string; subject: string }> {
  const idClaims = decodeJwtClaims(tokens.id_token);
  const accClaims = decodeJwtClaims(tokens.access_token);
  let email = emailFrom(tokens) || emailFrom(idClaims) || emailFrom(accClaims);
  let subject = subjectFrom(idClaims) || subjectFrom(accClaims) || subjectFrom(tokens);
  if (email) return { email, subject };
  for (const endpoint of ["https://freebeat.ai/oauth/userinfo", "https://freebeat.ai/api/oauth/userinfo"]) {
    try {
      const res = await fetch(endpoint, {
        headers: { authorization: `Bearer ${tokens.access_token}`, accept: "application/json", "user-agent": UA },
        redirect: "error",
        signal: AbortSignal.timeout(5000),
      });
      if (!res.ok) continue;
      const profile = await res.json().catch(() => null);
      email = emailFrom(profile) || email;
      subject = subject || subjectFrom(profile);
      if (email) break;
    } catch { /* opsional */ }
  }
  return { email, subject };
}

// ---------------------------------------------------------------- accounts --
type Account = {
  id: string;
  label: string;
  email: string;
  client_id: string | null;
  access_token: string | null;
  refresh_token: string | null;
  token_expires_at: string | null;
  generate_access: boolean;
  is_active: boolean;
  status: string;
  balance_credits: number | null;
  limited_until: string | null;
  last_used_at: string | null;
  use_count: number;
};
const ACCOUNT_COLS =
  "id,label,email,client_id,access_token,refresh_token,token_expires_at,generate_access,is_active,status,balance_credits,limited_until,last_used_at,use_count";

async function readAccount(id: string): Promise<Account | null> {
  const rows = await restJson<Account[]>(`freebeat_accounts?select=${ACCOUNT_COLS}&id=eq.${encodeURIComponent(id)}&limit=1`);
  return rows?.[0] ?? null;
}

async function loadPool(preferredId: string | null = null): Promise<Account[]> {
  const rows = await restJson<Account[]>(
    `freebeat_accounts?select=${ACCOUNT_COLS}&is_active=eq.true&status=eq.connected&generate_access=eq.true` +
      `&order=last_used_at.asc.nullsfirst&limit=50`,
  );
  const now = Date.now();
  const usable = (rows ?? []).filter((a) => !a.limited_until || Date.parse(a.limited_until) < now);
  if (preferredId) usable.sort((a, b) => (a.id === preferredId ? -1 : b.id === preferredId ? 1 : 0));
  return usable;
}

async function recordOutcome(account: Account, ok: boolean, error: string | null = null, extra: Record<string, unknown> = {}) {
  const body: Record<string, unknown> = { updated_at: nowIso(), ...extra };
  if (ok) {
    body.last_used_at = nowIso();
    body.last_error = null;
    body.use_count = (Number(account.use_count) || 0) + 1;
  } else if (error) {
    body.last_error = error.slice(0, 300);
  }
  await patch("freebeat_accounts", `id=eq.${account.id}`, body).catch(() => {});
}

async function refreshTokens(account: Account): Promise<Account | null> {
  if (!account.refresh_token || !account.client_id) return null;
  const body = new URLSearchParams({
    grant_type: "refresh_token",
    client_id: account.client_id,
    refresh_token: account.refresh_token,
    resource: FB_ENDPOINT,
  });
  const tokens = await oauthJson(FB_TOKEN, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded", accept: "application/json", "user-agent": UA },
    body: body.toString(),
  }, "token");
  if (typeof tokens.access_token !== "string" || !tokens.access_token) return null;
  const lifetime = Math.min(86400, Number(tokens.expires_in) || 300);
  const next = {
    access_token: tokens.access_token as string,
    refresh_token: typeof tokens.refresh_token === "string" && tokens.refresh_token ? tokens.refresh_token as string : account.refresh_token,
    token_expires_at: new Date(Date.now() + lifetime * 1000).toISOString(),
  };
  await patch("freebeat_accounts", `id=eq.${account.id}`, { ...next, refresh_lock_until: null, updated_at: nowIso() });
  return { ...account, ...next };
}

/** Token akses yang masih berlaku; refresh dikunci per akun (rotasi refresh token). */
async function ensureFresh(account: Account, force = false): Promise<Account | null> {
  const valid = (a: Account) => !!a.access_token && !!a.token_expires_at && Date.parse(a.token_expires_at) - Date.now() > REFRESH_WINDOW_MS;
  if (!force && valid(account)) return account;
  for (let attempt = 0; attempt < 12; attempt += 1) {
    // Selalu periksa salinan database dulu: request lain mungkin baru me-refresh.
    const stored = await readAccount(account.id);
    if (!stored) return null;
    if (stored.access_token !== account.access_token && valid(stored)) return stored;
    if (!force && valid(stored)) return stored;
    const locked = await restJson<boolean>("rpc/freebeat_lock_refresh", {
      method: "POST",
      body: JSON.stringify({ p_id: account.id, p_seconds: 25 }),
    }).catch(() => false);
    if (locked === true) {
      try {
        const latest = await readAccount(account.id);
        if (!latest) return null;
        if (latest.access_token !== account.access_token && valid(latest)) {
          await patch("freebeat_accounts", `id=eq.${account.id}`, { refresh_lock_until: null }).catch(() => {});
          return latest;
        }
        const renewed = await refreshTokens(latest);
        if (!renewed) throw new HttpError("Refresh token Freebeat ditolak.", 401);
        return renewed;
      } catch (e) {
        const msg = String((e as Error)?.message ?? e);
        const http = (e as HttpError)?.httpStatus;
        const dead = http === 400 || http === 401 || /invalid_grant|invalid_token/i.test(msg);
        await patch("freebeat_accounts", `id=eq.${account.id}`, {
          refresh_lock_until: null,
          ...(dead ? { status: "expired" } : {}),
          last_error: (dead ? "Sesi Freebeat berakhir — login ulang. " : "") + msg.slice(0, 240),
          updated_at: nowIso(),
        }).catch(() => {});
        return null;
      }
    }
    await new Promise((r) => setTimeout(r, 1200));
  }
  return null;
}

// --------------------------------------------------------------------- MCP --
function isBalanceExhausted(payload: unknown, depth = 0): boolean {
  const re = /insufficient[_\s-]?credit|not[\s_-]?enough[\s_-]?credit|(?:out|ran\s+out)[\s_-]?of[\s_-]?credits?|credits?[\s_-]*(?:balance[\s_-]*(?:is[\s_-]*)?(?:too[\s_-]*low|insufficient|empty|0)|exhausted|depleted|insufficient|not[\s_-]+enough|too[\s_-]+low)|balance[\s_-]*(?:is\s*)?(?:0|zero|empty|insufficient|too\s*low)|quota[\s_-]*(?:exceeded|exhausted)|(?:please|kindly)\s*(?:top\s*up|recharge|purchase\s*credits?|buy\s*credits?)/i;
  if (depth > 5 || payload === null || payload === undefined) return false;
  if (typeof payload === "string") return re.test(payload);
  if (Array.isArray(payload)) return payload.slice(0, 20).some((p) => isBalanceExhausted(p, depth + 1));
  if (typeof payload === "object") {
    // deno-lint-ignore no-explicit-any
    const o = payload as any;
    if (o.balanceExhausted === true || o.httpStatus === 402) return true;
    if (String(o.status ?? "").toLowerCase() === "insufficient_credits") return true;
    for (const k of ["reason", "error_code", "code", "error_message", "message", "status_message", "text", "error", "failure", "content", "structuredContent", "details"]) {
      if (k in o && isBalanceExhausted(o[k], depth + 1)) return true;
    }
  }
  return false;
}

/** Koneksi OAuth Freebeat dicabut/kedaluwarsa di sisi provider → wajib login ulang. */
function connectionLostError(): HttpError {
  return new HttpError(
    "Koneksi akun Freebeat sudah tidak diverifikasi oleh Freebeat (bisa kedaluwarsa atau dicabut dari akun Freebeat). Buka Admin Center → Provider → Freebeat lalu tekan Login pada akun tersebut.",
    409,
    { failover: false },
  );
}

function mcpError(stage: string, kind: string, status?: number): HttpError {
  const msg = kind === "timeout" ? "MCP Freebeat tidak merespons."
    : kind === "network" ? "Tidak dapat terhubung ke MCP Freebeat."
    : kind === "http" && (status === 401 || status === 403) ? "Freebeat menolak akses akun (login ulang di Admin Center)."
    : kind === "http" && status === 402 ? "Saldo akun Freebeat habis."
    : kind === "http" ? `MCP Freebeat menolak permintaan (HTTP ${status}).`
    : kind === "rpc" ? "Freebeat menolak permintaan MCP."
    : "Respons MCP Freebeat tidak valid.";
  return new HttpError(`${msg} [FB-${stage.toUpperCase()}-${kind.toUpperCase()}]`, 502, {
    httpStatus: status,
    balanceExhausted: status === 402,
    failover: status === 401 || status === 402 || status === 403,
  });
}

// deno-lint-ignore no-explicit-any
function rpcObject(text: string, id: number, stage: string, captureToolError: boolean): any {
  // deno-lint-ignore no-explicit-any
  let o: any;
  try { o = JSON.parse(text); } catch { return null; }
  if (!o || typeof o !== "object" || Array.isArray(o) || o.id !== id) return null;
  if (o.error) {
    if (captureToolError) return { isError: true, error: o.error };
    const err = mcpError(stage, "rpc");
    if (isBalanceExhausted(o.error)) { err.balanceExhausted = true; err.failover = true; }
    throw err;
  }
  if (!o.result || typeof o.result !== "object" || (o.result.isError && !captureToolError)) {
    const err = mcpError(stage, "rpc");
    if (o.result && isBalanceExhausted(o.result)) { err.balanceExhausted = true; err.failover = true; }
    throw err;
  }
  return o.result;
}

// deno-lint-ignore no-explicit-any
async function rpc(token: string, body: Record<string, unknown>, stage: string, headers: Record<string, string> = {}, captureToolError = false): Promise<{ result: any; sessionId: string | null }> {
  let res: Response;
  try {
    res = await fetch(FB_ENDPOINT, {
      method: "POST",
      redirect: "manual",
      signal: AbortSignal.timeout(30000),
      headers: {
        authorization: `Bearer ${token}`,
        "content-type": "application/json",
        accept: "application/json, text/event-stream",
        "user-agent": UA,
        ...headers,
      },
      body: JSON.stringify(body),
    });
  } catch (e) {
    throw mcpError(stage, ["AbortError", "TimeoutError"].includes((e as Error)?.name) ? "timeout" : "network");
  }
  if (!res.ok) {
    try { await res.body?.cancel(); } catch { /* ignore */ }
    throw mcpError(stage, "http", res.status);
  }
  if (body.id === undefined) {
    try { await res.body?.cancel(); } catch { /* ignore */ }
    return { result: {}, sessionId: null };
  }
  const id = body.id as number;
  const type = (res.headers.get("content-type") ?? "").toLowerCase();
  const sessionId = res.headers.get("mcp-session-id");
  if (!type.includes("text/event-stream")) {
    const text = await res.text();
    const r = rpcObject(text, id, stage, captureToolError);
    if (!r) throw mcpError(stage, "response");
    return { result: r, sessionId };
  }
  // SSE: baca event `data:` sampai objek dengan id yang cocok.
  const reader = res.body!.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  let bytes = 0;
  const parseEvent = (event: string) => {
    const data = event.split(/\r?\n/).filter((l) => l.startsWith("data:")).map((l) => l.slice(5).replace(/^ /, "")).join("\n");
    return data ? rpcObject(data, id, stage, captureToolError) : null;
  };
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        buf += decoder.decode();
        const r = parseEvent(buf);
        if (r) return { result: r, sessionId };
        throw mcpError(stage, "response");
      }
      bytes += value.byteLength;
      if (bytes > 1_048_576) throw mcpError(stage, "size");
      buf += decoder.decode(value, { stream: true });
      let m: RegExpExecArray | null;
      while ((m = /\r?\n\r?\n/.exec(buf))) {
        const event = buf.slice(0, m.index);
        buf = buf.slice(m.index + m[0].length);
        const r = parseEvent(event);
        if (r) return { result: r, sessionId };
      }
    }
  } finally {
    try { reader.cancel().catch(() => {}); } catch { /* ignore */ }
  }
}

async function openMcp(token: string): Promise<Record<string, string>> {
  const init = await rpc(token, {
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: { protocolVersion: "2025-03-26", capabilities: {}, clientInfo: { name: "flowgen-freebeat-music", version: "1.0.0" } },
  }, "init");
  const version = init.result?.protocolVersion;
  if (!["2024-11-05", "2025-03-26", "2025-06-18"].includes(version)) throw mcpError("init", "response");
  const headers: Record<string, string> = { "MCP-Protocol-Version": version, ...(init.sessionId ? { "Mcp-Session-Id": init.sessionId } : {}) };
  await rpc(token, { jsonrpc: "2.0", method: "notifications/initialized" }, "notify", headers);
  return headers;
}

/** Sesi MCP untuk satu akun; bila token ditolak, refresh paksa sekali lalu ulangi. */
async function openAccount(account: Account): Promise<{ account: Account; headers: Record<string, string> }> {
  let acc = await ensureFresh(account);
  if (!acc?.access_token) throw new HttpError("Token Freebeat kedaluwarsa (login ulang di Admin Center).", 401, { failover: true });
  try {
    return { account: acc, headers: await openMcp(acc.access_token) };
  } catch (e) {
    const http = (e as HttpError)?.httpStatus;
    if (http !== 401 && http !== 403) throw e;
    acc = await ensureFresh(acc, true);
    if (!acc?.access_token) throw new HttpError("Token Freebeat ditolak (login ulang di Admin Center).", 401, { failover: true });
    return { account: acc, headers: await openMcp(acc.access_token) };
  }
}

let rpcSeq = 10;
// deno-lint-ignore no-explicit-any
async function callTool(token: string, headers: Record<string, string>, name: string, args: Record<string, unknown>, stage: string, captureToolError = false): Promise<any> {
  rpcSeq += 1;
  const { result } = await rpc(token, { jsonrpc: "2.0", id: rpcSeq, method: "tools/call", params: { name, arguments: args } }, stage, headers, captureToolError);
  return result;
}

// deno-lint-ignore no-explicit-any
function modelContent(result: any): any {
  if (!result || typeof result !== "object") return null;
  if (result.structuredContent && typeof result.structuredContent === "object") return result.structuredContent;
  // deno-lint-ignore no-explicit-any
  const text = Array.isArray(result.content) ? result.content.find((i: any) => i?.type === "text" && typeof i.text === "string")?.text : null;
  if (!text) return null;
  try { return JSON.parse(text); } catch { return { text }; }
}

// deno-lint-ignore no-explicit-any
function extractNumericBalance(payload: any, depth = 0): number | null {
  if (depth > 3 || payload === null || payload === undefined) return null;
  if (typeof payload === "number" && Number.isFinite(payload)) return payload;
  if (Array.isArray(payload)) {
    for (const item of payload.slice(0, 10)) {
      if (item?.type === "text" && typeof item.text === "string") {
        try { const n = extractNumericBalance(JSON.parse(item.text), depth + 1); if (n !== null) return n; } catch { /* ignore */ }
      }
      const n = extractNumericBalance(item, depth + 1);
      if (n !== null) return n;
    }
    return null;
  }
  if (typeof payload !== "object") return null;
  for (const k of ["available_credits", "remaining_credits", "credits", "credit_balance", "balance", "total_credits"]) {
    const raw = payload[k];
    if (typeof raw === "number" && Number.isFinite(raw) && raw >= 0) return raw;
    if (typeof raw === "string" && /^\d+(?:\.\d+)?$/.test(raw.trim())) return Number(raw.trim());
  }
  for (const k of ["structuredContent", "content", "data", "account", "balance"]) {
    if (payload[k] && typeof payload[k] === "object") {
      const n = extractNumericBalance(payload[k], depth + 1);
      if (n !== null) return n;
    }
  }
  return null;
}

async function readBalance(token: string, headers: Record<string, string>): Promise<number | null> {
  try {
    const r = await callTool(token, headers, "get_credit_balance", {}, "balance");
    return extractNumericBalance(r?.structuredContent ?? r?.content ?? null);
  } catch {
    return null;
  }
}

type MusicModel = {
  model_id: number;
  name: string;
  available: boolean;
  credits: number | null;
  supports_duration: boolean;
  supports_lyrics: boolean | null;
  supports_instrumental: boolean | null;
  requires_lyrics: boolean;
};

// deno-lint-ignore no-explicit-any
function catalogList(content: any): any[] | null {
  if (Array.isArray(content)) return content;
  if (!content || typeof content !== "object") return null;
  for (const k of ["models", "items", "data", "results"]) {
    if (Array.isArray(content[k])) return content[k];
    if (content[k] && typeof content[k] === "object" && Array.isArray(content[k].models)) return content[k].models;
  }
  return null;
}

async function fetchMusicModels(token: string, headers: Record<string, string>): Promise<MusicModel[] | null> {
  const r = await callTool(token, headers, "list_music_models", {}, "models");
  const list = catalogList(modelContent(r));
  if (!Array.isArray(list)) return null;
  return list.slice(0, 100).flatMap((item) => {
    if (!item || typeof item !== "object") return [];
    const id = Number(item.model_id ?? item.modelId ?? item.id);
    const name = item.display_name ?? item.displayName ?? item.name;
    if (!Number.isSafeInteger(id) || id <= 0 || typeof name !== "string" || !name.trim()) return [];
    const rawCredits = item.pricing?.credits ?? item.credits;
    const pricingStatus = typeof item.pricing?.status === "string" ? item.pricing.status : null;
    return [{
      model_id: id,
      name: name.trim().slice(0, 120),
      available: item.available !== false && pricingStatus !== "unavailable",
      credits: typeof rawCredits === "number" && Number.isFinite(rawCredits) && rawCredits >= 0 ? rawCredits : null,
      supports_duration: item.supports_duration === true,
      supports_lyrics: typeof item.supports_lyrics === "boolean" ? item.supports_lyrics : null,
      supports_instrumental: typeof item.supports_instrumental === "boolean" ? item.supports_instrumental : null,
      requires_lyrics: item.requires_lyrics === true,
    }];
  });
}

// ------------------------------------------------------------ music params --
type MusicParams = { model_id: number; prompt: string; instrumental?: boolean; lyrics?: string; duration_seconds?: number };

function validateMusic(input: Record<string, unknown>, catalog: MusicModel[] | null): { params: MusicParams; model: MusicModel | null } {
  const modelId = Number(input.model_id);
  if (!Number.isSafeInteger(modelId) || modelId < 1 || modelId > 999999999) throw new HttpError("Pilih model musik yang valid.", 400);
  const prompt = typeof input.prompt === "string" ? input.prompt.trim() : "";
  if (!prompt || prompt.length > 2000) throw new HttpError("Prompt musik wajib diisi (1–2000 karakter).", 400);
  const instrumental = input.instrumental === true;
  const lyricsRaw = typeof input.lyrics === "string" ? input.lyrics.trim() : "";
  if (lyricsRaw.length > 12000) throw new HttpError("Lirik maksimal 12000 karakter.", 400);
  const lyrics = lyricsRaw || null;
  if (instrumental && lyrics) throw new HttpError("Mode instrumental tidak bisa digabung dengan lirik.", 400);
  let duration: number | null = null;
  if (input.duration_seconds !== undefined && input.duration_seconds !== null && input.duration_seconds !== "") {
    const d = Number(input.duration_seconds);
    if (!Number.isFinite(d) || d < 10 || d > 300) throw new HttpError("Durasi harus 10–300 detik.", 400);
    duration = Math.round(d);
  }
  let model: MusicModel | null = null;
  if (Array.isArray(catalog) && catalog.length) {
    model = catalog.find((m) => m.model_id === modelId) ?? null;
    if (!model) throw new HttpError("Model musik tidak ada di katalog Freebeat saat ini.", 400);
    if (!model.available) throw new HttpError(`Model "${model.name}" sedang tidak tersedia di Freebeat.`, 409);
    if (model.requires_lyrics && !lyrics) throw new HttpError(`Model "${model.name}" wajib memakai lirik.`, 400);
    if (model.supports_lyrics === false && lyrics) throw new HttpError(`Model "${model.name}" tidak mendukung lirik.`, 400);
    if (model.supports_instrumental === false && instrumental) throw new HttpError(`Model "${model.name}" tidak mendukung instrumental.`, 400);
    if (duration !== null && !model.supports_duration) duration = null;
  }
  return {
    model,
    params: {
      model_id: modelId,
      prompt,
      ...(instrumental ? { instrumental: true } : {}),
      ...(lyrics ? { lyrics, instrumental: false } : {}),
      ...(duration !== null ? { duration_seconds: duration } : {}),
    },
  };
}

// deno-lint-ignore no-explicit-any
function quotedCredits(content: any): number | null {
  if (!content || typeof content !== "object") return null;
  const c = content.credits ?? content.quote?.credits ?? content.total_credits;
  if ((content.status === undefined || content.status === "quoted") && typeof c === "number" && Number.isFinite(c) && c >= 0 && c <= 1_000_000) return c;
  return null;
}

function safeUrl(v: unknown): string | null {
  if (typeof v !== "string" || v.length > 4096) return null;
  try {
    const u = new URL(v);
    return u.protocol === "https:" && !u.username && !u.password ? u.toString() : null;
  } catch {
    return null;
  }
}
// deno-lint-ignore no-explicit-any
function extractAudios(src: any): string[] {
  const out: string[] = [];
  const push = (v: unknown) => { const s = safeUrl(v); if (s && !out.includes(s)) out.push(s); };
  for (const c of [src?.result?.audio_url, src?.result?.song_url, src?.result?.mp3_url, src?.result?.url, src?.audio_url, src?.song_url, src?.mp3_url]) push(c);
  for (const list of [src?.result?.audios, src?.audios, src?.result?.items, src?.items]) {
    if (!Array.isArray(list)) continue;
    for (const it of list.slice(0, 10)) {
      if (typeof it === "string") push(it);
      else if (it && typeof it === "object") { push(it.audio_url); push(it.song_url); push(it.mp3_url); push(it.url); }
    }
  }
  return out;
}
// deno-lint-ignore no-explicit-any
function extractCover(src: any): string | null {
  return safeUrl(src?.result?.cover_url || src?.cover_url || src?.result?.image_url || src?.image_url ||
    src?.items?.[0]?.cover_url || src?.result?.items?.[0]?.cover_url || src?.audios?.[0]?.cover_url || src?.result?.audios?.[0]?.cover_url);
}
// deno-lint-ignore no-explicit-any
function extractTitle(src: any): string | null {
  const t = src?.result?.title ?? src?.title ?? src?.items?.[0]?.title ?? src?.result?.items?.[0]?.title ?? src?.audios?.[0]?.title;
  return typeof t === "string" && t.trim() ? t.trim().slice(0, 200) : null;
}
// deno-lint-ignore no-explicit-any
function extractDurationMs(src: any): number | null {
  const ms = src?.result?.duration_ms ?? src?.duration_ms ?? src?.items?.[0]?.duration_ms;
  if (typeof ms === "number" && Number.isFinite(ms) && ms >= 0) return Math.round(ms);
  const s = src?.result?.duration ?? src?.duration ?? src?.items?.[0]?.duration;
  if (typeof s === "number" && Number.isFinite(s) && s >= 0) return Math.round(s * 1000);
  return null;
}
// deno-lint-ignore no-explicit-any
function extractFailure(src: any): string {
  for (const v of [src?.failure?.reason, src?.failure?.message, src?.error_message, src?.error?.message, src?.error, src?.message, src?.status_message]) {
    if (typeof v === "string" && v.trim()) return v.trim().slice(0, 240);
  }
  return "";
}

// ------------------------------------------------------------------ actions --
async function actionAccounts() {
  const rows = await restJson<Array<Record<string, unknown>>>(
    "freebeat_accounts?select=id,label,email,status,is_active,generate_access,balance_credits,balance_checked_at," +
      "limited_until,last_used_at,last_login_at,last_error,use_count,token_expires_at,token_issued_at,refresh_token,created_at&order=created_at.asc",
  );
  const now = Date.now();
  return {
    accounts: (rows ?? []).map((r) => {
      const { refresh_token, ...rest } = r;
      // auto_renew = sesi bisa diperpanjang tanpa login ulang (ada refresh token
      // + client OAuth terdaftar untuk grant refresh_token).
      const autoRenew = !!refresh_token;
      const expires = typeof r.token_expires_at === "string" ? Date.parse(r.token_expires_at) : NaN;
      return {
        ...rest,
        has_session: !!refresh_token || r.status === "connected",
        auto_renew: autoRenew,
        access_valid_seconds: Number.isFinite(expires) ? Math.max(0, Math.round((expires - now) / 1000)) : null,
      };
    }),
    redirect_uri: redirectUri(),
  };
}

async function actionCreate(caller: Caller, body: Record<string, unknown>) {
  const label = String(body.label ?? "").trim().slice(0, 80);
  const rows = await insert<{ id: string }>("freebeat_accounts", { label, connected_by: caller.id });
  return { id: rows[0].id };
}

async function actionOauthStart(caller: Caller, body: Record<string, unknown>) {
  const accountId = String(body.account_id ?? "");
  if (!UUID_RE.test(accountId)) throw new HttpError("ID akun tidak valid.", 400);
  const acc = await readAccount(accountId);
  if (!acc) throw new HttpError("Akun Freebeat tidak ditemukan.", 404);
  // Bersihkan sesi OAuth lama (> 30 menit).
  await restJson(`freebeat_oauth_pending?created_at=lt.${encodeURIComponent(new Date(Date.now() - 30 * 60000).toISOString())}`, {
    method: "DELETE",
    headers: { Prefer: "return=minimal" },
  }).catch(() => {});
  const redirect = redirectUri();
  const clientId = await registerClient(redirect);
  const state = randomToken();
  const verifier = randomToken();
  const challenge = b64url(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier)));
  await insert("freebeat_oauth_pending", { state, account_id: accountId, client_id: clientId, verifier, redirect_uri: redirect, created_by: caller.id });
  const url = new URL(FB_AUTH);
  for (const [k, v] of Object.entries({
    response_type: "code",
    client_id: clientId,
    redirect_uri: redirect,
    state,
    code_challenge: challenge,
    code_challenge_method: "S256",
    scope: `${READ_SCOPE} ${GEN_SCOPE}`,
    resource: FB_ENDPOINT,
  })) url.searchParams.set(k, v);
  return { authorize_url: url.toString(), state, redirect_uri: redirect };
}

async function actionOauthResult(body: Record<string, unknown>) {
  const state = String(body.state ?? "");
  if (!state || state.length > 200) throw new HttpError("State tidak valid.", 400);
  const rows = await restJson<Array<{ result: string; message: string | null; account_id: string }>>(
    `freebeat_oauth_pending?select=result,message,account_id&state=eq.${encodeURIComponent(state)}&limit=1`,
  );
  const row = rows?.[0];
  if (!row) return { result: "failed", message: "Sesi login kedaluwarsa. Ulangi login." };
  let email = "";
  if (row.result === "connected") email = (await readAccount(row.account_id))?.email ?? "";
  return { result: row.result, message: row.message ?? "", email };
}

async function oauthCallback(url: URL): Promise<Response> {
  const page = (title: string, msg: string, ok: boolean) =>
    new Response(
      JSON.stringify({ freebeat: ok ? "connected" : "failed", title, message: msg }),
      { status: ok ? 200 : 400, headers: { "Content-Type": "application/json", "Cache-Control": "no-store", "Referrer-Policy": "no-referrer" } },
    );
  const state = url.searchParams.get("state") ?? "";
  if (!state || state.length > 200) return page("Login Freebeat gagal", "State tidak valid.", false);
  const rows = await restJson<Array<{ state: string; account_id: string; client_id: string; verifier: string; redirect_uri: string; result: string; created_at: string }>>(
    `freebeat_oauth_pending?select=state,account_id,client_id,verifier,redirect_uri,result,created_at&state=eq.${encodeURIComponent(state)}&limit=1`,
  );
  const pending = rows?.[0];
  if (!pending) return page("Login Freebeat gagal", "Sesi login tidak ditemukan / kedaluwarsa.", false);
  if (pending.result !== "pending") return page("Login Freebeat", "Sesi login ini sudah diproses.", pending.result === "connected");
  const failPending = async (msg: string) => {
    await patch("freebeat_oauth_pending", `state=eq.${encodeURIComponent(state)}`, { result: "failed", message: msg.slice(0, 300) }).catch(() => {});
    return page("Login Freebeat gagal", msg, false);
  };
  if (Date.now() - Date.parse(pending.created_at) > 30 * 60000) return await failPending("Sesi login kedaluwarsa. Ulangi login.");
  if (url.searchParams.get("error")) {
    return await failPending(`Freebeat menolak izin: ${String(url.searchParams.get("error_description") ?? url.searchParams.get("error")).slice(0, 160)}`);
  }
  const code = url.searchParams.get("code") ?? "";
  if (!code || code.length > 4000) return await failPending("Kode OAuth tidak ada.");
  try {
    const tokens = await oauthJson(FB_TOKEN, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded", accept: "application/json", "user-agent": UA },
      body: new URLSearchParams({
        grant_type: "authorization_code",
        client_id: pending.client_id,
        code,
        redirect_uri: pending.redirect_uri,
        code_verifier: pending.verifier,
        resource: FB_ENDPOINT,
      }).toString(),
    }, "token");
    if (typeof tokens.access_token !== "string" || !tokens.access_token) return await failPending("Freebeat tidak mengembalikan access token.");
    const scope = typeof tokens.scope === "string" ? tokens.scope : `${READ_SCOPE} ${GEN_SCOPE}`;
    const granted = new Set(scope.split(/\s+/).filter(Boolean));
    const generateAccess = granted.has(GEN_SCOPE);
    const lifetime = Math.min(86400, Number(tokens.expires_in) || 300);
    const identity = await resolveIdentity(tokens);
    const acc: Account = {
      id: pending.account_id, label: "", email: identity.email, client_id: pending.client_id,
      access_token: tokens.access_token, refresh_token: typeof tokens.refresh_token === "string" ? tokens.refresh_token : null,
      token_expires_at: new Date(Date.now() + lifetime * 1000).toISOString(), generate_access: generateAccess,
      is_active: true, status: "connected", balance_credits: null, limited_until: null, last_used_at: null, use_count: 0,
    };
    let balance: number | null = null;
    try { balance = await readBalance(acc.access_token!, await openMcp(acc.access_token!)); } catch { /* opsional */ }
    await patch("freebeat_accounts", `id=eq.${pending.account_id}`, {
      ...(identity.email ? { email: identity.email, email_source: "oauth" } : {}),
      ...(identity.subject ? { oauth_subject: identity.subject } : {}),
      client_id: pending.client_id,
      access_token: acc.access_token,
      refresh_token: acc.refresh_token,
      token_expires_at: acc.token_expires_at,
      token_issued_at: nowIso(),
      generate_access: generateAccess,
      status: "connected",
      is_active: true,
      limited_until: null,
      refresh_lock_until: null,
      last_login_at: nowIso(),
      last_error: generateAccess ? null : "Izin freebeat:generate tidak diberikan — akun tidak bisa generate musik.",
      ...(balance !== null ? { balance_credits: balance, balance_checked_at: nowIso() } : {}),
      updated_at: nowIso(),
    });
    await patch("freebeat_oauth_pending", `state=eq.${encodeURIComponent(state)}`, {
      result: "connected",
      message: generateAccess ? "Akun Freebeat terhubung." : "Terhubung tanpa izin generate.",
      verifier: "-",
    });
    return page("Login Freebeat berhasil", "Akun Freebeat terhubung. Kembali ke FLOWGEN.", true);
  } catch (e) {
    return await failPending(String((e as Error)?.message ?? e));
  }
}

async function actionSetActive(body: Record<string, unknown>) {
  const id = String(body.id ?? "");
  if (!UUID_RE.test(id)) throw new HttpError("ID akun tidak valid.", 400);
  await patch("freebeat_accounts", `id=eq.${id}`, { is_active: body.active === true, updated_at: nowIso() });
  return { ok: true };
}

async function actionDelete(body: Record<string, unknown>) {
  const id = String(body.id ?? "");
  if (!UUID_RE.test(id)) throw new HttpError("ID akun tidak valid.", 400);
  await restJson(`freebeat_accounts?id=eq.${id}`, { method: "DELETE", headers: { Prefer: "return=minimal" } });
  return { ok: true };
}

async function actionBalance(body: Record<string, unknown>) {
  const id = typeof body.id === "string" && UUID_RE.test(body.id) ? body.id : null;
  const rows = await restJson<Account[]>(
    `freebeat_accounts?select=${ACCOUNT_COLS}&status=eq.connected${id ? `&id=eq.${id}` : ""}&limit=30`,
  );
  const results: Array<{ id: string; balance: number | null; error?: string }> = [];
  for (const a of rows ?? []) {
    try {
      const opened = await openAccount(a);
      const bal = await readBalance(opened.account.access_token!, opened.headers);
      await patch("freebeat_accounts", `id=eq.${a.id}`, {
        ...(bal !== null ? { balance_credits: bal } : {}),
        balance_checked_at: nowIso(),
        last_error: null,
        updated_at: nowIso(),
      });
      results.push({ id: a.id, balance: bal });
    } catch (e) {
      const msg = String((e as Error)?.message ?? e).slice(0, 200);
      await recordOutcome(a, false, msg);
      results.push({ id: a.id, balance: null, error: msg });
    }
  }
  return { results };
}

async function actionConfig() {
  const pool = await loadPool();
  let live: MusicModel[] | null = null;
  for (const a of pool.slice(0, 3)) {
    try {
      const opened = await openAccount(a);
      live = await fetchMusicModels(opened.account.access_token!, opened.headers);
      if (live) break;
    } catch { /* coba akun berikutnya */ }
  }
  const byId = new Map<number, MusicModel>();
  for (const m of BUILTIN_MODELS) {
    byId.set(m.model_id, { ...m, available: true, credits: null, supports_duration: false, supports_lyrics: null, supports_instrumental: null, requires_lyrics: false });
  }
  for (const m of live ?? []) byId.set(m.model_id, m);
  const models = [...byId.values()].filter((m) => m.available);
  // Urutan: model bawaan BLEA dulu (Lyria 3 Pro default), lalu katalog live.
  const order = new Map(BUILTIN_MODELS.map((m, i) => [m.model_id, i]));
  models.sort((a, b) => (order.get(a.model_id) ?? 99) - (order.get(b.model_id) ?? 99) || a.model_id - b.model_id);
  return { provider_ready: pool.length > 0, accounts: pool.length, live_catalog: !!live, models, default_model_id: 129 };
}

type HistoryRow = {
  id: string;
  user_id: string;
  generation_type: string;
  prompt: string | null;
  status: string;
  result_urls: unknown;
  metadata: Record<string, unknown> | null;
  created_at: string;
  updated_at: string;
};

function publicRow(r: HistoryRow) {
  const m = r.metadata ?? {};
  return {
    id: r.id,
    status: r.status,
    prompt: r.prompt ?? "",
    result_urls: Array.isArray(r.result_urls) ? r.result_urls : [],
    title: m.title ?? null,
    cover_url: m.cover_url ?? null,
    duration_ms: m.duration_ms ?? null,
    model_name: m.model_name ?? null,
    error: m.error ?? null,
    created_at: r.created_at,
    updated_at: r.updated_at,
  };
}

async function actionGenerate(caller: Caller, body: Record<string, unknown>) {
  // Validasi dasar dulu (tanpa katalog) supaya error input tidak memakai akun.
  const base = validateMusic(body, null);
  const active = await restJson<Array<{ id: string }>>(
    `generation_history?select=id&user_id=eq.${caller.id}&generation_type=eq.music&status=in.(queued,processing)` +
      `&created_at=gt.${encodeURIComponent(new Date(Date.now() - 30 * 60000).toISOString())}&limit=${MAX_ACTIVE_PER_USER + 1}`,
  );
  if ((active?.length ?? 0) >= MAX_ACTIVE_PER_USER) {
    throw new HttpError(`Maksimal ${MAX_ACTIVE_PER_USER} musik diproses bersamaan. Tunggu yang berjalan selesai.`, 429);
  }
  const pool = await loadPool();
  if (!pool.length) throw new HttpError("Provider Freebeat belum siap. Admin perlu login akun Freebeat di Admin Center → Provider → Freebeat.", 503);

  const builtinName = BUILTIN_MODELS.find((m) => m.model_id === base.params.model_id)?.name ?? `Freebeat Music #${base.params.model_id}`;
  const rows = await insert<HistoryRow>("generation_history", {
    user_id: caller.id,
    generation_type: "music",
    prompt: base.params.prompt,
    status: "queued",
    result_urls: [],
    metadata: {
      kind: "music",
      provider: "freebeat",
      model: String(base.params.model_id),
      model_id: base.params.model_id,
      model_name: builtinName,
      instrumental: base.params.instrumental === true,
      has_lyrics: !!base.params.lyrics,
      lyrics: base.params.lyrics ?? null,
      duration_seconds: base.params.duration_seconds ?? null,
      output_count: 1,
    },
  });
  const row = rows[0];
  const fail = async (msg: string) => {
    await patch("generation_history", `id=eq.${row.id}`, {
      status: "failed",
      metadata: { ...(row.metadata ?? {}), error: msg.slice(0, 300) },
      updated_at: nowIso(),
    }).catch(() => {});
  };

  let lastError: HttpError | null = null;
  let sawExhausted = false;
  for (const raw of pool) {
    // Generate musik itu mahal & lambat: jangan pernah memakai ulang task_id
    // dari kiriman sebelumnya yang hasilnya tidak diketahui. Klaim akun dengan
    // batas waktu sampai proses di dalam try selesai (termasuk submit).
    const CLAIM_MS = 180_000;
    const claimUntil = new Date(Date.now() + CLAIM_MS).toISOString();
    await patch("freebeat_accounts", `id=eq.${raw.id}`, {
      limited_until: claimUntil,
      last_error: null,
      updated_at: nowIso(),
    }).catch(() => {});
    let opened: { account: Account; headers: Record<string, string> } | null = null;
    let params = base.params;
    let modelName = builtinName;
    let quote: number | null = null;
    try {
      opened = await openAccount(raw);
      const token = opened.account.access_token!;
      const catalog = await fetchMusicModels(token, opened.headers).catch(() => null);
      const v = validateMusic(body, catalog);
      params = v.params;
      if (v.model?.name) modelName = v.model.name;
      const q = await callTool(token, opened.headers, "quote_generation", { tool: "generate_music", parameters: params }, "quote", true);
      // Quote bisa ditolak karena koneksi OAuth Freebeat sudah tidak valid lagi.
      if (q?.isError || q?.error) {
        const qt = JSON.stringify(q).slice(0, 4000);
        if (CONNECTION_LOST_RE.test(qt)) throw connectionLostError();
      }
      const qc = modelContent(q);
      if (isBalanceExhausted(qc)) {
        sawExhausted = true;
        await recordOutcome(raw, false, "Saldo Freebeat habis (quote musik).", { limited_until: new Date(Date.now() + 30 * 60000).toISOString() });
        continue;
      }
      quote = quotedCredits(qc);
      if (quote === null) {
        const st = qc && typeof qc === "object" && typeof qc.status === "string" ? ` Status: ${qc.status}.` : "";
        throw new HttpError(`Freebeat tidak memberikan quote biaya untuk model ini; generate dibatalkan.${st}`, 409);
      }
      if (quote > MAX_PROVIDER_CREDITS) throw new HttpError(`Biaya ${quote} kredit Freebeat melebihi batas ${MAX_PROVIDER_CREDITS}.`, 409);
    } catch (e) {
      const err = e as HttpError;
      const exhausted = err?.balanceExhausted === true || isBalanceExhausted(err?.message);
      const connectionLost = err?.status === 409 && /Koneksi akun Freebeat/.test(err.message);
      if (connectionLost) {
        await recordOutcome(raw, false, err.message, { limited_until: null });
      } else if (!err?.failover && !exhausted) {
        // Gagal di tahap quote/validasi (bukan salah akun) → lepas klaim akun.
        await patch("freebeat_accounts", `id=eq.${raw.id}`, { limited_until: null }).catch(() => {});
      }
      if (err?.failover || exhausted) {
        if (exhausted) sawExhausted = true;
        await recordOutcome(raw, false, err?.message ?? "Akun gagal", exhausted ? { limited_until: new Date(Date.now() + 30 * 60000).toISOString() } : {});
        lastError = err;
        continue;
      }
      await fail(err?.message ?? "Generate musik gagal.");
      throw err;
    }

    if (!opened) continue;
    try {
      const token = opened.account.access_token!;
      const result = await callTool(token, opened.headers, "generate_music", { ...params, max_credits: quote }, "generate", true);
      const content = modelContent(result);
      if (result?.isError || isBalanceExhausted(result)) {
        // Koneksi OAuth Freebeat tidak lagi diverifikasi server mereka.
        if (CONNECTION_LOST_RE.test(JSON.stringify(content ?? result?.error ?? result).slice(0, 4000))) {
          throw connectionLostError();
        }
        if (isBalanceExhausted(result) || isBalanceExhausted(content)) {
          sawExhausted = true;
          await recordOutcome(raw, false, "Saldo Freebeat habis saat generate musik.", { limited_until: new Date(Date.now() + 30 * 60000).toISOString() });
          continue;
        }
        const detail = extractFailure(content) || extractFailure(result?.error) || "";
        throw new HttpError(`Freebeat menolak permintaan generate musik.${detail ? ` ${detail}` : ""}`, 502);
      }
      const taskId = typeof content?.task_id === "string" && TASK_ID.test(content.task_id)
        ? content.task_id
        : (typeof content?.batch_id === "string" && TASK_ID.test(content.batch_id) ? content.batch_id : null);
      if (!taskId) throw new HttpError("Freebeat tidak mengembalikan task_id musik.", 502);
      await patch("generation_history", `id=eq.${row.id}`, {
        status: "processing",
        metadata: {
          ...(row.metadata ?? {}),
          model_name: modelName,
          task_id: taskId,
          provider_quote: quote,
          freebeat_account_id: raw.id,
          instrumental: params.instrumental === true,
          duration_seconds: params.duration_seconds ?? null,
        },
        updated_at: nowIso(),
      });
      await recordOutcome(raw, true, null, { limited_until: null });
      return { id: row.id, status: "processing", model_name: modelName, quote };
    } catch (e) {
      const err = e as HttpError;
      if (err?.failover) {
        await recordOutcome(raw, false, err.message);
        lastError = err;
        continue;
      }
      await patch("freebeat_accounts", `id=eq.${raw.id}`, { limited_until: null }).catch(() => {});
      await fail(err?.message ?? "Generate musik gagal.");
      throw err;
    }
  }
  const msg = sawExhausted
    ? "Saldo semua akun Freebeat habis. Hubungi admin."
    : (lastError?.message ?? "Semua akun Freebeat gagal memproses musik.");
  await fail(msg);
  throw new HttpError(msg, 503);
}

async function loadOwnRow(caller: Caller, id: string): Promise<HistoryRow> {
  if (!UUID_RE.test(id)) throw new HttpError("ID musik tidak valid.", 400);
  const rows = await restJson<HistoryRow[]>(
    `generation_history?select=id,user_id,generation_type,prompt,status,result_urls,metadata,created_at,updated_at&id=eq.${id}&limit=1`,
  );
  const row = rows?.[0];
  if (!row || row.generation_type !== "music" || (row.user_id !== caller.id && !caller.staff)) {
    throw new HttpError("Riwayat musik tidak ditemukan.", 404);
  }
  return row;
}

async function openForRow(row: HistoryRow) {
  const preferred = typeof row.metadata?.freebeat_account_id === "string" ? row.metadata.freebeat_account_id as string : null;
  // Task milik akun yang membuatnya; coba akun itu dulu (meski sedang limit), lalu pool.
  const candidates: Account[] = [];
  if (preferred) {
    const acc = await readAccount(preferred);
    if (acc && acc.status === "connected") candidates.push(acc);
  }
  for (const a of await loadPool()) if (!candidates.some((c) => c.id === a.id)) candidates.push(a);
  let last: unknown = null;
  for (const a of candidates) {
    try { return await openAccount(a); } catch (e) { last = e; }
  }
  throw last ?? new HttpError("Provider Freebeat belum siap.", 503);
}

async function actionStatus(caller: Caller, body: Record<string, unknown>, forceResult = false) {
  const row = await loadOwnRow(caller, String(body.id ?? ""));
  const taskId = typeof row.metadata?.task_id === "string" ? row.metadata.task_id as string : "";
  if (!forceResult && !["queued", "processing"].includes(row.status)) return { generation: publicRow(row) };
  if (!taskId || !TASK_ID.test(taskId)) return { generation: publicRow(row) };
  const opened = await openForRow(row);
  const token = opened.account.access_token!;
  let statusContent: Record<string, unknown> | null = null;
  let taskStatus = forceResult ? "completed" : "unknown";
  if (!forceResult) {
    const st = await callTool(token, opened.headers, "get_task_status", { task_id: taskId }, "task");
    statusContent = modelContent(st);
    taskStatus = String(statusContent?.status ?? "unknown").toLowerCase();
  }
  // deno-lint-ignore no-explicit-any
  let resultContent: any = null;
  if (["completed", "succeeded", "success", "failed", "partial_failed", "cancelled", "expired", "action_required"].includes(taskStatus)) {
    try {
      const fr = await callTool(token, opened.headers, "get_task_result", { task_id: taskId }, "task");
      const parsed = modelContent(fr);
      if (parsed && typeof parsed === "object") resultContent = parsed;
    } catch { /* fallback ke status */ }
  }
  const src = resultContent ?? statusContent ?? {};
  const meta = { ...(row.metadata ?? {}) };
  let next: Record<string, unknown> | null = null;
  const audios = extractAudios(src);
  if (["completed", "succeeded", "success"].includes(taskStatus) || (audios.length && taskStatus !== "failed")) {
    if (audios.length) {
      const cover = extractCover(src);
      Object.assign(meta, {
        audios,
        cover_url: cover ?? meta.cover_url ?? null,
        title: extractTitle(src) ?? meta.title ?? null,
        duration_ms: extractDurationMs(src) ?? meta.duration_ms ?? null,
        urls_refreshed_at: nowIso(),
        error: null,
      });
      next = { status: "success", result_urls: audios, metadata: meta, updated_at: nowIso() };
    } else if (!forceResult) {
      next = { status: "processing", updated_at: nowIso() };
    }
  } else if (["failed", "partial_failed", "cancelled", "expired", "action_required"].includes(taskStatus)) {
    const detail = extractFailure(src) || extractFailure(statusContent);
    meta.error = taskStatus === "cancelled" ? "Freebeat membatalkan generate musik."
      : taskStatus === "expired" ? "Task musik kedaluwarsa di Freebeat."
      : taskStatus === "action_required" ? `Freebeat meminta tindakan tambahan.${detail ? ` ${detail}` : ""}`
      : `Freebeat gagal membuat musik.${detail ? ` ${detail}` : ""}`;
    next = { status: taskStatus === "cancelled" ? "cancelled" : "failed", metadata: meta, updated_at: nowIso() };
  } else {
    next = { status: "processing", updated_at: nowIso() };
  }
  if (next) await patch("generation_history", `id=eq.${row.id}`, next).catch(() => {});
  const merged = { ...row, ...(next ?? {}) } as HistoryRow;
  return { generation: publicRow(merged), task_status: taskStatus };
}

// ------------------------------------------------------------------- serve --
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (!SUPABASE_URL || !serviceKey) return json({ error: "Secret fungsi Supabase tidak tersedia." }, 500);
  const url = new URL(req.url);
  try {
    if (req.method === "GET" && url.pathname.replace(/\/+$/, "").endsWith("/callback")) {
      return await oauthCallback(url);
    }
    if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
    const caller = await requireUser(req);
    if (caller instanceof Response) return caller;
    const body = await req.json().catch(() => ({})) as Record<string, unknown>;
    const action = String(body.action ?? "");
    const staffActions = new Set(["accounts", "create", "oauth_start", "oauth_result", "set_active", "delete", "balance"]);
    if (staffActions.has(action)) {
      if (!caller.staff) return json({ error: "Khusus Owner/Admin." }, 403);
      if (action === "accounts") return json(await actionAccounts());
      if (action === "create") return json(await actionCreate(caller, body));
      if (action === "oauth_start") return json(await actionOauthStart(caller, body));
      if (action === "oauth_result") return json(await actionOauthResult(body));
      if (action === "set_active") return json(await actionSetActive(body));
      if (action === "delete") return json(await actionDelete(body));
      if (action === "balance") return json(await actionBalance(body));
    }
    if (action === "config") return json(await actionConfig());
    if (action === "generate") return json(await actionGenerate(caller, body));
    if (action === "status") return json(await actionStatus(caller, body));
    if (action === "refresh") return json(await actionStatus(caller, body, true));
    return json({ error: "Aksi tidak dikenal." }, 400);
  } catch (err) {
    const e = err as HttpError;
    console.error("freebeat-music", e?.message ?? e);
    return json({ error: String(e?.message ?? e).slice(0, 400) }, Number.isInteger(e?.status) && e.status >= 400 && e.status < 600 ? e.status : 500);
  }
});
