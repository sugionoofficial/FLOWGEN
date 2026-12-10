import { json, callRpc, readBody, opaque, uuid, leased } from '../_shared/tiktok-connected.ts';
import { work } from '../_shared/tiktok-automation.ts';
export async function handleRequest(req: Request): Promise<Response> {
  try {
    if (req.method !== 'POST') return json({ error: 'Unauthorized' }, 401);
    const b = await readBody(req);
    if (!opaque(b.ticket)) return json({ error: 'Unauthorized' }, 401);
    // pg_net is not a secret store. This one-use, two-minute ticket can run only
    // its privately bound, already opted-in campaign. Ignore caller owner IDs.
    const job = await callRpc('claim_tiktok_worker_ticket', { p_ticket: b.ticket });
    if (!uuid(job?.user_id) || !uuid(job?.connection_id)) return json({ error: 'Unauthorized' }, 401);
    await leased(job.user_id, job.connection_id, work);
    // pg_net may retain this response; never return account/job/comment data.
    return json({ ok: true });
  } catch { return json({ error: 'Worker unavailable' }, 503); }
}
Deno.serve(handleRequest);
