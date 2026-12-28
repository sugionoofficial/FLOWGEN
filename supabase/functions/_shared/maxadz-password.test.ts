// Offline tests for MaxAdz password encryption. Synthetic key/password only.
import { test } from "node:test";
import assert from "node:assert/strict";
import {
  decryptMaxAdzPassword,
  encryptedMaxAdzPasswordFields,
  encryptMaxAdzPassword,
  maxAdzPasswordFingerprint,
  resolveMaxAdzPassword,
} from "./maxadz-password.ts";

// 32 byte kunci sintetis khusus test (bukan kunci produksi).
const KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(7)));
const OTHER_KEY = btoa(String.fromCharCode(...new Uint8Array(32).fill(9)));

test("enkripsi-dekripsi bolak-balik dan ciphertext tidak memuat plaintext", async () => {
  const stored = await encryptMaxAdzPassword("synthetic-pool-password", KEY);
  assert.match(stored, /^enc:v1:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$/);
  assert.ok(!stored.includes("synthetic-pool-password"));
  assert.equal(await decryptMaxAdzPassword(stored, KEY), "synthetic-pool-password");
});

test("IV acak: password sama menghasilkan ciphertext berbeda", async () => {
  const a = await encryptMaxAdzPassword("same-password", KEY);
  const b = await encryptMaxAdzPassword("same-password", KEY);
  assert.notEqual(a, b);
  assert.equal(await decryptMaxAdzPassword(a, KEY), "same-password");
  assert.equal(await decryptMaxAdzPassword(b, KEY), "same-password");
});

test("kunci salah dan ciphertext rusak ditolak tanpa membocorkan nilai", async () => {
  const stored = await encryptMaxAdzPassword("synthetic-pool-password", KEY);
  await assert.rejects(decryptMaxAdzPassword(stored, OTHER_KEY), /tidak bisa didekripsi/);
  await assert.rejects(decryptMaxAdzPassword("enc:v1:rusak", KEY), /rusak/);
});

test("kosong tetap kosong; plaintext lama diteruskan apa adanya (transisi)", async () => {
  assert.equal(await encryptMaxAdzPassword("", KEY), "");
  assert.equal(await decryptMaxAdzPassword("", KEY), "");
  assert.equal(await decryptMaxAdzPassword(null, KEY), "");
  assert.equal(await decryptMaxAdzPassword("legacy-plain", KEY), "legacy-plain");
});

test("fingerprint stabil untuk password sama, beda untuk password/kunci beda", async () => {
  const a = await maxAdzPasswordFingerprint("same-password", KEY);
  assert.equal(a, await maxAdzPasswordFingerprint("same-password", KEY));
  assert.match(a, /^[0-9a-f]{64}$/);
  assert.notEqual(a, await maxAdzPasswordFingerprint("other-password", KEY));
  assert.notEqual(a, await maxAdzPasswordFingerprint("same-password", OTHER_KEY));
  assert.equal(await maxAdzPasswordFingerprint("", KEY), "");
});

test("fields tulis selalu terenkripsi dan resolve mengutamakan kolom terenkripsi", async () => {
  const fields = await encryptedMaxAdzPasswordFields("synthetic-pool-password", KEY);
  assert.ok(fields.password_encrypted.startsWith("enc:v1:"));
  assert.match(fields.password_fingerprint, /^[0-9a-f]{64}$/);
  assert.equal(
    await resolveMaxAdzPassword({ ...fields, password: "legacy-plain" }, KEY),
    "synthetic-pool-password",
  );
  assert.equal(
    await resolveMaxAdzPassword({ password_encrypted: "", password: "legacy-plain" }, KEY),
    "legacy-plain",
  );
  assert.equal(await resolveMaxAdzPassword({}, KEY), "");
});

test("kunci hilang/tidak valid gagal keras, bukan plaintext diam-diam", async () => {
  await assert.rejects(encryptMaxAdzPassword("x", ""), /belum terpasang/);
  await assert.rejects(encryptMaxAdzPassword("x", btoa("short")), /tidak valid/);
});
