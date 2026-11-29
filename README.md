# FLOWGEN

FLOWGEN is a native Android AI creation app built with Kotlin and Jetpack Compose.

## Current foundation
- Native Android application (package: `com.flowgen.ai`)
- Dark charcoal / red-neon Compose interface
- Home, Create, History, and Profile navigation
- Supabase email/password registration and login foundation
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

## Build
Open the repository in a compatible Android Studio version and allow Gradle sync. The Gradle wrapper has not yet been added, and no build has been run from this repository. Resolve SDK / plugin compatibility in Android Studio before distributing an APK.

## Security boundaries
- Do not commit `local.properties`, Supabase service-role keys, Google credentials, provider API keys, signing keys, or local secrets.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces. Embedded Google Flow login is not enabled.
- Credit mutations, payments, generation requests, and provider secrets must be handled by trusted server-side code.

## Implementation status
Foundation UI, Auth screen/repository, and update-manifest checker are committed. Database-backed profile/role loading, server-driven feature flags, generation APIs, admin tools, Google Play update flow, and APK signing/release automation remain to be implemented and tested.
