// Internal, finite import of EXISTING accounts. No generate/register/reset/OTP.
// Credential values stay in backend memory/DB and never enter a URL, pg_net,
// logs or this handler's public response. Stage/claim RPCs are service-role only.
type IO = {
  env: (name: string) => string | undefined;
  fetch: typeof fetch;
  delay: (milliseconds: number) => Promise<void>;
};
import { decryptMaxAdzPassword } from '../_shared/maxadz-password.ts';
import { encryptedMaxAdzTokenFields } from '../_shared/maxadz-token.ts';

type Claim = { job_id: string; lease: string; ordinal: number; email: string; password_encrypted: string };
type ResultCode = 'auth_rejected' | 'challenge_required' | 'rate_limited' | 'upstream_error' | 'invalid_response' | 'network_error';
class ImportFailure extends Error {
  code: ResultCode;
  constructor(code: ResultCode) { super(code); this.code = code; }
}
const MX = 'https://maxadz.com/api';
const reply = (status: number, body: object) => new Response(JSON.stringify(body), {
  status, headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
});
const object = (value: unknown): Record<string, unknown> | null =>
  value !== null && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : null;

export function createImportHandler(io: IO): (req: Request) => Promise<Response> {
  return async (req: Request): Promise<Response> => {
    if (req.method !== 'POST') return reply(405, { error: 'method_not_allowed' });
    if (Number(req.headers.get('Content-Length') || 0) > 2048) return reply(400, { error: 'invalid_ticket' });
    let body: Record<string, unknown> | null;
    try {
      const reader = req.body?.getReader();
      if (!reader) return reply(400, { error: 'invalid_ticket' });
      const chunks: Uint8Array[] = []; let size = 0;
      try {
        for (;;) {
          const { done, value } = await reader.read();
          if (done) break;
          size += value.byteLength;
          if (size > 2048) { await reader.cancel(); return reply(400, { error: 'invalid_ticket' }); }
          chunks.push(value);
        }
      } finally { reader.releaseLock(); }
      const bytes = new Uint8Array(size); let offset = 0;
      for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.byteLength; }
      body = object(JSON.parse(new TextDecoder().decode(bytes)));
    } catch { return reply(400, { error: 'invalid_ticket' }); }
    if (!body || Object.keys(body).length !== 1 || typeof body.ticket !== 'string' || !/^[a-f0-9]{64}$/.test(body.ticket)) {
      return reply(400, { error: 'invalid_ticket' });
    }
    let base: string, key: string;
    try {
      base = (io.env('SUPABASE_URL') || '').replace(/\/+$/, '');
      const url = new URL(base);
      if (url.protocol !== 'https:' || !url.hostname.endsWith('.supabase.co') || url.username || url.password || url.search || url.hash || url.pathname !== '/') throw new Error();
      const keys = JSON.parse(io.env('SUPABASE_SECRET_KEYS') || '{}');
      key = keys.default || io.env('SUPABASE_SERVICE_ROLE_KEY') || '';
      if (typeof key !== 'string' || !key) throw new Error();
      if (!io.env('MAXADZ_PASSWORD_ENCRYPTION_KEY') || !io.env('MAXADZ_TOKEN_ENCRYPTION_KEY')) throw new Error();
    } catch { return reply(503, { error: 'worker_configuration' }); }
    const rpc = async (name: string, args: object): Promise<unknown> => {
      const response = await io.fetch(base + '/rest/v1/rpc/' + name, {
        method: 'POST', redirect: 'error', signal: AbortSignal.timeout(15000),
        headers: { apikey: key, Authorization: 'Bearer ' + key, 'Content-Type': 'application/json' },
        body: JSON.stringify(args),
      });
      // DB errors may echo submitted values. Do not return/log their body.
      if (!response.ok) throw new Error('database_request_failed');
      return response.json();
    };
    const provider = async (path: string, method: 'POST' | 'GET', data?: object, token?: string): Promise<Record<string, unknown>> => {
      let response: Response;
      try {
        response = await io.fetch(MX + path, {
          method, redirect: 'error', signal: AbortSignal.timeout(20000),
          headers: { Accept: 'application/json', 'Content-Type': 'application/json', 'X-Region': 'GLOBAL', 'Accept-Language': 'id-ID',
            ...(token ? { Authorization: 'Bearer ' + token } : {}) },
          ...(data ? { body: JSON.stringify(data) } : {}),
        });
      } catch { throw new ImportFailure('network_error'); }
      let parsed: Record<string, unknown> | null = null;
      try { parsed = object(await response.json()); } catch { /* not a provider JSON response */ }
      const code = parsed?.code, message = String(parsed?.msg ?? parsed?.message ?? parsed?.desc ?? '');
      if (response.status === 429 || code === 429 || /rate.?limit|too many requests|terlalu banyak|频繁/i.test(message)) throw new ImportFailure('rate_limited');
      if (response.status === 403 || code === 403 || /captcha|challenge|verification code|verify (?:your )?email|\botp\b|验证码|人机/i.test(message)) throw new ImportFailure('challenge_required');
      if (response.status === 401 || code === 1007 || code === 401) throw new ImportFailure('auth_rejected');
      if (!response.ok || (code !== undefined && code !== 0 && code !== 200)) throw new ImportFailure('upstream_error');
      const value = code === undefined ? parsed : object(parsed?.data);
      if (!value) throw new ImportFailure('invalid_response');
      return value;
    };

    let claim: Claim;
    try {
      const record = object(await rpc('maxadz_import_claim', { p_ticket: body.ticket }));
      if (!record) return reply(401, { error: 'invalid_or_expired_ticket' });
      if (typeof record.job_id !== 'string' || typeof record.lease !== 'string' || !Number.isInteger(record.ordinal)
        || typeof record.email !== 'string' || !record.email || typeof record.password_encrypted !== 'string' || !record.password_encrypted) {
        return reply(503, { error: 'invalid_claim' });
      }
      claim = record as unknown as Claim;
    } catch { return reply(503, { error: 'claim_unavailable' }); }
    const result: Record<string, unknown> = { p_job: claim.job_id, p_lease: claim.lease, p_ordinal: claim.ordinal };
    try {
      // A single password attempt for this frozen account. Never try variations,
      // reuse another account's session, bypass a challenge, or retry a login.
      const password = await decryptMaxAdzPassword(claim.password_encrypted, io.env('MAXADZ_PASSWORD_ENCRYPTION_KEY'));
      if (!password) throw new ImportFailure('invalid_response');
      const login = await provider('/auth/email/login', 'POST', { email: claim.email, password });
      const access = login.accessToken, refresh = login.refreshToken;
      const identifiedEmail = login.email ?? object(login.user)?.email;
      if (typeof access !== 'string' || !access || access.length > 8192 || /[\r\n]/.test(access)
        || (refresh !== undefined && refresh !== null && (typeof refresh !== 'string' || refresh.length > 8192))
        || (identifiedEmail !== undefined && (typeof identifiedEmail !== 'string' || identifiedEmail.toLowerCase() !== claim.email.toLowerCase()))) {
        throw new ImportFailure('invalid_response');
      }
      const balance = await provider('/points/balance', 'GET', undefined, access);
      const points = typeof balance.balance === 'number' ? balance.balance
        : typeof balance.balance === 'string' && /^[0-9]+$/.test(balance.balance) ? Number(balance.balance) : NaN;
      if (!Number.isSafeInteger(points) || points < 0 || points > 1000000000) throw new ImportFailure('invalid_response');
      const tokenFields = await encryptedMaxAdzTokenFields(access, typeof refresh === 'string' ? refresh : '', io.env('MAXADZ_TOKEN_ENCRYPTION_KEY'));
      result.p_code = 'ok'; result.p_access = tokenFields.access_token_encrypted; result.p_refresh = tokenFields.refresh_token_encrypted;
      result.p_expires = typeof login.expiresIn === 'number' && Number.isFinite(login.expiresIn) && login.expiresIn > 0
        ? Math.min(Math.floor(login.expiresIn), 604800) : 1200;
      result.p_balance = points;
    } catch (error) {
      result.p_code = error instanceof ImportFailure ? error.code : 'invalid_response';
    }
    // Spacing applies on success AND failure. Completion schedules only the next
    // approved account; source drift/three consecutive failures/rate limit halt.
    await io.delay(2000);
    try {
      const saved = object(await rpc('maxadz_import_complete', result));
      if (!saved || saved.accepted !== true) return reply(409, { error: 'import_not_committed' });
      return reply(200, { processed: 1, halted: saved.halted === true });
    } catch { return reply(503, { error: 'save_unconfirmed' }); }
  };
}

const runtime = (globalThis as unknown as { Deno?: { env: { get: (name: string) => string | undefined }; serve: (handler: (req: Request) => Promise<Response>) => void } }).Deno;
if (runtime) runtime.serve(createImportHandler({ env: name => runtime.env.get(name), fetch,
  delay: ms => new Promise(resolve => setTimeout(resolve, ms)) }));
