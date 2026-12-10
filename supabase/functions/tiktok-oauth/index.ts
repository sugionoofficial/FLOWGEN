import { callback, rpc, hash, random, opaque, configuration, ready, authUrl, tiktok, tokenData, Failure, failure, json } from '../_shared/tiktok-connected.ts';
const cookieName = '__Host-flowgen-tiktok';
const cookie = (value: string, age = 600) => `${cookieName}=${value}; Path=/; Max-Age=${age}; HttpOnly; Secure; SameSite=Lax`;
function returnToApp(ticket = '', error = '') {
  const u = new URL('flowgen://tiktok/connected');
  if (ticket) u.searchParams.set('ticket', ticket);
  if (error) u.searchParams.set('error', error);
  return new Response(null, { status: 303, headers: { Location: u.toString(), 'Set-Cookie': cookie('', 0), 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer' } });
}
async function browser(request: Request) {
  const u = new URL(request.url);
  if (u.pathname.endsWith('/start/')) {
    const state = u.searchParams.get('state');
    if (!opaque(state)) throw new Failure(400, 'invalid_oauth_state', 'Mulai otorisasi dari aplikasi FLOWGEN.');
    const cfg = await configuration(); ready(cfg);
    const to = authUrl(cfg.authorize_url, cfg.client_id);
    const browserSecret = random();
    await rpc('oauth_start', null, { state_hash: await hash(state), browser_hash: await hash(browserSecret) });
    to.searchParams.set('state', state); to.searchParams.set('disable_auto_auth', '1');
    return new Response(null, { status: 303, headers: { Location: to.toString(), 'Set-Cookie': cookie(browserSecret), 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer' } });
  }
  if (!u.pathname.endsWith('/callback/')) return json({ error: 'Method not allowed' }, 405);
  try {
    const state = u.searchParams.get('state');
    const browserSecret = (request.headers.get('Cookie') || '').split(';').map(v => v.trim()).find(v => v.startsWith(cookieName + '='))?.slice(cookieName.length + 1);
    if (!opaque(state) || !opaque(browserSecret)) throw new Error('invalid state');
    const state_hash = await hash(state);
    const o = await rpc('oauth_consume', null, { state_hash, browser_hash: await hash(browserSecret) });
    // Accounts docs name auth_code; Creator authorization docs also show code=.
    const code = u.searchParams.get('auth_code') ?? u.searchParams.get('code');
    if (u.searchParams.has('error') || !code || code.length > 4096) throw new Error('denied');
    const cfg = await configuration(); ready(cfg);
    const tokens = tokenData(await tiktok('tt_user/oauth2/token', '', { client_id: cfg.client_id, client_secret: cfg.client_secret, grant_type: 'authorization_code', auth_code: code, redirect_uri: callback }, true));
    const ticket = random();
    await rpc('oauth_stage', o.user_id, { state_hash, ticket_hash: await hash(ticket), tokens });
    // Opaque single-use ticket only. The authenticated initiating app must finish
    // with its separate proof; a shared browser link cannot link a victim's account.
    return returnToApp(ticket);
  } catch { return returnToApp('', 'authorization_failed'); }
}
export async function handleRequest(request: Request): Promise<Response> {
  if (request.method !== 'GET') return json({ error: 'Method not allowed' }, 405);
  try { return await browser(request); } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
