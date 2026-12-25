// Offline tests for the shim's anti-rate-limit cache & cooldown policy.
// Every fetch is mocked. No provider calls, credentials, sessions or credits.
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { pathToFileURL } from "node:url";

const env: Record<string, string> = {
  SUPABASE_URL: "https://database.test",
  SUPABASE_SECRET_KEYS: JSON.stringify({ default: "local-service-test" }),
  SUPABASE_PUBLISHABLE_KEYS: JSON.stringify({ default: "local-anon-test" }),
};
let handler: ((req: Request) => Promise<Response>) | null = null;
(globalThis as any).Deno = {
  env: { get: (key: string) => env[key] },
  serve: (h: any) => {
    handler = h;
  },
};
const entry = process.env.MAXADZ_SHIM_BUNDLE ? pathToFileURL(process.env.MAXADZ_SHIM_BUNDLE).href : "./index.ts";
await import(entry);
assert.ok(handler, "Deno.serve harus terpanggil saat modul dimuat");

let fetchCount: number;
let upstream: () => Response;
let lastTarget = "";
let accountStatus = "active";
const RATE_MSG = "MaxAdz sedang membatasi permintaan (rate limit). Tunggu ±1 menit, lalu coba lagi.";

const call = (body: Record<string, unknown>): Promise<Response> =>
  handler!(
    new Request("https://database.test/functions/v1/maxadz", {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer local-user" },
      body: JSON.stringify(body),
    }),
  );
const payload = (data: unknown) => new Response(JSON.stringify({ code: 0, data }), { status: 200 });
const rateLimited = (status = 429) =>
  new Response(JSON.stringify({ code: status, msg: "terlalu banyak permintaan" }), { status });

beforeEach(() => {
  fetchCount = 0;
  accountStatus = "active";
  upstream = () => payload({ ok: true });
  globalThis.fetch = (async (input: any) => {
    const path = new URL(String(input)).pathname;
    // Shim kini memverifikasi JWT + status akun sebelum cache/forward;
    // panggilan auth/status itu tidak dihitung sebagai panggilan upstream.
    if (path === "/auth/v1/user") return Response.json({ id: "user-1" });
    if (path === "/rest/v1/profiles") return Response.json([{ status: accountStatus }]);
    fetchCount++;
    lastTarget = path;
    return upstream();
  }) as any;
});

test("options di-cache segar — panggilan ulang tidak menyentuh fungsi tujuan", async () => {
  const first = await call({ action: "options" });
  assert.equal(first.status, 200);
  assert.equal(fetchCount, 1);
  const second = await call({ action: "options" });
  assert.equal(second.status, 200);
  assert.equal(fetchCount, 1, "options kedua harus dilayani cache");
});

test("list di-cache per kunci — halaman berbeda tetap memanggil fungsi tujuan", async () => {
  await call({ action: "list", page_num: 11, page_size: 15, type: 2 });
  assert.equal(fetchCount, 1);
  await call({ action: "list", page_num: 11, page_size: 15, type: 2 });
  assert.equal(fetchCount, 1, "kunci list sama harus dilayani cache");
  await call({ action: "list", page_num: 12, page_size: 15, type: 2 });
  assert.equal(fetchCount, 2, "kunci list berbeda harus memanggil fungsi tujuan");
});

test("429 mengaktifkan cooldown; action non-cache membalas tanpa panggilan ulang", async () => {
  upstream = () => rateLimited();
  const first = await call({ action: "video_info", record_id: "r1" });
  assert.equal(first.status, 429);
  assert.equal((await first.json()).error, RATE_MSG);
  assert.equal(fetchCount, 1);
  const second = await call({ action: "video_info", record_id: "r1" });
  assert.equal(second.status, 429);
  assert.equal((await second.json()).error, RATE_MSG);
  assert.equal(fetchCount, 1, "selama cooldown tidak boleh ada panggilan baru");
});

test("action ber-cache menyajikan data stale lama selama cooldown", async () => {
  // `points` masih dalam cache segar dari panggilan pertama → lewati upstream.
  await call({ action: "points" });
  assert.equal(fetchCount, 1);
  const realNow = Date.now;
  try {
    // Usia cache70 detik (> fresh60s) → cache dianggap basi.
    Date.now = () => realNow() + 70_000;
    upstream = () => rateLimited();
    const limited = await call({ action: "points" });
    // Meski upstream membatasi, cache stale (≤5 menit) tetap disajikan.
    assert.equal(limited.status, 200);
    assert.deepEqual((await limited.json()).data, { ok: true });
    assert.equal(fetchCount, 2);
    // Cooldown aktif → panggilan berikutnya tidak menyentuh fungsi tujuan.
    const during = await call({ action: "points" });
    assert.equal(during.status, 200);
    assert.deepEqual((await during.json()).data, { ok: true });
    assert.equal(fetchCount, 2, "selama cooldown, stale disajikan tanpa panggilan");
  } finally {
    Date.now = realNow;
  }
});

test("pesan rate limit terdeteksi lewat isi teks walaupun status200", async () => {
  upstream = () =>
    new Response(JSON.stringify({ code: 0, msg: "terlalu banyak permintaan" }), { status: 200 });
  const first = await call({ action: "list", page_num: 33, page_size: 15, type: 1 });
  assert.equal(first.status, 429);
  assert.equal((await first.json()).error, RATE_MSG);
  const second = await call({ action: "list", page_num: 33, page_size: 15, type: 1 });
  assert.equal(second.status, 429);
  assert.equal(fetchCount, 1, "deteksi teks harus mengaktifkan cooldown yang sama");
});

test("legacy tools quarantine message is actionable without changing status or other errors", async () => {
  upstream = () => new Response(JSON.stringify({ error: "Belum ada akun MaxAdz aktif. Mintalah admin menambahkan akun di Admin Center → Provider." }), { status: 409 });
  const held = await call({ action: "upload" });
  assert.equal(held.status, 409);
  assert.match((await held.json()).error, /akun yang ditahan perlu dipulihkan admin/);
  upstream = () => new Response(JSON.stringify({ error: "Another conflict" }), { status: 409 });
  const other = await call({ action: "upload" });
  assert.deepEqual(await other.json(), { error: "Another conflict" });
});

test("429 pada aksi admin database diteruskan apa adanya tanpa label atau cooldown MaxAdz", async () => {
  const edgeError = { error: "Gateway database membatasi permintaan." };
  upstream = () => new Response(JSON.stringify(edgeError), { status: 429 });
  const first = await call({ action: "accounts" });
  assert.equal(first.status, 429);
  assert.deepEqual(await first.json(), edgeError);
  assert.equal(fetchCount, 1);

  upstream = () => payload({ accounts: [] });
  const retry = await call({ action: "accounts" });
  assert.equal(retry.status, 200, "aksi accounts harus bisa langsung mencoba lagi");
  assert.deepEqual((await retry.json()).data, { accounts: [] });
  assert.equal(fetchCount, 2, "429 database tidak boleh membuat cooldown provider");
});

test("teks rate-limit dari aksi admin database tidak diubah menjadi rate-limit MaxAdz", async () => {
  const edgeError = { error: "Too many requests at database gateway." };
  upstream = () => new Response(JSON.stringify(edgeError), { status: 200 });
  const res = await call({ action: "accounts" });
  assert.equal(res.status, 200);
  assert.deepEqual(await res.json(), edgeError);
  assert.equal(fetchCount, 1);
});

test("aksi admin yang memanggil provider tetap mendapat penanganan rate-limit", async () => {
  upstream = () => rateLimited();
  const first = await call({ action: "create", email: "qa@example.test" });
  assert.equal(first.status, 429);
  assert.equal((await first.json()).error, RATE_MSG);
  assert.equal(fetchCount, 1);
  const retry = await call({ action: "create", email: "qa@example.test" });
  assert.equal(retry.status, 429);
  assert.equal((await retry.json()).error, RATE_MSG);
  assert.equal(fetchCount, 1, "aksi create memang memanggil provider");
});

test("action gen melewati cooldown dan cache — polling tetap diteruskan", async () => {
  // `list` masih cooldown dari tes sebelumnya; gen harus tetap lewat.
  const res = await call({ action: "status", record_id: "rec-1" });
  assert.equal(res.status, 200);
  assert.deepEqual((await res.json()).data, { ok: true });
  assert.equal(fetchCount, 1, "gen selalu memanggil fungsi tujuan");
});

test("balance goes to dedicated function; verified zero and failures are not cached", async () => {
  upstream = () => new Response(JSON.stringify({ accounts: [{ id: 801, points: 0, ok: true }] }), { status: 200 });
  const verified = await call({ action: "balance", id: 801 });
  assert.equal(lastTarget, "/functions/v1/maxadz-balance");
  assert.equal((await verified.json()).accounts[0].points, 0);
  upstream = () => new Response(JSON.stringify({ accounts: [{ id: 801, points: null, ok: false, error: "provider offline" }], error: "provider offline" }), { status: 503 });
  const failed = await call({ action: "balance", id: 801 });
  assert.equal(failed.status, 503);
  assert.equal((await failed.json()).accounts[0].ok, false);
  assert.equal(fetchCount, 2, "balance must never be cached");
});

test("balance cooldown is isolated per account and preserves staff 403", async () => {
  upstream = () => rateLimited();
  assert.equal((await call({ action: "balance", id: 802 })).status, 429);
  assert.equal((await call({ action: "balance", id: 802 })).status, 429);
  assert.equal(fetchCount, 1);
  upstream = () => new Response(JSON.stringify({ error: "Hanya admin." }), { status: 403 });
  const other = await call({ action: "balance", id: 803 });
  assert.equal(other.status, 403);
  assert.equal((await other.json()).error, "Hanya admin.");
  assert.equal(fetchCount, 2);
});

test("account list and other admin actions still route to existing admin function", async () => {
  await call({ action: "accounts" });
  assert.equal(lastTarget, "/functions/v1/maxadz-admin");
  await call({ action: "set_active", id: 803, active: true });
  assert.equal(lastTarget, "/functions/v1/maxadz-admin");
});

test("tanpa token valid ditolak 401 sebelum cache/forward", async () => {
  const res = await handler!(
    new Request("https://database.test/functions/v1/maxadz", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action: "options" }),
    }),
  );
  assert.equal(res.status, 401);
  assert.equal(fetchCount, 0, "tidak boleh menyentuh fungsi tujuan");
});

test("akun banned ditolak 403 account_not_active, cache tidak disajikan", async () => {
  // Isi cache dulu sebagai user aktif.
  const warm = await call({ action: "template_categories" });
  assert.equal(warm.status, 200);
  assert.equal(fetchCount, 1);
  accountStatus = "banned";
  const res = await call({ action: "template_categories" });
  assert.equal(res.status, 403);
  assert.equal((await res.json()).error, "account_not_active");
  assert.equal(fetchCount, 1, "cache segar tidak boleh disajikan ke akun banned");
});
