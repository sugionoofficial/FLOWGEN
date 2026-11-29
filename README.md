# FLOWGEN

FLOWGEN is a native Android AI creation app built with Kotlin and Jetpack Compose.

## Current foundation
- Native Android application (package: `com.flowgen.ai`)
- Dark charcoal / red-neon Compose interface
- Home, Create, History, and Profile navigation
- Supabase email/password registration and login foundation
- Database-backed account profile, credits display, and role lookup (`profiles`, `user_roles`)
- Public server-driven feature flags for prebuilt app features
- Remote update manifest check with an in-app update prompt
- Google Flow opens through the system browser as the safe initial integration path

## Technology
- Kotlin + Jetpack Compose
- Supabase Kotlin SDK 3.9.0 (Auth)
- Ktor Android engine 3.6.0
- minSdk 26, compileSdk 37, targetSdk 36
- Java 17

## Supabase local configuration
Create or edit the root `local.properties` file (it is gitignored) and add:

```properties
sdk.dir=YOUR_ANDROID_SDK_PATH
FLOWGEN_SUPABASE_URL=https://oipycbtmsvundgkxqmuk.supabase.co
FLOWGEN_SUPABASE_PUBLISHABLE_KEY=YOUR_SUPABASE_PUBLISHABLE_KEY
```

Use the project's **publishable key** (or legacy anon key if that is what the project exposes). Never use the Supabase `service_role` key in the Android app or GitHub.

## App update behavior
The app checks this public manifest when it starts:

`https://raw.githubusercontent.com/sugionoofficial/FLOWGEN/main/update/update.json`

When `versionCode` in the manifest is higher than the installed app version, FLOWGEN displays an in-app update prompt and opens the configured release page. The current manifest is a baseline and does not announce an update.

To announce a native APK release:
1. Build and sign the new APK/AAB with the same application ID and signing identity.
2. Increase `versionCode` and update `versionName` in `app/build.gradle.kts`.
3. Publish the release artifact at GitHub Releases or Google Play.
4. Update `update/update.json` with the new version code, version name, message, and HTTPS release URL.

A native Android binary update still needs the platform installer / Google Play approval. The in-app prompt cannot silently replace the APK. Google Play In-App Updates can provide an integrated flexible or immediate update flow after FLOWGEN is published through Google Play. Server-managed settings and feature flags can be changed without replacing the APK, but only for features built to read those remote settings.

## Profile, roles, and permissions

After login, the app reads the current user's row from `profiles` (using `id = auth.users.id`) and role from `user_roles` (using `user_id = auth.users.id`). The expected role values include `user`, `support`, `admin`, and `owner`. Missing profile values fall back to a basic display name and zero credits.

The database allows only `user`, `admin`, and `owner` roles. The Android UI only uses the role to decide what staff-only UI to display. **This is not an authorization boundary.** Every privileged operation must still be enforced by Supabase RLS or a trusted server/Edge Function. Credits are read from the latest `credit_ledger.balance_after` entry; they are not stored on `profiles`. Never grant clients permission to assign roles or change credits.

If profile loading fails, check that the `profiles` and `user_roles` tables are exposed through the Supabase Data API, that the authenticated role has SELECT grants, and that RLS allows a user to read only their own rows.

## Remote feature management

The app reads the `feature_flags` row from `public.app_settings` through the authenticated Supabase Data API. The row is provisioned in the FlowGen Supabase project. Its JSON value contains:

```json
{
  "google_flow": true,
  "image_generator": false,
  "video_generator": false,
  "history": true,
  "admin_center": true
}
```

A Supabase admin/owner can update this row through a trusted admin interface or SQL. The existing `settings_staff_manage` RLS policy restricts writes to database-verified admin/owner roles; authenticated users can read settings. The Android app fetches the flags after session restore/login. If the request fails, built-in safe defaults are used. Never put credentials, API keys, private user data, or privileged commands in app settings. Feature flags do not install new code and do not replace server-side authorization.

## Build
Open the repository in a compatible Android Studio version and allow Gradle sync. The Gradle wrapper has not yet been added, and no build has been run from this repository. Resolve SDK / plugin compatibility in Android Studio before distributing an APK.

## Security boundaries
- Do not commit `local.properties`, Supabase service-role keys, Google credentials, provider API keys, signing keys, or local secrets.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces. Embedded Google Flow login is not enabled.
- Credit mutations, payments, generation requests, and provider secrets must be handled by trusted server-side code.

## Implementation status
Foundation UI, Auth screen/repository, and update-manifest checker are committed. Profile/role read integration and the initial server-driven feature flag loader are committed but have not been compiled or tested on a device. Generation APIs, a functional admin management screen, Google Play update flow, and APK signing/release automation remain to be implemented and tested.
