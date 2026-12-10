import { callback, cors, json, failure, rpc, requireUser, readBody, authUrl, Failure } from '../_shared/tiktok-connected.ts';
export async function handleRequest(req: Request): Promise<Response> {
  if (req.method === 'OPTIONS') return new Response('ok', { headers: cors });
  if (req.method !== 'POST') return json({ error: 'Method not allowed' }, 405);
  try {
    const uid = await requireUser(req), b = await readBody(req);
    switch (b.action) {
      case 'admin_read': return json({ ok: true, ...await rpc('admin_read', uid), callback });
      case 'admin_save': {
        // Authorize before validating secret-bearing configuration. Never return it.
        await rpc('admin_read', uid);
        const enabled = b.enabled === true;
        const client = typeof b.client_id === 'string' ? b.client_id.trim() : '';
        const url = typeof b.authorize_url === 'string' ? b.authorize_url.trim() : '';
        if (enabled || url) authUrl(url, client);
        if (client && !/^[a-zA-Z0-9_-]{1,100}$/.test(client)) throw new Failure(400, 'invalid_app', 'App ID tidak valid.');
        if (b.client_secret !== undefined && (typeof b.client_secret !== 'string' || b.client_secret.length > 1000 || /\s/.test(b.client_secret))) throw new Failure(400, 'invalid_secret', 'Secret tidak valid.');
        return json({ ok: true, ...await rpc('admin_save', uid, { enabled, client_id: client, authorize_url: url, client_secret: b.client_secret || '', approved: b.approved === true }), callback });
      }
      default: return json({ error: 'Unsupported action' }, 400);
    }
  } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
