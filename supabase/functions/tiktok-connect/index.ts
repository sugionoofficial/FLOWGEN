import { base, callback, cors, json, failure, rpc, requireUser, readBody, hash, random, opaque, configuration, ready, authUrl, tiktok, leased, posts, cursor, id, Failure } from '../_shared/tiktok-connected.ts';
import { configuration as aiConfiguration } from '../_shared/tiktok-draft.ts';
export async function handleRequest(request: Request): Promise<Response> {
  if (request.method === 'OPTIONS') return new Response('ok', { headers: cors });
  try {
    if (!base) throw new Failure(503, 'not_configured', 'Layanan belum dikonfigurasi.');
    if (request.method !== 'POST') return json({ error: 'Method not allowed' }, 405);
    const uid = await requireUser(request), b = await readBody(request);
    switch (b.action) {
      case 'status': return json({ ok: true, ...await rpc('status', uid) });
      case 'connect_begin': {
        if (!opaque(b.proof_hash)) throw new Failure(400, 'invalid_proof', 'Mulai dari FLOWGEN.');
        const cfg = await configuration(); ready(cfg); authUrl(cfg.authorize_url, cfg.client_id);
        const state = random();
        await rpc('oauth_create', uid, { state_hash: await hash(state), proof_hash: b.proof_hash });
        return json({ ok: true, url: `${base}/functions/v1/tiktok-oauth/start/?state=${state}` });
      }
      case 'connect_complete': {
        if (!opaque(b.ticket) || !opaque(b.proof)) throw new Failure(400, 'invalid_proof', 'Selesaikan otorisasi dari perangkat semula.');
        await rpc('oauth_complete', uid, { ticket_hash: await hash(b.ticket), proof_hash: await hash(b.proof) });
        return json({ ok: true });
      }
      case 'disconnect': {
        if (b.confirmed !== true) throw new Failure(400, 'confirmation_required', 'Konfirmasi putus koneksi.');
        await rpc('pause', uid);
        const cfg = await configuration();
        const c = await rpc('disconnect', uid);
        let revoked = false;
        try { await tiktok('tt_user/oauth2/revoke', '', { client_id: cfg.client_id, client_secret: cfg.client_secret, access_token: c.access_token }, true); revoked = true; } catch { /* local access already erased */ }
        return json({ ok: true, revoked, message: revoked ? 'Koneksi dihapus dan otorisasi dicabut.' : 'Data lokal dihapus. Revoke belum pasti; cabut akses FLOWGEN di TikTok.' });
      }
      case 'posts': return json({ ok: true, ...await leased(uid, null, s => posts(s, cursor(b.cursor))) });
      case 'campaign_save': {
        if (!Array.isArray(b.video_ids) || b.video_ids.length < 1 || b.video_ids.length > 3 || !b.video_ids.every(id) || !['auto', 'review'].includes(String(b.mode)) || !['friendly', 'casual', 'professional'].includes(String(b.tone)) || !['id', 'en', 'auto'].includes(String(b.language)) || typeof b.brand_facts !== 'string' || b.brand_facts.length > 3000 || !Number.isInteger(b.daily_limit) || Number(b.daily_limit) < 1 || Number(b.daily_limit) > 30 || b.consent !== true) throw new Failure(400, 'invalid_campaign', 'Lengkapi postingan, model, batas 1–30 dan persetujuan.');
        if (b.mode === 'auto' && (b.auto_consent !== true || b.brand_facts.trim().length < 10)) throw new Failure(400, 'automatic_consent_required', 'Isi fakta produk dan setujui pengiriman otomatis.');
        const ai = await aiConfiguration();
        if (!ai.models.some(m => m.code === b.model)) throw new Failure(400, 'model_not_allowed', 'Pilih model AI aktif dari Provider.');
        await leased(uid, null, async s => {
          const owned = await posts(s, undefined, b.video_ids as string[]);
          if (!(b.video_ids as string[]).every(v => owned.posts.some((p: any) => p.id === v))) throw new Failure(403, 'post_not_owned', 'Postingan bukan milik akun ini.');
          await rpc('campaign_save', uid, { ...b, connection_id: s.id });
        });
        return json({ ok: true });
      }
      case 'pause': case 'request_sync': await rpc(b.action, uid); return json({ ok: true });
      case 'skip': {
        if (typeof b.job_id !== 'string') throw new Failure(400, 'invalid_job', 'Komentar tidak valid.');
        await rpc('skip', uid, { job_id: b.job_id }); return json({ ok: true });
      }
      default: throw new Failure(400, 'unsupported_action', 'Aksi tidak didukung.');
    }
  } catch (e) { return failure(e); }
}
Deno.serve(handleRequest);
