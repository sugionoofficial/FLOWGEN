// Internal-only inference endpoint. No public bearer/user impersonation path.
import { readBody, configuration, validateInput, generate, db, Failure } from '../_shared/tiktok-draft.ts';
import { rpc, hash, json, failure, uuid, sensitive } from '../_shared/tiktok-connected.ts';
const key = JSON.parse(Deno.env.get('SUPABASE_SECRET_KEYS') || '{}').default || Deno.env.get('SUPABASE_SERVICE_ROLE_KEY') || '';
export async function handleRequest(req: Request): Promise<Response> {
  try {
    const supplied = req.headers.get('x-flowgen-internal') || '';
    if (req.method !== 'POST' || !key || !supplied || supplied.length > 2048 || await hash(supplied) !== await hash(key)) return json({ error: 'Unauthorized' }, 401);
    const b = await readBody(req);
    if (![b.user_id, b.connection_id, b.lease, b.job_id].every(uuid)) throw new Failure(400, 'invalid_job', 'Pekerjaan tidak valid.');
    const uid = b.user_id as string;
    const data = { connection_id: b.connection_id, lease: b.lease, job_id: b.job_id };
    const { job, campaign: c } = await rpc('ai_context', uid, data);
    const input = validateInput({ comment: job.comment_text, post_context: job.caption, brand_facts: c.brand_facts, tone: c.tone, language: c.language, model: c.model, consent: true });
    const cfg = await configuration();
    if (!cfg.models.some(m => m.code === input.model)) throw new Failure(409, 'model_not_allowed', 'Model AI tidak aktif.');
    const quota = await db('rpc/claim_tiktok_reply_usage', { p_user_id: uid });
    if (quota?.allowed !== true) throw new Failure(429, 'ai_quota', 'Kuota AI tercapai.');
    const d = await generate(input, cfg, true);
    const text = d.replies[0];
    const safe = d.auto_safe && !sensitive(input.comment + '\n' + input.post_context + '\n' + input.brand_facts + '\n' + text);
    await rpc('draft_save', uid, { ...data, text, note: safe ? d.review_note : 'Perlu tinjauan manusia. ' + d.review_note });
    return json({ ok: true, text, safe });
  } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
