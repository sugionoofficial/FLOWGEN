import { json, failure, rpc, readBody, uuid, leased } from '../_shared/tiktok-connected.ts';
import { work } from '../_shared/tiktok-automation.ts';
export async function handleRequest(req: Request): Promise<Response> {
  try {
    const key = req.headers.get('x-flowgen-tiktok-worker') || '';
    if (req.method !== 'POST' || !/^[a-f0-9]{64}$/.test(key)) return json({ error: 'Unauthorized' }, 401);
    if ((await rpc('worker_auth', null, { key }))?.valid !== true) return json({ error: 'Unauthorized' }, 401);
    const b = await readBody(req);
    if (!uuid(b.user_id) || !uuid(b.connection_id)) return json({ error: 'Invalid job' }, 400);
    const r = await leased(b.user_id, b.connection_id, work);
    return json({ ok: true, ...r });
  } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
