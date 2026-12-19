import { test } from 'node:test';
import assert from 'node:assert/strict';
let handler: (r: Request) => Promise<Response>;
(globalThis as any).Deno = { env: { get: (k: string) => (k === 'SUPABASE_URL' ? 'https://database.test' : undefined), }, serve: (h: typeof handler) => { handler = h; } };
const {
  requireUser, clampMs, normalizeWords, groupWordsIntoSentences, detectHook,
  calculateJumpCuts, discoverClips, generateSmartViralTitle,
} = await import('./index.ts');

const request = (body: unknown, auth = true) => new Request('https://function.test', {
  method: 'POST',
  headers: { 'content-type': 'application/json', ...(auth ? { authorization: 'Bearer test-session' } : {}) },
  body: JSON.stringify(body),
});

function mockAuth(ok = true) {
  globalThis.fetch = (async () => ok ? Response.json({ id: 'free-user' }) : new Response('{}', { status: 401 })) as typeof fetch;
}

function wordsFrom(pairs: Array<[number, number, string]>) {
  return pairs.map(([s, e, w]) => ({ start_ms: s, end_ms: e, word: w }));
}

test('clip-discover allows a signed-in free user and rejects anonymous sessions', async () => {
  mockAuth(true);
  const r = await requireUser(new Request('https://function.test', { headers: { Authorization: 'Bearer t' } }));
  assert.deepEqual(r, { id: 'free-user' });
  mockAuth(false);
  assert.equal(((await requireUser(new Request('https://function.test'))) as Response).status, 401);
});

test('normalizeWords clamps, cleans, sorts and drops invalid entries', () => {
  const out = normalizeWords([
    { start_ms: 500, end_ms: 900, word: '  halo ' },
    { start_ms: -50, end_ms: 300, word: 'awal' },
    { start_ms: 2000, end_ms: 1000, word: 'mundur' },
    { start_ms: 1000, end_ms: 1500, word: '' },
    { start_ms: 999999, end_ms: 1000000, word: 'ekor' },
    { start_ms: 200, end_ms: 400, word: 'dulu' },
  ], 5000);
  assert.deepEqual(out, [
    { start_ms: 0, end_ms: 300, word: 'awal' },
    { start_ms: 200, end_ms: 400, word: 'dulu' },
    { start_ms: 500, end_ms: 900, word: 'halo' },
    { start_ms: 5000, end_ms: 5000, word: 'ekor' },
  ].filter((w) => w.end_ms > w.start_ms).filter((w) => w.word !== 'ekor'));
  assert.deepEqual(normalizeWords(undefined, 5000), []);
});

test('groupWordsIntoSentences splits on punctuation, pauses and protects dangling words (ID + EN)', () => {
  const sentences = groupWordsIntoSentences(wordsFrom([
    [0, 200, 'Ini'], [210, 400, 'kalimat'], [410, 700, 'pertama.'],
    [1800, 2000, 'Lalu'], [2050, 2300, 'kedua'], [2350, 2600, 'yang'], // "yang" dangling — tidak boleh jadi akhir
    [3600, 3900, 'lanjut'], [3950, 4200, 'selesai.'],
  ]));
  assert.equal(sentences.length, 2);
  assert.equal(sentences[0].text, 'Ini kalimat pertama.');
  assert.ok(sentences[1].text.includes('kedua'));
  assert.ok(sentences[1].text.includes('selesai.'));
  assert.ok(!/\byang$/.test(sentences[1].text.trim()));

  const en = groupWordsIntoSentences(wordsFrom([[0, 200, 'Hello'], [250, 500, 'there.'], [900, 1100, 'Next'], [1150, 1400, 'bit']]));
  assert.equal(en.length, 2);
  assert.equal(en[0].endsInTerminalPunctuation, true);
  assert.equal(en[1].endsInTerminalPunctuation, false);
});

test('detectHook finds both Indonesian and English hook patterns', () => {
  assert.equal(detectHook('rahasia besar kenapa kamu selalu gagal').boost >= 32, true);
  assert.equal(detectHook('cara terbaik untuk belajar cepat').type, 'Actionable Advice');
  assert.equal(detectHook('the secret to productivity is this').type, 'Actionable Advice');
  assert.equal(detectHook('hampir dibunuh waktu itu').type, 'Shocking Confession');
  assert.equal(detectHook('obrolan biasa saja tanpa pola').boost, 0);
});

test('calculateJumpCuts removes long dead air and keeps the complement', () => {
  const words = wordsFrom([
    [0, 500, 'satu'], [600, 1100, 'dua'],
    [4000, 4500, 'tiga'], // jeda 2.9s -> dipotong
    [4600, 5100, 'empat'],
  ]);
  const plan = calculateJumpCuts(words, 0, 6000, 'balanced');
  assert.equal(plan.removed.length, 1);
  assert.equal(plan.removed[0].start_ms > 1100 && plan.removed[0].end_ms <= 4000, true);
  assert.deepEqual(plan.kept.map((k) => [k.start_ms, k.end_ms]), [[0, plan.removed[0].start_ms], [plan.removed[0].end_ms, 6000]]);
  // Jeda kecil tidak dipotong.
  const tight = calculateJumpCuts(wordsFrom([[0, 500, 'a'], [1000, 1500, 'b']]), 0, 2000, 'balanced');
  assert.deepEqual(tight.removed, []);
  assert.deepEqual(tight.kept, [{ start_ms: 0, end_ms: 2000 }]);
});

test('discoverClips returns one whole clip for short videos with a hook', () => {
  const words = wordsFrom([
    [0, 400, 'Kenapa'], [420, 800, 'kamu'], [820, 1200, 'selalu'], [1220, 1700, 'gagal?'],
    [1800, 2200, 'Karena'], [2250, 2700, 'ini'], [2750, 3300, 'alasannya.'],
    [3400, 3800, 'Simak'], [3850, 4300, 'sampai'], [4350, 4900, 'selesai.'],
  ]);
  const out = discoverClips(words, 5000, { language: 'id', maxClips: 5 });
  assert.equal(out.clips.length, 1);
  assert.deepEqual([out.clips[0].start_ms, out.clips[0].end_ms], [0, 5000]);
  assert.equal(out.clips[0].score, 95);
  assert.ok(out.hooks.length >= 1);
  assert.ok(out.hooks[0].end_ms - out.hooks[0].start_ms >= 10000 || out.hooks[0].end_ms === 5000);
  assert.ok(out.subtitles.length >= 1);
  assert.ok(out.jump_cut.kept.length >= 1);
});

test('discoverClips ranks longer videos by engagement and enforces 5-60s clip bounds', () => {
  // 80 detik ucapan: bagian dengan hook kuat di tengah.
  const pairs: Array<[number, number, string]> = [];
  let t = 0;
  const push = (text: string) => {
    for (const w of text.split(' ')) {
      pairs.push([t, t + 220, w]); t += 260;
    }
    t += 500;
  };
  for (let i = 0; i < 12; i++) push('obrolan santai tentang kehidupan sehari hari memang kadang membosankan sekali teman teman');
  push('stop lakukan kesalahan terbesar ini sekarang juga karena kamu bisa rugi besar');
  push('ini caranya supaya kamu menang dan sukses besar tahun ini');
  for (let i = 0; i < 12; i++) push('lalu kita lanjutkan saja obrolan biasa tanpa ada yang aneh sama sekali di sini');
  const out = discoverClips(wordsFrom(pairs), t + 1000, { language: 'id', maxClips: 3 });
  assert.ok(out.clips.length >= 1 && out.clips.length <= 3);
  assert.ok(out.clips.every((c) => c.end_ms - c.start_ms >= 5000 && c.end_ms - c.start_ms <= 60000));
  const top = out.clips[0];
  assert.ok(top.score >= 70 && top.score <= 98, `score ${top.score}`);
  assert.ok(top.title.length > 0 && top.why.length > 0 && top.hashtags.length >= 1);
  // Klip teratas harus mencakup bagian hook "stop lakukan".
  const hookWord = wordsFrom(pairs).find((w) => w.word.toLowerCase() === 'stop');
  assert.ok(hookWord && top.start_ms <= hookWord.start_ms && top.end_ms >= hookWord.end_ms, 'klip top mencakup hook');
  // Tidak ada duplikat nyaris identik.
  for (let i = 1; i < out.clips.length; i++) {
    const inter = Math.max(0, Math.min(out.clips[i - 1].end_ms, out.clips[i].end_ms) - Math.max(out.clips[i - 1].start_ms, out.clips[i].start_ms));
    const shorter = Math.min(out.clips[i - 1].end_ms - out.clips[i - 1].start_ms, out.clips[i].end_ms - out.clips[i].start_ms);
    assert.ok(inter / shorter < 0.9);
  }
});

test('empty transcript yields no_speech style empty result without invented text', () => {
  const out = discoverClips([], 60000, { language: 'id' });
  assert.deepEqual(out.clips, []);
  assert.deepEqual(out.hooks, []);
  assert.deepEqual(out.subtitles, []);
  assert.equal(out.summary, '');
});

test('generateSmartViralTitle produces language-appropriate titles with emoji', () => {
  const words = wordsFrom([[0, 300, 'cara'], [320, 600, 'terbaik'], [620, 1000, 'belajar'], [1020, 1400, 'fokus']]);
  assert.match(generateSmartViralTitle(words, 'Actionable Advice', 'cara terbaik belajar fokus', true), /⚡$/);
  assert.match(generateSmartViralTitle([], 'Conversation', 'kenapa kamu selalu telat kerja?', true), /❓$/);
  assert.match(generateSmartViralTitle([], 'Conversation', '', false), /Viral Climax Moment/);
});

test('handler validates payloads and answers with the documented shape', async () => {
  mockAuth(true);
  let res = await handler(request({ duration_ms: -5, words: [] }));
  assert.equal(res.status, 400);
  res = await handler(request({ duration_ms: 60000, words: [{ start_ms: 0, end_ms: 400, word: 'Halo' }, { start_ms: 1000, end_ms: 1600, word: 'dunia.' }] }));
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
  assert.equal(body.engine, 'flowgen-clip-transcript-v1');
  assert.equal(body.no_speech, false);
  assert.equal(body.words.length, 2);
  assert.ok(Array.isArray(body.subtitles) && Array.isArray(body.hooks) && Array.isArray(body.clips));
  assert.ok(body.jump_cut && Array.isArray(body.jump_cut.kept));
  res = await handler(request({ duration_ms: 30000, words: [] }));
  const empty = await res.json();
  assert.equal(empty.no_speech, true);
  assert.deepEqual(empty.clips, []);
});

test('handler rejects anonymous requests before any engine work', async () => {
  mockAuth(false);
  const res = await handler(request({ duration_ms: 1000, words: [] }, false));
  assert.equal(res.status, 401);
});

test('clampMs rounds and clamps every timestamp', () => {
  assert.equal(clampMs(-10, 5000), 0);
  assert.equal(clampMs(9999, 5000), 5000);
  assert.equal(clampMs('4321.6', 5000), 4322);
  assert.equal(clampMs(NaN, 5000), 0);
});
