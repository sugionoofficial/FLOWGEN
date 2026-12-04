// Alat Metadata — analisis AI (model Vision Cloudflare) untuk gambar/video.
//
// Port dari BLEA-AI `handleMetadataScan` (src/lib/metadataJobs.js): prompt,
// validasi frame, rantai model + deteksi kuota, dan parser JSON sama persis.
// Bedanya: model Vision diambil dari Admin Center → Provider (tabel models,
// hanya yang ON), dan penggabungan hasil (mergeAiScanFindings) dilakukan di
// aplikasi memakai mediaMetadata.js BLEA yang sama.
//
// Body: { filename, mime_type, media_kind, file_size, binary_scan, frames[] }
// Balasan: { ok, ai_skipped, ai_skip_reason?, ai_attempts?, ai?, parsed?, frames_analyzed }

const SUPABASE_URL = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
const secretKeys = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}");
const publishableKeys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
const serviceKey: string = secretKeys.default ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const anonKey: string = publishableKeys.default ?? Deno.env.get("SUPABASE_ANON_KEY") ?? "";

const CF_API = "https://api.cloudflare.com/client/v4";
// Urutan model vision BLEA — dicoba lebih dulu bila aktif di Admin Center.
const CLOUDFLARE_METADATA_VISION_MODELS = [
  "@cf/meta/llama-4-scout-17b-16e-instruct",
  "@cf/google/gemma-3-12b-it",
  "@cf/meta/llama-3.2-11b-vision-instruct",
];
const DATA_IMAGE_RE = /^data:image\/(?:jpeg|jpg|png|webp|gif);base64,[a-z0-9+/=]+$/i;
const METADATA_AI_SCAN_BUDGET_MS = 90_000;
const CLOUDFLARE_VISION_TIMEOUT_MS = 30_000;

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

async function restJson<T>(path: string): Promise<T> {
  const res = await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    headers: { apikey: serviceKey, Authorization: "Bearer " + serviceKey },
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`Database ${res.status}: ${text.slice(0, 200)}`);
  return (text ? JSON.parse(text) : null) as T;
}

// ---- Sama seperti BLEA ------------------------------------------------------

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

function parseAiScanJson(text: string): Record<string, unknown> | null {
  const raw = String(text || "").trim();
  if (!raw) return null;
  const stripped = raw
    .replace(/^```(?:json)?\s*/i, "")
    .replace(/```\s*$/i, "")
    .trim();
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
      // try next candidate
    }
  }
  return {
    ai_detected: /terdeteksi|ai[-_\s]generated|c2pa|comfyui|sora|midjourney|stable diffusion|wan|kling|veo|imagen|dall-e|flux|runway/i.test(raw),
    confidence: "sedang",
    visual_assessment: raw.slice(0, 500),
    detected_models: [],
    metadata_tags_to_remove: [],
    summary: raw.slice(0, 300),
  };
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
    body: JSON.stringify({ model, messages, temperature: 0.1, max_tokens: 1400 }),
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

// ---- Model vision dari Admin Center → Provider -----------------------------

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
    ...CLOUDFLARE_METADATA_VISION_MODELS.filter((m) => vision.includes(m)),
    ...vision.filter((m) => !CLOUDFLARE_METADATA_VISION_MODELS.includes(m)).sort(),
  ];
  return {
    base: `${CF_API}/accounts/${encodeURIComponent(accountId)}/ai/v1`,
    key,
    models: ordered,
    reason: ordered.length ? "" : "Tidak ada model Vision Cloudflare yang ON di Admin Center → Provider.",
  };
}

// Rantai pindai AI (sama seperti BLEA): tiap model dicoba dengan semua frame,
// lalu dengan 1 frame; kuota/rate limit → langsung pindah model berikutnya.
// deno-lint-ignore no-explicit-any
async function runMetadataVisionScan(messages: any[]) {
  const deadline = Date.now() + METADATA_AI_SCAN_BUDGET_MS;
  const failures: string[] = [];
  const cf = await loadCloudflareVision();

  const singleFrameMessages = messages.map((msg) => {
    if (!Array.isArray(msg.content)) return msg;
    // deno-lint-ignore no-explicit-any
    const textParts = msg.content.filter((p: any) => p?.type === "text");
    // deno-lint-ignore no-explicit-any
    const imgParts = msg.content.filter((p: any) => p?.type === "image_url").slice(0, 1);
    return { ...msg, content: [...textParts, ...imgParts] };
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
    code: "ai_scan_unavailable",
    error: failures.length
      ? `Kuota semua model AI habis atau model tidak tersedia (${failures.slice(-3).join(" · ")})`
      : "Tidak ada model AI vision yang aktif untuk memindai media.",
    failures,
  };
}

async function requireUser(req: Request): Promise<{ id: string } | Response> {
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.toLowerCase().startsWith("bearer ")) return json({ error: "Login diperlukan." }, 401);
  const userRes = await fetch(SUPABASE_URL + "/auth/v1/user", {
    headers: { apikey: anonKey || serviceKey, Authorization: auth },
  });
  if (!userRes.ok) return json({ error: "Sesi login tidak valid." }, 401);
  const user = await userRes.json() as { id?: string };
  if (!user?.id) return json({ error: "Sesi login tidak valid." }, 401);
  const uid = encodeURIComponent(user.id);
  const [roles, subs] = await Promise.all([
    restJson<unknown[]>(`user_roles?select=role&user_id=eq.${uid}&role=in.(admin,owner)&limit=1`),
    restJson<unknown[]>(
      `subscriptions?select=id&user_id=eq.${uid}&status=eq.active&expires_at=gt.${encodeURIComponent(new Date().toISOString())}&limit=1`,
    ),
  ]);
  if (!roles?.length && !subs?.length) return json({ error: "Alat Metadata memerlukan langganan aktif." }, 403);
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
    const filename = String(body.filename || "media").replace(/^.*[\\/]/, "").trim().slice(0, 260) || "media";
    const mimeType = String(body.mime_type || "").trim().slice(0, 100);
    const mediaKind = body.media_kind === "video" || mimeType.startsWith("video/") ? "video" : "image";
    const fileSize = Number(body.file_size || 0);
    // binary_scan sudah dipadatkan (compactScanSummary) di aplikasi.
    const binaryScan = body.binary_scan && typeof body.binary_scan === "object" ? body.binary_scan : {};

    const rawFrames = Array.isArray(body.frames) ? body.frames : [];
    const validFrames: string[] = rawFrames
      .filter((item: unknown) => typeof item === "string" && item.length <= 750_000 && DATA_IMAGE_RE.test(item.trim()))
      .map((item: string) => item.trim())
      .slice(0, 3);

    const entriesForPrompt = Array.isArray(binaryScan.entries)
      ? binaryScan.entries.slice(0, 40)
        // deno-lint-ignore no-explicit-any
        .map((e: any) => `- [${e.group}] ${e.key}: ${e.value} (${e.location})`).join("\n")
      : "";

    const promptText = [
      "Kamu adalah analis forensik media & metadata AI untuk FLOWGEN. Jawab HANYA dalam JSON valid tanpa markdown tambahan.",
      `File: "${filename}" | Tipe: ${mediaKind === "video" ? "Video" : "Gambar"} (${binaryScan.formatLabel || mimeType || "media"}) | Ukuran: ${fileSize} byte | Frame visual terlampir: ${validFrames.length}`,
      "",
      "Tugasmu:",
      "1. Amati visual gambar / frame video terlampir secara teliti (cari ciri generasi AI, watermark/logo generator AI seperti Sora, Veo, Wan, Kling, Midjourney, DALL-E, Runway, Gemini, dll).",
      "2. Periksa seluruh daftar tag metadata file di bawah ini — temukan setiap NAMA MODEL AI, nama generator, workflow (ComfyUI/A1111/Flux), C2PA/JUMBF, AIGC, XMP, EXIF Software/CreatorTool/Artist/UserComment, atau atom video (udta/meta/ilst/hdlr/Tags/WritingApp) yang menandakan AI atau perlu dihapus.",
      "3. Kembalikan JSON persis berformat:",
      "{",
      '  "ai_detected": true/false,',
      '  "confidence": "tinggi" | "sedang" | "rendah",',
      '  "visual_assessment": "penjelasan singkat hasil pembacaan visual gambar/frame video dalam Bahasa Indonesia",',
      '  "detected_models": ["Daftar nama model / generator AI yang ditemukan"],',
      '  "metadata_tags_to_remove": [{"tag": "nama tag/chunk", "value": "isi/nama model", "category": "kategori", "model_name": "nama model jika ada", "reason": "alasan tag ini menandakan AI dan akan dihapus"}],',
      '  "summary": "ringkasan 1-2 kalimat dalam Bahasa Indonesia"',
      "}",
      "",
      entriesForPrompt
        ? `Daftar tag metadata mentah yang diekstrak dari file:\n${entriesForPrompt}`
        : "Daftar tag metadata mentah dari file: (tidak ada tag metadata biner yang ditemukan di header/container file).",
    ].join("\n");

    const userContent = validFrames.length > 0
      ? [
        { type: "text", text: promptText },
        ...validFrames.map((url) => ({ type: "image_url", image_url: { url } })),
      ]
      : promptText;

    const messages = [
      { role: "system", content: "Anda adalah sistem inspeksi visual & metadata AI. Selalu keluarkan JSON valid." },
      { role: "user", content: userContent },
    ];

    const aiResult = await runMetadataVisionScan(messages);
    if (!aiResult.ok) {
      // Semua model AI gagal / kuota habis → jangan blokir pengguna. Aplikasi
      // tetap membersihkan metadata lewat pemindai container biner lossless.
      return json({
        ok: true,
        ai_skipped: true,
        ai_skip_reason: aiResult.error,
        ai_attempts: aiResult.failures.slice(-5),
        frames_analyzed: validFrames.length,
      });
    }
    return json({
      ok: true,
      ai_skipped: false,
      ai: { provider: aiResult.provider, model: aiResult.model, mode: aiResult.mode, fallback: aiResult.fallback },
      parsed: parseAiScanJson(aiResult.text),
      frames_analyzed: validFrames.length,
    });
  } catch (err) {
    console.error("metadata-scan", err);
    return json({ error: String((err as Error)?.message ?? err).slice(0, 300) }, 500);
  }
});
