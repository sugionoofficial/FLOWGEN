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
- Arena Workspace: katalog agent AI yang bisa dinyalakan/dimatikan tiap pengguna (tab **Arena**), dengan semua panggilan model lewat edge function `arena-agent`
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

The release signing key lives only in GitHub Actions secrets (`FLOWGEN_KEYSTORE_BASE64`, `FLOWGEN_KEYSTORE_PASSWORD`, `FLOWGEN_KEY_ALIAS`, `FLOWGEN_KEY_PASSWORD`); it is never committed to this repository, and CI fails closed if the secrets are missing. The key that was previously committed here was public, so it was rotated at **v0.5.99**: installs of v0.5.98 and older cannot update in place and must uninstall once, then install v0.5.99 (or newer) from the GitHub release page and sign in again — account and subscription data live on the server and are unaffected. Every update after that installs in-app over the previous version. The current signing certificate SHA-256 fingerprint is `79:B3:C2:8E:93:01:3B:B1:AD:55:B5:78:AF:50:11:F0:02:89:6D:1D:2B:AF:8C:69:C5:4C:68:1C:25:BE:DF:77`; verify release APKs against it.

For a release:
1. Increase `versionCode` and update `versionName` in `app/build.gradle.kts`.
2. Merge to `main`: the `publish-release` job signs with the keystore from Actions secrets, creates tag `v<versionName>`, and publishes `flowgen-<versionName>.apk`.
3. Update `update/update.json` with `versionCode`, `apkUrl` pointing at that release asset, optional `sha256`, and `forceUpdate`.

## Build and CI

The GitHub Actions workflow at `.github/workflows/android-build.yml` runs a debug APK compilation on pushes and pull requests to `main`. On pushes to `main` (outside pull requests) the `publish-release` job additionally assembles a release APK signed with the keystore from the `FLOWGEN_KEYSTORE_*` repository secrets (the job fails if they are missing — there is no committed fallback key), creates or updates the GitHub release for tag `v<versionName>`, and attaches `flowgen-<versionName>.apk` plus its SHA-256.

The repository does not currently include the Gradle Wrapper. The CI workflow installs the configured Gradle version directly. A successful CI compilation is not a substitute for testing authentication, password recovery, subscriptions, or UI behavior on a physical Android device.

## Security boundaries

- Never commit `local.properties`, Supabase service_role keys, secret API keys, Google credentials, or provider API keys.
- The release signing keystore and its passwords are secrets in the same class as server keys: they live only in the `FLOWGEN_KEYSTORE_*` GitHub Actions secrets and must never be committed. A keystore that was once committed here was treated as leaked and rotated at v0.5.99 (existing users reinstall once); never reuse it.
- The cleanup edge function requires the `x-flowgen-cleanup-token` header matching the `CLEANUP_TOKEN` secret (mirrored in Supabase vault `flowgen_cleanup_token`); the publishable key alone no longer authorizes it.
- FLOWGEN authentication and Google Flow authentication are separate systems.
- Google sign-in must use Google's supported authentication surfaces.
- Every FLOWGEN-owned endpoint must validate authentication and the feature-specific entitlement; opening free Tools or Google Flow does not unlock premium provider endpoints.
- Provider credentials and privileged database operations must remain server-side.

## Current implementation status

The Android foundation includes email/password authentication, password recovery UI and deep-link handling, profile/role lookup, feature flags, update-manifest checking, subscription runtime display, and staff Subscription Control UI. The subscription administration database functions and constraints have been deployed to the FlowGen Supabase project. The Supabase project is active, and the initial Owner account and subscription have been provisioned.

Build #30 compiles successfully and its debug APK artifact is available from GitHub Actions. Physical-device testing is still pending, including login, registration, password recovery redirect, password update, subscription countdown, and staff subscription management.
## Arena Workspace (v0.5.98)

- Tab **Arena** berisi katalog agent yang bisa diaktifkan per pengguna: Prompt Engineer, Ide & Kalender Konten, Support, Metadata, Clip & Subtitle, Character & Storyboard, Asset Librarian, dan Admin Copilot (khusus Owner/Admin).
- Semua fitur FLOWGEN gratis, jadi tidak ada kunci langganan di sini. Yang membatasi hanya **kuota harian** per agent (pengaman biaya token, diatur di `arena_agents.daily_message_limit`) dan `staff_only`.
- **API key Arena tidak pernah ada di APK.** Hanya tersimpan di `provider_secrets` (grant `service_role`) dan dibaca edge function `arena-agent`, yang memverifikasi sesi, flag `arena`, saklar agent, staff-only, dan kuota sebelum meneruskan permintaan ke `https://api.arena.ai/v1/chat/completions`.
- **Bedah Video menerima link TikTok / Facebook / YouTube (0.5.98).** Di bawah tombol pilih video ada **…ATAU TEMPEL LINK TIKTOK / FB / YOUTUBE**: tempel URL → `UNDUH` (dialog unduh yang sama dengan Tools, `MotionUrlSource` + `VideoUrlImportRow`) → aplikasi mengambil 6 frame dari video hasil unduhan. Pilih dari galeri tetap tersedia.
- **Agent Bedah Video → Prompt (0.5.97).** Pilih satu video referensi; aplikasi mengambil **6 frame berurutan** di perangkat (`ArenaVideoFrames.kt`, `MediaMetadataRetriever`) dan menyusunnya jadi **satu contact sheet** bernomor + timestamp. Agent membaca arah gerak, tempo, dan gerak kamera, lalu menulis **prompt video bahasa Inggris + negative prompt + saran Motion Control**. Pengaturannya ada di `arena_agents` kode `motion` (kuota 20 pesan/hari), dan tab Arena membacanya otomatis — tidak perlu rilis APK untuk mengubah prompt sistemnya.
- **Tampilan 0.5.96: workspace per agent, bukan chat kosong.** Katalog memakai kartu beraksen (ikon, tagline fungsi, chip kuota/izin, pil ON/OFF) dan tiap agent punya halaman sendiri: kartu peran, **formulir khusus** dengan chip preset, lampiran History, **foto referensi**, tombol aksi gradien, lalu kartu hasil dengan tombol **Salin hasil** / **Buka Generate** / **Buka Metadata** / **Buka Clip**.
- **Foto referensi** untuk Character & Storyboard (maks 3) dan Prompt Agent (maks 2 gaya): pilih dari galeri, diperkecil ke 1024 px + JPEG 80 di perangkat, dikirim sekali pakai sebagai `image_url` data-URI, dan tidak disimpan di server.
- Agent bisa diberi **bahan**: tombol *Lampirkan History* merangkum 5 aktivitas History milik pengguna (tipe, model, tanggal, potongan prompt — tanpa URL media/email).
- Agent hanya menghasilkan **draf teks**. Tidak ada scope `execute:*`, jadi agent tidak bisa menekan Generate, mengubah akun, atau mengunggah media. Konsen 30 detik / 1x pakai di layar Generate tidak berubah.
- Migration: `supabase/migrations/20261221120000_arena_workspace.sql`. Deploy function: `supabase functions deploy arena-agent arena-admin`.
- Setup staff di aplikasi: Admin Center → Provider → **Arena API** — tempel API key (hanya 4 karakter terakhir yang tampil), nyalakan provider, atur saklar & kuota harian tiap agent, lihat pemakaian token hari ini. Tidak perlu SQL. Function: `arena-admin`. Flag `arena` di `app_settings → feature_flags` mengatur tampil/tidaknya tab tanpa rilis APK.
- Rincian rilis dan pengujian: [`docs/arena-motion-0.5.98.md`](docs/arena-motion-0.5.98.md), [`docs/arena-motion-0.5.97.md`](docs/arena-motion-0.5.97.md), [`docs/arena-workspace-0.5.96.md`](docs/arena-workspace-0.5.96.md), [`docs/arena-admin-0.5.95.md`](docs/arena-admin-0.5.95.md), [`docs/arena-workspace-0.5.94.md`](docs/arena-workspace-0.5.94.md), [`docs/arena-workspace-0.5.93.md`](docs/arena-workspace-0.5.93.md); rancangan: [`docs/arena-workspace.md`](docs/arena-workspace.md).
