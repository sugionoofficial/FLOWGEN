import type { Session } from './tiktok-connected.ts';
import { srpc, tiktok, posts, eligibleComment, sensitive, send, preflight, validReply, id, cursor, Failure } from './tiktok-connected.ts';
const base = (Deno.env.get('SUPABASE_URL') || '').replace(/\/+$/, '');
const key = JSON.parse(Deno.env.get('SUPABASE_SECRET_KEYS') || '{}').default || Deno.env.get('SUPABASE_SERVICE_ROLE_KEY') || '';
export async function draft(s: Session, job: any) {
  if (!['queued', 'review', 'failed'].includes(job.state)) throw new Failure(409, 'already_processed', 'Komentar sudah diproses.');
  const r = await fetch(`${base}/functions/v1/tiktok-reply-ai`, { method: 'POST', headers: { 'Content-Type': 'application/json', 'x-flowgen-internal': key }, body: JSON.stringify({ user_id: s.user_id, connection_id: s.id, lease: s.lease, job_id: job.id }), signal: AbortSignal.any([s.signal, AbortSignal.timeout(70_000)]), redirect: 'error' });
  const b = await r.json();
  if (!r.ok || !validReply(b.text)) throw new Failure(r.status >= 400 ? r.status : 502, 'ai_failed', 'AI belum menghasilkan balasan. Periksa model/kuota; komentar menunggu tinjauan, tanpa kiriman.');
  return { text: b.text as string, safe: b.safe === true };
}
export async function collect(s: Session) {
  const cfg = s.campaign;
  if (!cfg?.enabled) return;
  const owned = await posts(s, undefined, cfg.video_ids);
  const comments: any[] = []; let partial = false;
  for (const video of cfg.video_ids) {
    const post = owned.posts.find((p: any) => p.id === video);
    if (!post) throw new Failure(409, 'post_unavailable', 'Postingan pilihan tidak tersedia lagi. Pilih ulang postingan sebelum melanjutkan.');
    let next = 0;
    for (let page = 0; page < 2; page++) {
      const d = await tiktok('business/comment/list', s.access_token, { business_id: s.open_id, video_id: video, status: 'PUBLIC', include_replies: false, sort_field: 'create_time', sort_order: 'desc', max_count: 30, cursor: next }, false, s.signal);
      if (!Array.isArray(d.comments)) throw new Failure(502, 'invalid_comments', 'Daftar komentar belum lengkap.');
      for (const v of d.comments) if (eligibleComment(v, video)) comments.push({ id: v.comment_id, video_id: video, text: v.text, time: Number(v.create_time), caption: post.caption });
      if (d.has_more === false) break;
      const n = cursor(d.cursor);
      if (n === undefined || n === next || page === 1) { partial = true; break; }
      next = n;
    }
  }
  await srpc(s, 'ingest', { comments, warning: partial ? 'Pemindaian terbatas 60 komentar terbaru per postingan/siklus; komentar lain mungkin belum terambil.' : '' });
}
export async function work(s: Session) {
  if (!s.campaign?.enabled) return { paused: true };
  try {
    await collect(s);
    const job = await srpc(s, 'next_job');
    if (!job) return { processed: 0 };
    if (sensitive(job.comment_text + '\n' + job.caption)) {
      await srpc(s, 'draft_save', { job_id: job.id, text: '', note: 'Komentar sensitif/berisiko memerlukan tinjauan manusia. Tidak dikirim otomatis ke AI atau TikTok.' });
      return { review: true };
    }
    let d;
    try { d = await draft(s, job); }
    catch (e) {
      await srpc(s, 'draft_save', { job_id: job.id, text: '', note: 'Pembuatan AI gagal/kuota terbatas. Tidak dicoba ulang otomatis; tinjau manual.' });
      await srpc(s, 'defer', { error: 'AI belum siap; pemindaian ditunda 30 menit. Periksa model dan kuota.' });
      throw e;
    }
    if (s.campaign.mode === 'auto' && d.safe && !sensitive(d.text) && !sensitive(s.campaign.brand_facts)) {
      try { await send(s, job, d.text, true, true); }
      catch (e) {
        if (e instanceof Failure && ['owner_replied', 'comment_changed'].includes(e.code)) await srpc(s, 'skip', { job_id: job.id, note: e.message });
        else if (e instanceof Failure && !['tiktok_uncertain', 'tiktok_rejected', 'invalid_lease'].includes(e.code)) await srpc(s, 'draft_save', { job_id: job.id, text: d.text, note: e.message });
        throw e;
      }
    }
    return { processed: 1 };
  } catch (e) {
    if (e instanceof Failure && e.code === 'post_unavailable') await srpc(s, 'attention', { error: e.message });
    else if (e instanceof Failure && ['tiktok_rejected', 'tiktok_uncertain', 'invalid_comments', 'invalid_posts'].includes(e.code)) await srpc(s, 'defer', { error: 'TikTok belum tersedia; sinkronisasi ditunda. Periksa izin dan status akun.' }).catch(() => {});
    throw e;
  }
}
export async function reconcile(s: Session, job: any) {
  if (job.state !== 'uncertain') throw new Failure(409, 'already_processed', 'Hanya hasil belum pasti yang perlu diperiksa.');
  const rows = await preflight(s, job);
  const hit = rows.find((v: any) => v.text === job.reply_text && Number(v.create_time) >= Date.parse(job.send_started_at) / 1000 - 10 && id(v.comment_id));
  if (!hit) return { confirmed: false, message: 'Belum ditemukan balasan yang cocok. Tidak dikirim ulang; periksa langsung di TikTok.' };
  await srpc(s, 'reconcile', { job_id: job.id, reply_id: hit.comment_id });
  return { confirmed: true };
}
