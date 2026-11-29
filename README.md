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

When the manifest `versionCode` is higher than the installed app version, FLOWGEN displays an update prompt and opens the configured release URL. A native APK update still requires the Android package installer or Google Play; the app cannot silently replace itself.

For a release:
1. Build and sign the APK/AAB using the same application ID and signing identity.
2. Increase `versionCode` and update `versionName` in `app/build.gradle.kts`.
3. Publish the artifact through GitHub Releases or Google Play.
4. Update `update/update.json` with the release metadata and HTTPS URL.

## Build and CI

The GitHub Actions workflow at `.github/workflows/android-build.yml` runs a debug APK compilation on pushes and pull requests to `main`, and can also be started manually. It builds with JDK 17 and Android SDK API 36, then uploads the debug APK as the `FLOWGEN-debug-apk` artifact for seven days.

Build #30 completed successfully on 2026-11-29 for commit `95f2eb5e4d4e5e6dfa179a93192822c88a4055a8`. This confirms source compilation and APK packaging; it does not confirm end-to-end behavior on a physical Android device.

The repository does not currently include the Gradle Wrapper. The CI workflow installs the configured Gradle version directly. A successful CI compilation is not a substitute for testing authentication, password recovery, subscriptions, or UI behavior on a physical Android device.

## Security boundaries

- Never commit `local.properties`, Supabase service-role keys, secret API keys, Google credentials, provider API keys, signing keys, or other secrets.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces.
- Any FLOWGEN-owned generation endpoint must independently validate the authenticated user and active subscription before processing a request.
- Provider credentials and privileged database operations must remain server-side.

## Current implementation status

The Android foundation includes email/password authentication, password recovery UI and deep-link handling, profile/role lookup, feature flags, update-manifest checking, subscription runtime display, and staff Subscription Control UI. The subscription administration database functions and constraints have been deployed to the FlowGen Supabase project. The Supabase project is active, and the initial Owner account and subscription have been provisioned.

Build #30 compiles successfully and its debug APK artifact is available from GitHub Actions. Physical-device testing is still pending, including login, registration, password recovery redirect, password update, subscription countdown, and staff subscription management.