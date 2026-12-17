// Static Android wiring for held MaxAdz accounts; no network or real accounts.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const admin = read('../app/src/main/java/com/flowgen/ai/account/AdminMaxAdzSection.kt');
const repo = read('../app/src/main/java/com/flowgen/ai/account/MaxAdzRepository.kt');
const migration = read('../supabase/migrations/20261216020000_maxadz_record_recovery.sql');

test('held accounts are not displayed as active and expose explicit recovery', () => {
  assert.match(repo,/val quarantined: Boolean get\(\) = status\.equals\("submit_unknown"/);
  assert.match(repo,/val ready: Boolean get\(\) = isActive && status\.equals\("active"/);
  assert.match(admin,/if \(acc\.quarantined\) "DITAHAN" else "AKTIF"/);
  assert.match(admin,/PULIHKAN AKUN/);
  assert.match(admin,/maxadz_recover_\$\{acc\.id\}/);
  assert.match(admin,/recoveryAccount = acc/);
});

test('recovery dialog requires an explicit checkbox and calls staff RPC with consent', () => {
  assert.match(admin,/var checked by remember\(account\.id\)/);
  assert.match(admin,/maxadz_recovery_consent/);
  assert.match(admin,/enabled = checked/);
  assert.match(admin,/recoverAccount\(account\.id, true\)/);
  assert.match(repo,/suspend fun recover\(id: Int, consent: Boolean\)/);
  assert.match(repo,/require\(consent\)/);
  assert.match(repo,/\.put\("p_id", id\)\.put\("p_confirm", consent\)/);
  assert.match(repo,/staffRpc\("maxadz_admin_recover", body\)/);
  assert.match(repo,/optBoolean\("ok", false\)/);
  assert.doesNotMatch(repo,/maxadz_admin_recover[\s\S]{0,100}\.put\("(?:password|access_token|refresh_token)"/);
});

test('history privilege and recovery migration never auto-clears existing accounts', () => {
  assert.match(migration,/grant select, insert, update on public\.maxadz_records to service_role/);
  assert.match(migration,/grant usage, select on sequence public\.maxadz_records_id_seq to service_role/);
  assert.match(migration,/private\.has_staff_role\(\)/);
  assert.match(migration,/p_confirm is distinct from true/);
  assert.match(migration,/a\.status <> 'submit_unknown'/);
  assert.match(migration,/for update/);
  assert.match(migration,/maxadz_generation_leases/);
  assert.doesNotMatch(migration,/update public\.maxadz_accounts[\s\S]*?where status\s*=/i);
});
