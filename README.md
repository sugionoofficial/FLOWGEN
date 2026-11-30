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

## Subscription rules

- Every role, including User, Admin, and Owner, requires an active subscription to access the normal app workspace.
- An active subscription must have a valid start and expiry timestamp and a minimum duration of 24 hours when first activated.
- The Profile screen remains accessible when a subscription is inactive or expired.
- Admin/Owner can open Subscription Control from Profile, even if their own subscription has expired, so they can manage account subscriptions.
- Subscription changes are performed through the secured Supabase RPC functions `admin_list_subscription_accounts()` and `admin_manage_subscription(...)`.
- Staff authorization is checked in the database; hiding a staff screen in the Android UI is not a security boundary.
- Subscription runtime is calculated from the stored expiry timestamp. The displayed countdown is informational; server-side authorization must independently verify expiry before any protected generation or provider operation.
- Server-side gate: a restrictive RLS policy on `generation_history` (INSERT) and on `storage.objects` for the `generation-results` bucket requires `private.has_active_subscription()` — an active, unexpired subscription. Modified clients cannot bypass this.
- The baseline schema and RLS policies live in `supabase/migrations/` so a fresh project can be provisioned from the repository alone.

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
- Any FLOWGEN-owned generation endpoint must independently validate the authenticated user and active subscription before processing a request.
- Provider credentials and privileged database operations must remain server-side.

## Current implementation status

The Android foundation includes email/password authentication, password recovery UI and deep-link handling, profile/role lookup, feature flags, update-manifest checking, subscription runtime display, and staff Subscription Control UI. The subscription administration database functions and constraints have been deployed to the FlowGen Supabase project. The Supabase project is active, and the initial Owner account and subscription have been provisioned.

Build #30 compiles successfully and its debug APK artifact is available from GitHub Actions. Physical-device testing is still pending, including login, registration, password recovery redirect, password update, subscription countdown, and staff subscription management.