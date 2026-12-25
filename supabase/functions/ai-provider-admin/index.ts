// Admin Center → Provider (khusus Owner/Admin).
//
// Aksi (POST JSON { action, ... }):
//   status  → info provider Cloudflare (tanpa membocorkan API token) + jumlah model
//   save    → simpan Account ID / API token / status aktif provider
//   sync    → ambil daftar model Cloudflare Workers AI lalu simpan ke tabel models
//             (kategori: llm, vision, image). Status ON/OFF model lama dipertahankan.
//
// API token hanya disimpan di public.provider_secrets (tanpa akses klien) dan
// hanya dibaca di sini / di fungsi metadata-scan memakai service role.

import { assertAccountActive } from "../_shared/account-status.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const PROVIDER_CODE = "cloudflare";
const CF_API = "https://api.cloudflare.com/client/v4";

// Model vision yang dipakai BLEA untuk alat Metadata — aktif otomatis saat
// pertama kali disinkronkan agar alat Metadata langsung bisa dipakai.
const DEFAULT_ACTIVE_VISION = new Set([
  "@cf/meta/llama-4-scout-17b-16e-instruct",
  "@cf/google/gemma-3-12b-it",
  "@cf/meta/llama-3.2-11b-vision-instruct",
]);

// Model "Text Generation" yang juga bisa membaca gambar.
const VISION_NAME_RE =
  /vision|llava|uform|llama-4-scout|gemma-3|mistral-small-3\.1|kimi-k2\.5|qwen[0-9.]*-?vl|-vl-|pixtral/i;

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function serviceHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return {
    apikey: serviceKey,
    Authorization: "Bearer " + serviceKey,
    "Content-Type": "application/json",
    ...extra,
  };
}

async function rest(path: string, init: RequestInit = {}): Promise<Response> {
  return await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    ...init,
    headers: { ...serviceHeaders(), ...(init.headers as Record<string, string> ?? {}) },
  });
}

async function restJson<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await rest(path, init);
  const text = await res.text();
  if (!res.ok) throw new Error(`Database ${res.status}: ${text.slice(0, 200)}`);
  return (text ? JSON.parse(text) : null) as T;
}

async function requireStaff(req: Request): Promise<{ id: string } | Response> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, user.id, json);
  if (blocked) return blocked;
  const roles = await restJson<Array<{ role: string }>>(
    `user_roles?select=role&user_id=eq.${encodeURIComponent(user.id)}&role=in.(admin,owner)&limit=1`,
  );
  if (!roles?.length) return json({ error: "Khusus Owner/Admin." }, 403);
  return { id: user.id };
}

type ProviderRow = {
  id: string;
  code: string;
  name: string;
  description: string | null;
  is_active: boolean;
  config: Record<string, unknown> | null;
};

async function loadProvider(): Promise<ProviderRow> {
  const rows = await restJson<ProviderRow[]>(
    `providers?select=id,code,name,description,is_active,config&code=eq.${PROVIDER_CODE}&limit=1`,
  );
  if (!rows?.length) throw new Error("Provider Cloudflare belum terdaftar di database.");
  return rows[0];
}

async function loadToken(providerId: string): Promise<string> {
  const rows = await restJson<Array<{ api_token: string }>>(
    `provider_secrets?select=api_token&provider_id=eq.${providerId}&limit=1`,
  );
  return String(rows?.[0]?.api_token ?? "").trim();
}

async function patchProviderConfig(p: ProviderRow, patch: Record<string, unknown>, extra: Record<string, unknown> = {}) {
  const config = { ...(p.config ?? {}), ...patch };
  await restJson(`providers?id=eq.${p.id}`, {
    method: "PATCH",
    headers: { Prefer: "return=minimal" },
    body: JSON.stringify({ config, ...extra }),
  });
  p.config = config;
}

async function statusPayload() {
  const p = await loadProvider();
  const token = await loadToken(p.id);
  const models = await restJson<Array<{ category: string; is_active: boolean; config: Record<string, unknown> | null }>>(
    `models?select=category,is_active,config&provider_id=eq.${p.id}`,
  );
  const counts: Record<string, { total: number; active: number }> = {
    llm: { total: 0, active: 0 },
    vision: { total: 0, active: 0 },
    image: { total: 0, active: 0 },
  };
  for (const m of models ?? []) {
    const caps = Array.isArray(m.config?.capabilities) ? m.config!.capabilities as string[] : [m.category];
    for (const c of caps) {
      if (!counts[c]) continue;
      counts[c].total += 1;
      if (m.is_active) counts[c].active += 1;
    }
  }
  const cfg = p.config ?? {};
  return {
    ok: true,
    provider: {
      id: p.id,
      code: p.code,
      name: p.name,
      description: p.description ?? "",
      is_active: p.is_active,
      account_id: String(cfg.account_id ?? ""),
      token_set: token.length > 0,
      token_hint: token ? "••••" + token.slice(-4) : "",
      last_synced_at: cfg.last_synced_at ?? null,
      last_error: cfg.last_error ?? null,
      model_counts: counts,
    },
  };
}

type CfModel = {
  id?: string;
  name?: string;
  description?: string;
  task?: { id?: string; name?: string; description?: string };
  properties?: Array<{ property_id?: string; value?: unknown }>;
  tags?: string[];
};

function capabilitiesOf(m: CfModel): string[] {
  const task = String(m.task?.name ?? "").trim().toLowerCase();
  const name = String(m.name ?? "");
  const caps: string[] = [];
  if (task === "text-to-image") caps.push("image");
  if (task === "image-to-text") caps.push("vision");
  if (task === "text generation") {
    caps.push("llm");
    const props = (m.properties ?? []).map((p) => `${p.property_id ?? ""}=${String(p.value ?? "")}`).join(" ");
    if (VISION_NAME_RE.test(name) || /vision|multimodal|image input/i.test(props)) caps.push("vision");
  }
  return caps;
}

function displayName(modelId: string): string {
  const last = modelId.split("/").pop() ?? modelId;
  return last.replace(/[-_]+/g, " ").replace(/\b([a-z])/g, (c) => c.toUpperCase()).trim() || modelId;
}

async function fetchCloudflareModels(accountId: string, token: string): Promise<CfModel[]> {
  const all: CfModel[] = [];
  for (let page = 1; page <= 10; page++) {
    const url = `${CF_API}/accounts/${encodeURIComponent(accountId)}/ai/models/search?per_page=100&page=${page}`;
    const res = await fetch(url, {
      headers: { Authorization: "Bearer " + token },
      signal: AbortSignal.timeout(25_000),
    });
    const text = await res.text();
    let data: { success?: boolean; result?: CfModel[]; errors?: Array<{ message?: string }>; result_info?: { total_count?: number } } = {};
    try { data = JSON.parse(text); } catch { /* not json */ }
    if (!res.ok || data.success === false) {
      const msg = data.errors?.map((e) => e.message).filter(Boolean).join("; ") || text.slice(0, 200) || `HTTP ${res.status}`;
      throw new Error(`Cloudflare menolak permintaan (${res.status}): ${msg}`);
    }
    const batch = Array.isArray(data.result) ? data.result : [];
    all.push(...batch);
    const total = Number(data.result_info?.total_count ?? 0);
    if (batch.length < 100 || (total && all.length >= total)) break;
  }
  return all;
}

async function syncModels() {
  const p = await loadProvider();
  const accountId = String(p.config?.account_id ?? "").trim();
  const token = await loadToken(p.id);
  if (!accountId || !token) {
    return json({ error: "Isi Account ID dan API token Cloudflare terlebih dahulu." }, 400);
  }
  let cfModels: CfModel[];
  try {
    cfModels = await fetchCloudflareModels(accountId, token);
  } catch (err) {
    const message = String((err as Error)?.message ?? err).slice(0, 300);
    await patchProviderConfig(p, { last_error: message });
    return json({ error: message }, 502);
  }

  const existing = await restJson<Array<{ id: string; code: string; is_active: boolean; config: Record<string, unknown> | null }>>(
    `models?select=id,code,is_active,config&provider_id=eq.${p.id}`,
  );
  const existingByCode = new Map((existing ?? []).map((r) => [r.code, r]));
  const seen = new Set<string>();
  const fresh: Record<string, unknown>[] = [];
  const updates: Record<string, unknown>[] = [];

  for (const m of cfModels) {
    const code = String(m.name ?? "").trim();
    if (!code || seen.has(code)) continue;
    const caps = capabilitiesOf(m);
    if (!caps.length) continue; // embedding, ASR, TTS, dll. bukan LLM/Vision/Image
    seen.add(code);
    const primary = caps.includes("image") ? "image" : caps.includes("vision") ? "vision" : "llm";
    const props: Record<string, unknown> = {};
    for (const prop of m.properties ?? []) {
      if (prop.property_id) props[prop.property_id] = prop.value;
    }
    const row = {
      provider_id: p.id,
      code,
      name: displayName(code),
      description: String(m.description ?? "").slice(0, 600),
      category: primary,
      config: {
        capabilities: caps,
        task: m.task?.name ?? "",
        author: code.split("/")[1] ?? "",
        cf_id: m.id ?? "",
        properties: props,
      },
    };
    if (existingByCode.has(code)) updates.push(row);
    else fresh.push({ ...row, is_active: DEFAULT_ACTIVE_VISION.has(code) });
  }

  const upsert = async (rows: Record<string, unknown>[]) => {
    if (!rows.length) return;
    await restJson("models?on_conflict=provider_id,code", {
      method: "POST",
      headers: { Prefer: "resolution=merge-duplicates,return=minimal" },
      body: JSON.stringify(rows),
    });
  };
  await upsert(fresh);
  await upsert(updates); // tanpa is_active → status ON/OFF lama dipertahankan

  // Model yang tidak lagi tersedia di Cloudflare: matikan (tidak dihapus karena
  // bisa dirujuk riwayat generate).
  let removed = 0;
  for (const row of existing ?? []) {
    if (seen.has(row.code)) continue;
    if (row.config?.removed === true && !row.is_active) continue;
    removed += 1;
    await restJson(`models?id=eq.${row.id}`, {
      method: "PATCH",
      headers: { Prefer: "return=minimal" },
      body: JSON.stringify({ is_active: false, config: { ...(row.config ?? {}), removed: true } }),
    });
  }

  await patchProviderConfig(p, { last_synced_at: new Date().toISOString(), last_error: null });
  const status = await statusPayload();
  return json({ ...status, synced: { added: fresh.length, updated: updates.length, removed } });
}

async function saveProvider(body: Record<string, unknown>) {
  const p = await loadProvider();
  const accountId = typeof body.account_id === "string" ? body.account_id.trim() : undefined;
  const apiToken = typeof body.api_token === "string" ? body.api_token.trim() : undefined;
  const isActive = typeof body.is_active === "boolean" ? body.is_active : undefined;
  if (accountId !== undefined && accountId && !/^[a-f0-9]{32}$/i.test(accountId)) {
    return json({ error: "Account ID Cloudflare harus 32 karakter heksadesimal." }, 400);
  }
  const extra: Record<string, unknown> = {};
  if (isActive !== undefined) extra.is_active = isActive;
  await patchProviderConfig(p, accountId !== undefined ? { account_id: accountId } : {}, extra);
  if (apiToken !== undefined && apiToken) {
    await restJson("provider_secrets?on_conflict=provider_id", {
      method: "POST",
      headers: { Prefer: "resolution=merge-duplicates,return=minimal" },
      body: JSON.stringify([{ provider_id: p.id, api_token: apiToken, updated_at: new Date().toISOString() }]),
    });
  }
  if (body.clear_token === true) {
    await restJson(`provider_secrets?provider_id=eq.${p.id}`, { method: "DELETE", headers: { Prefer: "return=minimal" } });
  }
  return json(await statusPayload());
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!SUPABASE_URL || !serviceKey) return json({ error: "Secret fungsi Supabase tidak tersedia." }, 500);
  try {
    const staff = await requireStaff(req);
    if (staff instanceof Response) return staff;
    const body = await req.json().catch(() => ({})) as Record<string, unknown>;
    const action = String(body.action ?? "status");
    if (action === "status") return json(await statusPayload());
    if (action === "save") return await saveProvider(body);
    if (action === "sync") return await syncModels();
    return json({ error: "Aksi tidak dikenal." }, 400);
  } catch (err) {
    console.error("ai-provider-admin", err);
    return json({ error: String((err as Error)?.message ?? err).slice(0, 300) }, 500);
  }
});
