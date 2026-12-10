# Legacy TikTok Accounts API replies (`connected-v1`)

As of v0.5.52 the default tool uses the separate [on-device browser/DOM mode](../../../docs/tiktok-browser-0.5.52.md), per the user’s revised requirement. This document describes the retained optional API integration, **not** prerequisites for browser mode. Existing API campaigns must be paused before switching modes. No cookie/scraping fallback was added to these API handlers.

**Implemented integration, initially disabled — not a claim of live TikTok approval.**
The v0.5.50 client and server implement official authorization, owned-post selection, comment polling, AI, manual reviewed replies and explicitly opted-in automatic replies. Deployment does **not** create/approve FLOWGEN's developer app, grant scopes, or connect an account. Until FLOWGEN configures its approved Accounts API app, Android displays the blocker and disables connection/sending. Do not substitute scraping, cookies, passwords, fabricated connection status or public test comments.

## FLOWGEN admin setup (once, not each user's developer app)

1. Obtain approval for the FLOWGEN TikTok for Business **Accounts API** developer app and the account permissions `video.list`, `comment.list`, `comment.list.manage` (Get Account Media, Get Business Comment, Manage Account Comment). App approval is external to this repository.
2. Register the exact TikTok account-holder redirect URL, including the final slash:
   `https://oipycbtmsvundgkxqmuk.supabase.co/functions/v1/tiktok-oauth/callback/`
   In **Admin Center → TikTok**, use **Salin URL** to copy the entire value, including its final slash. The underlined URL and **Buka URL** open it in a browser. This is a registration callback, not the login link; opening it directly without OAuth state can return an authorization error. Account authorization starts from **Tools → TikTok AI Reply → Hubungkan akun TikTok**.
3. Set the app logo; copy **TikTok account holder authorization URL** from **My Apps → App Detail → Basic Information**. Do not construct/guess an Advertiser OAuth or Login Kit URL. The adapter validates `https://www.tiktok.com/v2/auth/authorize[/]`, app identifier, callback and scopes, preserves the generated query, and adds random `state` plus `disable_auto_auth=1`. Unexpected URL formats are rejected for review rather than guessed.
4. **Admin Center → TikTok**: enter FLOWGEN App ID, write-only Secret and the copied URL; confirm actual approval; enable. Do not put secrets in Git, APK constants, chat, build logs, or callback URLs. Secret is encrypted server-side; admin read returns `secret_set`, never its value. The toggle is an administrator attestation, **not independent verification of TikTok approval**; every token response must still grant all three scopes.
5. A user connects through the official external browser, returns to FLOWGEN, loads their own posts, selects at most three, supplies product facts/model/tone/language and consent, then starts. Default is **review**. Automatic mode requires a second explicit public-send consent and facts. Connect/reauthorize always leaves the campaign paused. Users do not configure a developer app.
6. Conduct an owner-approved live acceptance test on an appropriate test account after access is granted. Nothing in the offline suite establishes live OAuth, approval, device redirects, inference quality or delivery.

Changing App ID while accounts exist is blocked. Admin OFF pauses all campaigns. Re-enabling does not silently restart them. A user may pause, reauthorize, disconnect and erase their connection's data. Disconnect first pauses, refuses while a lease is active, deletes local tokens/content/settings, then attempts remote revoke. If remote revocation is not confirmed, the UI directs the user to revoke FLOWGEN in TikTok settings. A network failure while disconnecting should be resolved by refreshing status, not assuming the remote grant vanished.

## Components and contracts

All new functions deploy with gateway `verify_jwt=false`; they **implement their own authorization**. Never rely on the publishable key as authentication.

| Function | Entry protection / purpose |
|---|---|
| `tiktok-oauth` | GET `/start/` and `/callback/` only; one-use state, browser cookie, pending encrypted credentials, opaque native completion ticket |
| `tiktok-admin` | Verified FLOWGEN bearer + DB owner/admin check; `admin_read`, `admin_save` |
| `tiktok-connect` | Verified FLOWGEN bearer; `status`, `connect_begin`, `connect_complete`, `posts`, `campaign_save`, `pause`, `request_sync`, `skip`, `disconnect` |
| `tiktok-dispatch` | Verified FLOWGEN bearer; `generate` (consent), `send` (review/confirmation), `reconcile` (read-only confirmation) |
| `tiktok-worker` | Hashed, one-use, two-minute scheduled ticket; owner/campaign resolved privately, bounded polling and at most one draft/send per run |
| `tiktok-reply-ai` | Server secret header only, plus DB owner/lease/job validation; shared Cloudflare allowlist/quota and conservative safety classification |
| existing `tiktok-ai-reply` | Backward-compatible `models` / `draft` only; never sends; drafting code shared in `_shared/tiktok-draft.ts` |

The service-only `public.tiktok_runtime(text,uuid,jsonb)` RPC owns all connection state; `public.claim_tiktok_worker_ticket(text)` privately resolves and atomically consumes scheduled tickets. `anon`/`authenticated` cannot execute either or access any private tables, even with guessed IDs. Public handlers derive user identity from `/auth/v1/user`, never request data. The worker ignores caller-supplied user/connection IDs and resolves them solely from the ticket. No subscription gate: this remains a free Tool.

## OAuth and token handling

- 256-bit random states, browser secrets, native proofs and completion tickets; DB stores their SHA-256 hashes. State expires in ten minutes, browser initiation and callback are each single-use, pending entries are purged by cron.
- Native app sends only a proof **hash** at initiation; the raw proof stays in its account-keyed ViewModel. Callback requires the initiating HttpOnly/Secure/SameSite=Lax cookie. It exchanges the short-lived `auth_code` (also accepts the `code` callback spelling documented for Creator authorization), validates scopes, stores encrypted pending token data, and redirects with only an opaque ticket. Authenticated native completion requires the ticket **and separate device proof**. A shared initiation link cannot silently connect a victim's TikTok account to the initiator's FLOWGEN account. Process death loses the proof: restart authorization, never weaken this check.
- Access/refresh tokens and app Secret use `pgcrypto` AES-256 encryption with a key generated inside Supabase Vault. Only server service RPCs decrypt. Android never receives TikTok access/refresh tokens or app Secret readback.
- One connected TikTok account per FLOWGEN user, and one FLOWGEN owner per TikTok app-scoped `open_id`. Selecting a different account requires disconnecting the old one.
- Refresh is serialized by the connection lease, before token expiry, with rotating access **and** refresh tokens persisted together. A changed account identity, missing scope, expired token or failed refresh stops automation and requests reauthorization. Exact refresh parameters follow the official parameter table (no invented `redirect_uri` parameter despite an inconsistent introductory sentence).
- Provider requests use fixed HTTPS hosts, `Access-Token` in headers, explicit timeouts and `redirect: error`. No token or conversation context is put in an authorization URL. Upstream error bodies/prompts/tokens are not logged or reflected.

## Delivery, limits and reconciliation

- Uses `/business/video/list/` and `/business/comment/list/`, checking the server-held `open_id`, selected owned IDs, visibility, parent status, owner flag and latest text. Never trusts caller account/token/comment text or an arbitrary post URL.
- Polling, **not webhooks**, is used in this release. A cron tick every minute schedules at most three due connections, normally at least five minutes apart (can be later under load/errors). A user's explicit `request_sync`, limited to once per minute, can move the due time forward but cannot bypass tickets, leases or send budgets. Only one unconsumed ticket per connection is allowed. Up to two pages × 30 newest comments per selected post per run. This bounded scan is deliberately disclosed; busy posts can have missed comments. API ordering after 500 comments is not guaranteed chronologically, so this is not an exhaustive archival synchronizer. Backoff is 30 minutes on relevant upstream/AI failures.
- Scheduled invocations carry **only an opaque 256-bit ticket** in the body, no reusable worker key or user/account IDs. The private table stores its hash, owner, connection, app/campaign revisions and two-minute expiry. A service-only atomic DELETE resolves/consumes it once; pause, disable, expiry, changed rules/app or disconnect invalidates it. The worker never accepts the old secret header, ignores supplied account IDs, and returns only a generic receipt/error, not comment/job data. Reading a ticket cannot select a different campaign or authorize more than its already-scheduled work; replay cannot run it again. This protocol does not prevent a privileged queue reader/writer from disrupting scheduling.
- At most 100 pending queued/review comments per connection; up to one job gets AI per run. **Auto mode only accepts comments created after the latest Start/settings save**. Prior queued work is moved to human review when settings/revision change. Existing owner comments, replies, hidden/deleted/changed comments are not auto-targets.
- Sensitive input takes the human-review path without inference. Other AI requests must emit explicit boolean `auto_safe: true` **and** pass a separate conservative sensitive-input/output/facts gate. Missing/ambiguous classifications stay in review. LLM and keyword gates are fallible; use review mode for sensitive use cases and inspect output quality before enabling auto. No hard guarantee of factual correctness is claimed.
- AI shares the existing active-model allowlist and counters: 4/minute and 60/day/user, 1,200/day/project, UTC reset. Admitted provider failures count. No automatic model fallback or paid test calls.
- Public sends: configurable 1–30 attempts/day/user, at least two minutes apart, 300 Unicode code points editorial cap; identical normalized text across the last 24 hours is blocked. Budget reservations include failed/uncertain sends and survive disconnect/reconnect. Non-content anti-abuse counters remain until the FLOWGEN account is deleted.
- Immediately before admission, re-fetch current comment plus owner replies (up to three pages × 30). Incomplete pagination, existing owner reply or unavailable/changed comment blocks sending. Then a row-locked RPC rechecks ownership, lease, current app/campaign status, selected post, consent mode, rules revision, cutoff and daily budget, and transitions the unique comment job to `sending` **before** the API write. Pause cannot recall a request already admitted/started.
- No provider idempotency guarantee is assumed. Network timeouts, 5xx, malformed success responses or a crash after admission produce `uncertain`; **never automatic resend**. A new lease quarantines an abandoned `sending` job. Manual reconciliation only marks `sent` when an owner reply with matching text/time is found; otherwise it stays uncertain, with instructions to check TikTok. A valid nonzero TikTok application rejection is `failed` and may only be retried after manual review. `sent` means API confirmation, not guaranteed visibility or moderation acceptance.

## Privacy and retention

Connected mode stores selected captions, settings and explicit start/auto-consent timestamps, comment text, draft, status and provider reply ID in private RLS-protected server tables. Text content is purged after 30 days (unprocessed old jobs become skipped); minimal IDs/state remain for deduplication until disconnect. Disconnect cascades posts/jobs/settings and encrypted credentials. Usage counters remain for anti-abuse. No public commenter profile identifiers or avatars are retained. Android shows the latest 100 records; it does not persist connected history to a local file. The optional **manual drafting tool** retains its separate, opt-in encrypted local history and does not store its comment/draft contents on the server.

## Deployment and tests

Prerequisites: existing `tiktok_reply_limits` migration and Cloudflare provider configuration; Supabase extensions `pgcrypto`, Vault, `pg_cron`, `pg_net`. Apply these migrations once, in order:

1. `20261210003000_tiktok_connected_reply.sql`: internal Vault keys, private RLS tables, service-only runtime and disabled-until-configured scheduler.
2. `20261210004000_tiktok_network_privacy.sql`: attempts to revoke client-role access to pg_net queue/response tables while retaining service access. **This succeeds only with grant-owner privileges.** Production readback found hosted `supabase_admin` PUBLIC grants unchanged after postgres executed it; a successful migration response is not proof that extension ACLs changed.
3. `20261210005000_tiktok_worker_tickets.sql`: required independent protection. Replaces scheduled worker-secret/owner payloads with private revision-bound, one-use tickets; retires the old dedicated Vault worker key. Deploy the ticket-aware `tiktok-worker` alongside it. This is backend-only; v0.5.50 Android does not change.

Do not reapply these or historical checkout/free-flow/quota migrations if already installed. Deploy all six new standalone bundles on first install; keep the existing draft endpoint compatible. Bundles are intentionally ≤15,000 bytes each. After the initial rollout, the ticket upgrade changes only the worker protocol; other public endpoint contracts stay compatible.

pg_net is **not a secret store**. The ticket protocol is safe from reusable-credential/owner-ID disclosure even when its queue is readable, but it does not revoke hosted extension grants or prevent queue deletion/delay. Keep `net` out of client-facing exposed schemas and work with the platform owner to restrict those grants. Do not infer that this TikTok-specific mitigation secures unrelated pg_net workflows or their retained payloads; review them separately.

```bash
npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
node tools/test-tiktok-connected.mjs
node tools/test-tiktok-reply-limits.mjs
node --experimental-strip-types --test supabase/functions/tiktok-connect/integration.test.ts supabase/functions/tiktok-ai-reply/index.test.ts
bash tools/build-tiktok-connected.sh
bash tools/build-tiktok-reply.sh
TIKTOK_CONNECTED_BUNDLES="$PWD/.cache" node --experimental-strip-types --test supabase/functions/tiktok-connect/integration.test.ts
TIKTOK_REPLY_BUNDLE="$PWD/.cache/tiktok-ai-reply.mjs" node --experimental-strip-types --test supabase/functions/tiktok-ai-reply/index.test.ts
```

SQL tests use isolated PostgreSQL fixtures and **stub Vault/pgcrypto/cron/pg_net boundaries**; they validate state/ownership/RLS/budgets and ticket expiry/replay/revision binding even with a readable queue, not encryption implementation or live scheduler concurrency. HTTP tests replace every fetch and cover source plus exact bundles. Android policy tests run in CI. Safe live smoke tests only exercise unauthorized requests, invalid OAuth state, migration permissions, disabled readiness and encryption roundtrip of a harmless local string; do not print secrets or invoke public comments/paid inference. pg_net follows redirects and reports `Unsupported protocol` for a callback's `flowgen://` handoff, so it cannot establish native redirect behavior. Real-device OAuth, external approvals and owner-approved delivery remain separate live acceptance requirements.

## Official references reviewed

- [Accounts authorization](https://business-api.tiktok.com/portal/docs/accounts-api-authorization/v1.3) and [Creator callback spelling](https://business-api.tiktok.com/portal/docs/get-authorization-from-creators/v1.3).
- [Token exchange, refresh and revoke](https://business-api.tiktok.com/portal/docs/accounts-api-authentication/v1.3).
- [Owned posts, filters and cursor](https://business-api.tiktok.com/portal/docs/get-post-data-of-a-tiktok-account/v1.3).
- [Comments, public/owner/parent fields and ordering caveat](https://business-api.tiktok.com/portal/docs/get-comments-on-an-owned-video/v1.3).
- [Reply listing](https://business-api.tiktok.com/portal/docs/get-all-replies-to-a-comment/v1.3) and [reply creation](https://business-api.tiktok.com/portal/docs/reply-to-an-existing-comment-on-an-owned-video/v1.3).

The upstream reply limit is 1,200 characters per the current endpoint documentation; FLOWGEN deliberately limits replies to 300. No unverified webhook endpoint/signature scheme or guessed upstream numeric rate limit is implemented.
