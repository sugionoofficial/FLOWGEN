# Verified import of existing MaxAdz accounts

This is a backend-only addition to the existing Owner/Admin shared provider pool.
It does **not** create Supabase Auth users, register provider accounts, change
passwords, send OTPs, or submit a paid generation. The existing APK already lists
and consumes `public.maxadz_accounts`; no APK version/OTA change is needed solely
to add verified accounts.

## Consent and input

A privileged operator stages a finite list of 1–200 unique email identifiers and
**reported** credit snapshots, together with a source account ID. Staging requires
prior owner consent to reuse that account's existing stored password. Every
already-present account in the list must have the same nonempty password, and the
source must itself be in the list and stored as active. These checks run inside
PostgreSQL; do not select/export password or token values to perform an import.

Email case/outer whitespace is normalized; `+` aliases remain distinct. Input
lists, operational job IDs, and results belong in private operator storage, not
Git or PR descriptions. The source manifest is deduplicated/idempotent independent
of row order. Only one unfinished import can be staged at a time. Identical
replays return the prior job rather than attempting logins again.

## State and credential boundaries

- `private.maxadz_import_jobs` / `private.maxadz_import_entries` have RLS and no
  client access. Public RPCs `maxadz_import_stage`, `maxadz_import_dispatch`,
  `maxadz_import_claim`, and `maxadz_import_complete` grant execution only to
  `service_role` (and their database owner).
- Staging writes no provider account. Existing rows are skipped, never upserted.
  Private salted fingerprints support aggregate before/after preservation checks
  without returning their password/token values.
- Dispatch queues **only** a random, one-use, five-minute ticket to the fixed
  `maxadz-import-worker` URL. No email, password, access/refresh token, reusable
  worker key, or service key is placed in `pg_net`, whose hosted extension-owned
  ACLs must not be assumed private. A stolen ticket can at most trigger the
  already-authorized frozen target, not choose another target or read credentials.
- The worker has `verify_jwt=false` because it redeems the opaque ticket through a
  service-only RPC. Invalid/expired/replayed tickets cause no provider request.
  Claim consumes a ticket atomically and grants a two-minute exclusive lease for
  one entry. Accounts added by another admin after staging are skipped before
  login where observed, and checked again before saving.
- A claim returns one email and the authorized password **only to Edge backend
  memory** over the service RPC. Credential-bearing RPC responses must never be
  called from an operator console or put into logs/diagnostics.
- Worker HTTP requests are restricted to fixed provider login and balance paths.
  Credentials travel in an HTTPS login body or Authorization header, never in URL
  query parameters. Redirects are rejected. Public responses/errors contain only
  fixed codes/booleans/counts; upstream and database error bodies are not echoed.
- Each new email gets at most one login attempt. Live login **and** a valid live
  balance are mandatory before inserting. Positive balance enables the account;
  zero balance is saved disabled. Reported credits are audit data, not activation
  evidence. Tokens/passwords of existing accounts are never overwritten.
- A short table-level write lock during completion preserves the deduplication
  check against legacy admin writes. This supports the observed hosted
  active-only `lower(email)` unique index as well as the older local
  `UNIQUE(email)` schema, without changing existing table constraints/defaults.

This retains the current pool's ordinary text credential storage under server-side
access control. **RLS is not application-level encryption.** This change does not
claim to encrypt the existing credential columns.

## Bounded execution and failures

Worker requests have finite timeouts; a two-second pause follows each login/balance
attempt before saving/scheduling the next entry. The entire approved job expires
after one hour. Rate limiting or CAPTCHA/OTP/verification challenges halt the job
immediately; three consecutive other failures also halt it. There is no automatic
retry, alternative password, challenge bypass, proxy rotation, or follow-up
registration/reset/generation action.

An expired in-flight lease becomes `unknown`/halted when dispatch is checked, not
replayed. An uncertain database save is reported as unconfirmed. Do not claim
that a failed, pending, unknown, or no-credit entry is available for generation.
Source password/activation changes invalidate the lease's save. Inspect aggregate
state only; do not query credential-bearing claim results to debug a failure.

There is no persistent cron/watch loop. Each successful completion queues at most
one successor, and completed/halted jobs stop. Operator monitoring may check
`maxadz_import_dispatch` to finalize an expired lease; this never retries an
already-claimed entry. Do not manually reset `attempts`, revive a halted job, or
extend its expiry to get around a provider restriction.

## Deployment and operational sequence

1. Run both SQL schema variants and worker tests below; review CI on the exact
   source revision. Keep the trusted manifest outside source control.
2. Apply `supabase/migrations/20261210006000_maxadz_verified_import.sql` using an
   authorized migration connection. Deploy the single-file
   `supabase/functions/maxadz-import-worker/index.ts` as `maxadz-import-worker`,
   with JWT verification disabled and the standard Supabase service environment.
   No additional secret value is required from the owner.
3. Through the authorized database/service connection, stage the approved
   `{email, reported_credits}` manifest with its eligible source ID. Check total,
   existing, pending, and an aggregate manifest digest before dispatching.
4. Dispatch once; monitor state/counts/result codes and response **status** only.
   Do not export request queue bodies, claim results, raw HTTP error bodies, or
   provider sessions. On a terminal challenge/rate limit, stop and report it.
5. Audit imported/disabled/failed/pending/unknown counts, verified credits, and
   aggregate preservation of existing rows. State reported vs verified credits
   separately. The APK's Admin Center → Provider → MaxAdz uses the same pool;
   a successful backend verification is not a device or paid-generation test.

The source PR may merge independently of an import being blocked by the provider;
report that operational outcome honestly. Keep existing published APK/tag/OTA
bytes immutable for this backend-only task.

## Offline regressions

```sh
npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
node tools/test-maxadz-import.mjs
node tools/test-maxadz-import.mjs --hosted-schema
node --experimental-strip-types --test supabase/functions/maxadz-import-worker/index.test.ts
node --experimental-strip-types --test supabase/functions/_shared/maxadz-params.test.ts supabase/functions/maxadz-gen/index.test.ts
```

The SQL suites use isolated PGlite with a stubbed `pg_net` queue, synthetic
credentials, and a full-size synthetic manifest. Worker tests mock every HTTP
request. They perform no provider access, credential extraction, live imports,
or paid generation. CI runs both schema variants and the worker suite before the
Android build.
