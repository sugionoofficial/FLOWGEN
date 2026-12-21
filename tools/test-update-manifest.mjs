// Offline regression: update/update.json must always point at ITS OWN version's
// release asset. A manifest that advertises version N while apkUrl points at
// release N-1 traps every user in an un-winnable update loop (the in-app
// installer happily installs the old APK again and the dialog reappears).
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const manifest = JSON.parse(
  readFileSync(new URL("../update/update.json", import.meta.url), "utf8"),
);
const gradle = readFileSync(
  new URL("../app/build.gradle.kts", import.meta.url),
  "utf8",
);

test("manifest version fields are sane", () => {
  assert.ok(Number.isInteger(manifest.versionCode) && manifest.versionCode > 0);
  assert.match(String(manifest.versionName), /^\d+\.\d+\.\d+$/);
  assert.ok(String(manifest.releaseNotes ?? "").trim().length > 20, "releaseNotes harus ada");
  assert.ok(typeof manifest.forceUpdate === "boolean");
});

test("manifest version matches app/build.gradle.kts", () => {
  const code = /versionCode = (\d+)/.exec(gradle)?.[1];
  const name = /versionName = "([^"]+)"/.exec(gradle)?.[1];
  assert.ok(code && name, "versionCode/versionName harus ada di build.gradle.kts");
  assert.equal(manifest.versionCode, Number(code), "versionCode manifest ≠ gradle");
  assert.equal(manifest.versionName, name, "versionName manifest ≠ gradle");
});

test("apkUrl and releaseUrl point at THIS version's release", () => {
  const v = manifest.versionName;
  assert.equal(
    manifest.apkUrl,
    `https://github.com/sugionoofficial/FLOWGEN/releases/download/v${v}/flowgen-${v}.apk`,
    "apkUrl harus menunjuk aset rilis versinya sendiri (bukan versi lama)",
  );
  assert.equal(
    manifest.releaseUrl,
    `https://github.com/sugionoofficial/FLOWGEN/releases/tag/v${v}`,
    "releaseUrl harus menunjuk tag versinya sendiri",
  );
});

test("sha256 kosong (pra-rilis) atau hex 64 karakter", () => {
  const sha = String(manifest.sha256 ?? "");
  assert.ok(
    sha === "" || /^[0-9a-f]{64}$/.test(sha),
    "sha256 harus kosong atau 64 hex",
  );
});
