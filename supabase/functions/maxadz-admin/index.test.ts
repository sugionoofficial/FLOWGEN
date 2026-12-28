// Offline tests for the staff gate in maxadz-admin. Every fetch is mocked;
// no production account or MaxAdz credential is involved.
//
// Kontrak yang dijaga:
//   * aksi pengelola pool (accounts/create/send_code/save_session/
//     set_active/delete/balance) hanya untuk staff aktif;
//   * action tak dikenal TIDAK diteruskan (proxy) untuk user biasa —
//     fail-closed 403, dan untuk staff pun ditolak 400 (tidak ada loop
//     proxy maxadz-admin -> maxadz -> maxadz-admin);
//   * aksi pengguna bersama (generate/list/points/dll) yang masuk langsung
//     ke maxadz-admin tetap diteruskan ke function `maxadz` seperti semula,
//     karena MaxAdz memang akun bersama.
import { test } from "node:test";
import assert from "node:assert/strict";

type Handler = (req: Request) => Promise<Response>;
let handler: Handler | null = null;
const proxyCalls: Array<Record<string, unknown>> = [];
const accountInserts: Array<Record<string, unknown>> = [];

(globalThis as any).Deno = {
  env: {
    get: (name: string) =>
      ({
        SUPABASE_URL: "https://db.test",
        SUPABASE_SECRET_KEYS: JSON.stringify({ default: "svc" }),
        SUPABASE_PUBLISHABLE_KEYS: JSON.stringify({ default: "anon" }),
        MAXADZ_PASSWORD_ENCRYPTION_KEY: btoa(
          String.fromCharCode(...new Uint8Array(32).fill(7)),
        ),
        MAXADZ_TOKEN_ENCRYPTION_KEY: btoa(
          String.fromCharCode(...new Uint8Array(32).fill(11)),
        ),
      })[name],
  },
  serve: (h: Handler) => {
    handler = h;
  },
};

globalThis.fetch = (async (input: any, init: any = {}) => {
  const url = new URL(String(input));
  if (url.pathname === "/auth/v1/user") {
    const token = String(init.headers?.Authorization ?? "");
    const id = token.includes("staff")
      ? "staff1"
      : token.includes("banned")
        ? "banned1"
        : "user1";
    return Response.json({ id });
  }
  if (url.pathname === "/rest/v1/profiles") {
    const banned = (url.searchParams.get("id") ?? "").includes("banned1");
    return Response.json([{ status: banned ? "banned" : "active" }]);
  }
  if (url.pathname === "/rest/v1/user_roles") {
    const staff = (url.searchParams.get("user_id") ?? "").includes("staff1");
    return Response.json(staff ? [{ role: "admin" }] : []);
  }
  if (url.pathname === "/rest/v1/subscriptions") return Response.json([]);
  if (url.pathname === "/rest/v1/maxadz_accounts") {
    if (init.method === "POST") {
      accountInserts.push(JSON.parse(String(init.body ?? "{}")));
      return Response.json([{ id: 1 }]);
    }
    if (init.method === "PATCH") return new Response(null, { status: 204 });
    return Response.json([]);
  }
  if (url.hostname === "maxadz.com" && url.pathname === "/api/auth/email/login") {
    return Response.json({ code: 0, data: { accessToken: "synthetic-access", refreshToken: "synthetic-refresh", expiresIn: 3600 } });
  }
  if (url.hostname === "maxadz.com" && url.pathname === "/api/points/balance") {
    return Response.json({ code: 0, data: { balance: 100 } });
  }
  if (url.pathname === "/functions/v1/maxadz") {
    proxyCalls.push(JSON.parse(String(init.body ?? "{}")));
    return Response.json({ proxied: true });
  }
  throw new Error(`fetch tidak dimock: ${url}`);
}) as typeof fetch;

await import("./index.ts");
assert.ok(handler, "Deno.serve harus terdaftar");

async function call(token: string, body: Record<string, unknown>) {
  proxyCalls.length = 0;
  const res = await handler!(
    new Request("https://db.test/functions/v1/maxadz-admin", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(body),
    }),
  );
  return { status: res.status, body: await res.json().catch(() => null) };
}

test("user biasa ditolak di semua aksi pengelola pool", async () => {
  for (const action of [
    "accounts",
    "create",
    "send_code",
    "save_session",
    "set_active",
    "delete",
    "balance",
  ]) {
    const res = await call("user-token", { action, id: 1 });
    assert.equal(res.status, 403, action);
    assert.equal(proxyCalls.length, 0, action);
  }
});

test("action tak dikenal tidak di-proxy untuk user biasa (fail-closed)", async () => {
  for (const action of ["whatever", "admin_whatever", ""]) {
    const res = await call("user-token", { action });
    assert.equal(res.status, 403, action || "(kosong)");
    assert.equal(proxyCalls.length, 0, action || "(kosong)");
  }
});

test("aksi pengguna bersama tetap diteruskan untuk user biasa", async () => {
  for (const action of [
    "submit",
    "status",
    "records",
    "estimate",
    "options",
    "points",
    "list",
    "upload",
    "video_info",
    "video_frames",
    "template_categories",
    "templates",
    "template_detail",
  ]) {
    const res = await call("user-token", { action });
    assert.equal(res.status, 200, action);
    assert.equal(proxyCalls.length, 1, action);
    assert.equal(proxyCalls[0].action, action);
  }
});

test("staff tetap bisa aksi pengelola pool", async () => {
  const res = await call("staff-token", { action: "accounts" });
  assert.equal(res.status, 200);
  assert.deepEqual(res.body, { accounts: [] });
});

test("action tak dikenal untuk staff ditolak 400, bukan loop proxy", async () => {
  const res = await call("staff-token", { action: "whatever" });
  assert.equal(res.status, 400);
  assert.equal(proxyCalls.length, 0);
});

test("akun banned tetap ditolak sebelum gerbang staff", async () => {
  const res = await call("banned-token", { action: "accounts" });
  assert.equal(res.status, 403);
  assert.deepEqual(res.body, { error: "account_not_active" });
});

test("create menyimpan password terenkripsi, bukan plaintext", async () => {
  const res = await call("staff-token", {
    action: "create",
    label: "Pool 1",
    email: "pool1@example.test",
    password: "synthetic-pool-password",
  });
  assert.equal(res.status, 200);
  assert.equal(accountInserts.length, 1);
  const row = accountInserts[0];
  assert.equal("password" in row, false);
  assert.match(String(row.password_encrypted), /^enc:v1:/);
  assert.ok(!String(row.password_encrypted).includes("synthetic-pool-password"));
  assert.match(String(row.password_fingerprint), /^[0-9a-f]{64}$/);
  assert.equal("access_token" in row, false);
  assert.equal("refresh_token" in row, false);
  assert.match(String(row.access_token_encrypted), /^enc:v1:/);
  assert.match(String(row.refresh_token_encrypted), /^enc:v1:/);
  assert.ok(!String(row.access_token_encrypted).includes("synthetic-access"));
});
