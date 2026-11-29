# FLOWGEN

FLOWGEN is a native Android AI creation app built with Kotlin and Jetpack Compose.

## Current foundation
- Native Android application (package: `com.flowgen.ai`)
- Jetpack Compose UI with a dark charcoal / red-neon visual system
- Home, Create, History, and Profile navigation shells
- Google Flow opens through the system browser as the safe initial integration path
- Supabase project schema is prepared separately; credentials are intentionally not committed

## Technology
- Kotlin + Jetpack Compose
- Android Gradle Plugin 9.5.0
- Compose BOM 2026.11.01
- minSdk 26, compileSdk 37, targetSdk 36
- Java 17

## Open the project
1. Open this repository in Android Studio (2026.3.1 or compatible).
2. Allow Gradle sync to complete.
3. Run the `app` configuration on an Android 8.0+ device or emulator.

The Gradle wrapper JAR and scripts have not been added yet. Generate the wrapper from Android Studio/Gradle using the Gradle version recommended by the installed Android Gradle Plugin.

## Security boundaries
- Never commit Supabase `service_role` keys, Google credentials, provider API keys, signing keys, or local secret files.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google account sign-in must use Google's supported authentication surfaces. The initial Google Flow entry point uses the external browser; embedded WebView login is not enabled.
- Generation requests, credits, payment mutations, and provider secrets must be handled by trusted server-side code, never by APK-held secrets.

## Planned implementation
1. Android foundation and UI
2. Supabase Auth and role-aware profiles
3. Official Google Flow access compatibility and fallback
4. Official API provider engine
5. Admin provider/model registry
6. Generation history, credits, subscriptions, and release pipeline

## Status
Foundation scaffold only. Authentication, generation APIs, billing, admin tools, and APK signing are not implemented yet.
