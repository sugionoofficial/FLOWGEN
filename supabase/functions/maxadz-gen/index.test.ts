// Offline integration tests: every fetch is mocked. No provider credits, real
// credentials, user sessions, uploads or live submissions are used here.
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { pathToFileURL } from "node:url";

const env: Record<string, string> = { SUPABASE_URL: "https://database.test", SUPABASE_SERVICE_ROLE_KEY: "local-service-test", SUPABASE_ANON_KEY: "local-anon-test" };
(globalThis as any).Deno = { env: { get: (key: string) => env[key] }, serve: () => {} };
const entry = process.env.MAXADZ_GEN_BUNDLE ? pathToFileURL(process.env.MAXADZ_GEN_BUNDLE).href : "./index.ts";
const { handle } = await import(entry);
let options: object;
let optionsFail: boolean, subscribed: boolean;
let providerCalls: Array<{ path: string; body: any }>;
let stored: any[];
let fetchCount: number;
const response = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status });
const provider = (data: unknown) => response({ code: 0, data });

beforeEach(() => {
  options = { videoModels: [{ modelId: "9004", modelName: "MaxFlash Ultra", maxRefImages: 5,
    schemes: [{ durationRange: { min: 3, max: 15 }, constraints: { ratio: ["16:9", "9:16"], resolution: ["720p"] } }] }] };
  optionsFail = false; subscribed = true; providerCalls = []; stored = []; fetchCount = 0;
  globalThis.fetch = (async (input: any, init?: RequestInit) => {
    fetchCount++;
    const url = new URL(String(input));
    const body = init?.body ? JSON.parse(String(init.body)) : {};
    if (url.host === "database.test") {
      if (url.pathname === "/auth/v1/user") return response({ id: "local-user-test" });
      if (url.pathname === "/rest/v1/user_roles") return response([]);
      if (url.pathname === "/rest/v1/subscriptions") return response(subscribed ? [{ id: "local-subscription-test" }] : []);
      if (url.pathname === "/rest/v1/maxadz_accounts") {
        if (init?.method === "PATCH") return new Response(null, { status: 204 });
        return response([{ id: 1, access_token: "local-provider-test", token_expires_at: new Date(Date.now() + 600_000).toISOString(), use_count: 0 }]);
      }
      if (url.pathname === "/rest/v1/maxadz_records") {
        if (init?.method === "POST" || init?.method === "PATCH") { stored.push(body); return new Response(null, { status: 204 }); }
        assert.match(url.searchParams.get("user_id") ?? "", /^eq\.local-user-test$/);
        return response([]);
      }
    }
    if (url.host === "maxadz.com") {
      if (url.pathname === "/api/creation/options") return optionsFail ? response({ code: 500, msg: "options offline" }, 503) : provider(options);
      if (url.pathname === "/api/creation/points/calculate") { providerCalls.push({ path: url.pathname, body }); return provider({ points: 420 }); }
      if (url.pathname === "/api/creation/submit") { providerCalls.push({ path: url.pathname, body }); return provider({ recordId: "local-record-test", taskId: "local-task-test" }); }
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
  assert.equal(result.headers.get("X-Flowgen-MaxAdz-Revision"), "duration-v2");
  assert.equal(fetchCount, 0);
});

test("non-subscribers cannot call generation", async () => {
  subscribed = false;
  assert.equal((await call({ action: "submit", ...params, prompt: "local test" })).status, 403);
  assert.equal(providerCalls.length, 0);
});

test("too many references do not create a provider request", async () => {
  assert.equal((await call({ action: "submit", ...params, prompt: "local test", ref_images: Array(6).fill("https://image.test/reference.jpg") })).status, 400);
  assert.equal(providerCalls.length, 0);
});

test("record status and history routes still work", async () => {
  const result = await call({ action: "status", record_id: "local-record-test", account_id: 1 });
  assert.equal(result.status, 200);
  assert.equal((await result.json()).record.duration, 10);
  assert.equal(stored[0].status, 1);
  assert.deepEqual(await (await call({ action: "records" })).json(), { records: [] });
});
