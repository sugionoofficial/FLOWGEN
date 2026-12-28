// Offline: mocked Supabase/MaxAdz only. No credentials, credits or live requests.
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { pathToFileURL } from "node:url";

const TEST_KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(7)));
const env: Record<string,string> = { SUPABASE_URL: "https://database.test", SUPABASE_SERVICE_ROLE_KEY: "local-service", SUPABASE_ANON_KEY: "local-anon", MAXADZ_PASSWORD_ENCRYPTION_KEY: TEST_KEY, MAXADZ_TOKEN_ENCRYPTION_KEY: TEST_KEY };
const { encryptMaxAdzPassword } = await import("../_shared/maxadz-password.ts");
const { encryptedMaxAdzTokenFields, decryptMaxAdzToken } = await import("../_shared/maxadz-token.ts");
const ENC_TOKENS = await encryptedMaxAdzTokenFields("synthetic-access", "synthetic-refresh", TEST_KEY);
const ENC_PASSWORD = await encryptMaxAdzPassword("synthetic-password", TEST_KEY);
(globalThis as any).Deno = { env: { get: (key: string) => env[key] }, serve: () => {} };
const entry = process.env.MAXADZ_BALANCE_BUNDLE ? pathToFileURL(process.env.MAXADZ_BALANCE_BUNDLE).href : "./index.ts";
const { handle } = await import(entry);
const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
const provider = (data: unknown) => json({ code: 0, data });
let accounts: any[], patches: Array<{ id: string; filter: string; body: any }>, calls: string[], balanceValue: unknown, providerStatus: number, refreshStatus: number, loginStatus: number, staff: boolean, patchFails: boolean;
const base = (id: number, extra: Record<string,unknown> = {}) => ({ id, label: `Account ${id}`, email: `account${id}@example.test`, password_encrypted: ENC_PASSWORD, ...ENC_TOKENS, token_expires_at: new Date(Date.now()+600_000).toISOString(), status: "active", is_active: true, last_error: null, ...extra });

beforeEach(() => {
  accounts = [base(1)]; patches = []; calls = []; balanceValue = 255; providerStatus = 200; refreshStatus = 200; loginStatus = 200; staff = true; patchFails = false;
  globalThis.fetch = (async (input: any, init?: RequestInit) => {
    const url = new URL(String(input)); const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (url.host === "database.test") {
      if (url.pathname === "/auth/v1/user") return json({ id: "local-staff" });
      if (url.pathname === "/rest/v1/user_roles") return json(staff ? [{ role: "admin" }] : []);
      if (url.pathname === "/rest/v1/maxadz_accounts") {
        if (init?.method === "PATCH") {
          patches.push({ id: url.searchParams.get("id") ?? "", filter: url.searchParams.get("status") ?? "", body });
          if (patchFails) return json({ message: "database unavailable" }, 503);
          return new Response(null, { status: 204 });
        }
        const id = url.searchParams.get("id");
        return json(id ? accounts.filter(a => `eq.${a.id}` === id) : accounts);
      }
    }
    if (url.host === "maxadz.com") {
      calls.push(url.pathname);
      if (url.pathname === "/api/auth/refresh") return refreshStatus === 200 ? provider({ accessToken: "synthetic-refreshed", expiresIn: 3600 }) : json({ code: refreshStatus, msg: "refresh failed" }, refreshStatus);
      if (url.pathname === "/api/auth/email/login") return loginStatus === 200 ? provider({ accessToken: "synthetic-login", refreshToken: "synthetic-new-refresh", expiresIn: 3600 }) : json({ code: loginStatus, msg: "login failed" }, loginStatus);
      if (url.pathname === "/api/points/balance") return providerStatus === 200 ? provider({ balance: balanceValue }) : json({ code: providerStatus, msg: providerStatus === 429 ? "too many requests" : "provider failed" }, providerStatus);
    }
    throw new Error(`Unexpected mocked URL ${url.pathname}`);
  }) as typeof fetch;
});
const call = (body: Record<string,unknown> = { action: "balance", id: 1 }, auth = true) => handle(new Request("https://function.test", { method: "POST", headers: { "Content-Type": "application/json", ...(auth ? { Authorization: "Bearer local-user" } : {}) }, body: JSON.stringify(body) }));

test("staff-only action and invalid ID never call provider", async () => {
  assert.equal((await call(undefined,false)).status,401); assert.equal(calls.length,0);
  staff=false; assert.equal((await call()).status,403); assert.equal(calls.length,0);
  staff=true; assert.equal((await call({action:"balance",id:0})).status,400); assert.equal(calls.length,0);
});
test("numeric and string balances update points without changing held status", async () => {
  accounts=[base(1,{status:"submit_unknown",last_error:"Status submit belum pasti."})]; balanceValue="210";
  const result=await call(); assert.equal(result.status,200);
  assert.deepEqual(await result.json(),{accounts:[{id:1,label:"Account 1",points:210,ok:true}]});
  assert.deepEqual(patches.map(p=>p.body),[{points:210,updated_at:patches[0].body.updated_at}]);
  assert.equal(patches.some(p=>Object.hasOwn(p.body,"status")||Object.hasOwn(p.body,"last_error")),false);
  assert.deepEqual(calls,["/api/points/balance"]);
});
test("zero is a verified balance, not a failure", async () => {
  balanceValue=0; const result=await call(); assert.equal(result.status,200); assert.equal((await result.json()).accounts[0].points,0);
});
for (const value of [null,undefined,"","255 credits",-1,1.5,{},"Infinity"]) test(`invalid balance ${JSON.stringify(value)} never writes or reports success`, async () => {
  balanceValue=value; const result=await call(); assert.equal(result.status,502);
  const body=await result.json(); assert.equal(body.accounts[0].ok,false); assert.match(body.error,/saldo yang valid/); assert.equal(patches.some(p=>Object.hasOwn(p.body,"points")),false);
});
test("single provider failure is non-2xx and preserves held warning", async () => {
  accounts=[base(1,{status:"submit_unknown",last_error:"quarantine warning"})]; providerStatus=503;
  const result=await call(); assert.equal(result.status,503); assert.equal((await result.json()).accounts[0].ok,false);
  assert.equal(patches.length,0);
});
test("rate limit is explicit and does not mutate points", async () => {
  providerStatus=429; const result=await call(); assert.equal(result.status,429); assert.match((await result.json()).error,/membatasi/);
  assert.equal(patches.some(p=>Object.hasOwn(p.body,"points")),false);
});
test("expired token refresh preserves refresh token when omitted and never clears quarantine", async () => {
  accounts=[base(1,{status:"submit_unknown",last_error:"quarantine warning",token_expires_at:new Date(Date.now()-600_000).toISOString()})];
  const result=await call(); assert.equal(result.status,200);
  assert.deepEqual(calls,["/api/auth/refresh","/api/points/balance"]);
  assert.match(patches[0].body.refresh_token_encrypted,/^enc:v1:/); assert.equal(await decryptMaxAdzToken(patches[0].body.refresh_token_encrypted,"refresh",TEST_KEY),"synthetic-refresh"); assert.ok(!("refresh_token" in patches[0].body));
  assert.equal(patches.some(p=>Object.hasOwn(p.body,"status")||Object.hasOwn(p.body,"last_error")),false);
});
test("refresh failure falls back to stored password and still preserves held status", async () => {
  accounts=[base(1,{status:"submit_unknown",last_error:"quarantine warning",token_expires_at:new Date(Date.now()-600_000).toISOString()})]; refreshStatus=401;
  const result=await call(); assert.equal(result.status,200);
  assert.deepEqual(calls,["/api/auth/refresh","/api/auth/email/login","/api/points/balance"]);
  assert.equal(await decryptMaxAdzToken(patches[0].body.refresh_token_encrypted,"refresh",TEST_KEY),"synthetic-new-refresh");
  assert.equal(patches.some(p=>Object.hasOwn(p.body,"status")||Object.hasOwn(p.body,"last_error")),false);
});
test("session-only account tries stored token, then reports actionable login when provider rejects", async () => {
  accounts=[base(1,{password_encrypted:"",refresh_token_encrypted:"",token_expires_at:new Date(Date.now()-600_000).toISOString()})]; providerStatus=401;
  const result=await call(); assert.equal(result.status,401); assert.match((await result.json()).error,/Login ulang/);
  assert.deepEqual(calls,["/api/points/balance"]);
});
test("active account warnings are not overwritten by balance failure", async () => {
  accounts=[base(1,{last_error:"existing warning"})]; providerStatus=503;
  assert.equal((await call()).status,503); assert.equal(patches.length,0);
});
test("bulk mixed results remain 200; all failures are explicit", async () => {
  accounts=[base(1),base(2)]; const original=globalThis.fetch;
  globalThis.fetch=(async(input:any,init?:RequestInit)=>{const u=new URL(String(input)); if(u.pathname==="/api/points/balance") { calls.push(u.pathname); return calls.length===1?provider({balance:255}):json({code:503,msg:"offline"},503); } return original(input,init);}) as typeof fetch;
  const mixed=await call({action:"balance"}); assert.equal(mixed.status,200); const rows=(await mixed.json()).accounts; assert.equal(rows[0].ok,true); assert.equal(rows[1].ok,false);
  providerStatus=503; globalThis.fetch=original; const failed=await call({action:"balance"}); assert.equal(failed.status,503);
});
test("database write failure never reports success", async () => {
  patchFails=true; const result=await call(); assert.equal(result.status,500); assert.equal((await result.json()).accounts[0].ok,false);
});
