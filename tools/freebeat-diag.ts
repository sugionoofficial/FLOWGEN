// TEMPORARY read-only diagnostic for FLOWGEN Freebeat lyrics investigation.
// Deleted after use. Never spends credits: tools/list, list_music_models,
// quote_generation, get_task_status/result, get_credit_balance only.
const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";

const FB_ENDPOINT = "https://freebeat.ai/api/mcp";
const FB_TOKEN = "https://freebeat.ai/oauth/token";
const UA = "Mozilla/5.0 (compatible; FLOWGEN/1.0; +https://github.com/sugionoofficial/FLOWGEN)";
const REFRESH_WINDOW_MS = 5 * 60 * 1000;

class HttpError extends Error {
  status: number;
  httpStatus?: number;
  constructor(message: string, status = 502, httpStatus?: number) {
    super(message);
    this.status = status;
    this.httpStatus = httpStatus;
  }
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body, null, 2), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function serviceHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return { apikey: serviceKey, Authorization: "Bearer " + serviceKey, "Content-Type": "application/json", ...extra };
}
async function restJson<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    ...init,
    headers: { ...serviceHeaders(), ...((init.headers as Record<string, string>) ?? {}) },
  });
  const text = await res.text();
  if (!res.ok) throw new HttpError(`DB ${res.status}: ${text.slice(0, 200)}`, 500);
  return (text ? JSON.parse(text) : null) as T;
}
async function patch(table: string, filter: string, body: Record<string, unknown>) {
  await restJson(`${table}?${filter}`, { method: "PATCH", headers: { Prefer: "return=minimal" }, body: JSON.stringify(body) });
}
const nowIso = () => new Date().toISOString();

type Account = {
  id: string; label: string; client_id: string | null; access_token: string | null;
  refresh_token: string | null; token_expires_at: string | null; status: string;
};
const ACCOUNT_COLS = "id,label,client_id,access_token,refresh_token,token_expires_at,status";

async function readAccount(id: string): Promise<Account | null> {
  const rows = await restJson<Account[]>(`freebeat_accounts?select=${ACCOUNT_COLS}&id=eq.${encodeURIComponent(id)}&limit=1`);
  return rows?.[0] ?? null;
}

// deno-lint-ignore no-explicit-any
async function oauthJson(url: string, init: RequestInit): Promise<any> {
  let res: Response;
  try {
    res = await fetch(url, { ...init, redirect: "manual", signal: AbortSignal.timeout(20000) });
  } catch (e) {
    throw new HttpError(`OAuth: ${String((e as Error)?.message ?? e).slice(0, 120)}`, 502);
  }
  const text = await res.text();
  // deno-lint-ignore no-explicit-any
  let data: any = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  if (!res.ok) {
    throw new HttpError(
      `OAuth HTTP ${res.status}: ${String(data?.error ?? "")} ${String(data?.error_description ?? "").slice(0, 200)}`,
      502, res.status,
    );
  }
  return data;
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
  });
  if (typeof tokens.access_token !== "string" || !tokens.access_token) return null;
  const lifetime = Math.min(86400, Number(tokens.expires_in) || 300);
  const next = {
    access_token: tokens.access_token as string,
    refresh_token: typeof tokens.refresh_token === "string" && tokens.refresh_token ? tokens.refresh_token as string : account.refresh_token,
    token_expires_at: new Date(Date.now() + lifetime * 1000).toISOString(),
    expires_in_reported: Number(tokens.expires_in) || null,
    scope_reported: typeof tokens.scope === "string" ? tokens.scope : null,
    token_type_reported: typeof tokens.token_type === "string" ? tokens.token_type : null,
  };
  await patch("freebeat_accounts", `id=eq.${account.id}`, {
    access_token: next.access_token,
    refresh_token: next.refresh_token,
    token_expires_at: next.token_expires_at,
    refresh_lock_until: null,
    updated_at: nowIso(),
  });
  return { ...account, access_token: next.access_token, refresh_token: next.refresh_token, token_expires_at: next.token_expires_at };
}

async function ensureFresh(account: Account, out: Record<string, unknown>): Promise<Account | null> {
  const valid = (a: Account) => !!a.access_token && !!a.token_expires_at && Date.parse(a.token_expires_at) - Date.now() > REFRESH_WINDOW_MS;
  if (valid(account)) { out.refresh = "not-needed"; return account; }
  for (let attempt = 0; attempt < 10; attempt += 1) {
    const stored = await readAccount(account.id);
    if (!stored) return null;
    if (valid(stored)) { out.refresh = "already-refreshed-elsewhere"; return stored; }
    const locked = await restJson<boolean>("rpc/freebeat_lock_refresh", {
      method: "POST",
      body: JSON.stringify({ p_id: account.id, p_seconds: 25 }),
    }).catch(() => false);
    if (locked === true) {
      try {
        const latest = await readAccount(account.id);
        if (!latest) return null;
        if (valid(latest)) { out.refresh = "already-refreshed-elsewhere"; return latest; }
        const renewed = await refreshTokens(latest);
        if (!renewed) { out.refresh = "refresh-returned-null"; return null; }
        out.refresh = "refreshed";
        return renewed;
      } catch (e) {
        out.refresh_error = String((e as Error)?.message ?? e).slice(0, 300);
        await patch("freebeat_accounts", `id=eq.${account.id}`, { refresh_lock_until: null }).catch(() => {});
        return null;
      }
    }
    await new Promise((r) => setTimeout(r, 1200));
  }
  out.refresh = "lock-timeout";
  return null;
}

function decodeJwtClaims(token: unknown): Record<string, unknown> | null {
  try {
    const parts = String(token ?? "").split(".");
    if (parts.length !== 3 || !parts[1]) return null;
    const s = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const txt = new TextDecoder().decode(
      Uint8Array.from(atob(s + "=".repeat((4 - (s.length % 4)) % 4)), (c) => c.charCodeAt(0)),
    );
    const o = JSON.parse(txt);
    return o && typeof o === "object" && !Array.isArray(o) ? o : null;
  } catch { return null; }
}

// ---------------------------------------------------------------- MCP rpc --
function rpcObject(text: string, id: number, captureToolError: boolean): any {
  let o: any;
  try { o = JSON.parse(text); } catch { return null; }
  if (!o || typeof o !== "object" || Array.isArray(o) || o.id !== id) return null;
  if (o.error) {
    if (captureToolError) return { isError: true, error: o.error };
    throw new HttpError(`RPC error: ${JSON.stringify(o.error).slice(0, 300)}`, 502);
  }
  if (!o.result || typeof o.result !== "object" || (o.result.isError && !captureToolError)) {
    throw new HttpError(`RPC bad result: ${JSON.stringify(o.result?.isError ? o.result : o.result).slice(0, 300)}`, 502);
  }
  return o.result;
}

async function rpc(token: string, body: Record<string, unknown>, headers: Record<string, string> = {}, captureToolError = false): Promise<{ result: any; sessionId: string | null }> {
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
    throw new HttpError(`MCP network: ${String((e as Error)?.name ?? e)} ${String((e as Error)?.message ?? "").slice(0, 120)}`, 502);
  }
  if (!res.ok) {
    try { await res.body?.cancel(); } catch { /* ignore */ }
    throw new HttpError(`MCP HTTP ${res.status}`, res.status === 401 || res.status === 403 ? 401 : 502, res.status);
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
    const r = rpcObject(text, id, captureToolError);
    if (!r) throw new HttpError("MCP response invalid (non-SSE)", 502);
    return { result: r, sessionId };
  }
  const reader = res.body!.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  let bytes = 0;
  const parseEvent = (event: string) => {
    const data = event.split(/\r?\n/).filter((l) => l.startsWith("data:")).map((l) => l.slice(5).replace(/^ /, "")).join("\n");
    return data ? rpcObject(data, id, captureToolError) : null;
  };
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        buf += decoder.decode();
        const r = parseEvent(buf);
        if (r) return { result: r, sessionId };
        throw new HttpError("MCP SSE stream ended without matching response", 502);
      }
      bytes += value.byteLength;
      if (bytes > 1_048_576) throw new HttpError("MCP response too large", 502);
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
    params: { protocolVersion: "2025-03-26", capabilities: {}, clientInfo: { name: "flowgen-freebeat-diag", version: "1.0.0" } },
  });
  const version = init.result?.protocolVersion;
  if (!["2024-11-05", "2025-03-26", "2025-06-18"].includes(version)) throw new HttpError(`MCP init bad protocolVersion: ${String(version)}`, 502);
  const headers: Record<string, string> = { "MCP-Protocol-Version": version, ...(init.sessionId ? { "Mcp-Session-Id": init.sessionId } : {}) };
  await rpc(token, { jsonrpc: "2.0", method: "notifications/initialized" }, headers);
  return headers;
}

let rpcSeq = 10;
async function callTool(token: string, headers: Record<string, string>, name: string, args: Record<string, unknown>, captureToolError = true): Promise<any> {
  rpcSeq += 1;
  const { result } = await rpc(token, { jsonrpc: "2.0", id: rpcSeq, method: "tools/call", params: { name, arguments: args } }, headers, captureToolError);
  return result;
}

// deno-lint-ignore no-explicit-any
function modelContent(result: any): any {
  if (!result || typeof result !== "object") return null;
  if (result.structuredContent && typeof result.structuredContent === "object") return result.structuredContent;
  const text = Array.isArray(result.content) ? result.content.find((i: any) => i?.type === "text" && typeof i.text === "string")?.text : null;
  if (!text) return null;
  try { return JSON.parse(text); } catch { return { text }; }
}

function brief(v: unknown, max = 4000): unknown {
  try {
    const s = JSON.stringify(v);
    if (s === undefined) return null;
    return s.length > max ? s.slice(0, max) + "…[truncated]" : JSON.parse(s);
  } catch { return String(v).slice(0, max); }
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return new Response("POST only", { status: 405 });
  if (!SUPABASE_URL || !serviceKey) return json({ ok: false, error: "missing secrets" }, 500);
  const out: Record<string, any> = { ok: true, steps: [] };
  try {
    const accounts = await restJson<Account[]>(
      `freebeat_accounts?select=${ACCOUNT_COLS}&is_active=eq.true&status=eq.connected&order=last_used_at.asc.nullsfirst&limit=5`,
    );
    out.account_count = accounts?.length ?? 0;
    let chosen: Account | null = null;
    let headers: Record<string, string> = {};
    for (const a of accounts ?? []) {
      const step: Record<string, unknown> = { account: a.label, id: a.id };
      try {
        const acc = await ensureFresh(a, step);
        if (!acc?.access_token) {
          step.ok = false;
          out.steps.push(step);
          continue;
        }
        headers = await openMcp(acc.access_token);
        chosen = acc;
        step.ok = true;
        step.token_expires_at = acc.token_expires_at;
        step.claims = decodeJwtClaims(acc.access_token);
        out.steps.push(step);
        break;
      } catch (e) {
        step.ok = false;
        step.error = String((e as Error)?.message ?? e).slice(0, 300);
        out.steps.push(step);
      }
    }
    if (!chosen) {
      out.ok = false;
      out.error = "no usable account";
      return json(out);
    }
    const token = chosen.access_token!;

    // 1) tools/list → real input schemas (paginate a few pages).
    try {
      const toolsByName = new Map<string, any>();
      let cursor: string | undefined;
      for (let page = 0; page < 5; page += 1) {
        const r = await rpc(token, { jsonrpc: "2.0", id: rpcSeq++, method: "tools/list", params: cursor ? { cursor } : {} }, headers, true);
        const tools = Array.isArray(r.result?.tools) ? r.result.tools : [];
        for (const t of tools) toolsByName.set(t.name, t);
        cursor = typeof r.result?.nextCursor === "string" ? r.result.nextCursor : undefined;
        if (!cursor) break;
      }
      out.tool_names = [...toolsByName.keys()];
      for (const name of ["generate_music", "quote_generation", "list_music_models", "generate_vocal", "get_task_status", "get_task_result"]) {
        const t = toolsByName.get(name);
        out[name] = t
          ? { description: String(t.description ?? "").slice(0, 600), inputSchema: brief(t.inputSchema, 6000) }
          : null;
      }
    } catch (e) {
      out.tools_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    // 2) catalog capabilities (does live catalog say 194 supports lyrics?).
    try {
      const r = await callTool(token, headers, "list_music_models", {});
      const content = modelContent(r);
      const list = Array.isArray(content) ? content
        : content && typeof content === "object"
          ? (Array.isArray(content.models) ? content.models : Array.isArray(content.items) ? content.items : Array.isArray(content.data) ? content.data : null)
          : null;
      if (Array.isArray(list)) {
        out.music_models = list.slice(0, 40).map((m: any) => ({
          model_id: m.model_id ?? m.modelId ?? m.id,
          name: m.display_name ?? m.displayName ?? m.name,
          available: m.available,
          supports_lyrics: m.supports_lyrics,
          supports_instrumental: m.supports_instrumental,
          supports_duration: m.supports_duration,
          requires_lyrics: m.requires_lyrics,
          credits: m.pricing?.credits ?? m.credits,
        }));
      } else {
        out.music_models_raw = brief(content, 2500);
      }
    } catch (e) {
      out.models_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    // 3) quote test WITH lyrics (read-only pricing call).
    try {
      const r = await callTool(token, headers, "quote_generation", {
        tool: "generate_music",
        parameters: { model_id: 194, prompt: "test prompt", lyrics: "[Verse]\ntest line", instrumental: false },
      });
      out.quote_with_lyrics = { isError: !!r?.isError, error: r?.error ? brief(r.error, 500) : null, content: brief(modelContent(r), 1500) };
    } catch (e) {
      out.quote_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    // 4) quote test WITHOUT lyrics, instrumental true (baseline).
    try {
      const r = await callTool(token, headers, "quote_generation", {
        tool: "generate_music",
        parameters: { model_id: 194, prompt: "test prompt", instrumental: true },
      });
      out.quote_instrumental = { isError: !!r?.isError, error: r?.error ? brief(r.error, 500) : null, content: brief(modelContent(r), 1500) };
    } catch (e) {
      out.quote_instr_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    // 5) echo of the successful lyrics generation (music:306042).
    try {
      const r = await callTool(token, headers, "get_task_status", { task_id: "music:306042" });
      out.task_status = { isError: !!r?.isError, error: r?.error ? brief(r.error, 500) : null, content: brief(modelContent(r), 3000) };
    } catch (e) {
      out.task_status_error = String((e as Error)?.message ?? e).slice(0, 300);
    }
    try {
      const r = await callTool(token, headers, "get_task_result", { task_id: "music:306042" });
      out.task_result = { isError: !!r?.isError, error: r?.error ? brief(r.error, 500) : null, content: brief(modelContent(r), 5000) };
    } catch (e) {
      out.task_result_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    // 6) balance (health signal).
    try {
      const r = await callTool(token, headers, "get_credit_balance", {});
      out.balance = brief(modelContent(r), 800);
    } catch (e) {
      out.balance_error = String((e as Error)?.message ?? e).slice(0, 300);
    }

    return json(out);
  } catch (e) {
    out.ok = false;
    out.error = String((e as Error)?.message ?? e).slice(0, 500);
    return json(out, 500);
  }
});
