// Spoken subtitles only: never manufacture speech from visual captions.
import { assertAccountActive } from "../_shared/account-status.ts";
const url = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secrets = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publicKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const key = secrets.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anon = publicKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";
const headers = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info", "Access-Control-Allow-Methods": "POST, OPTIONS", "Content-Type": "application/json", "Cache-Control": "no-store" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers });
export function normalizeSegments(value: unknown, durationMs: number) {
  if (!Array.isArray(value)) return [];
  let previousEnd = 0;
  return value.flatMap((s) => {
    const start = Number(s?.start), end = Number(s?.end);
    const text = String(s?.text ?? "").replace(/\s+/g, " ").trim().slice(0, 500);
    if (!Number.isFinite(start) || !Number.isFinite(end) || !text || Number(s?.no_speech_prob ?? 0) > 0.6) return [];
    const start_ms = Math.max(previousEnd, 0, Math.round(start * 1000));
    const end_ms = Math.min(durationMs, Math.round(end * 1000));
    if (end_ms <= start_ms) return [];
    previousEnd = end_ms;
    return [{ start_ms, end_ms, text }];
  }).slice(0, 500);
}

// Word-level timings for the clip engine. When Whisper returns per-word
// timestamps we use them; otherwise words are interpolated proportionally
// inside each (already validated) segment so downstream code always sees
// real speech words — never invented text.
export function normalizeWords(value: unknown, durationMs: number) {
  if (!Array.isArray(value)) return [];
  const out: Array<{ start_ms: number; end_ms: number; word: string }> = [];
  for (const w of value) {
    // Explicit *_ms fields are milliseconds; bare start/end follow Whisper's
    // seconds convention.
    const inMs = (w as Record<string, unknown>)?.start_ms !== undefined || (w as Record<string, unknown>)?.startMs !== undefined;
    const rawStart = Number((w as Record<string, unknown>)?.start_ms ?? (w as Record<string, unknown>)?.startMs ?? (w as Record<string, unknown>)?.start);
    const rawEnd = Number((w as Record<string, unknown>)?.end_ms ?? (w as Record<string, unknown>)?.endMs ?? (w as Record<string, unknown>)?.end);
    const word = String((w as Record<string, unknown>)?.word ?? (w as Record<string, unknown>)?.text ?? "").replace(/\s+/g, " ").trim().slice(0, 80);
    if (!Number.isFinite(rawStart) || !Number.isFinite(rawEnd) || !word) continue;
    const start_ms = Math.max(0, Math.round(inMs ? rawStart : rawStart * 1000));
    const end_ms = Math.min(durationMs, Math.round(inMs ? rawEnd : rawEnd * 1000));
    if (end_ms <= start_ms) continue;
    out.push({ start_ms, end_ms, word });
    if (out.length >= 20_000) break;
  }
  return out;
}

export function interpolateWords(segments: Array<{ start_ms: number; end_ms: number; text: string }>, durationMs: number) {
  const out: Array<{ start_ms: number; end_ms: number; word: string }> = [];
  for (const seg of segments) {
    const tokens = seg.text.split(" ").filter(Boolean);
    if (!tokens.length) continue;
    const span = Math.max(1, seg.end_ms - seg.start_ms);
    const weights = tokens.map((t) => Math.max(1, t.replace(/[^\p{L}\p{N}]/gu, "").length));
    const total = weights.reduce((a, b) => a + b, 0);
    let cursor = seg.start_ms;
    tokens.forEach((token, i) => {
      const w = Math.round((weights[i] / total) * span);
      const end = Math.min(seg.end_ms, i === tokens.length - 1 ? seg.end_ms : cursor + w);
      out.push({ start_ms: cursor, end_ms: Math.max(cursor + 1, end), word: token });
      cursor = end;
    });
    if (out.length >= 20_000) break;
  }
  return out.filter((w) => w.end_ms <= durationMs && w.end_ms > w.start_ms);
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  try {
    const auth = req.headers.get("authorization") ?? "";
    if (!auth.startsWith("Bearer ")) return json({ error: "Login diperlukan." }, 401);
    const user = await fetch(`${url}/auth/v1/user`, { headers: { apikey: anon || key, Authorization: auth } });
    const userId = user.ok ? String((await user.json().catch(() => null))?.id ?? "") : "";
    if (!userId) return json({ error: "Sesi login tidak valid." }, 401);
    const blocked = await assertAccountActive(url, key, userId, json);
    if (blocked) return blocked;
    // Each request contains at most one 30-second MP3 chunk. No audio is persisted.
    if (Number(req.headers.get("content-length")) > 2_100_000) return json({ error: "Audio terlalu besar." }, 413);
    const body = await req.json();
    const duration = Number(body.duration_ms);
    if (!Number.isFinite(duration) || duration <= 0 || duration > 30_000 || typeof body.audio !== "string" || body.audio.length > 2_000_000 || !/^[A-Za-z0-9+/]+={0,2}$/.test(body.audio)) return json({ error: "Audio harus berupa base64, maksimal 30 detik / 1.5 MB." }, 400);
    const rest = async (path: string) => {
      const r = await fetch(`${url}/rest/v1/${path}`, { headers: { apikey: key, Authorization: `Bearer ${key}` } });
      if (!r.ok) throw new Error("Konfigurasi transkripsi tidak dapat dibaca.");
      return r.json();
    };
    const [provider] = await rest("providers?select=id,is_active,config&code=eq.cloudflare&limit=1");
    if (!provider?.is_active) return json({ error: "Cloudflare OFF. Aktifkan provider untuk subtitle otomatis." }, 503);
    const account = String(provider.config?.account_id ?? "").trim();
    const [secret] = await rest(`provider_secrets?select=api_token&provider_id=eq.${provider.id}&limit=1`);
    if (!account || !secret?.api_token) return json({ error: "Konfigurasi Cloudflare belum lengkap." }, 503);
    const result = await fetch(`https://api.cloudflare.com/client/v4/accounts/${encodeURIComponent(account)}/ai/run/@cf/openai/whisper-large-v3-turbo`, {
      method: "POST", headers: { Authorization: `Bearer ${secret.api_token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ audio: body.audio, task: "transcribe", vad_filter: true, condition_on_previous_text: false }),
      signal: AbortSignal.timeout(90_000),
    });
    const data = await result.json().catch(() => ({}));
    if (!result.ok || data.success === false) return json({ error: `Transkripsi Cloudflare gagal (${result.status}). Coba lagi nanti.` }, 502);
    const subtitles = normalizeSegments(data.result?.segments, duration);
    if (!subtitles.length && String(data.result?.text ?? "").trim()) return json({ error: "Model tidak mengembalikan waktu subtitle. Silakan ulangi transkripsi." }, 502);
    const wordsRaw = normalizeWords(data.result?.words, duration);
    const words = wordsRaw.length ? wordsRaw : interpolateWords(subtitles, duration);
    return json({ ok: true, subtitles, words, model: "@cf/openai/whisper-large-v3-turbo" });
  } catch (e) {
    console.error("clip-transcribe failed", e instanceof Error ? e.name : "unknown");
    return json({ error: "Subtitle otomatis gagal. Periksa koneksi lalu coba lagi." }, 500);
  }
});
