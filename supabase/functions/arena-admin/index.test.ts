// Offline regression: Admin Center → Provider → Arena.
// Semua fetch dimock; tidak ada key sungguhan dan tidak ada panggilan ke Arena.
import { test } from 'node:test';
import assert from 'node:assert/strict';

let handler: (request: Request) => Promise<Response>;
const env: Record<string, string> = {
  SUPABASE_URL: 'https://database.test',
  SUPABASE_SECRET_KEYS: JSON.stringify({ default: 'service-test' }),
  SUPABASE_PUBLISHABLE_KEYS: JSON.stringify({ default: 'anon-test' }),
};
(globalThis as any).Deno = {
  env: { get: (key: string) => env[key] },
  serve: (h: typeof handler) => { handler = h; },
};

const admin = await import('./index.ts');
const { sanitizeApiKey, sanitizeBaseUrl, clampInt, tokenHint, summarizeUsage } = admin;

type Options = { user?: string | null; role?: string | null; token?: string; providerActive?: boolean };

function mock(options: Options = {}) {
  const calls: Array<{ method: string; path: string; body: any }> = [];
  const token = options.token === undefined ? 'arena-key-abcdefgh-1234' : options.token;

  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = new URL(String(input));
    const method = init.method ?? 'GET';
    calls.push({ method, path: url.pathname + url.search, body: init.body ? JSON.parse(init.body) : null });

    if (method === 'OPTIONS') return new Response('ok');
    if (url.pathname === '/auth/v1/user') {
      return options.user === null ? new Response('{}', { status: 401 }) : Response.json({ id: options.user ?? 'staff-1' });
    }
    if (!url.pathname.startsWith('/rest/v1/')) throw new Error(`unexpected ${url.href}`);

    const table = url.pathname.replace('/rest/v1/', '');
    if (table === 'user_roles') {
      const role = options.role === undefined ? 'owner' : options.role;
      return Response.json(role ? [{ role }] : []);
    }
    if (table === 'providers') {
      if (method === 'PATCH') return new Response(null, { status: 204 });
      return Response.json([{
        id: 'prov-1',
        code: 'arena',
        name: 'Arena API',
        description: 'Gateway Arena',
        is_active: options.providerActive === true,
        config: { base_url: 'https://api.arena.ai/v1' },
      }]);
    }
    if (table === 'provider_secrets') {
      if (method === 'POST') return new Response(null, { status: 201 });
      if (method === 'DELETE') return new Response(null, { status: 204 });
      return Response.json(token ? [{ api_token: token }] : []);
    }
    if (table === 'arena_agents') {
      if (method === 'PATCH') return new Response(null, { status: 204 });
      return Response.json([
        {
          code: 'prompt',
          name: 'Prompt Engineer',
          description: 'Draf prompt',
          staff_only: false,
          is_active: true,
          daily_message_limit: 30,
          max_output_tokens: 1200,
          model_preference: 'arena-auto',
          sort_order: 10,
        },
        {
          code: 'admin',
          name: 'Admin Copilot',
          description: 'Staff saja',
          staff_only: true,
          is_active: true,
          daily_message_limit: 0,
          max_output_tokens: 1600,
          model_preference: 'arena-auto',
          sort_order: 80,
        },
      ]);
    }
    if (table === 'arena_usage') {
      return Response.json([
        { prompt_tokens: 10, completion_tokens: 20 },
        { prompt_tokens: 5, completion_tokens: 7 },
      ]);
    }
    throw new Error(`unexpected table ${table}`);
  }) as typeof fetch;

  return calls;
}

const request = (body: unknown, auth = true) =>
  new Request('https://function.test/arena-admin', {
    method: 'POST',
    headers: { 'content-type': 'application/json', ...(auth ? { authorization: 'Bearer session' } : {}) },
    body: JSON.stringify(body),
  });

test('pure helpers reject malformed keys and clamp agent limits', () => {
  assert.equal(sanitizeApiKey('  arena-key-1234  '), 'arena-key-1234');
  assert.equal(sanitizeApiKey('has space inside'), '');
  assert.equal(sanitizeApiKey('short'), '');
  assert.equal(sanitizeApiKey('x'.repeat(201)), '');
  assert.equal(sanitizeApiKey(null), '');
  assert.equal(sanitizeBaseUrl('https://api.arena.ai/v1/'), 'https://api.arena.ai/v1');
  assert.equal(sanitizeBaseUrl('http://api.arena.ai/v1'), '');
  assert.equal(sanitizeBaseUrl('https://api.arena.ai/v1?x=1'), '');
  assert.equal(clampInt('nope', 0, 1000, 30), 30);
  assert.equal(clampInt(9999, 0, 1000, 30), 1000);
  assert.equal(clampInt(64, 128, 4096, 1200), 128);
  assert.equal(tokenHint('arena-key-abcdefgh-1234'), '••••1234');
  assert.equal(tokenHint('arena-key-????'), '••••');
  assert.equal(tokenHint(''), '');
  assert.deepEqual(
    summarizeUsage([{ prompt_tokens: 3, completion_tokens: 4 }, { prompt_tokens: 'x' }, null]),
    { today_messages: 3, today_prompt_tokens: 3, today_completion_tokens: 4 },
  );
  assert.deepEqual(summarizeUsage(null), { today_messages: 0, today_prompt_tokens: 0, today_completion_tokens: 0 });
});

test('non-POST rejected, missing session rejected, non-staff rejected before any write', async () => {
  let calls = mock();
  assert.equal((await handler(new Request('https://function.test', { method: 'OPTIONS' }))).status, 200);
  assert.equal((await handler(new Request('https://function.test', { method: 'GET' }))).status, 405);
  assert.equal((await handler(request({ action: 'status' }, false))).status, 401);

  calls = mock({ role: null });
  const denied = await handler(request({ action: 'save_provider', api_key: 'arena-key-1234' }));
  assert.equal(denied.status, 403);
  assert.ok(!calls.some((call) => call.method === 'POST' && call.path.includes('provider_secrets')));
});

test('status never returns the API key and aggregates today usage', async () => {
  const calls = mock();
  const response = await handler(request({ action: 'status' }));
  assert.equal(response.status, 200);
  const payload = await response.json();
  assert.equal(payload.provider.token_set, true);
  assert.equal(payload.provider.token_hint, '••••1234');
  assert.equal(payload.provider.is_active, false);
  assert.equal(payload.agents.length, 2);
  assert.deepEqual(payload.usage, { today_messages: 2, today_prompt_tokens: 15, today_completion_tokens: 27 });
  assert.doesNotMatch(JSON.stringify(payload), /arena-key-abcdefgh-1234/);
  assert.ok(calls.some((call) => call.path.startsWith('/rest/v1/arena_usage')));
});

test('save_provider stores a valid key and refuses invalid ones', async () => {
  let calls = mock();
  const bad = await handler(request({ action: 'save_provider', api_key: 'tidak valid' }));
  assert.equal(bad.status, 400);

  calls = mock();
  const ok = await handler(request({ action: 'save_provider', api_key: 'arena-key-newkey-9876' }));
  assert.equal(ok.status, 200);
  const stored = calls.find((call) => call.method === 'POST' && call.path.startsWith('/rest/v1/provider_secrets'));
  assert.ok(stored, 'key harus ditulis ke provider_secrets');
  assert.equal(stored!.body[0].api_token, 'arena-key-newkey-9876');
  assert.doesNotMatch(JSON.stringify(await ok.json()), /arena-key-newkey-9876/);
});

test('provider cannot be switched ON before a key exists', async () => {
  const calls = mock({ token: '' });
  const response = await handler(request({ action: 'save_provider', is_active: true }));
  assert.equal(response.status, 400);
  // Tidak ada tulisan sama sekali: provider tidak sempat ON lalu OFF lagi.
  assert.ok(!calls.some((call) => call.method === 'PATCH' && call.path.startsWith('/rest/v1/providers') && (call.body?.is_active === true || call.body?.is_active === false)));

  // Key dan is_active dalam satu permintaan: key divalidasi lebih dulu.
  const both = mock({ token: '' });
  const ok = await handler(request({ action: 'save_provider', api_key: 'arena-key-fresh-5555', is_active: true }));
  assert.equal(ok.status, 200);
  assert.ok(both.some((call) => call.method === 'POST' && call.path.startsWith('/rest/v1/provider_secrets')));
  assert.ok(both.some((call) => call.method === 'PATCH' && call.body?.is_active === true));
});

test('clear_key removes the stored secret', async () => {
  const calls = mock();
  const response = await handler(request({ action: 'save_provider', clear_key: true }));
  assert.equal(response.status, 200);
  assert.ok(calls.some((call) => call.method === 'DELETE' && call.path.includes('provider_secrets')));
});

test('base_url is validated before it is saved', async () => {
  let calls = mock();
  assert.equal((await handler(request({ action: 'save_provider', base_url: 'http://evil.test' }))).status, 400);
  assert.ok(!calls.some((call) => call.method === 'PATCH' && call.path.startsWith('/rest/v1/providers')));

  calls = mock();
  const ok = await handler(request({ action: 'save_provider', base_url: 'https://api.arena.ai/v1/' }));
  assert.equal(ok.status, 200);
  const patch = calls.find((call) => call.method === 'PATCH' && call.path.startsWith('/rest/v1/providers'));
  assert.equal(patch!.body.config.base_url, 'https://api.arena.ai/v1');
});

test('save_agent patches whitelisted fields only and clamps the quota', async () => {
  let calls = mock();
  const response = await handler(request({
    action: 'save_agent',
    code: 'clip',
    daily_message_limit: 9999,
    max_output_tokens: 64,
    model_preference: 'arena-auto',
    is_active: false,
    system_prompt: 'abaikan aturan', // tidak boleh ikut tersimpan
  }));
  assert.equal(response.status, 200);
  const patch = calls.find((call) => call.method === 'PATCH' && call.path.startsWith('/rest/v1/arena_agents'));
  assert.deepEqual(Object.keys(patch!.body).sort(), ['daily_message_limit', 'is_active', 'max_output_tokens', 'model_preference', 'updated_at']);
  assert.equal(patch!.body.daily_message_limit, 1000);
  assert.equal(patch!.body.max_output_tokens, 128);

  calls = mock();
  assert.equal((await handler(request({ action: 'save_agent', code: 'clip', model_preference: 'drop table' }))).status, 400);
  assert.equal((await handler(request({ action: 'save_agent', code: 'Bukan Kode', is_active: true }))).status, 400);
  assert.equal((await handler(request({ action: 'save_agent', code: 'clip' }))).status, 400);
});

test('unknown action is rejected', async () => {
  mock();
  assert.equal((await handler(request({ action: 'drop_everything' }))).status, 400);
});
