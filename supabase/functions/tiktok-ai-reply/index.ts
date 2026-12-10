// Backward-compatible manual draft endpoint. Connected automation has separate handlers.
import { Failure, headers, limits, json, db, requireUser, readBody, validateInput, configuration, generate } from "../_shared/tiktok-draft.ts";
export { validateInput, eligibleModels, messagesFor, parseDraft } from "../_shared/tiktok-draft.ts";
export async function handleRequest(request: Request): Promise<Response> {
  if (request.method === "OPTIONS") return new Response("ok", { headers });
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);
  try {
    if (!Deno.env.get("SUPABASE_URL") || !(Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") || Deno.env.get("SUPABASE_SECRET_KEYS"))) throw new Failure(503, "not_configured", "Layanan draf belum dikonfigurasi.");
    const userId = await requireUser(request);
    const body = await readBody(request);
    // Deliberately closed action set. No hidden send/OAuth/automation endpoint.
    if (body.action !== "models" && body.action !== "draft") throw new Failure(400, "unsupported_action", "Versi ini hanya membuat draf. Pengiriman otomatis tidak tersedia.");
    const input = body.action === "draft" ? validateInput(body) : null;
    const cfg = await configuration();
    if (!input) return json({ ok: true, mode: "draft_only", automatic_sending: false, models: cfg.models, reason: cfg.reason, limits });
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
    const draft = await generate(input, cfg);
    return json({ ok: true, mode: "draft_only", sent: false, requires_review: true, ...draft, model: model.code, model_name: model.name, quota });
  } catch (error) {
    if (error instanceof Failure) return json({ error: error.message, code: error.code }, error.status);
    // Never expose/log provider tokens, prompts, comments, DB bodies or stacks.
    return json({ error: "Layanan draf belum dapat dihubungi. Coba lagi nanti.", code: "service_unavailable" }, 503);
  }
}
Deno.serve(handleRequest);
