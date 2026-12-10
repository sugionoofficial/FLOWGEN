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
- Google Flow currently opens through the system browser; embedded Google Flow authentication is not enabled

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
- Admin Center → Langganan → Pembayaran displays submitted requests. Staff review the proof and actual receipt of funds, then approve or reject with a reason. Approval activates the package in the same transaction and is idempotent; uploading alone never grants a subscription.
- Renewing the same active plan adds the purchased period to its existing expiry. Changing plans starts a fresh period on approval, without converting unused time from the old plan. These terms are shown before submission.
- Account status refreshes on resume and while the app is open, so approval does not require logging out.
- Server authorization and ownership RLS remain in place. Regular free Google Flow history and result uploads are allowed; free storage uploads must match the user's recorded task. Skill/bulk metadata and non-Google providers still require a subscription.
- Payment migrations and offline PostgreSQL/RLS regression tests are in `supabase/migrations/20261210000000_subscription_transfer_checkout.sql`, `20261210001000_free_flow_access.sql`, and `tools/test-subscriptions.mjs`. Tests use isolated synthetic data, never real transfers or production subscriptions.

## TikTok AI Reply — connected accounts and controlled automation

- **Tools → TikTok AI Reply** now starts with **connect account → choose owned posts → configure AI → start/pause → review/history**. Review mode is the default; optional automatic mode requires separate explicit public-send consent, product facts and a daily limit. Sensitive/ambiguous cases stay in review.
- **Initially blocked until FLOWGEN configures its approved TikTok Accounts API app.** Admin Center → TikTok holds the write-only app configuration. Users authorize through the official TikTok browser page; each user does **not** need to create a developer app. Deployment is not proof of TikTok approval or working live authorization/delivery.
- Tokens/refresh credentials remain encrypted on the server. No passwords/cookies/scraping or arbitrary-post URLs. All users can access this Tool without a subscription; active Cloudflare LLMs still come from Admin Center → Provider.
- Server-side polling runs even with the app closed, at least five minutes apart, with explicit bounds (3 selected posts, 60 newest comments/post/cycle, 1 AI job/cycle). It is not real-time or guaranteed exhaustive. Automatic mode only handles comments created since Start; pause stops future work but cannot recall an in-flight request.
- AI quota: 4/minute and 60/day/account, shared with manual drafts; project ceiling 1,200/day. Send budget: 1–30 attempts/day/account, ≥2 minutes apart. UTC reset. Dedupe/owner-reply checks prevent repeat sends; uncertain timeouts are quarantined for read-only reconciliation, never silently retried.
- Connected comments/drafts/history are private server data with text retention of 30 days; minimal dedupe keys remain until disconnect. Disconnect deletes connection content/tokens/settings, attempts remote revoke, and retains only non-content usage counters. A separate optional **manual draft tool** preserves its existing review/edit/copy flow and encrypted opt-in local history (20 drafts, no server content storage).
- Setup, official endpoint references, security boundaries, tests and unverified live acceptance requirements: [`supabase/functions/tiktok-connect/README.md`](supabase/functions/tiktok-connect/README.md). Manual-draft contract: [`supabase/functions/tiktok-ai-reply/README.md`](supabase/functions/tiktok-ai-reply/README.md).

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