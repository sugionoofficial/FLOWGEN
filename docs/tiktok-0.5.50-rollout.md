# TikTok v0.5.50 deployment evidence

This records verified deployment evidence and remaining activation gates, not live TikTok acceptance.

## Android release

- PR [349](https://github.com/sugionoofficial/FLOWGEN/pull/349) merged as `3b5b31c450a31f464edfbe2251626c1756320b13`.
- PR CI `48460182313` and main CI `48461125450` succeeded. The debug build step invokes both `:app:assembleDebug` and `:app:testDebugUnitTest`; the main release job signed/published the APK.
- Version **0.5.50 / 163**. Android source is unchanged by the later worker-ticket hardening.
- [Release](https://github.com/sugionoofficial/FLOWGEN/releases/tag/v0.5.50) / [APK](https://github.com/sugionoofficial/FLOWGEN/releases/download/v0.5.50/flowgen-0.5.50.apk).
- Asset ID `858417953`, uploaded, **55,146,134 bytes**. GitHub asset digest and release notes agree on SHA-256 `1e01e372577c048ba9ae0929ed120d8b8557dd213de6ec3f48fb97d1c16c6095`. Verification used GitHub release metadata, not a locally downloaded APK hash.
- The follow-up OTA manifest targets 163/0.5.50 with that URL/digest and unchanged force-update/min-version policy. Publish it through PR/CI/merge separately from the Android release; never replace the existing release asset.

## Backend already deployed

Project: `oipycbtmsvundgkxqmuk`. All functions use gateway `verify_jwt=false` and application-layer authorization.

| Endpoint | Verified deployed state |
|---|---|
| `tiktok-oauth` | ACTIVE v1 |
| `tiktok-admin` | ACTIVE v1 |
| `tiktok-connect` | ACTIVE v1 |
| `tiktok-dispatch` | ACTIVE v1 |
| `tiktok-reply-ai` | ACTIVE v1 |
| `tiktok-worker` | ACTIVE v2, ticket protocol |
| existing `tiktok-ai-reply` | ACTIVE v2, backward-compatible manual drafts |

The six connected endpoints retain the `connected-v1` response contract header; the manual endpoint retains `draft-v1`. The ticket worker's tested bundle is 14,484 bytes (SHA-256 `ca874abb760ec7d664bc76deed5833653f1290fcd648ffe930f5915f4bdf8cec`). The shared RPC transport refactor is behavior-compatible for other endpoints; their v1 deployments remain valid.

### Migrations already applied — do not apply again

1. `20261210003000_tiktok_connected_reply.sql` / migration name `tiktok_connected_reply`.
2. `20261210004000_tiktok_network_privacy.sql` / `tiktok_network_privacy`. **Its permission revokes did not change hosted pg_net ACLs.** The tables are owned by `supabase_admin`; postgres lacks the relevant grant-owner authority. Do not treat the successful migration response as proof of revoked PUBLIC access.
3. `20261210005000_tiktok_worker_tickets.sql` / `tiktok_worker_tickets`. This supplies the independent TikTok mitigation: an opaque, single-use, two-minute, revision-bound scheduled ticket instead of a reusable worker key and owner IDs. The old dedicated worker key was removed internally. No secret values were read into logs/chat.

Readback confirms tickets are private/RLS-protected, `anon`/`authenticated` cannot execute the claim RPC or access its table, service_role can execute it, the legacy worker key count is zero, and the scheduler definition no longer contains the old secret header. Hosted pg_net ACLs still require platform-owner attention; unrelated pg_net workflows were not changed by this TikTok-specific mitigation.

## Validation and boundaries

- Production configuration remains **disabled**, app Secret absent, **zero connections/jobs/tickets** at inspection. Actual FLOWGEN Accounts API approval/configuration has not been established.
- Real Vault/pgcrypto harmless-string encryption roundtrip passed; connected tables are private/RLS-protected and runtime RPC is service-only.
- One active TikTok cron job; inspected runs succeeded while disabled. This does not establish live account polling, worker concurrency or public delivery.
- Initial pg_net 3184–3189: unauthorized admin/connect/dispatch/worker/internal-AI/manual requests all 401. 3190: OAuth start blocked with 409 `not_configured`; 3192: invalid bearer 401.
- After ticket deployment, 3196–3198: missing ticket, unknown ticket and legacy-header-only requests all 401. Ticket-RPC readback rejects unknown tickets. 3200: malformed OAuth start state returns 400 `invalid_oauth_state`.
- Invalid callback attempt 3199 is **inconclusive for native handoff**: pg_net follows the `flowgen://` redirect and reports `Unsupported protocol`, without returning the original response headers. Source/bundle mocks test the redirect contract; real-device authorization remains untested.
- Restored source reproduces the prior tested worker bundle and ticket migration byte-for-byte (migration SHA-256 `2928c0f4f92a1b74baa25b5ac6633c721e3b0563a80703d3e506bd077856199e`). Production migrations and functions were inspected, not recreated.
- Local suite: **101 connected SQL checks**, **36 connected source + 36 bundle tests**, **20 AI-quota checks**, **38 subscription/access checks**, **47 combined manual/MaxAdz/Metadata source tests**, **18 manual bundle tests**. SQL/provider integration tests use explicit local stubs/mocks; they are not a live OAuth/send test.

## Activation gate

FLOWGEN's owner must obtain/configure its approved Accounts API app and the required scopes in **Admin Center → TikTok**, through secure app settings, not chat. End users do not need their own developer app. Keep the integration disabled until genuine configuration exists, then perform owner-approved device/OAuth and delivery acceptance before describing automatic replies as operational. No public-comment send or paid inference was performed during this rollout.
