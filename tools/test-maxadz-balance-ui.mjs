// Offline checks for Android balance wiring and preservation, no network/provider.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const admin = read('../app/src/main/java/com/flowgen/ai/account/AdminMaxAdzSection.kt');
const repo = read('../app/src/main/java/com/flowgen/ai/account/MaxAdzRepository.kt');
const state = read('../app/src/main/java/com/flowgen/ai/AdminListLoadState.kt');
const ui = read('../app/src/test/java/com/flowgen/ai/account/MaxAdzImportUiTest.kt');
const parsing = read('../app/src/test/java/com/flowgen/ai/account/MaxAdzAccountsParsingTest.kt');

test('single-account balance is parsed and embedded failure cannot masquerade as success', () => {
  assert.match(repo,/parseMaxAdzBalances\(call\(body, timeoutMs = 120_000\), id\)/);
  assert.match(repo,/optBoolean\("ok", false\) && error == null && value != null/);
  assert.match(repo,/if \(!row\.ok\) throw IllegalStateException/);
  assert.match(repo,/if \(topError != null\) throw IllegalStateException/);
  assert.match(repo,/if \(id <= 0\) throw/);
  assert.match(repo,/maxAdzVerifiedPoints/);
  assert.match(repo,/value\.trim\(\)\.matches/);
  assert.match(repo,/\.longValueExact\(\)/);
});

test('balance icon stays usable while list loads and only verified points are applied', () => {
  assert.match(admin,/\.testTag\("maxadz_balance_\$\{acc\.id\}"\)/);
  assert.match(admin,/\.clickable\(enabled = busyId == null\)/);
  assert.doesNotMatch(admin,/clickable\(enabled = !idBusy && !accountLoad\.loading\)/);
  assert.match(admin,/val points = checkBalance\(acc\.id\)/);
  assert.match(admin,/require\(points >= 0\)/);
  assert.match(admin,/accountLoad\.updateRows/);
  assert.match(admin,/it\.copy\(points = points\)/);
  assert.match(admin,/verifiedPoints = verifiedPoints \+ \(acc\.id to points\)/);
  assert.match(admin,/pending\[row\.id\]/);
  assert.match(admin,/reload\(\)/);
  assert.match(admin,/checkingBalanceId = null/);
  assert.match(state,/fun updateRows/);
});

test('failures are shown inline without clearing cached credit or held warnings', () => {
  assert.match(admin,/balanceFeedback = balanceFeedback \+ \(acc\.id to MaxAdzBalanceFeedback\(acc\.id, message, false\)\)/);
  assert.match(admin,/maxadz_balance_feedback_\$\{acc\.id\}/);
  assert.match(admin,/Saldo lama tidak diubah/);
  assert.match(admin,/if \(acc\.quarantined\)/);
  assert.match(admin,/acc\.lastError\.ifBlank/);
  assert.doesNotMatch(admin,/acc\.copy\(points = (?:0|null)/);
});

test('Android tests cover legacy embedded errors, zero, held warning and retry', () => {
  assert.match(parsing,/embeddedLegacyFailureIsNotSuccessEvenWithHttp200/);
  assert.match(parsing,/verifiedBalanceAcceptsNumericStringAndZero/);
  assert.match(parsing,/missingInvalidOrMismatchedBalanceCannotReplaceCachedPoints/);
  assert.match(ui,/balanceFailureKeepsCachedCreditAndHeldWarningAndCanRetry/);
  assert.match(ui,/verifiedZeroUpdatesImmediatelyWithoutClearingHeldStatus/);
  assert.match(ui,/balanceIconRemainsEnabledAfterListLoadAndQueuesAFreshReload/);
  assert.match(admin,/accountLoadMutex\.withLock/);
});
