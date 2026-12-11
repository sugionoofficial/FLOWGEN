# Admin Center → Langganan: loading repair (0.5.57 / 170)

## Findings and limits of the diagnosis

Two separate issues were found while investigating an apparently empty section:

1. The current Admin Center opened **Pembayaran / Menunggu**, not the package
   manager. That filter may legitimately have no entries even when packages and
   reviewed payments exist. Read-only production diagnostics confirmed that the
   payment RPC returned an array and that active packages were present. A zero
   pending count is not a failed package request.
2. `admin_list_subscription_accounts()` failed with PostgreSQL **42804**. Its
   declared `email text` result conflicted with the hosted `auth.users.email`
   column (`varchar(255)`); `coalesce(email, '')` does not change that type.
   The offline fixture now uses the real hosted type and reproduces the old
   column-2 failure before applying the repair.

The account RPC is used by the separate subscription-control repository, **not**
by the current Admin Center payment queue. Repairing it is not proof that it was
responsible for every blank-screen report. No authenticated device/network trace
was available, so an individual phone's session/network state is not diagnosed
from database metadata alone.

## Changes

- Open **Paket** first; retain clearly separated Pembayaran and Rekening tabs.
  Remember the selected subtab through saved-state restoration, and allow the
  tab row to scroll on narrow displays.
- Give the nested content and plan list explicit bounded width/height. Package
  rows remain scrollable rather than pushing later content outside the viewport.
- Show initial loading text/progress before any result; only show zero/empty
  after a successful array response. Report errors with retry instead of
  conflating them with an empty list. A failed refresh keeps and labels the last
  successful snapshot. Coalesce concurrent refresh taps; propagate cancellation
  when the tab is disposed rather than reporting a false load failure.
- Explain the empty payment filter, offer a link back to packages and to existing
  review history. Rename the history filter to **Riwayat verifikasi**: the
  existing RPC intentionally excludes unfinished checkout drafts/cancellations.
- Cast all declared text columns explicitly in the account-list RPC. Preserve
  the existing role check, grants, result fields and selection behavior. Do not
  change subscription status, prices, expiry, payment rows or bank settings.
- Stop logging account response bodies; malformed account responses receive a
  fixed diagnostic rather than showing raw customer data. A missing JSON body
  on a dashboard/list GET is an error, not a successful empty list.

## Validation

`tools/test-subscriptions.mjs` uses isolated PGlite and synthetic users, plans,
proofs and recipients. It verifies the pre-fix 42804 failure, fixed typed results,
Owner/Admin authorization, ordinary-user/anonymous/revoked-role rejection,
nullable email handling, read-only preservation, and the distinction between
packages, pending payments and reviewed history. Existing checkout, proof RLS,
idempotent review, pricing, renewal and free-access tests remain in the suite.

Android JVM tests run in CI:

- `AdminListLoadStateTest`: unknown/empty/error, fallback messages, retry and
  stale-data handling, concurrent refresh suppression, snapshot copies and
  cancellation.
- `AdminSubscriptionUiTest`: actual Compose rendering with injected synthetic
  read functions; default package navigation, empty-queue links, reviewed
  history, loading, error/retry, stale data, narrow bounded scrolling and saved
  subtab restoration. They never fetch private proofs or submit a review.

The workflow requires non-skipped passing XML reports for both new JVM suites as
well as the existing Google Flow regressions. Local SQL checks do not substitute
for Android compilation or the CI Compose tests.

## Deployment / device checklist

1. Apply `20261210010000_admin_subscription_read_contract.sql` through the
   authorized migration connection after regression checks. Verify the live
   function-body digest, grants and aggregate read result without exporting
   customer emails or auth/session data. This is a read-function migration only.
2. Publish the signed 0.5.57 APK after exact-head CI passes; update OTA only once
   the new asset, digest and tag target are verified. Do not modify prior APK
   assets, release notes or tags.
3. On an authenticated Owner/Admin device, open Admin Center → Langganan:
   packages should be the initial view. Check a slow/offline load, manual retry,
   list scrolling, and the payment/history and bank-configuration tabs.
4. Check that an ordinary account still cannot access admin data or approve a
   payment. Do not approve a real payment merely as a test.

No production payment approval, subscription activation, bank-setting change,
provider login, MaxAdz-import retry, or paid generation is needed for this repair.
The previously halted MaxAdz import is unrelated and must remain halted.
