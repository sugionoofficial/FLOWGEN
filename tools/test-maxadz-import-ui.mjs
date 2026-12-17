// Static wiring/order regression for environments without Android SDK; Compose and Kotlin tests cover behavior.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const admin = read('../app/src/main/java/com/flowgen/ai/account/AdminMaxAdzSection.kt');
const panel = read('../app/src/main/java/com/flowgen/ai/account/MaxAdzImportPanel.kt');
const repo = read('../app/src/main/java/com/flowgen/ai/account/MaxAdzRepository.kt');
const model = read('../app/src/main/java/com/flowgen/ai/account/MaxAdzImport.kt');
const migration = read('../supabase/migrations/20261216010000_maxadz_import_admin.sql');

function ordered(source, markers) {
  let last = -1;
  for (const marker of markers) {
    const index = source.indexOf(marker, last + 1);
    assert.ok(index > last, `missing/out of order: ${marker}`);
    last = index;
  }
}

test('manual form has modes first, then email, then password in all modes', () => {
  ordered(admin,['MzChip("LOGIN"','MzChip("DAFTAR"','MzChip("LUPA PASSWORD"','value = email','value = password']);
  const reset = admin.slice(admin.indexOf('else -> {', admin.indexOf('"register" ->')));
  ordered(reset,['value = password','value = code']);
  assert.doesNotMatch(admin,/ISI EMAIL DULU UNTUK LOGIN DI SITUS/);
  assert.match(admin,/if \(email\.isNotBlank\(\)\) \{[\s\S]*?LOGIN DI SITUS RESMI MAXADZ/);
  assert.match(admin,/sandi tidak dikirim ke Supabase lewat cara ini/);
});

test('upload button is exposed in MaxAdz and uses a document picker', () => {
  assert.match(admin,/MaxAdzBulkImportPanel\(visible = expanded/);
  assert.match(panel,/UPLOAD CSV • IMPOR AKUN MASAL/);
  assert.match(panel,/ActivityResultContracts\.OpenDocument/);
  assert.match(panel,/readMaxAdzImportFile\(context, uri\)/);
  assert.match(panel,/maxadz_import_open/);
  assert.match(panel,/maxadz_import_consent/);
  assert.match(panel,/MULAI IMPOR/);
});

test('Android import is consent-gated and uses staff RPCs without credentials', () => {
  assert.match(panel,/rows\.isNotEmpty\(\) && sourceId != null && matching\.any/);
  assert.match(panel,/consent && !starting && !reading/);
  assert.match(repo,/maxadz_import_admin_sources/);
  assert.match(repo,/maxadz_import_admin_start/);
  assert.match(repo,/maxadz_import_admin_status/);
  assert.match(repo,/\.put\("p_confirm", consent\)/);
  assert.match(repo,/\/rest\/v1\/rpc\//);
  assert.match(model,/\.put\("email", row\.email\)\.put\("reported_credits", row\.reportedCredits\)/);
  assert.doesNotMatch(model,/\.put\("(?:password|access_token|refresh_token)"/);
  assert.match(migration,/private\.has_staff_role\(\)/);
  assert.match(migration,/p_confirm is distinct from true/);
  assert.match(migration,/already_staged/);
  assert.match(migration,/never dispatch\/revive a halted import/);
});
