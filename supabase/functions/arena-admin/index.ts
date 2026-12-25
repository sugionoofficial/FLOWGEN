// Admin Center → Provider → Arena (khusus Owner/Admin).
//
// Aksi (POST JSON { action, ... }):
//   status        → status provider Arena + katalog agent + pemakaian hari ini
//   save_provider → simpan API key / nyalakan-matikan provider / ubah base URL
//   save_agent    → saklar agent, kuota harian, model, dan batas token
//
// API key hanya ditulis ke `provider_secrets` (service role) dan TIDAK pernah
// dikembalikan ke aplikasi — respons hanya memuat status + 4 karakter terakhir.

import { assertAccountActive } from "../_shared/account-status.ts";

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publicKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publicKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const PROVIDER_CODE = "arena";
const DEFAULT_BASE_URL = "https://api.arena.ai/v1";

const corsHeaders: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json", "Cache-Control": "no-store" },
  });

export const AGENT_CODE_RE = /^[a-z][a-z0-9_]{1,31}$/;
export const MODEL_RE = /^[A-Za-z0-9._:\/-]{1,64}$/;

/** API key Arena: tanpa spasi/newline, panjang wajar, tidak pernah di-echo. */
export function sanitizeApiKey(value: unknown): string {
  const key = String(value ?? "").trim();
  if (!key) return "";
  if (!/^[A-Za-z0-9._:\-]{8,200}$/.test(key)) return "";
  return key;
}

export function sanitizeBaseUrl(value: unknown): string {
  const url = String(value ?? "").trim().replace(/\/+$/, "");
  if (!url) return "";
  return /^https:\/\/[A-Za-z0-9.\-]+(:\d+)?(\/[A-Za-z0-9._\-/]*)?$/.test(url) ? url : "";
}

export function clampInt(value: unknown, min: number, max: number, fallback: number): number {
  const number = Number(value);
  if (!Number.isFinite(number)) return fallback;
  return Math.min(max, Math.max(min, Math.round(number)));
}

/** Hanya 4 karakter terakhir yang boleh tampil di aplikasi. */
export function tokenHint(token: string): string {
  const value = token.trim();
  if (!value) return "";
  const tail = value.slice(-4);
  return /^[A-Za-z0-9]{4}$/.test(tail) ? "••••" + tail : "••••";
}

export function summarizeUsage(rows: unknown): {
  today_messages: number;
  today_prompt_tokens: number;
  today_completion_tokens: number;
} {
  const list = Array.isArray(rows) ? rows : [];
  let prompt = 0;
  let completion = 0;
  for (const row of list) {
    const item = row as Record<string, unknown>;
    const p = Number(item?.prompt_tokens ?? 0);
    const c = Number(item?.completion_tokens ?? 0);
    if (Number.isFinite(p)) prompt += Math.max(0, p);
    if (Number.isFinite(c)) completion += Math.max(0, c);
  }
  return { today_messages: list.length, today_prompt_tokens: prompt, today_completion_tokens: completion };
}

const today = () => new Date().toISOString().slice(0, 10);

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!SUPABASE_URL || !serviceKey) return json({ error: "Secret fungsi Supabase tidak tersedia." }, 500);

  try {
    const auth = req.headers.get("Authorization") ?? "";
    if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
    const userRes = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
      headers: { apikey: anonKey || serviceKey, Authorization: auth },
    }).catch(() => null);
    if (!userRes?.ok) return json({ error: "Sesi login tidak valid." }, 401);
    const user = await userRes.json().catch(() => ({})) as Record<string, unknown>;
    const userId = String(user?.id ?? "");
    if (!userId) return json({ error: "Sesi login tidak valid." }, 401);
    const blocked = await assertAccountActive(SUPABASE_URL, serviceKey, userId, json);
    if (blocked) return blocked;

    const rest = async (path: string, init: RequestInit = {}) => {
      const response = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
        ...init,
        headers: {
          apikey: serviceKey,
          Authorization: `Bearer ${serviceKey}`,
          "Content-Type": "application/json",
          ...(init.headers as Record<string, string> ?? {}),
        },
      });
      if (!response.ok) throw new Error(`Database ${response.status}`);
      const text = await response.text();
      return text ? JSON.parse(text) : null;
    };

    const roles = await rest(`user_roles?select=role&user_id=eq.${encodeURIComponent(userId)}&role=in.(admin,owner)&limit=1`);
    if (!Array.isArray(roles) || !roles.length) return json({ error: "Khusus Owner/Admin." }, 403);

    const body = await req.json().catch(() => ({})) as Record<string, unknown>;
    const action = String(body.action ?? "status");

    const loadProvider = async () => {
      const rows = await rest(
        `providers?select=id,code,name,description,is_active,config&code=eq.${PROVIDER_CODE}&limit=1`,
      ) as Array<Record<string, unknown>> | null;
      if (!rows?.length) throw new Error("Provider Arena belum terdaftar. Jalankan migration Arena Workspace.");
      return rows[0];
    };

    const loadToken = async (providerId: string): Promise<string> => {
      const rows = await rest(
        `provider_secrets?select=api_token&provider_id=eq.${encodeURIComponent(providerId)}&limit=1`,
      ) as Array<Record<string, unknown>> | null;
      return String(rows?.[0]?.api_token ?? "").trim();
    };

    const statusPayload = async () => {
      const provider = await loadProvider();
      const providerId = String(provider.id);
      const token = await loadToken(providerId);
      const agents = await rest(
        "arena_agents?select=code,name,description,staff_only,is_active,daily_message_limit," +
          "max_output_tokens,model_preference,sort_order&order=sort_order.asc",
      );
      const usageRows = await rest(
        `arena_usage?select=prompt_tokens,completion_tokens&day=eq.${today()}&limit=5000`,
      );
      const config = (provider.config ?? {}) as Record<string, unknown>;
      return {
        ok: true,
        provider: {
          id: providerId,
          code: String(provider.code ?? PROVIDER_CODE),
          name: String(provider.name ?? "Arena API"),
          description: String(provider.description ?? ""),
          is_active: provider.is_active === true,
          base_url: String(config.base_url ?? DEFAULT_BASE_URL),
          token_set: token.length > 0,
          token_hint: tokenHint(token),
          api_key_env: Deno.env.get("ARENA_API_KEY") ? "set" : "unset",
        },
        agents: Array.isArray(agents) ? agents : [],
        usage: summarizeUsage(usageRows),
      };
    };

    if (action === "status") return json(await statusPayload());

    if (action === "save_provider") {
      const provider = await loadProvider();
      const providerId = String(provider.id);

      // 1) Validasi dulu — jangan pernah menulis apa pun kalau input salah.
      let newKey: string | null = null;
      if (body.clear_key !== true && body.api_key !== undefined) {
        newKey = sanitizeApiKey(body.api_key);
        if (!newKey) return json({ error: "API key Arena tidak valid (8-200 karakter, tanpa spasi)." }, 400);
      }
      let baseUrl: string | null = null;
      if (body.base_url !== undefined) {
        baseUrl = sanitizeBaseUrl(body.base_url);
        if (!baseUrl) return json({ error: "Base URL harus https:// tanpa karakter aneh." }, 400);
      }

      const existingToken = await loadToken(providerId);
      const effectiveToken = body.clear_key === true ? "" : (newKey ?? existingToken);
      if (body.is_active === true && !effectiveToken) {
        return json({ error: "Simpan API key Arena dulu sebelum menyalakan provider." }, 400);
      }

      // 2) Terapkan perubahan provider.
      const patch: Record<string, unknown> = {};
      if (typeof body.is_active === "boolean") patch.is_active = body.is_active;
      if (baseUrl) {
        patch.config = { ...((provider.config ?? {}) as Record<string, unknown>), base_url: baseUrl };
      }
      if (Object.keys(patch).length) {
        await rest(`providers?id=eq.${encodeURIComponent(providerId)}`, {
          method: "PATCH",
          headers: { Prefer: "return=minimal" },
          body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() }),
        });
      }

      // 3) Tulis / hapus secret.
      if (body.clear_key === true) {
        await rest(`provider_secrets?provider_id=eq.${encodeURIComponent(providerId)}`, {
          method: "DELETE",
          headers: { Prefer: "return=minimal" },
        });
      } else if (newKey) {
        await rest("provider_secrets?on_conflict=provider_id", {
          method: "POST",
          headers: { Prefer: "resolution=merge-duplicates,return=minimal" },
          body: JSON.stringify([{ provider_id: providerId, api_token: newKey, updated_at: new Date().toISOString() }]),
        });
      }

      return json(await statusPayload());
    }

    if (action === "save_agent") {
      const code = String(body.code ?? "").trim();
      if (!AGENT_CODE_RE.test(code)) return json({ error: "Kode agent tidak valid." }, 400);
      const patch: Record<string, unknown> = {};
      if (typeof body.is_active === "boolean") patch.is_active = body.is_active;
      if (typeof body.staff_only === "boolean") patch.staff_only = body.staff_only;
      if (body.daily_message_limit !== undefined) {
        patch.daily_message_limit = clampInt(body.daily_message_limit, 0, 1000, 30);
      }
      if (body.max_output_tokens !== undefined) {
        patch.max_output_tokens = clampInt(body.max_output_tokens, 128, 4096, 1200);
      }
      if (body.model_preference !== undefined) {
        const model = String(body.model_preference).trim();
        if (!MODEL_RE.test(model)) return json({ error: "Nama model tidak valid." }, 400);
        patch.model_preference = model;
      }
      if (!Object.keys(patch).length) return json({ error: "Tidak ada perubahan." }, 400);

      const updated = await rest(`arena_agents?code=eq.${encodeURIComponent(code)}`, {
        method: "PATCH",
        headers: { Prefer: "return=minimal" },
        body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() }),
      });
      // PostgREST mengembalikan null untuk return=minimal; pastikan barisnya ada.
      if (updated === null) {
        const exists = await rest(`arena_agents?select=code&code=eq.${encodeURIComponent(code)}&limit=1`);
        if (!Array.isArray(exists) || !exists.length) return json({ error: "Agent tidak ditemukan." }, 404);
      }
      return json(await statusPayload());
    }

    return json({ error: "Aksi tidak dikenal." }, 400);
  } catch (error) {
    console.error("arena-admin failed", error instanceof Error ? error.message : "unknown");
    return json({ error: "Arena admin gagal memproses permintaan." }, 500);
  }
});
