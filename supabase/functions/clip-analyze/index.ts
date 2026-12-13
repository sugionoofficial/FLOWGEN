// Alat Clip — analisis AI untuk memotong video menjadi klip pendek.
//
// Aplikasi mengirim frame-frame video (data URL JPEG) + info durasi ke fungsi
// ini. Model Vision Cloudflare yang ON di Admin Center → Provider (tabel
// `models`, capability "vision") membaca frame dan mengembalikan JSON:
// ringkasan, hook terbaik (rentang waktu), saran klip (rentang waktu + judul +
// caption + hashtag + skor), dan subtitle berstempel waktu.
//
// Body: { filename, duration_ms, width, height, frames[{t_ms, data_url}],
//         language?, target_platform?, max_clips? }
// Balasan: { ok, ai_skipped, ai_skip_reason?, ai?, parsed?, frames_analyzed }

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const CF_API = "https://api.cloudflare.com/client/v4";
// Urutan model vision yang diutamakan (sama seperti Metadata) bila aktif.
const CLOUDFLARE_CLIP_VISION_MODELS = [
  "@cf/meta/llama-4-scout-17b-16e-instruct",
  "@cf/google/gemma-3-12b-it",
  "@cf/meta/llama-3.2-11b-vision-instruct",
];
const DATA_IMAGE_RE = /^data:image\/(?:jpeg|jpg|png|webp|gif);base64,[a-z0-9+/=]+$/i;
const CLIP_AI_BUDGET_MS = 120_000;
const CLOUDFLARE_VISION_TIMEOUT_MS = 45_000;
const MAX_FRAMES = 12;
const MAX_FRAME_BYTES = 750_000;
const MAX_SUBTITLE_LINES = 200;
const MIN_HOOK_MS = 10_000;
const MAX_HOOK_MS = 30_000;

const corsHeaders: Record<string, string> = {
  "X-Flowgen-Clip-Revision": "clip-v1",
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

async function restJson<T>(path: string): Promise<T> {
  const res = await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    headers: { apikey: serviceKey, Authorization: "Bearer " + serviceKey },
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`Database ${res.status}: ${text.slice(0, 200)}`);
  return (text ? JSON.parse(text) : null) as T;
}

// ---- Helpers murni (dieksport untuk test offline) ---------------------------

export function clampMs(value: unknown, durationMs: number): number {
  const n = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(n)) return 0;
  return Math.round(Math.min(Math.max(n, 0), Math.max(durationMs, 0)));
}

export function cleanText(value: unknown, maxLen = 500): string {
  return String(value ?? "").replace(/\s+/g, " ").trim().slice(0, maxLen);
}

export interface ClipRange {
  start_ms: number;
  end_ms: number;
}

export function normalizeRange(raw: unknown, durationMs: number, minLenMs: number): ClipRange | null {
  if (!raw || typeof raw !== "object") return null;
  const r = raw as Record<string, unknown>;
  const start = clampMs(r.start_ms ?? r.startMs ?? r.start, durationMs);
  const end = clampMs(r.end_ms ?? r.endMs ?? r.end, durationMs);
  if (end - start < minLenMs) return null;
  return { start_ms: start, end_ms: end };
}

export interface NormalizedClipAnalysis {
  summary: string;
  hooks: Array<ClipRange & { title: string; why: string }>;
  clips: Array<ClipRange & { title: string; caption: string; hashtags: string[]; score: number }>;
  subtitles: Array<ClipRange & { text: string }>;
}

/**
 * Normalisasi hasil mentah model AI: jepit semua stempel waktu ke durasi
 * video, buang rentang tidak valid, urutkan, dan batasi jumlah item.
 */
export function normalizeClipAnalysis(parsed: unknown, durationMs: number, maxClips: number): NormalizedClipAnalysis {
  const root = (parsed && typeof parsed === "object" ? parsed : {}) as Record<string, unknown>;
  const dur = Math.max(0, Math.round(durationMs) || 0);

  const hooksRaw = Array.isArray(root.hooks) ? root.hooks : [];
  const hooks = hooksRaw
    .map((h) => {
      const range = normalizeRange(h, dur, MIN_HOOK_MS);
      if (!range) return null;
      const boundedRange = {
        ...range,
        end_ms: Math.min(range.end_ms, range.start_ms + MAX_HOOK_MS),
      };
      if (boundedRange.end_ms - boundedRange.start_ms < MIN_HOOK_MS) return null;
      const o = (h ?? {}) as Record<string, unknown>;
      return { ...boundedRange, title: cleanText(o.title, 120), why: cleanText(o.why ?? o.reason, 300) };
    })
    .filter((h): h is NonNullable<typeof h> => h !== null)
    .sort((a, b) => a.start_ms - b.start_ms)
    .slice(0, 6);

  const clipsRaw = Array.isArray(root.clips) ? root.clips : [];
  const candidates = clipsRaw
    .map((c) => {
      const rawRange = normalizeRange(c, dur, 5_000);
      if (!rawRange) return null;
      // Guardrail for malformed model output; never export a >60-second clip.
      const range = { ...rawRange, end_ms: Math.min(rawRange.end_ms, rawRange.start_ms + 60_000) };
      if (range.end_ms - range.start_ms < 5_000) return null;
      const o = (c ?? {}) as Record<string, unknown>;
      const scoreRaw = Number(o.score ?? o.skor ?? 0);
      const score = Number.isFinite(scoreRaw) ? Math.round(Math.min(Math.max(scoreRaw, 0), 100)) : 0;
      const hashtagsRaw = Array.isArray(o.hashtags) ? o.hashtags : [];
      const hashtags = hashtagsRaw
        .map((t) => cleanText(t, 40).replace(/^#+/, ""))
        .filter(Boolean)
        .slice(0, 10);
      return {
        ...range,
        title: cleanText(o.title, 120) || "Klip tanpa judul",
        caption: cleanText(o.caption ?? o.deskripsi, 500),
        hashtags,
        score,
      };
    })
    .filter((c): c is NonNullable<typeof c> => c !== null)
    .sort((a, b) => b.score - a.score || a.start_ms - b.start_ms);
  const clips: typeof candidates = [];
  for (const candidate of candidates) {
    if (!candidate) continue;
    const duplicate = clips.some((existing) => {
      const intersection = Math.max(0, Math.min(existing.end_ms, candidate.end_ms) - Math.max(existing.start_ms, candidate.start_ms));
      const shorter = Math.min(existing.end_ms - existing.start_ms, candidate.end_ms - candidate.start_ms);
      return shorter > 0 && intersection / shorter >= 0.9;
    });
    if (!duplicate) clips.push(candidate);
    if (clips.length >= Math.min(Math.max(maxClips || 5, 1), 10)) break;
  }

  const subsRaw = Array.isArray(root.subtitles) ? root.subtitles : [];
  const subtitles: Array<ClipRange & { text: string }> = [];
  let lastEnd = -1;
  for (const s of subsRaw) {
    const range = normalizeRange(s, dur, 300);
    if (!range) continue;
    const o = (s ?? {}) as Record<string, unknown>;
    const text = cleanText(o.text ?? o.teks, 300);
    if (!text) continue;
    // Buang baris yang tumpang tindih dengan baris sebelumnya.
    if (range.start_ms < lastEnd) continue;
    subtitles.push({ ...range, text });
    lastEnd = range.end_ms;
    if (subtitles.length >= MAX_SUBTITLE_LINES) break;
  }

  return { summary: cleanText(root.summary ?? root.ringkasan, 600), hooks, clips, subtitles };
}

export function parseClipJson(text: string): Record<string, unknown> | null {
  const raw = String(text || "").trim();
  if (!raw) return null;
  const stripped = raw.replace(/^```(?:json)?\s*/i, "").replace(/```\s*$/i, "").trim();
  const candidates = [stripped];
  const firstBrace = stripped.indexOf("{");
  const lastBrace = stripped.lastIndexOf("}");
  if (firstBrace >= 0 && lastBrace > firstBrace) {
    candidates.push(stripped.slice(firstBrace, lastBrace + 1));
  }
  for (const cand of candidates) {
    try {
      const parsed = JSON.parse(cand);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) return parsed;
    } catch {
      // coba kandidat berikutnya
    }
  }
  return null;
}

export interface ClipPromptInput {
  filename: string;
  durationMs: number;
  width: number;
  height: number;
  language: string;
  languageName: string;
  targetPlatform: string;
  maxClips: number;
  frameTimesMs: number[];
}

/** Instruksi analisis tanpa contoh angka rentang yang dapat ditiru sebagai default oleh model. */
export function buildClipPrompt(input: ClipPromptInput): string {
  const frameTimes = input.frameTimesMs
    .map((t) => `${Math.round(t)} ms (${Math.round(t / 1000)} detik)`)
    .join(", ");
  return [
    "Kamu adalah editor video AI FLOWGEN yang memilih momen nyata untuk dijadikan klip sosial. Balas HANYA satu objek JSON valid, tanpa markdown.",
    `Video: ${JSON.stringify(input.filename)} | Durasi total: ${Math.round(input.durationMs / 1000)} detik (${input.durationMs} ms) | Resolusi: ${input.width}x${input.height} | Platform: ${input.targetPlatform} | Bahasa: ${input.languageName} (${input.language})`,
    `Jumlah saran klip maksimum: ${input.maxClips}. Timestamp frame yang akan dilampirkan berurutan: ${frameTimes}.`,
    "Setiap gambar yang dilampirkan akan didahului label timestamp frame persis dalam milidetik. Cocokkan momen pada gambar dengan waktu tersebut; semua waktu hasil wajib milidetik dari awal video.",
    "",
    "Tugas:",
    "1. Ringkas isi video dalam 1–2 kalimat Bahasa Indonesia.",
    "2. Temukan hook paling kuat di mana pun dalam video (awal, tengah, atau akhir). Setiap hook harus berdurasi 10–30 detik; berikan rentang aktual dan alasan singkat.",
    "3. Pilih maksimal jumlah klip yang diminta. Tiap klip harus menangkap momen menarik yang benar-benar tampak pada frame, dengan awal dan akhir yang sesuai konteks. Utamakan rentang 15–45 detik; durasi setiap klip harus 5–60 detik dan tidak boleh melewati durasi sumber.",
    "4. Pilih momen berbeda dari seluruh timeline, bukan beberapa salinan rentang yang sama. Jika video cukup panjang, pertimbangkan bagian awal, tengah, dan akhir; sebar saran hanya jika ada momen menarik di sana. Jangan mengembalikan semua klip dari detik nol.",
    "5. Jangan memakai rentang contoh/default, jangan menganggap klip selalu dimulai dari awal, dan jangan membuat durasi tetap 30 detik. Start nol hanya boleh dipakai bila momen terbaik memang dimulai di awal video. Jangan menebak dialog karena input tidak berisi audio.",
    "6. Buat caption visual/subtitle dalam bahasa yang diminta hanya dari teks yang terbaca di layar atau konteks visual yang jelas. Ini bukan transkrip audio. Jika tidak ada teks visual yang cukup, kembalikan subtitles sebagai array kosong.",
    "",
    "Kembalikan field JSON berikut dengan tipe yang tepat:",
    "- summary: string",
    "- hooks: array objek, tiap objek berisi start_ms dan end_ms (integer; durasi wajib 10.000–30.000 ms), title (string), why (string)",
    "- clips: array objek, tiap objek berisi start_ms dan end_ms (integer), title (string), caption (string), hashtags (array string), score (integer 0–100)",
    "- subtitles: array objek, tiap objek berisi start_ms dan end_ms (integer), text (string)",
    `Semua rentang harus memenuhi 0 <= start_ms < end_ms <= ${input.durationMs}. Setiap hook harus 10.000–30.000 ms; setiap klip harus 5.000–60.000 ms. Gunakan waktu aktual highlight dan hindari rentang berulang/duplikat. Bila tidak ada momen yang cukup jelas dalam batas ini, keluarkan array kosong daripada rentang default.`,
  ].join("\n");
}

type ClipVisionPart =
  | { type: "text"; text: string }
  | { type: "image_url"; image_url: { url: string } };

export function buildClipFrameParts(frames: Array<{ t_ms: number; data_url: string }>): ClipVisionPart[] {
  return frames.flatMap((frame) => [
    { type: "text" as const, text: `Frame sumber pada ${frame.t_ms} ms (${(frame.t_ms / 1000).toFixed(2)} detik):` },
    { type: "image_url" as const, image_url: { url: frame.data_url } },
  ]);
}

export function firstClipFrameOnly(parts: ClipVisionPart[]): ClipVisionPart[] {
  const imageIndex = parts.findIndex((part) => part.type === "image_url");
  if (imageIndex < 0) return parts;
  const result: ClipVisionPart[] = [];
  if (parts[0]?.type === "text") result.push(parts[0]);
  const timestamp = imageIndex > 0 ? parts[imageIndex - 1] : null;
  if (timestamp?.type === "text" && imageIndex - 1 !== 0) result.push(timestamp);
  result.push(parts[imageIndex]);
  return result;
}

// ---- Model vision dari Admin Center → Provider -------------------------------

async function loadCloudflareVision(): Promise<{ base: string; key: string; models: string[]; reason: string }> {
  const providers = await restJson<Array<{ id: string; is_active: boolean; config: Record<string, unknown> | null }>>(
    "providers?select=id,is_active,config&code=eq.cloudflare&limit=1",
  );
  const p = providers?.[0];
  if (!p) return { base: "", key: "", models: [], reason: "Provider Cloudflare belum terdaftar." };
  if (!p.is_active) return { base: "", key: "", models: [], reason: "Provider Cloudflare sedang OFF di Admin Center." };
  const accountId = String(p.config?.account_id ?? "").trim();
  const secrets = await restJson<Array<{ api_token: string }>>(
    `provider_secrets?select=api_token&provider_id=eq.${p.id}&limit=1`,
  );
  const key = String(secrets?.[0]?.api_token ?? "").trim();
  if (!accountId || !key) return { base: "", key: "", models: [], reason: "Account ID / API token Cloudflare belum diisi di Admin Center." };
  const rows = await restJson<Array<{ code: string; config: Record<string, unknown> | null; category: string }>>(
    `models?select=code,category,config&provider_id=eq.${p.id}&is_active=eq.true`,
  );
  const vision = (rows ?? []).filter((r) => {
    const caps = Array.isArray(r.config?.capabilities) ? r.config!.capabilities as string[] : [r.category];
    return caps.includes("vision");
  }).map((r) => r.code);
  const ordered = [
    ...CLOUDFLARE_CLIP_VISION_MODELS.filter((m) => vision.includes(m)),
    ...vision.filter((m) => !CLOUDFLARE_CLIP_VISION_MODELS.includes(m)).sort(),
  ];
  return {
    base: `${CF_API}/accounts/${encodeURIComponent(accountId)}/ai/v1`,
    key,
    models: ordered,
    reason: ordered.length ? "" : "Tidak ada model Vision Cloudflare yang ON di Admin Center → Provider.",
  };
}

// deno-lint-ignore no-explicit-any
function extractCloudflareText(data: any): string {
  const choice = data?.choices?.[0];
  const msg = choice?.message;
  const raw = msg?.content;
  let text = "";
  if (typeof raw === "string") text = raw;
  else if (Array.isArray(raw)) {
    // deno-lint-ignore no-explicit-any
    text = raw.map((p: any) => (typeof p === "string" ? p : p?.text || "")).filter(Boolean).join("\n");
  }
  if (!text.trim() && typeof data?.response === "string") text = data.response;
  if (!text.trim() && typeof data?.result?.response === "string") text = data.result.response;
  if (!text.trim() && typeof data?.output_text === "string") text = data.output_text;
  return text.trim();
}

function isQuotaOrCapacityError(status: unknown, detail: unknown): boolean {
  const msg = String(detail || "");
  if (status === 402 || status === 429) return true;
  if (!msg) return false;
  return /quota|neuron|rate.?limit|too many requests|daily free allocation|exceeded|out of capacity|no capacity|capacity|insufficient|credit balance|billing/i.test(msg);
}

async function postVisionChat(
  { url, apiKey, model, messages, timeoutMs }: { url: string; apiKey: string; model: string; messages: unknown[]; timeoutMs: number },
): Promise<{ ok: true; text: string } | { ok: false; status: number; detail: string }> {
  const res = await fetch(url, {
    method: "POST",
    headers: { "content-type": "application/json", authorization: `Bearer ${apiKey}` },
    body: JSON.stringify({ model, messages, temperature: 0.2, max_tokens: 3000 }),
    signal: AbortSignal.timeout(timeoutMs),
  });
  const rawText = await res.text().catch(() => "");
  if (!res.ok) {
    return { ok: false, status: res.status, detail: (rawText || `HTTP ${res.status}`).replace(/\s+/g, " ").slice(0, 260) };
  }
  let data = {};
  try {
    data = JSON.parse(rawText);
  } catch {
    data = {};
  }
  const text = extractCloudflareText(data);
  if (!text) return { ok: false, status: res.status, detail: "Respons model kosong." };
  return { ok: true, text };
}

// Rantai model: tiap model vision dicoba dengan semua frame, lalu 1 frame;
// kuota/rate limit → langsung pindah model berikutnya.
// deno-lint-ignore no-explicit-any
async function runClipVision(messages: any[]) {
  const deadline = Date.now() + CLIP_AI_BUDGET_MS;
  const failures: string[] = [];
  const cf = await loadCloudflareVision();

  const singleFrameMessages = messages.map((msg) => {
    if (!Array.isArray(msg.content)) return msg;
    const content = firstClipFrameOnly(msg.content as ClipVisionPart[]);
    return { ...msg, content };
  });
  const sameContent = JSON.stringify(singleFrameMessages) === JSON.stringify(messages);
  const messageVariants = sameContent ? [messages] : [messages, singleFrameMessages];

  if (!cf.key || !cf.models.length) {
    failures.push(cf.reason || "Cloudflare Workers AI belum aktif");
  } else {
    for (const model of cf.models) {
      let quotaHit = false;
      for (const msgList of messageVariants) {
        if (Date.now() > deadline) break;
        try {
          const attempt = await postVisionChat({
            url: `${cf.base}/chat/completions`,
            apiKey: cf.key,
            model,
            messages: msgList,
            timeoutMs: CLOUDFLARE_VISION_TIMEOUT_MS,
          });
          if (attempt.ok) return { ok: true as const, provider: "cloudflare", model, mode: "rest", text: attempt.text, fallback: false };
          failures.push(`Cloudflare REST ${model}: ${attempt.detail}`);
          if (isQuotaOrCapacityError(attempt.status, attempt.detail)) quotaHit = true;
        } catch (err) {
          const message = String((err as Error)?.message || err).slice(0, 160);
          failures.push(`Cloudflare REST ${model}: ${message}`);
          if (isQuotaOrCapacityError(undefined, message)) quotaHit = true;
        }
        if (quotaHit) break;
      }
    }
  }
  return {
    ok: false as const,
    code: "ai_clip_unavailable",
    error: failures.length
      ? `Kuota semua model AI habis atau model tidak tersedia (${failures.slice(-3).join(" · ")})`
      : "Tidak ada model AI vision yang aktif untuk menganalisis klip.",
    failures,
  };
}

export async function requireUser(req: Request): Promise<{ id: string } | Response> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  // Tools are available to every signed-in account; no subscription gate.
  return { id: user.id };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!SUPABASE_URL || !serviceKey) return json({ error: "Secret fungsi Supabase tidak tersedia." }, 500);
  try {
    const user = await requireUser(req);
    if (user instanceof Response) return user;

    // deno-lint-ignore no-explicit-any
    const body = await req.json().catch(() => ({})) as any;
    const filename = cleanText(String(body.filename || "video").replace(/^.*[\\/]/, ""), 120) || "video";
    const durationMs = Math.max(0, Math.round(Number(body.duration_ms) || 0));
    if (durationMs < 5_000) return json({ error: "Durasi video terlalu pendek untuk dianalisis (minimal 5 detik)." }, 400);
    const width = Math.max(0, Math.round(Number(body.width) || 0));
    const height = Math.max(0, Math.round(Number(body.height) || 0));
    const language = String(body.language || "id").trim().slice(0, 10) || "id";
    const languageName = ({ id: "Bahasa Indonesia", en: "English", jv: "Bahasa Jawa", su: "Bahasa Sunda" } as Record<string, string>)[language] ?? language;
    const targetPlatform = String(body.target_platform || "tiktok").trim().slice(0, 20) || "tiktok";
    const maxClips = Math.min(Math.max(Math.round(Number(body.max_clips) || 5), 1), 10);

    const rawFrames = Array.isArray(body.frames) ? body.frames : [];
    const validFrames: Array<{ t_ms: number; data_url: string }> = rawFrames
      .filter((item: unknown) => {
        if (!item || typeof item !== "object") return false;
        const o = item as Record<string, unknown>;
        return typeof o.data_url === "string" && (o.data_url as string).length <= MAX_FRAME_BYTES && DATA_IMAGE_RE.test((o.data_url as string).trim());
      })
      .map((item: unknown) => {
        const o = item as Record<string, unknown>;
        return { t_ms: clampMs(o.t_ms ?? o.tMs, durationMs), data_url: (o.data_url as string).trim() };
      })
      .sort((a, b) => a.t_ms - b.t_ms)
      .slice(0, MAX_FRAMES);
    if (validFrames.length === 0) return json({ error: "Tidak ada frame video yang dapat dianalisis." }, 400);

    const promptText = buildClipPrompt({
      filename,
      durationMs,
      width,
      height,
      language,
      languageName,
      targetPlatform,
      maxClips,
      frameTimesMs: validFrames.map((f) => f.t_ms),
    });

    const frameParts = buildClipFrameParts(validFrames);
    const messages = [
      { role: "system", content: "Anda editor video AI yang hanya menyarankan rentang waktu aktual dari frame sumber. Selalu keluarkan JSON valid dan jangan gunakan rentang default." },
      {
        role: "user",
        content: [
          { type: "text", text: promptText },
          ...frameParts,
        ],
      },
    ];

    const aiResult = await runClipVision(messages);
    if (!aiResult.ok) {
      return json({
        ok: true,
        ai_skipped: true,
        ai_skip_reason: aiResult.error,
        ai_attempts: aiResult.failures.slice(-5),
        frames_analyzed: validFrames.length,
      });
    }
    const parsedRaw = parseClipJson(aiResult.text);
    if (!parsedRaw) {
      return json({
        ok: true,
        ai_skipped: true,
        ai_skip_reason: "Model AI tidak mengembalikan JSON yang dapat dibaca.",
        frames_analyzed: validFrames.length,
      });
    }
    return json({
      ok: true,
      ai_skipped: false,
      ai: { provider: aiResult.provider, model: aiResult.model, mode: aiResult.mode, fallback: aiResult.fallback },
      parsed: normalizeClipAnalysis(parsedRaw, durationMs, maxClips),
      frames_analyzed: validFrames.length,
    });
  } catch (err) {
    console.error("clip-analyze", err);
    return json({ error: String((err as Error)?.message ?? err).slice(0, 300) }, 500);
  }
});
