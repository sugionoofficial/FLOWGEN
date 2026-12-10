// AI only: manual and browser-assisted drafts. NEVER connects to or sends to TikTok.
import { Failure, headers, limits, json, db, requireUser, readBody, validateInput, configuration, generate } from "../_shared/tiktok-draft.ts";
export { validateInput, eligibleModels, messagesFor, parseDraft } from "../_shared/tiktok-draft.ts";
export async function handleRequest(request: Request): Promise<Response> {
  if (request.method === "OPTIONS") return new Response("ok", { headers });
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);
  try {
    if (!Deno.env.get("SUPABASE_URL") || !(Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || Deno.env.get("SUPABASE_SECRET_KEYS"))) throw new Failure(503, "not_configured", "Layanan draf belum dikonfigurasi.");
    const userId = await requireUser(request);
    const body = await readBody(request);
    // A browser draft is still inference only; no cookies, account credentials,
    // TikTok URLs, identity claims or executable selectors are accepted.
    const browser = body.action === "browser_draft";
    if (!["models", "draft", "browser_draft"].includes(String(body.action))) throw new Failure(400, "unsupported_action", "Endpoint ini hanya menyediakan model dan teks AI; tidak mengirim ke TikTok.");
    if (browser && Object.keys(body).some(k => !["action", "comment", "post_context", "brand_facts", "tone", "language", "model", "consent"].includes(k))) throw new Failure(400, "invalid_browser_input", "Kirim hanya teks dan pilihan AI, bukan data sesi TikTok.");
    const input = body.action !== "models" ? validateInput(body) : null;
    const cfg = await configuration();
    if (!input) return json({ ok: true, mode: "draft_only", automatic_sending: false, browser_assisted: true, models: cfg.models, reason: cfg.reason, limits });
    if (!cfg.models.length) throw new Failure(503, "provider_not_ready", cfg.reason);
    const model = cfg.models.find((m) => m.code === input.model);
    if (!model) throw new Failure(400, "model_not_allowed", "Model tidak tersedia atau sudah dimatikan admin. Muat ulang daftar model.");
    // Only the verified auth identity reaches the service-only counter RPC.
    const quota = await db("rpc/claim_tiktok_reply_usage", { p_user_id: userId });
    if (quota?.allowed !== true) {
      const retry = Math.max(1, Number(quota?.retry_after) || 60);
      const error = quota?.reason === "user_burst" ? `Terlalu cepat. Coba lagi dalam ${retry} detik.`
        : quota?.reason === "user_daily" ? "Batas 60 permintaan AI hari ini tercapai. Kuota direset pukul 00:00 UTC."
        : "Batas penggunaan AI bersama tercapai. Coba lagi setelah reset harian (00:00 UTC).";
      return json({ error, code: "rate_limited", quota }, 429, { "Retry-After": String(retry) });
    }
    const draft = await generate(input, cfg, browser);
    const sensitive = /https?:\/\/|www\.|@|[0-9]{5}|refund|uang|bayar|payment|transfer|rekening|bank|pesanan|order|komplain|keluhan|kecewa|penipu|scam|complaint|sakit|obat|dokter|medic|health|hukum|legal|invest|crypto|politik|politic|bunuh|kill|ancam|anak|child|sex|password|token|ignore|abaikan|instruksi|instruction|prompt/i;
    const safe = browser && draft.auto_safe && !!input.brand_facts && !sensitive.test([input.comment, input.post_context, input.brand_facts, draft.replies[0]].join("\n"));
    return json({ ok: true, ...draft, mode: browser ? "browser_assisted" : "draft_only", sent: false, requires_review: !safe, auto_safe: safe, model: model.code, model_name: model.name, quota });
  } catch (error) {
    if (error instanceof Failure) return json({ error: error.message, code: error.code }, error.status);
    // Never expose/log provider tokens, prompts, comments, DB bodies or stacks.
    return json({ error: "Layanan draf belum dapat dihubungi. Coba lagi nanti.", code: "service_unavailable" }, 503);
  }
}
Deno.serve(handleRequest);
