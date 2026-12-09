# TikTok AI Reply — draft-only v1

This is a working AI drafting tool, **not a TikTok automation integration**. Only `models` and `draft` actions are implemented. No OAuth, scraping, login cookies, comment retrieval, posting, queue worker, or background automation is enabled. Android labels all output as a draft and requires review before copying/saving. Opening a validated post link is a separate, user-triggered browser action; it does not send a reply.

## Access and privacy

- Every signed-in FLOWGEN user can use the tool, regardless of subscription or role. `/auth/v1/user` validates the session before any provider/database lookup; body-supplied user IDs are ignored.
- `models` returns only active, non-removed, compatible Cloudflare LLMs selected by Admin Center → Provider. Image-only, moderation-only, coding/LoRA/phone-specialized models are excluded. Generation rechecks this allowlist; no hidden model fallback/retry.
- The Cloudflare key is loaded using the service role and never returned to Android, included in prompts, logged, or exposed in errors. No TikTok credentials are requested.
- `draft` requires explicit `consent: true`. The UI explains that the pasted comment, post context and supplied product facts go to Cloudflare. Post URLs and user account details are not included in the model payload.
- Comments/context are untrusted **data**, isolated from the system instructions. Prompt guidance discourages invented product facts, unsafe promises and exposing personal data. This is not a guarantee of factual correctness: every output must be reviewed by a person.
- Replies are strict JSON, one to three distinct nonblank texts, each at most 300 Unicode code points. This is an editorial tool limit, not a claim about TikTok's API limit. No HTML is executed.
- FLOWGEN stores no comment, prompt, generated text, or provider response in its server database. Android history is opt-in, AES-GCM encrypted with Android Keystore, per FLOWGEN user (hashed file name plus user ID as authenticated data), excluded from backup, limited to the latest 20 saved drafts, and deletable. Clipboard copying is explicit.
- ViewModel state is keyed by account and survives rotation without repeating inference. Unsaved drafts are not durable across process death/reinstallation.

## Admission control

Apply `supabase/migrations/20261210002000_tiktok_reply_limits.sql` before deploying the function. Private RLS-protected counters contain only usage statistics, not content. `claim_tiktok_reply_usage(uuid)` is executable only by the service role. The edge function supplies the verified auth user ID.

Limits are equal for all plans: 4 attempts/minute and 60/day/user, with a shared project ceiling of 1,200/day. Days reset at 00:00 UTC. Global-then-user row locking makes admission and increments atomic. Counters are reserved before inference; upstream failures/timeouts still count. Disabled provider, invalid input/model and missing consent do not consume quota. Do not make paid provider calls merely for smoke tests.

## Deployment and regression tests

```bash
npm install --prefix .cache/test-deps --no-save --package-lock=false @electric-sql/pglite@0.3.14
node tools/test-tiktok-reply-limits.mjs
node --experimental-strip-types --test supabase/functions/tiktok-ai-reply/index.test.ts
bash tools/build-tiktok-reply.sh
TIKTOK_REPLY_BUNDLE="$PWD/.cache/tiktok-ai-reply.mjs" node --experimental-strip-types --test supabase/functions/tiktok-ai-reply/index.test.ts
```

The minified single-file artifact must stay below 15 KB for the management connector. Deploy only `tiktok-ai-reply`, with gateway JWT verification disabled **but internal Auth validation mandatory** (consistent with modern publishable keys). Never deploy this source in place of the existing Metadata/MaxAdz functions.

Safe live smoke checks: an unauthenticated POST must return 401 and revision `draft-v1`; a valid authenticated `models` request may list models without calling Cloudflare. Do not print access tokens or raw auth responses. Unit tests use mocked HTTP only; SQL tests use local synthetic users. These are not proof of device UI, real inference quality, or TikTok delivery.

## Future official integration (not implemented in this release)

TikTok Accounts API exposes comment listing and replies on owned videos with the required account-comment permissions: [2](https://business-api.tiktok.com/portal/docs/api-reference/v1.3). Developer access/application approval and account-owner authorization are separate prerequisites: [1](https://business-api.tiktok.com/portal/docs/get-started/v1.3).

Before a future release can offer sending: approved app/scopes; OAuth state, token protection and revocation; server-side account/post ownership checks; explicit send confirmation and idempotent reconciliation of ambiguous requests; verified webhooks or bounded polling; rate limits; audit trail and emergency pause. Do not replace these prerequisites with browser-click automation, scraping or a fictitious 'connected' switch. Automatic mode requires a separate, explicit user opt-in and testing after official access is available.
