// Offline tests for MaxAdz session-token encryption. Synthetic values only.
import { test } from "node:test";
import assert from "node:assert/strict";
import {
  decryptMaxAdzToken,
  encryptedMaxAdzTokenFields,
  encryptMaxAdzToken,
  resolveMaxAdzAccessToken,
  resolveMaxAdzRefreshToken,
} from "./maxadz-token.ts";

const KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(11)));
const OTHER_KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(13)));

test("enkripsi-dekripsi access/refresh dan ciphertext tidak memuat plaintext", async () => {
  const fields = await encryptedMaxAdzTokenFields("synthetic-access", "synthetic-refresh", KEY);
  assert.match(fields.access_token_encrypted, /^enc:v1:/);
  assert.match(fields.refresh_token_encrypted, /^enc:v1:/);
  assert.ok(!fields.access_token_encrypted.includes("synthetic-access"));
  assert.equal(await resolveMaxAdzAccessToken(fields, KEY), "synthetic-access");
  assert.equal(await resolveMaxAdzRefreshToken(fields, KEY), "synthetic-refresh");
});

test("ciphertext access tidak bisa dipakai sebagai refresh (additionalData)", async () => {
  const stored = await encryptMaxAdzToken("synthetic-access", "access", KEY);
  await assert.rejects(decryptMaxAdzToken(stored, "refresh", KEY), /tidak bisa didekripsi/);
});

test("IV acak, kunci salah ditolak, kosong tetap kosong", async () => {
  const a = await encryptMaxAdzToken("same", "access", KEY);
  const b = await encryptMaxAdzToken("same", "access", KEY);
  assert.notEqual(a, b);
  await assert.rejects(decryptMaxAdzToken(a, "access", OTHER_KEY), /tidak bisa didekripsi/);
  assert.equal(await encryptMaxAdzToken("", "access", KEY), "");
  assert.deepEqual(await encryptedMaxAdzTokenFields("a", null, KEY).then(async (f) => [await decryptMaxAdzToken(f.access_token_encrypted, "access", KEY), f.refresh_token_encrypted]), ["a", ""]);
});

test("resolve jatuh ke plaintext lama hanya selama transisi", async () => {
  assert.equal(await resolveMaxAdzAccessToken({ access_token: "legacy-access" }, KEY), "legacy-access");
  assert.equal(await resolveMaxAdzRefreshToken({ refresh_token: "legacy-refresh" }, KEY), "legacy-refresh");
  assert.equal(await resolveMaxAdzAccessToken({}, KEY), "");
});

test("kunci hilang/tidak valid gagal keras", async () => {
  await assert.rejects(encryptMaxAdzToken("x", "access", ""), /belum terpasang/);
  await assert.rejects(encryptMaxAdzToken("x", "access", btoa("short")), /tidak valid/);
});
