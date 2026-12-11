# FLOWGEN

FLOWGEN is a native Android AI creation app built with Kotlin and Jetpack Compose.

## Application foundation

- Package: `com.flowgen.ai`
- Dark charcoal / red-neon interface and FLOWGEN launcher branding
- Home, Create, History, and Profile navigation
- Supabase email/password authentication with login, registration, password visibility, and password recovery
- Password recovery deep link: `flowgen://auth`, followed by an in-app password reset screen
- Account profile and role lookup (`profiles`, `user_roles`)
- Subscription runtime and expiry countdown
- Staff-only Subscription Control for Admin/Owner
- Server-driven feature flags
- Remote update manifest check
- Google Flow uses per-account embedded browser sessions on Android 9+; Google sign-in is performed by the user.

## Technology

- Kotlin + Jetpack Compose
- Supabase Kotlin SDK 3.9.0 (Auth)
- Ktor Android engine 3.6.0
- minSdk 26, compileSdk 37, targetSdk 36
- Java 17

## Supabase configuration

Create the root `local.properties` file (gitignored) for local development:

```properties
sdk.dir=YOUR_ANDROID_SDK_PATH
FLOWGEN_SUPABASE_URL=https://oipycbtmsvundgkxqmuk.supabase.co
FLOWGEN_SUPABASE_PUBLISHABLE_KEY=YOUR_SUPABASE_PUBLISHABLE_KEY
```

The GitHub Actions build workflow supplies the project's URL and publishable key during CI builds. The publishable key is intended for client applications; never place a Supabase `service_role` key or secret API key in the Android app, GitHub, or any client-accessible setting.

Password recovery uses the redirect URI `flowgen://auth`. Add this exact URI under Supabase Dashboard → Authentication → URL Configuration → Redirect URLs. The URI must be allowlisted for the recovery email redirect to return to the Android app.

## Subscription rules and transfer checkout

- Signed-in free accounts can use regular **Google Flow with one Google account** and **all Tools**, including Metadata. Freebeat, MaxAdz, Chat-GPT and the entire Skill workspace require an active subscription. Admin/Owner retain access to Admin Center, not an unlimited free Google Flow slot allowance.
- Active plan limits: Premium 10 Google accounts, Pertamax 20, Turbo all available device slots. The MaxAdz per-plan model policy is unchanged.
- The membership page shows a compact status summary and live plan prices. Choosing a card opens checkout. The database snapshots the price, duration, and bank recipient; clients cannot override the payable amount.
- **Setup required:** in Admin Center → Langganan → Rekening, enter the real bank/e-wallet recipient and enable transfers. No account number is seeded. Checkout fails safely until this is configured.
- JPG/PNG/WebP transfer proofs (maximum 5 MB) go to the **private** `subscription-proofs` bucket. Only the owner and staff can read them. No public or permanent signed proof URLs are used, and clients cannot replace a submitted proof.
- Admin Center → Langganan opens the package list; its Pembayaran tab displays submitted requests and review history. Staff review the proof and actual receipt of funds, then approve or reject with a reason. Approval activates the package in the same transaction and is idempotent; uploading alone never grants a subscription.
- Renewing the same active plan adds the purchased period to its existing expiry. Changing plans starts a fresh period on approval, without converting unused time from the old plan. These terms are shown before submission.
- Account status refreshes on resume and while the app is open, so approval does not require logging out.
- Server authorization and ownership RLS remain in place. Regular free Google Flow history and result uploads are allowed; free storage uploads must match the user's recorded task. Skill/bulk metadata and non-Google providers still require a subscription.
- Payment migrations and offline PostgreSQL/RLS regression tests are in `supabase/migrations/20261210000000_subscription_transfer_checkout.sql`, `20261210001000_free_flow_access.sql`, and `tools/test-subscriptions.mjs`. Tests use isolated synthetic data, never real transfers or production subscriptions.

## Google Flow ingredient-locked duration (v0.5.59)

- A Motion task still requests **10 seconds / x1**. If the reference-only UI hides the model and reports a shorter **ingredient-based** duration (for example **9 dtk / 27 kredit**), FLOWGEN no longer searches for a nonexistent duration option, silently accepts 9s, then rejects it against 10s.
- The native dialog separately displays **requested duration**, **Flow's observed duration**, exact parameters/quote and unknown model. Only an explicit foreground **Gunakan setelan Flow** choice can authorize that snapshot; cancel sends nothing. Requested duration is never overwritten. A matching lock/summary within 1–10 whole seconds is required; generic duration mismatches do not qualify.
- Duration joins the task/quote/reference-bound, 30-second, one-use consent check. History records the approved duration separately from `requested_duration`, keeps the model explicitly unobserved, and never restores execution permission from audit metadata. Exact-model Motion tasks cannot use a silent duration fallback either.
- Inspection adds APK version and allowlisted duration/rejection evidence. Reproduction, **105 Flow + 31 TikTok** offline checks and **21 native reference-policy cases**: [`docs/google-flow-duration-0.5.59.md`](docs/google-flow-duration-0.5.59.md). No live provider generation, media fetch, trimming/upload change or backend mutation was performed.

## Google Flow Motion in Indonesian (v0.5.58)

- Fix the final reference-settings check for selected **Bahan** (Ingredients). The reproduced Indonesian x1/30-credit layout previously reached `REFERENCE_SETTINGS_UNVERIFIED` after 21 waits even though mode selection had succeeded. The duration record now uses the same parser for **10 dtk / 10 detik / 10s**.
- Only whole, visible, selected labels qualify; conflicting **Gambar / Frame / Bingkai** selections still reject the lock. Exact parameters, x1, reference readiness/counts, visible quote and insufficient-credit checks remain mandatory.
- A hidden model is still **not verified Omni**. The existing native, one-task consent dialog must be accepted before a single submission; it is not approved by this fix or by a credit-price guess. No duplicate upload, paid test or backend change is part of the repair.
- Reproduction, 83 Flow + 31 TikTok offline checks, limitations and device checklist: [`docs/google-flow-localization-0.5.58.md`](docs/google-flow-localization-0.5.58.md). The sanitized fixture explicitly marks the reconstructed tail of the truncated inspection.

## Admin Center subscription loading (v0.5.57)

- Admin Center → Langganan opens **Paket** first. An empty payment-review queue no longer makes the subscription section appear to have no packages. Payment review and bank configuration remain separate tabs; the chosen subtab survives saved-state restoration.
- Package and payment lists distinguish initial loading, successfully empty data, read failures with retry, and last-known data after a refresh failure. The package list has a bounded, scrollable viewport; an empty review queue links back to packages and existing review history.
- Fix `admin_list_subscription_accounts()` for hosted Supabase's `varchar(255)` auth email column: explicit text casts prevent SQLSTATE 42804 without changing permissions, prices, subscriptions, or payment approval. Account response bodies are no longer logged.
- Regression and validation scope: [`docs/admin-subscriptions-0.5.57.md`](docs/admin-subscriptions-0.5.57.md). Checkout still requires an actual staff review; no live payment decision or account activation is part of this repair.

## Google Flow Motion / reference settings (v0.5.56)

- Requested output is a hard boundary: **x1 is applied before model selection**, rechecked before Generate, and never replaced by Flow's x4 or by failure-card counts. Motion prepares settings before uploading the video; already-verified references are not blindly reuploaded.
- The inspected reference-only panel exposes parameters/credit cost but **no model identity**. Missing identity is not proof of Omni 1.2 and never grants automatic Generate. For a single foreground Motion task only, a native **“Gunakan setelan Flow”** dialog offers an explicit alternative with the exact visible parameters/quote and an unknown-model warning. It also appears for normal tasks whose browser is hidden; unattended/bulk execution cannot approve it.
- Decline, pause/navigation, expired consent, changed references/parameters/cost or a remaining insufficient-credit warning prevents this submission. Approval is one-task/one-click, not a stored preference. History distinguishes the requested model from **“Flow (model tidak ditampilkan)”**; no pricing-based model inference. Exact-model tasks keep their existing verification gate, also on a native retry.
- Offline regression evidence, limitations and device checklist: [`docs/google-flow-motion-0.5.56.md`](docs/google-flow-motion-0.5.56.md). This fixes the reported state machine, **not a claim that a live authenticated generation has succeeded**. Published APK assets from older versions remain unchanged.

## Google Flow model selection (v0.5.55)

- Video/Motion now default to **Omni 1.2 Flash**. Retired Omni 1.1 Flash is no longer offered; History reuse migrates in the editable form with a notice and recalculated credit. Old in-flight/queued task inputs are not silently switched to a different model.
- One DOM adapter reads exact version/variant identities across drawer, inline and legacy menus, including `listbox`/`option`, linked popups, accessible labels, whitespace and New/Baru badges. Similar names, disabled/ambiguous choices and clicks without confirmed selection stop before Generate.
- The final Generate gate rechecks task-scoped model evidence rather than trusting a stale boolean. Existing image, Veo, mode/ratio/resolution/duration/output and subscription policies remain in place. Existing Omni 1.2 credit estimates are retained, **not newly verified provider prices**.
- Tests and live-device acceptance checklist: [`docs/google-flow-models-0.5.55.md`](docs/google-flow-models-0.5.55.md). Offline fixtures do not establish compatibility with every current authenticated Google Flow page; no live/paid generation was performed for this fix.

## TikTok AI Reply — browser / AI batch replies (v0.5.54)

- **Tools → TikTok AI Reply → Buka browser TikTok** is now the primary path, following the user's request to replace the developer/API prerequisite with on-device page inspection. No TikTok App ID, Secret, callback, business email or developer registration is needed by this mode.
- User signs in manually on TikTok, inspects their own profile, confirms the detected account, then opens one owned post. The browser reads loaded DOM comments and operates Reply → editor → Send only after target/account/recipient/visibility/stability checks. It never calls undocumented TikTok endpoints, extracts session cookies, reads hidden framework state, or bypasses challenges.
- **Kirim semua dengan AI** prepares one finite queue of currently loaded comments. After one explicit public-send approval, AI generates missing drafts and sends eligible replies in sequence; per-comment approval is not required. Facts, AI consent, model safety classification and local checks are still required. New comments are not added after confirmation; ambiguous/sensitive replies are held. Manual review and continuous page monitoring remain optional. Public-send tests were **not** performed by the coding agent.
- Foreground only: losing focus, pausing, touching/navigating the page or changing FLOWGEN login stops the automation. No hidden/background worker. One active post, loaded comments only; 1 AI/20 seconds, shared 4/minute and 60/day inference quota; 1–30 send attempts/day/device, ≥2 minutes between attempts, 24-hour identical-reply guard. The local ledger reserves before clicking and blocks duplicate comment attempts for 30 days, including unknown outcomes.
- Browser cookies stay in the separate per-FLOWGEN-user WebView profile (Android 9+), not in Supabase. No JS native bridge or arbitrary script execution. Text stays in RAM except the explicitly consented AI request; only hash/timestamp/outcome deduplication metadata is persisted locally. Clearing login does not reset the ledger or delete public replies.
- **Experimental DOM adapter, not verified live compatibility.** Fixture tests cannot prove TikTok WebView login, actual selectors, recipient rendering, React editor behavior or public delivery. Unknown layouts stop, expose a sanitized structure-only inspection report and need owner-approved on-device validation. Platform rules/restrictions still apply.
- Legacy Accounts API settings/connection management remain explicit optional maintenance paths, not the browser prerequisite. Read-only production check before this change: API disabled, zero connections/campaigns. No API configuration or schema migration is needed for the browser. The AI-only `tiktok-ai-reply` endpoint gains `browser_draft`; it still never sends to TikTok.
- Batch scope/consent, draft reuse, progress and regression details: [`docs/tiktok-browser-batch-0.5.54.md`](docs/tiktok-browser-batch-0.5.54.md). Original browser privacy/live acceptance checklist: [`docs/tiktok-browser-0.5.52.md`](docs/tiktok-browser-0.5.52.md). Legacy implementation: [`supabase/functions/tiktok-connect/README.md`](supabase/functions/tiktok-connect/README.md). Manual drafts remain compatible.

## Roles and authorization

The supported roles are `user`, `admin`, and `owner`. The app reads the role from `user_roles` using the authenticated user's ID. The client must never be allowed to assign roles or modify another user's subscription directly.

All privileged operations must be enforced by Supabase RLS or trusted server-side functions. Android UI role checks are only for presentation and navigation.

## Remote feature flags

The app reads the `feature_flags` row from `public.app_settings` through the authenticated Supabase Data API. The provisioned configuration currently includes:

```json
{
  "google_flow": true,
  "image_generator": false,
  "video_generator": false,
  "history": true,
  "admin_center": true
}
```

Feature flags can show or hide features already implemented in the app. They do not install new code and do not replace server-side authorization. Never store credentials, provider API keys, private user data, or privileged commands in app settings.

## App updates

The app checks this public manifest:

`https://raw.githubusercontent.com/sugionoofficial/FLOWGEN/main/update/update.json`

When the manifest `versionCode` is higher than the installed app version, FLOWGEN shows an update dialog (plus a badge on the Create screen). From 0.3.0 the dialog downloads the APK in-app (`apkUrl` must be under `https://github.com/sugionoofficial/FLOWGEN/releases/download/`), verifies the optional SHA-256 (`sha256`), and hands the file to the system package installer via `FileProvider` (`REQUEST_INSTALL_PACKAGES`). Android still shows its own install confirmation; the app cannot silently replace itself. The browser release URL remains as a fallback.

Installs built by early CI runs used ephemeral keystores, so the first transition to a release signed with the committed stable key (`.github/signing/`) may require one manual package replace (uninstall/reinstall or "app not installed" fix). Every update after that installs in-app over the previous version.

For a release:
1. Increase `versionCode` and update `versionName` in `app/build.gradle.kts`.
2. Merge to `main`: the `publish-release` job signs with the stable keystore, creates tag `v<versionName>`, and publishes `flowgen-<versionName>.apk`.
3. Update `update/update.json` with `versionCode`, `apkUrl` pointing at that release asset, optional `sha256`, and `forceUpdate`.

## Build and CI

The GitHub Actions workflow at `.github/workflows/android-build.yml` runs a debug APK compilation on pushes and pull requests to `main`. On pushes to `main` (outside pull requests) the `publish-release` job additionally assembles a release APK signed with the keystore from `.github/signing/` (overridable via `FLOWGEN_KEYSTORE_*` repository secrets), creates or updates the GitHub release for tag `v<versionName>`, and attaches `flowgen-<versionName>.apk` plus its SHA-256.

The repository does not currently include the Gradle Wrapper. The CI workflow installs the configured Gradle version directly. A successful CI compilation is not a substitute for testing authentication, password recovery, subscriptions, or UI behavior on a physical Android device.

## Security boundaries

- Never commit `local.properties`, Supabase service_role keys, secret API keys, Google credentials, or provider API keys.
- The release keystore under `.github/signing/` is intentionally committed so CI can produce a stable signing identity for in-app updates; it is not a "secret" in the same class as server keys, but repository access must still be restricted. Optional `FLOWGEN_KEYSTORE_*` Actions secrets override it if you prefer not to keep it in the repo.
- The cleanup edge function requires the `x-flowgen-cleanup-token` header matching the `CLEANUP_TOKEN` secret (mirrored in Supabase vault `flowgen_cleanup_token`); the publishable key alone no longer authorizes it.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces.
- Every FLOWGEN-owned endpoint must validate authentication and the feature-specific entitlement; opening free Tools or Google Flow does not unlock premium provider endpoints.
- Provider credentials and privileged database operations must remain server-side.

## Current implementation status

The Android foundation includes email/password authentication, password recovery UI and deep-link handling, profile/role lookup, feature flags, update-manifest checking, subscription runtime display, and staff Subscription Control UI. The subscription administration database functions and constraints have been deployed to the FlowGen Supabase project. The Supabase project is active, and the initial Owner account and subscription have been provisioned.

Build #30 compiles successfully and its debug APK artifact is available from GitHub Actions. Physical-device testing is still pending, including login, registration, password recovery redirect, password update, subscription countdown, and staff subscription management.