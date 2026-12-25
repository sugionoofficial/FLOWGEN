// Offline tests for assertAccountActive. Every fetch is mocked.
import { test } from "node:test";
import assert from "node:assert/strict";
import { assertAccountActive } from "./account-status.ts";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

function mockProfiles(handler: () => Response) {
  globalThis.fetch = (async (input: any, init: any = {}) => {
    const url = new URL(String(input));
    assert.equal(url.pathname, "/rest/v1/profiles");
    assert.equal(url.searchParams.get("select"), "status");
    assert.equal(init.headers.Authorization, "Bearer " + "svc");
    return handler();
  }) as typeof fetch;
}

test("akun aktif dan baris profiles hilang boleh lanjut", async () => {
  mockProfiles(() => Response.json([{ status: "active" }]));
  assert.equal(await assertAccountActive("https://db.test", "svc", "u1", json), null);
  mockProfiles(() => Response.json([]));
  assert.equal(await assertAccountActive("https://db.test", "svc", "legacy", json), null);
});

test("status non-aktif ditolak 403 account_not_active", async () => {
  for (const status of ["suspended", "banned", "deleted"]) {
    mockProfiles(() => Response.json([{ status }]));
    const res = await assertAccountActive("https://db.test", "svc", "u1", json);
    assert.ok(res instanceof Response);
    assert.equal(res.status, 403);
    assert.deepEqual(await res.json(), { error: "account_not_active" });
  }
});

test("kegagalan membaca status tidak mengunci semua user (fail-open terbatas)", async () => {
  mockProfiles(() => new Response("{}", { status: 500 }));
  assert.equal(await assertAccountActive("https://db.test", "svc", "u1", json), null);
  globalThis.fetch = (async () => { throw new Error("network"); }) as typeof fetch;
  assert.equal(await assertAccountActive("https://db.test", "svc", "u1", json), null);
});
