import { cors, json, failure, requireUser, readBody, uuid, leased, srpc, send, validReply, Failure } from '../_shared/tiktok-connected.ts';
import { draft, reconcile } from '../_shared/tiktok-automation.ts';
export async function handleRequest(req: Request): Promise<Response> {
  if (req.method === 'OPTIONS') return new Response('ok', { headers: cors });
  if (req.method !== 'POST') return json({ error: 'Method not allowed' }, 405);
  try {
    const uid = await requireUser(req), b = await readBody(req);
    if (!uuid(b.job_id) || !['generate', 'send', 'reconcile'].includes(String(b.action))) throw new Failure(400, 'invalid_action', 'Aksi atau komentar tidak valid.');
    if (b.action === 'send' && (b.confirmed !== true || !validReply(b.text))) throw new Failure(400, 'review_required', 'Periksa dan konfirmasi balasan 1–300 karakter.');
    if (b.action === 'generate' && b.consent !== true) throw new Failure(400, 'consent_required', 'Setujui pemrosesan komentar oleh AI.');
    const result = await leased(uid, null, async s => {
      const job = await srpc(s, 'job_get', { job_id: b.job_id });
      if (b.action === 'generate') { await draft(s, job); return { generated: true }; }
      if (b.action === 'reconcile') return await reconcile(s, job);
      return await send(s, job, (b.text as string).trim(), false);
    });
    return json({ ok: true, ...result });
  } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
