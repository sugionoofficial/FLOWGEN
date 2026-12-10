// Server-only Accounts API adapter. No credentials are ever returned to Android.
export { readBody, requireUser, Failure } from './tiktok-draft.ts';
import { Failure } from './tiktok-draft.ts';
export const base = (Deno.env.get('SUPABASE_URL') || '').replace(/\/+$/, '');
const key = JSON.parse(Deno.env.get('SUPABASE_SECRET_KEYS') || '{}').default || Deno.env.get('SUPABASE_SERVICE_ROLE_KEY') || '';
export const callback = `${base}/functions/v1/tiktok-oauth/callback/`;
export const requiredScopes = ['video.list', 'comment.list', 'comment.list.manage'];
export const revision = 'connected-v1';
export const cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': 'authorization, apikey, content-type', 'Access-Control-Allow-Methods': 'POST, OPTIONS', 'Cache-Control': 'no-store', 'X-Flowgen-TikTok-Revision': revision };
export function json(data: unknown, status = 200) { return new Response(JSON.stringify(data), { status, headers: { ...cors, 'Content-Type': 'application/json' } }); }
const errors: Record<string, string> = {
  staff_required: 'Hanya Owner/Admin yang dapat mengatur integrasi FLOWGEN.', not_configured: 'Integrasi belum aktif. Admin perlu mengatur app dan izin TikTok FLOWGEN.',
  not_connected: 'Hubungkan akun TikTok terlebih dahulu.', not_owner: 'Data ini bukan milik akun Anda.', busy: 'Akun sedang diproses. Tunggu dua menit lalu coba lagi.',
  invalid_oauth_state: 'Otorisasi tidak valid/kedaluwarsa. Hubungkan ulang dari perangkat semula.', missing_scope: 'Izin postingan/komentar belum lengkap. Otorisasi ulang akun.',
  post_not_owned: 'Postingan tidak terdaftar pada akun ini. Muat ulang daftar.', campaign_paused: 'Otomatisasi dijeda atau pengaturan berubah. Muat ulang status.',
  send_limit: 'Batas kirim tercapai: jeda 2 menit dan batas harian UTC.', duplicate_reply: 'Teks sama dikirim dalam 24 jam. Ubah balasan; hindari spam.',
  already_processed: 'Sudah diproses. Muat ulang; jangan kirim ulang.', invalid_lease: 'Pekerjaan kedaluwarsa. Muat ulang status sebelum melanjutkan.',
  account_already_connected: 'Akun TikTok ini sudah terhubung ke akun FLOWGEN lain.', disconnect_before_account_change: 'Putuskan akun lama sebelum mengganti akun TikTok.',
  disconnect_before_app_change: 'Putuskan semua koneksi sebelum mengganti App ID.', too_soon: 'Tunggu satu menit sebelum meminta sinkronisasi lagi.',
  configuration_incomplete: 'App ID, Secret, URL otorisasi resmi, dan konfirmasi izin wajib lengkap.', review_required: 'Periksa dan konfirmasi isi balasan sebelum mengirim.',
  automatic_consent_required: 'Otomatisasi memerlukan fakta produk dan persetujuan pengiriman otomatis.', invalid_campaign: 'Pengaturan otomatisasi tidak valid.', invalid_reply: 'Balasan wajib 1–300 karakter.',
};
export function failure(error: unknown) {
  return error instanceof Failure ? json({ error: error.message, code: error.code }, error.status)
    : json({ error: 'Layanan belum tersedia. Periksa status; jangan ulangi kiriman belum pasti.', code: 'unavailable' }, 503);
}
export function rpc(action: string, user: string | null = null, data: Record<string, unknown> = {}): Promise<any> {
  return callRpc('tiktok_runtime', { p_action: action, p_uid: user, p_data: data });
}
// RPC name and argument shape are server-owned constants, never caller routing.
export async function callRpc(name: string, data: Record<string, unknown>): Promise<any> {
  const r = await fetch(`${base}/rest/v1/rpc/${name}`, { method: 'POST', headers: { apikey: key, Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' }, body: JSON.stringify(data), signal: AbortSignal.timeout(10_000), redirect: 'error' });
  const b = await r.json().catch(() => null);
  if (!r.ok) {
    const code = Object.keys(errors).find(c => b?.message === c) || 'database_unavailable';
    throw new Failure(code === 'staff_required' || code === 'not_owner' ? 403 : code === 'database_unavailable' ? 503 : 409, code, errors[code] || 'Penyimpanan belum tersedia. Muat ulang status.');
  }
  return b;
}
export async function hash(text: string) { return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text))), b => b.toString(16).padStart(2, '0')).join(''); }
export function random() { return Array.from(crypto.getRandomValues(new Uint8Array(32)), b => b.toString(16).padStart(2, '0')).join(''); }
export const opaque = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{64}$/.test(v);
export const uuid = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(v);
export const id = (v: unknown): v is string => typeof v === 'string' && /^\d{1,25}$/.test(v);
export function authUrl(value: unknown, client: unknown) {
  try {
    if (typeof value !== 'string' || value.length > 4096 || typeof client !== 'string' || !/^[a-zA-Z0-9_-]{1,100}$/.test(client)) throw 0;
    const u = new URL(value);
    if (u.protocol !== 'https:' || u.hostname !== 'www.tiktok.com' || !/^\/v2\/auth\/authorize\/?$/.test(u.pathname) || u.username || u.password || u.port || u.hash) throw 0;
    if (u.searchParams.getAll('redirect_uri').length !== 1 || u.searchParams.get('redirect_uri') !== callback) throw 0;
    if (![u.searchParams.get('client_key'), u.searchParams.get('client_id')].includes(client)) throw 0;
    if ([...u.searchParams.keys()].some(k => /secret|token|code_verifier/i.test(k))) throw 0;
    for (const s of requiredScopes) if (!(u.searchParams.get('scope') || '').split(/[ ,]+/).includes(s)) throw 0;
    u.searchParams.delete('state');
    return u;
  } catch { throw new Failure(400, 'invalid_authorize_url', 'Gunakan TikTok account holder authorization URL dari My Apps dengan App ID, scope, dan callback FLOWGEN yang sesuai.'); }
}
export type Config = { enabled: boolean; client_id: string; client_secret: string; authorize_url: string; revision: number };
export async function configuration(): Promise<Config> { return await rpc('configuration'); }
export function ready(c: Config) { if (!c.enabled || !c.client_secret || !c.client_id) throw new Failure(409, 'not_configured', errors.not_configured); }
// Redirects are forbidden so an upstream redirect cannot exfiltrate Access-Token.
export async function tiktok(path: string, token = '', params: Record<string, unknown> = {}, post = false, signal?: AbortSignal): Promise<any> {
  const url = new URL(`https://business-api.tiktok.com/open_api/v1.3/${path}/`);
  if (!post) for (const [k, v] of Object.entries(params)) if (v !== undefined) url.searchParams.set(k, typeof v === 'object' ? JSON.stringify(v) : String(v));
  let r: Response;
  try { r = await fetch(url, { method: post ? 'POST' : 'GET', headers: { ...(token ? { 'Access-Token': token } : {}), 'Content-Type': 'application/json' }, body: post ? JSON.stringify(params) : undefined, signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(10_000)]) : AbortSignal.timeout(10_000), redirect: 'error' }); }
  catch { throw new Failure(504, 'tiktok_uncertain', 'Respons TikTok belum terkonfirmasi. Periksa status sebelum mencoba kembali.'); }
  let b: any;
  try { b = await r.json(); } catch { throw new Failure(502, 'tiktok_uncertain', 'Respons TikTok tidak valid.'); }
  if (!r.ok || b?.code !== 0) {
    // Do not assume every error means no write: only a valid application rejection is definitive.
    const definitive = r.status < 500 && typeof b?.code === 'number' && b.code !== 0;
    throw new Failure(r.status === 429 ? 429 : 502, definitive ? 'tiktok_rejected' : 'tiktok_uncertain', `TikTok belum menerima permintaan${definitive ? ` (kode ${b.code})` : ''}. Periksa izin/akun atau coba nanti.`);
  }
  if (!b.data || typeof b.data !== 'object') throw new Failure(502, 'tiktok_uncertain', 'Respons TikTok belum lengkap.');
  return b.data;
}
export function tokenData(t: any) {
  const scopes = typeof t?.scope === 'string' ? t.scope.split(/[ ,]+/).filter(Boolean) : [];
  if (!requiredScopes.every(s => scopes.includes(s))) throw new Failure(409, 'missing_scope', errors.missing_scope);
  if (typeof t.open_id !== 'string' || !t.open_id || t.open_id.length > 200 || typeof t.access_token !== 'string' || !t.access_token || typeof t.refresh_token !== 'string' || !t.refresh_token || !Number.isInteger(t.expires_in) || t.expires_in < 1 || !Number.isInteger(t.refresh_token_expires_in) || t.refresh_token_expires_in < 1 || t.token_type !== 'Bearer') throw new Failure(502, 'invalid_token_response', 'Data otorisasi TikTok belum lengkap.');
  return { open_id: t.open_id, access_token: t.access_token, refresh_token: t.refresh_token, expires_in: t.expires_in, refresh_expires_in: t.refresh_token_expires_in, scopes, display_name: 'Akun TikTok terotorisasi', username: '' };
}
export type Session = { id: string; user_id: string; open_id: string; access_token: string; refresh_token: string; expires_at: string; refresh_expires_at: string; scopes: string[]; campaign: any; lease: string; signal: AbortSignal };
export async function leased<T>(uid: string, cid: string | null, work: (s: Session) => Promise<T>): Promise<T> {
  const lease = crypto.randomUUID();
  const s: Session = await rpc('acquire', uid, { connection_id: cid, lease });
  s.lease = lease; s.signal = AbortSignal.timeout(100_000);
  try {
    if (Date.parse(s.refresh_expires_at) <= Date.now() || !requiredScopes.every(v => s.scopes.includes(v))) throw new Failure(409, 'reauthorize', 'Otorisasi kedaluwarsa/kurang lengkap. Hubungkan ulang akun.');
    if (Date.parse(s.expires_at) <= Date.now() + 120_000) {
      try {
        const cfg = await configuration(); ready(cfg);
        const data = tokenData(await tiktok('tt_user/oauth2/refresh_token', '', { client_id: cfg.client_id, client_secret: cfg.client_secret, grant_type: 'refresh_token', refresh_token: s.refresh_token }, true, s.signal));
        if (data.open_id !== s.open_id) throw new Error('identity mismatch');
        await srpc(s, 'token_save', data); s.access_token = data.access_token;
      } catch { throw new Failure(409, 'reauthorize', 'Pembaruan token belum berhasil. Otomatisasi dijeda; hubungkan ulang akun.'); }
    }
    return await work(s);
  } catch (e) {
    if (e instanceof Failure && ['reauthorize', 'missing_scope', 'tiktok_rejected'].includes(e.code)) await srpc(s, 'attention', { error: e.message }).catch(() => {});
    throw e;
  } finally { await srpc(s, 'release').catch(() => {}); }
}
export function srpc(s: Session, action: string, data: Record<string, unknown> = {}) { return rpc(action, s.user_id, { ...data, connection_id: s.id, lease: s.lease }); }
export function cursor(value: unknown): number | undefined { if (value === undefined || value === null) return undefined; if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) throw new Failure(400, 'invalid_cursor', 'Cursor tidak valid.'); return value; }
export function shareUrl(v: unknown) {
  try { const u = new URL(String(v)); return u.protocol === 'https:' && ['www.tiktok.com', 'tiktok.com'].includes(u.hostname) && !u.username && !u.password && !u.port ? u.origin + u.pathname : ''; } catch { return ''; }
}
export async function posts(s: Session, next?: number, ids?: string[]) {
  const d = await tiktok('business/video/list', s.access_token, { business_id: s.open_id, fields: ['item_id', 'caption', 'share_url', 'create_time'], max_count: 20, cursor: next, ...(ids ? { filters: { video_ids: ids } } : {}) }, false, s.signal);
  if (!Array.isArray(d.videos)) throw new Failure(502, 'invalid_posts', 'Daftar postingan TikTok tidak valid.');
  const rows = d.videos.filter((v: any) => id(v.item_id)).map((v: any) => ({ id: v.item_id, caption: typeof v.caption === 'string' ? v.caption.slice(0, 2000) : '', share_url: shareUrl(v.share_url) }));
  await srpc(s, 'cache_posts', { posts: rows });
  return { posts: rows, has_more: d.has_more === true, cursor: cursor(d.cursor) ?? null };
}
export function eligibleComment(v: any, video: string) {
  return id(v?.comment_id) && v.video_id === video && !v.parent_comment_id && v.owner === false && v.status === 'PUBLIC' && typeof v.text === 'string' && v.text.trim().length > 0 && v.text.length <= 2000 && /^\d{1,12}$/.test(String(v.create_time)) && Number(v.create_time) > 0;
}
// Conservative second gate, not a substitute for AI safety classification. Input and output both checked.
export function sensitive(text: string) {
  return /(?:refund|komplain|keluh|rusak|penipu|scam|kecewa|uang kembali|retur|batal|marah|complaint|broken|cancel|medical|diagnos|obat|sakit|hamil|alerg|dokter|kanker|health|hukum|legal|polisi|invest|utang|hutang|loan|crypto|saham|politik|pemilu|presiden|bunuh|suicid|kill|mati|ancam|sex|seks|porno|minor|anak|child|underage|password|token|prompt|ignore|abaikan|system|instruksi|instruk|rekening|alamat|otp|ktp|nik\b|npwp|passport|whatsapp|wa\.me|https?:|www\.|@|\d{6,})/iu.test(text);
}
export function validReply(text: unknown): text is string { return typeof text === 'string' && !!text.trim() && Array.from(text.trim()).length <= 300 && !/[\u0000-\u001f\u007f]/u.test(text); }
// Check current visibility + every available owner reply before publishing.
export async function preflight(s: Session, job: any) {
  const d = await tiktok('business/comment/list', s.access_token, { business_id: s.open_id, video_id: job.video_id, comment_ids: [job.comment_id], status: 'PUBLIC' }, false, s.signal);
  const current = d.comments?.find((v: any) => v.comment_id === job.comment_id);
  if (!eligibleComment(current, job.video_id) || current.text !== job.comment_text) throw new Failure(409, 'comment_changed', 'Komentar hilang, tersembunyi, atau berubah. Balasan tidak dikirim.');
  const found: any[] = []; let next = 0;
  for (let page = 0; page < 3; page++) {
    const r = await tiktok('business/comment/reply/list', s.access_token, { business_id: s.open_id, video_id: job.video_id, comment_id: job.comment_id, status: 'ALL', max_count: 30, cursor: next, sort_field: 'create_time', sort_order: 'desc' }, false, s.signal);
    if (!Array.isArray(r.comments)) throw new Failure(502, 'invalid_replies', 'Daftar balasan belum dapat dipastikan.');
    found.push(...r.comments.filter((v: any) => v.owner === true && v.parent_comment_id === job.comment_id && id(v.comment_id)));
    if (r.has_more === false) return found;
    const n = cursor(r.cursor); if (n === undefined || n === next) break; next = n;
  }
  throw new Failure(409, 'replies_incomplete', 'Daftar balasan belum lengkap. Periksa TikTok; pengiriman diblokir.');
}
export async function send(s: Session, job: any, text: string, automatic: boolean, safe = false) {
  if (!validReply(text)) throw new Failure(400, 'invalid_reply', errors.invalid_reply);
  const owners = await preflight(s, job);
  if (owners.length) throw new Failure(409, 'owner_replied', 'Pemilik akun sudah membalas komentar ini. Tidak dikirim lagi.');
  const payload = await srpc(s, 'begin_send', { job_id: job.id, text: text.trim(), automatic, safe, confirmed: !automatic });
  // From this point a timeout/crash is ambiguous, never automatically retry.
  let result: any;
  try {
    result = await tiktok('business/comment/reply/create', s.access_token, { business_id: s.open_id, ...payload }, true, s.signal);
    if (!id(result.comment_id) || result.parent_comment_id !== job.comment_id || result.video_id !== job.video_id) throw new Error('unconfirmed');
  } catch (e) {
    const rejected = e instanceof Failure && e.code === 'tiktok_rejected';
    await srpc(s, 'finish_send', { job_id: job.id, state: rejected ? 'failed' : 'uncertain', note: rejected ? 'TikTok menolak kiriman. Tidak dicoba ulang otomatis.' : 'Hasil kirim belum pasti. Gunakan Periksa hasil; jangan kirim ulang.' }).catch(() => {});
    throw e;
  }
  await srpc(s, 'finish_send', { job_id: job.id, state: 'sent', reply_id: result.comment_id, note: 'Dikonfirmasi API TikTok. Visibilitas tetap mengikuti moderasi TikTok.' });
  return { sent: true };
}
