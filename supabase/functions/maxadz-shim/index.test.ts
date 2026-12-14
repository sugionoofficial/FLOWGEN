// Offline tests for the shim's anti-rate-limit cache & cooldown policy.
// Every fetch is mocked. No provider calls, credentials, sessions or credits.
import { test, beforeEach } from "node:test";
import assert from "node:assert/strict";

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
await import("./index.ts");
assert.ok(handler, "Deno.serve harus terpanggil saat modul dimuat");

let fetchCount: number;
let upstream: () => Response;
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
  upstream = () => payload({ ok: true });
  globalThis.fetch = (async () => {
    fetchCount++;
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
