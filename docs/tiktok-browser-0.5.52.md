# TikTok browser / inspection mode — v0.5.52 (165)

## Revised scope

The owner requested replacing TikTok developer/Accounts API onboarding with page inspection similar to Google Flow. This release makes **Browser / Inspeksi** the default tool. It does not require a TikTok developer app, App ID, Secret, business-domain email, or callback registration. It does **not** mean bypassing TikTok login, CAPTCHA, rate limits, account eligibility or platform rules.

This is an **experimental DOM adapter**. There was no authenticated TikTok page/device supplied to the coding environment. Selectors are conservative adapters tested against synthetic representative fixtures, not captured production HTML. Publication/build success is not proof of real TikTok login, supported layouts, typing, or delivery. Unsupported/ambiguous structures stop; do not label that state connected or sent.

The browser mode has no TikTok API transport, endpoint discovery, network interception, cookie export, hidden-state scraping, proxy credential flow or CAPTCHA solver. The ordinary TikTok page itself makes its normal network requests. Text AI still uses FLOWGEN's authenticated Cloudflare inference endpoint, with explicit consent; “no API TikTok” does not mean on-device/offline AI.

## User workflow

1. Android 9+; sign into FLOWGEN. Open **Tools → TikTok AI Reply → Buka browser TikTok**. Tools remain free/login-only.
2. Sign in manually on the real TikTok page (email/phone/QR or a supported login provider). CAPTCHA/verification must be completed by the user. Browser profiles are separate from Google Flow and separate per FLOWGEN user. Unsupported embedded login methods must not be worked around with copied cookies.
3. Open your own profile/menu. Press **Inspeksi**. A recognized signed-in navigation link or an editable own-profile marker can identify the username. An ordinary post author's link cannot. Confirm **Saya mengelola akun ini**. This is page-derived/user-confirmed identity, not API ownership verification.
4. Open **one owned post** in that browser or enter its full canonical `https://www.tiktok.com/@name/video/id` / `/photo/id` URL. Short links/arbitrary sites are not accepted in the native post field. Query/fragment tracking is discarded. The selected and detected accounts and post owner must all match before every action.
5. Choose an active model, tone, language, optional context and product facts. Consent to sending only the relevant comment/context/facts to Cloudflare. Credentials/account URLs are not AI inputs.
6. **Tinjau dulu** is the default. Start scans loaded comments and generates one draft per cycle. Pause to edit/review and approve one public reply. Optional **Otomatis** requires separate public-send consent and facts; AI classification plus native/server risk checks gate routine replies. All sensitive/ambiguous cases stay in review. Automatic consent explicitly includes older comments newly loaded in the current page; it does not claim the DOM provides reliable creation times.
7. Keep the browser visible. Pause, loss of focus, a native touch on the page, navigation, renderer loss, backgrounding, or a changed FLOWGEN session invalidates asynchronous work. There is no service/cron, hidden browser, automatic resume, scrolling of an entire account, post rotation or 24/7 guarantee. Manual scroll/reload is paused first; inspect and start again afterwards.
8. If unsupported, press **Salin inspeksi** and share that structure-only report. It contains adapter/version/operation/error codes, recognized marker/component names and counts, not HTML, text, usernames, input values, cookies, query strings, page URLs or tokens. No raw DOM exporter exists.

## Inspect-before-act contract

- Exact HTTPS page origins only for injection (`www.tiktok.com`, `tiktok.com`); login paths and third-party login pages never receive the adapter. Main-frame navigation uses a small explicit HTTPS host list; file/content/javascript/intent URLs, credentials and explicit ports are rejected. Third-party subframes may load HTTPS for the real page's login/CAPTCHA, but receive no injected code. SSL errors cancel; safe browsing remains enabled; no mixed content/file access/native JS bridge.
- Comment adapter requires a distinct top-level author handle + exact text inside one comment row. Identical author/text duplicates are ambiguous and excluded. Self comments, detected prior self replies and missing reply controls are not targets. This is conservative DOM correlation, not a guaranteed TikTok comment ID.
- Every action checks attachment, visibility, enabled state, unobstructed centre hit-test and stable geometry (250 ms). Out-of-viewport elements may be scrolled into view and checked again. No forced clicks on covered/unstable controls.
- Reply → recipient marker matching the exact username → a unique empty editor → insert once → verify exact text → unique Send control → reserve local attempt → one submit. Display-name-only recipient labels are deliberately unsupported. Custom scripts/selectors cannot come from the model or user content.
- A 36-character random nonce binds staged actions to exact account/post/comment/reply. A changed route/account/comment/editor, missing marker, login or challenge aborts. No retry of the final submit evaluation, even if it times out or the renderer dies.
- Only a matching self-authored reply rendered **under the same parent** is labelled **Balasan terlihat di halaman**. Empty input/success toast/a matching reply elsewhere do not prove success. After ~12 seconds without confirmation, pause and keep the result **uncertain**; never automatically resend. Moderation/permanent visibility is not guaranteed.

## Budgets, privacy and lifecycle

- One loaded post, at most 30 comments per snapshot and 50 session jobs. No guarantee of complete comment coverage. One inference followed by ≥20 seconds delay; shared server limits remain 4/minute, 60/day/FLOWGEN user and 1,200/day/project, UTC. No hidden model fallback or paid test inference.
- 1–30 send attempts/day/FLOWGEN-user/device (default 10), ≥2 minutes apart, identical reply blocked for 24 hours. These are **local**, not cross-device/server-enforced send limits. All attempted/uncertain outcomes count.
- The no-backup AtomicFile ledger persists SHA-256 comment/reply fingerprints, time and outcome for 30 days, with no raw account/comment/draft text. It is durably reserved before a possible send; write/read corruption fails closed, atomic backups are recovered, rollback of the device clock blocks sends. Clearing browser login does not clear these counters. Process restart cannot replay a previously attempted comment in the retention window.
- Comments, drafts and configuration fields remain in session memory; page/browser caches still follow WebView storage behavior. The browser's own cookies stay in Android's app-private, per-user WebView profile. Android backup is disabled; screenshot capture is disabled in this browser. Clearing login clears this isolated profile's cookies, WebStorage and cache, not other FLOWGEN providers or public TikTok replies.
- A non-exported same-UID ContentProvider in the main process supplies the **current FLOWGEN** identity/session for AI requests and checks. No stale child-process authentication repository is used. That token is never injected into a page, diagnostic report or Intent. The unexported singleTask Activity has process `:tiktok_browser`; Android 8 is blocked instead of sharing another browser's store. Closing that Activity terminates only its isolated process, allowing a different user's data-directory suffix on the next launch.
- Pause cannot undo an already executed click. Reservations persist even if execution/confirmation is interrupted; false negatives deliberately require manual checking instead of risking duplicates.

## Backend/legacy compatibility

- `tiktok-ai-reply` adds only `browser_draft`. It accepts text/model/consent fields and rejects extra fields such as cookies, tokens, URLs, account claims and selectors. It returns `mode: browser_assisted`, `sent: false`, classification and review requirement. It never contacts TikTok. `models` adds `browser_assisted: true`; the browser rejects an old deployment lacking that capability. Existing manual `draft` remains `draft_only`, `sent: false`, review-required, and uses the same quotas/allowlist/privacy rules.
- No database migration or TikTok app activation is required. Read-only preflight on project `oipycbtmsvundgkxqmuk` returned `api_enabled=false`, `connections=0`, `active_campaigns=0`. No change to live API configuration/credentials was made.
- Legacy Accounts API source/handlers are preserved, not silently repurposed. Native UI exposes explicit maintenance paths to pause/disconnect old API campaigns before using the browser. Admin defaults to browser instructions; it does not automatically request/save the legacy API configuration. Old OAuth deep links still enter the legacy completion screen.

## Validation and release checklist

- Offline JS DOM fixtures cover navigation, identity/ownership, malformed/ambiguous/edited comments, CAPTCHA/alerts, covered/disabled targets, exact recipient, empty/changed editor, idempotent staging, one-shot send, cancellation, account/post change and parent-scoped confirmation. Native source/manifest guards are checked too. These fixtures are not a live-site compatibility test.
- AI endpoint suites cover manual compatibility, strict browser fields, text-only classification, safety, allowlist, consent/quota and no TikTok calls; run against both source and exact minified deployment bundle (≤15,000 bytes).
- New JVM tests cover pure policy (9), durable/local-isolated/corrupt/recovery ledger (4) and browser intro controls (2). CI runs `assembleDebug` + `testDebugUnitTest`, plus all existing backend regressions. No local Android SDK/JVM is available in this coding sandbox.
- Required publication sequence: source PR/checks → merge → signed v0.5.52 APK → verified asset metadata → OTA-only manifest update preserving update policy. Never replace an existing pinned release asset.
- **Owner-approved on-device acceptance remains pending:** manual login on supported WebView, account/post identity, current DOM marker compatibility, CAPTCHA pause, exact recipient/editor behavior, one specifically approved reply on a suitable owned test post, read-only confirmation, pause/background/restart, and isolated logout. No public-comment sends or live AI inference are authorized as an agent smoke test.

## Recorded pre-publication evidence

- Initial PR353 Android/backend CI `48540762998` succeeded, including `:app:assembleDebug :app:testDebugUnitTest` (job `149132181163`). Individual XML reports were not downloaded; this is workflow/check status evidence. Additional final-head checks are recorded on the PR.
- `tiktok-ai-reply` deployed as **ACTIVE v3**, `verify_jwt=false` with application-level bearer authentication. Function ID `1b89a6d0-f8ba-4785-9496-101186545d25`. The deployed source was read back and includes the browser capability/action with no TikTok transport. The tested local artifact is **11,478 bytes**, SHA-256 `527ba59171d6f0647fd01bfadcedcec9c87c8fa27d915726b45f1fe5af977724`.
- Deployment extends inference only; TikTok OAuth/admin/connection/worker functions, credentials and database schema were not modified. No paid inference or public reply was invoked.
- Harmless unauthenticated production `browser_draft` smoke request `3309` returned **401 / login_required**, `draft-v1`, no timeout/error. No reusable credentials or user content entered the request queue. Authenticated AI behavior is covered by mocks, not a production paid-inference test.
