# FLOWGEN

FLOWGEN is a native Android AI creation app built with Kotlin and Jetpack Compose.

## Application foundation

- Package: `com.flowgen.ai`
- Dark charcoal / red-neon interface
- Home, Create, History, and Profile navigation
- Supabase email/password authentication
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

Create the root `local.properties` file (gitignored):

```properties
sdk.dir=YOUR_ANDROID_SDK_PATH
FLOWGEN_SUPABASE_URL=https://oipycbtmsvundgkxqmuk.supabase.co
FLOWGEN_SUPABASE_PUBLISHABLE_KEY=YOUR_SUPABASE_PUBLISHABLE_KEY
```

Use only the Supabase publishable key (or legacy anon key if that is what the project exposes). Never place the Supabase `service_role` key in the Android app, GitHub, or a client-accessible setting.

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

The GitHub Actions workflow at `.github/workflows/android-build.yml` runs a debug APK compilation on pushes and pull requests to `main`, and can also be started manually. It uses a blank publishable-key build value because secrets are not required to compile the source. A real app installation still needs the correct local Supabase configuration.

The repository does not currently include the Gradle Wrapper. The CI workflow installs the configured Gradle version directly. A successful CI compilation is not a substitute for testing authentication, subscriptions, or UI behavior on a physical Android device.

## Security boundaries

- Never commit `local.properties`, Supabase service-role keys, Google credentials, provider API keys, signing keys, or other secrets.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces.
- Any FLOWGEN-owned generation endpoint must independently validate the authenticated user and active subscription before processing a request.
- Provider credentials and privileged database operations must remain server-side.

## Current implementation status

Authentication foundation, profile/role lookup, feature flags, update-manifest checker, subscription runtime display, and staff Subscription Control UI are present in the repository. The subscription administration database functions and constraints have been deployed to the FlowGen Supabase project.

The Android project has not yet been confirmed to compile successfully, and no APK has been tested on a device. There are currently no registered Auth users in the Supabase project, so real login, Owner assignment, and end-to-end subscription administration still require an initial account registration and test.
