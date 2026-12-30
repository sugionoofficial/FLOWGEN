// Offline integration tests: every fetch is mocked. No provider credits, real
// credentials, user sessions, uploads or live submissions are used here.
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { pathToFileURL } from "node:url";

const TEST_KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(11)));
const env: Record<string, string> = { SUPABASE_URL: "https://database.test", SUPABASE_SERVICE_ROLE_KEY: "local-service-test", SUPABASE_ANON_KEY: "local-anon-test", MAXADZ_TOKEN_ENCRYPTION_KEY: TEST_KEY };
const { encryptedMaxAdzTokenFields } = await import("../_shared/maxadz-token.ts");
const ENC_TOKENS = await encryptedMaxAdzTokenFields("local-provider-test", "local-refresh-test", TEST_KEY);
(globalThis as any).Deno = { env: { get: (key: string) => env[key] }, serve: () => {} };
const entry = process.env.MAXADZ_GEN_BUNDLE ? pathToFileURL(process.env.MAXADZ_GEN_BUNDLE).href : "./index.ts";
const { handle } = await import(entry);
let options: object;
let optionsFail: boolean, subscribed: boolean;
let providerCalls: Array<{ path: string; body: any }>;
let stored: any[];
let fetchCount: number;
let balances: unknown[], claimIds: number[], submits: number[], rpcCalls: any[];
let submitError: string, saveFails: boolean, releaseFails: boolean, accountMissing: boolean, savedRecords: any[];
let accountStatus: string, accountError: string | null, tokenExpired: boolean, patches: Array<{ filter: string; body: any }>;
const response = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
const provider = (data: unknown) => response({ code: 0, data });

beforeEach(() => {
  options = { videoModels: [{ modelId: "9004", modelName: "MaxFlash Ultra", maxRefImages: 5,
    schemes: [{ durationRange: { min: 3, max: 15 }, constraints: { ratio: ["16:9", "9:16"], resolution: ["720p"] } }] }] };
  balances = [1000]; claimIds = [1]; submits = []; rpcCalls = []; submitError = "";
  saveFails = false; releaseFails = false; accountMissing = false; savedRecords = [];
  accountStatus = "active"; accountError = null; tokenExpired = false; patches = [];
  optionsFail = false; subscribed = true; providerCalls = []; stored = []; fetchCount = 0;
  globalThis.fetch = (async (input: any, init?: RequestInit) => {
    fetchCount++;
    const url = new URL(String(input));
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (url.host === "database.test") {
      if (url.pathname === "/auth/v1/user") return response({ id: "local-user-test" });
      if (url.pathname === "/rest/v1/user_roles") return response([]);
      if (url.pathname === "/rest/v1/subscriptions") return response(subscribed ? [{ id: "local-subscription-test" }] : []);
      if (url.pathname === "/rest/v1/rpc/maxadz_claim_generation") {
        rpcCalls.push({ name: "claim", ...body });
        const id = claimIds.find(id => !body.p_excluded.includes(id));
        if (!id) return response(null);
        return response({ account: { id, ...ENC_TOKENS, token_expires_at: new Date(Date.now()+600_000).toISOString() }, lease: "test-lease" });
      }
      if (url.pathname.startsWith("/rest/v1/rpc/maxadz_")) {
        rpcCalls.push({ name: url.pathname.split("/").pop(), ...body });
        return releaseFails && url.pathname.endsWith("release_generation") ? response({error:"offline"},503) : response(null);
      }
      if (url.pathname === "/rest/v1/maxadz_accounts") {
        if (init?.method === "PATCH") {
          const filter = url.searchParams.get("status") ?? "";
          patches.push({ filter, body });
          if (filter === "eq.active" && accountStatus === "active") accountError = body.last_error ?? null;
          return new Response(null, { status: 204 });
        }
        return response(accountMissing ? [] : [{ id: 1, ...ENC_TOKENS, token_expires_at: new Date(Date.now() + (tokenExpired ? -600_000 : 600_000)).toISOString(), use_count: 0, status: accountStatus, last_error: accountError }]);
      }
      if (url.pathname === "/rest/v1/maxadz_records") {
        if (init?.method === "POST" || init?.method === "PATCH") { stored.push(body); if (saveFails) return response({code:"42501",message:"permission denied for table maxadz_records"},403); return new Response(null, { status: 204 }); }
        assert.match(url.searchParams.get("user_id") ?? "", /^eq\.local-user-test$/);
        return response(savedRecords);
      }
    }
    if (url.host === "maxadz.com") {
      if (url.pathname === "/api/auth/refresh") return provider({ accessToken: "local-refreshed-test", refreshToken: "local-refresh-test", expiresIn: 3600 });
      if (url.pathname === "/api/points/balance") return provider({ balance: balances.length > 1 ? balances.shift() : balances[0] });
      if (url.pathname === "/api/creation/options") return optionsFail ? response({ code: 500, msg: "options offline" }, 503) : provider(options);
      if (url.pathname === "/api/creation/points/calculate") { providerCalls.push({ path: url.pathname, body }); return provider({ points: 420 }); }
      if (url.pathname === "/api/creation/submit") {
        submits.push(1); providerCalls.push({ path: url.pathname, body });
        if (submitError === "timeout") throw new DOMException("offline", "AbortError");
        if (submitError === "402" && submits.length === 1) return response({code:3037,msg:"insufficient points"},402);
        if (submitError === "500") return response({code:500,msg:"offline"},500);
        return provider({ recordId: "local-record-test", taskId: "local-task-test" }); }
      if (url.pathname === "/api/creation/local-record-test") return provider({ id: "local-record-test", status: 1, duration: 10, type: 2 });
    }
    throw new Error(`Unexpected mocked request: ${url.pathname}`);
  }) as typeof fetch;
});
const call = (body: object, auth = true) => handle(new Request("https://function.test", {
  method: "POST", headers: { "Content-Type": "application/json", ...(auth ? { Authorization: "Bearer local-user-test" } : {}) }, body: JSON.stringify(body),
}));
const params = { mode: 2, model_id: "9004", duration: 10, ratio: "9:16", resolution: "720p" };

test("actual estimate and submit handlers both send exactly 10, including a template", async () => {
  assert.equal((await call({ action: "estimate", ...params })).status, 200);
  const submitted = await call({ action: "submit", ...params, prompt: "local test", template_id: "local-template-test", ref_images: ["https://image.test/reference.jpg"] });
  assert.equal(submitted.status, 200);
  assert.deepEqual(await submitted.json(), { record_id: "local-record-test", task_id: "local-task-test", account_id: 1 });
  assert.equal(providerCalls.length, 2);
  for (const { body } of providerCalls) {
    assert.equal(body.duration, 10); assert.equal(body.modelId, "9004"); assert.equal(body.ratio, "9:16");
  }
  assert.equal(providerCalls[1].body.templateId, "local-template-test");
  assert.equal(providerCalls[1].body.refImages[0].url, "https://image.test/reference.jpg");
  assert.equal(stored[0].duration, 10);
});

test("options outage cannot bypass duration normalization in either handler", async () => {
  optionsFail = true;
  for (const action of ["estimate", "submit"]) {
    assert.equal((await call({ ...params, action, duration: 30, prompt: "local test" })).status, 200);
  }
  assert.deepEqual(providerCalls.map((c) => c.body.duration), [10, 10]);
});

test("missing duration defaults safely to 10 for older clients", async () => {
  optionsFail = true;
  for (const action of ["estimate", "submit"]) assert.equal((await call({ action, model_id: "9004", prompt: "local test" })).status, 200);
  assert.deepEqual(providerCalls.map((c) => c.body.duration), [10, 10]);
});

test("a parameter validation error is not swallowed by the options fallback", async () => {
  options = { videoModels: [{ modelId: "future", schemes: [{ durationRange: { min: 11, max: 30 } }] }] };
  for (const action of ["estimate", "submit"]) {
    const result = await call({ ...params, action, model_id: "future", prompt: "local test" });
    assert.equal(result.status, 400); assert.match((await result.json()).error, /10 detik/);
  }
  assert.equal(providerCalls.length, 0);
});

test("image generation keeps its contract and never sends duration", async () => {
  for (const action of ["estimate", "submit"]) {
    assert.equal((await call({ action, mode: 1, model_id: "9005", quality: "4K", ratio: "9:16", duration: 15, ref_image_count: 1, prompt: "local test" })).status, 200);
  }
  for (const { body } of providerCalls) { assert.equal(body.duration, undefined); assert.equal(body.quality, "4K"); }
  assert.equal(providerCalls[0].body.refImageCount, 1);
});

test("auth remains required and identifies the deployed revision without touching the provider", async () => {
  const result = await call({ action: "submit", ...params, prompt: "local test" }, false);
  assert.equal(result.status, 401);
  assert.equal(result.headers.get("X-Flowgen-MaxAdz-Revision"), "credit-failover-v4");
  assert.equal(fetchCount, 0);
});

test("signed-in free users can call generation — no subscription gate", async () => {
  subscribed = false;
  const result = await call({ action: "submit", ...params, prompt: "local test" });
  assert.equal(result.status, 200);
  assert.equal(providerCalls.length, 1);
});

test("too many references do not create a provider request", async () => {
  assert.equal((await call({ action: "submit", ...params, prompt: "local test", ref_images: Array(6).fill("https://image.test/reference.jpg") })).status, 400);
  assert.equal(providerCalls.length, 0);
});

test("record status and history routes still work", async () => {
  savedRecords = [{ record_id: "local-record-test", account_id: 1, status: 0, mode: 2 }];
  const result = await call({ action: "status", record_id: "local-record-test", account_id: 999 });
  assert.equal(result.status, 200);
  assert.equal((await result.json()).record.duration, 10);
  assert.equal(stored[0].status, 1);
  assert.deepEqual(await (await call({ action: "records" })).json(), { records: savedRecords });
});

const generate = () => call({ action: "submit", ...params, prompt: "local test" });
const credits = () => rpcCalls.filter(c => c.name === "maxadz_generation_credit");
const releases = () => rpcCalls.filter(c => c.name === "maxadz_release_generation");
test("fresh low balance rotates before submit; cached balance is not used", async () => {
  claimIds = [1,2]; balances = [49,100,20];
  const result = await generate();
  assert.equal(result.status,200); assert.equal((await result.json()).account_id,2);
  assert.equal(submits.length,1);
  assert.deepEqual(credits().map(c => [c.p_id,c.p_points]),[[1,49],[2,100],[2,20]]);
  assert.deepEqual(releases().map(c=>c.p_uncertain),[false,false]);
});
test("exactly 50 is eligible", async () => {
  balances = [50]; assert.equal((await generate()).status,200); assert.equal(submits.length,1);
});
test("all low accounts are excluded and no generation is charged", async () => {
  claimIds = [1,2]; balances = [0,49];
  assert.equal((await generate()).status,402); assert.equal(submits.length,0);
  assert.equal(releases().length,2);
});
for (const balance of [null,undefined,"bad",-1,1.5,{},""]) test(`unknown balance ${JSON.stringify(balance)} never retires or submits`,async()=>{
  balances=[balance]; assert.equal((await generate()).status,503);
  assert.equal(credits().length,0); assert.equal(submits.length,0);
  assert.equal(releases()[0].p_uncertain,false);
});
test("unknown first balance may use another verified account",async()=>{
  claimIds=[1,2]; balances=[null,100,100];
  assert.equal((await generate()).status,200); assert.equal(credits()[0].p_id,2);
});
test("definitive credit rejection safely rotates",async()=>{
  claimIds=[1,2]; balances=[100,49,100,90]; submitError="402";
  assert.equal((await generate()).status,200); assert.equal(submits.length,2);
  assert.deepEqual(credits().map(c=>c.p_points),[100,49,100,90]);
});
for(const error of ["timeout","500"]) test(`${error} never submits to another account`,async()=>{
  claimIds=[1,2]; submitError=error;
  assert.ok((await generate()).status>=500); assert.equal(submits.length,1);
  assert.equal(releases()[0].p_uncertain,true);
});
test("accepted submission survives history/release outages without retry",async()=>{
  claimIds=[1,2]; saveFails=true; releaseFails=true;
  assert.equal((await generate()).status,200); assert.equal(submits.length,1);
  assert.equal(releases()[0].p_uncertain,false); assert.equal(credits().length,1);
});
test("validation releases lease without marking uncertain",async()=>{
  assert.equal((await call({action:"submit",...params,prompt:"x",ref_images:Array(6).fill("https://image.test/a")})).status,400);
  assert.equal(submits.length,0); assert.equal(releases()[0].p_uncertain,false);
});
test("terminal history survives account deletion and is scoped to caller",async()=>{
  accountMissing=true; savedRecords=[{record_id:"local-record-test",mode:2,status:1,result_url:"https://video.test/a"}];
  const result=await call({action:"status",record_id:"local-record-test",account_id:1});
  assert.equal(result.status,200); assert.equal((await result.json()).record.result_url,"https://video.test/a");
});
test("token refresh on a held account preserves quarantine while polling by account ID",async()=>{
  accountStatus="submit_unknown"; accountError="quarantine warning"; tokenExpired=true;
  savedRecords=[{record_id:"local-record-test",account_id:1,mode:2,status:0}];
  const result=await call({action:"status",record_id:"local-record-test",account_id:1});
  assert.equal(result.status,200);
  assert.equal(accountStatus,"submit_unknown"); assert.equal(accountError,"quarantine warning");
  assert.equal(patches.some(p=>Object.hasOwn(p.body,"status")),false);
  assert.ok(patches.some(p=>p.filter==="eq.active" && p.body.last_error===""));
});
test("empty claim pool is actionable and does not submit",async()=>{
  claimIds=[];
  const result=await generate();
  assert.equal(result.status,503); assert.match((await result.json()).error,/Admin Center/);
  assert.equal(submits.length,0);
});

test("status of another user's record is not exposed via shared account", async () => {
  savedRecords = [];
  const before = providerCalls.length;
  const result = await call({ action: "status", record_id: "local-record-test", account_id: 1 });
  assert.equal(result.status, 404);
  assert.equal(providerCalls.length, before);
});
