import { test } from 'node:test';
import assert from 'node:assert/strict';
let handler: (r: Request) => Promise<Response>;
(globalThis as any).Deno = { env: { get: (k: string) => k === 'SUPABASE_URL' ? 'https://database.test' : undefined }, serve: (h: typeof handler) => { handler = h; } };
const { normalizeSegments, interpolateWords, normalizeWords } = await import('./index.ts');
const request = (body: unknown, auth = true) => new Request('https://function.test', { method: 'POST', headers: { 'content-type': 'application/json', ...(auth ? { authorization: 'Bearer test-session' } : {}) }, body: JSON.stringify(body) });
test('normalizes real ASR seconds, clamps overlaps/tail and filters silence/invalid cues', () => {
 assert.deepEqual(normalizeSegments([
  { start: -1, end: 1.25, text: ' Halo  dunia ' },
  { start: 1, end: 2, text: 'lanjut' },
  { start: 2, end: 3, text: 'halusinasi', no_speech_prob: .95 },
  { start: 'bad', end: 4, text: 'invalid' },
  { start: 3, end: 99, text: 'akhir' },
  { start: 5, end: 6, text: 'di luar' },
 ], 4000), [
  { start_ms: 0, end_ms: 1250, text: 'Halo dunia' },
  { start_ms: 1250, end_ms: 2000, text: 'lanjut' },
  { start_ms: 3000, end_ms: 4000, text: 'akhir' },
 ]);
 assert.deepEqual(normalizeSegments(undefined, 1000), []);
});
test('missing/expired sessions never reach provider secrets', async () => {
 globalThis.fetch = (async () => new Response('{}', { status: 401 })) as typeof fetch;
 assert.equal((await handler(request({}, false))).status, 401);
 assert.equal((await handler(request({}))).status, 401);
});
test('rejects oversized and invalid chunks before provider calls', async () => {
 globalThis.fetch = (async (input: any) => { const path = new URL(String(input)).pathname; assert.ok(path === '/auth/v1/user' || path === '/rest/v1/profiles'); return path === '/auth/v1/user' ? Response.json({ id: 'free-user' }) : Response.json([{ status: 'active' }]); }) as typeof fetch;
 for (const body of [{ audio: 'YQ==', duration_ms: 30001 }, { audio: 'https://evil.test', duration_ms: 1000 }, { audio: 'a'.repeat(2000001), duration_ms: 1000 }]) {
  assert.equal((await handler(request(body))).status, 400);
 }
});
function mockProvider(result: unknown, active = true, status = 200) {
 const paths: string[] = [];
 globalThis.fetch = (async (input: any, init: any) => {
  const u = new URL(String(input)); paths.push(u.pathname);
  if (u.pathname === '/auth/v1/user') return Response.json({ id: 'free-user' });
  if (u.pathname === '/rest/v1/profiles') return Response.json([{ status: 'active' }]);
  if (u.pathname === '/rest/v1/providers') return Response.json([{ id: 'provider', is_active: active, config: { account_id: 'test-account' } }]);
  if (u.pathname === '/rest/v1/provider_secrets') return Response.json([{ api_token: 'test-only' }]);
  assert.equal(u.hostname, 'api.cloudflare.com');
  assert.match(u.pathname, /@cf\/openai\/whisper-large-v3-turbo$/);
  const body = JSON.parse(init.body); assert.equal(body.audio, 'YQ=='); assert.equal(body.task, 'transcribe'); assert.equal(body.vad_filter, true);
  return Response.json({ success: status === 200, result }, { status });
 }) as typeof fetch;
 return paths;
}
test('signed-in free user transcribes supplied audio, no subscription or storage query', async () => {
 const paths = mockProvider({ segments: [{ start: .1, end: 1.2, text: 'Ucapan asli' }], text: 'Ucapan asli' });
 const response = await handler(request({ audio: 'YQ==', duration_ms: 2000 }));
 assert.equal(response.status, 200);
 assert.deepEqual((await response.json()).subtitles, [{ start_ms: 100, end_ms: 1200, text: 'Ucapan asli' }]);
 assert.equal(paths.length, 5); // auth + status akun + providers + secrets + ASR
});
test('provider OFF stops before secrets/ASR', async () => {
 const paths = mockProvider({}, false);
 assert.equal((await handler(request({ audio: 'YQ==', duration_ms: 1000 }))).status, 503);
 assert.equal(paths.length, 3); // auth + status akun + providers
});
test('silence yields empty cues; text without timestamps is never invented into subtitles', async () => {
 mockProvider({ text: '', segments: [] });
 assert.deepEqual((await (await handler(request({ audio: 'YQ==', duration_ms: 1000 }))).json()).subtitles, []);
 mockProvider({ text: 'No timed segments' });
 assert.equal((await handler(request({ audio: 'YQ==', duration_ms: 1000 }))).status, 502);
 mockProvider({}, true, 429);
 const failed = await handler(request({ audio: 'YQ==', duration_ms: 1000 }));
 assert.equal(failed.status, 502);
 assert.doesNotMatch(JSON.stringify(await failed.json()), /test-only/);
});
test('interpolateWords spreads segment words proportionally without leaving the segment', () => {
 const words = interpolateWords([{ start_ms: 1000, end_ms: 2000, text: 'Halo dunia' }], 5000);
 assert.equal(words.length, 2);
 assert.equal(words[0].start_ms, 1000);
 assert.equal(words[1].end_ms, 2000);
 assert.ok(words[0].end_ms <= words[1].start_ms + 1);
 assert.ok(words.every((w: { start_ms: number; end_ms: number }) => w.start_ms >= 1000 && w.end_ms <= 2000 && w.end_ms > w.start_ms));
 assert.deepEqual(interpolateWords([], 5000), []);
});
test('normalizeWords accepts whisper seconds and explicit *_ms fields, drops invalid', () => {
 const fromSeconds = normalizeWords([{ start: 0.5, end: 1.25, word: 'halo' }, { start: 'bad', end: 2, word: 'x' }, { start: 3, end: 2, word: 'mundur' }], 5000);
 assert.deepEqual(fromSeconds, [{ start_ms: 500, end_ms: 1250, word: 'halo' }]);
 const fromMs = normalizeWords([{ start_ms: 800, end_ms: 1500, word: 'dunia' }], 5000);
 assert.deepEqual(fromMs, [{ start_ms: 800, end_ms: 1500, word: 'dunia' }]);
});
