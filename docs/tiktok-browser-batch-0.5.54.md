# TikTok “Kirim semua dengan AI” — v0.5.54 (167)

## User workflow

1. Sign into TikTok manually in FLOWGEN, confirm the detected account, and open an owned post with loaded comments.
2. Select an active AI model, language/tone, truthful content/product facts or FAQ, an attempt limit, and consent to AI text processing.
3. Press **Kirim semua dengan AI**. This reads the current page and prepares a finite queue; preparing or cancelling the confirmation does not generate AI text or click Send.
4. The confirmation shows the account/post, eligible comment count, exclusions, model and remaining daily attempt budget. Give **one public-send approval for that queue**, then press **Jalankan AI & kirim semua**. There are no per-comment approval checkboxes in this workflow.
5. AI creates missing drafts and FLOWGEN sends only replies that pass server classification and local automatic-safety checks. The browser shows drafting, send-spacing countdown, observed replies, held/skipped items and unfinished items. It stops when the finite queue is complete or a stop condition occurs.

Manual draft review and the existing continuous page-monitor mode remain optional secondary actions. Neither is required to run one approved batch. Nothing sends just by opening the tool; the continuous-mode checkbox is not silently enabled by the batch button.

## Scope and safeguards

- Approval covers at most 30 currently loaded, unique comments on one owned post, within the existing 50-job session queue. It can include older loaded comments. Newly loaded comments are **not appended after approval**.
- The account, canonical post, target keys, AI settings and daily limit are frozen. The confirmation expires after five minutes before starting; an already-running approved queue is not stopped simply because its send spacing takes longer. A changed account/post/session/settings, page touch, navigation, focus loss or backgrounding stops work. The browser must stay open and active; there is no background service or automatic resume.
- Self comments, existing self replies, unsupported reply controls, ambiguous duplicates, manually skipped jobs and any previously attempted comment are excluded. Persistent uncertain/observed attempts remain counted and deduplicated.
- A cached draft is reusable only if its exact comment/context/facts/model/tone/language fingerprint matches. A matching unsafe classification is held, not repeatedly regenerated to obtain a different safety answer. Changed inputs require fresh classification.
- Sensitive/ambiguous replies, missing safety classification and repeated identical replies remain held. Bulk approval is not permission to bypass account/recipient/editor/visibility/challenge checks. Held items can still use the separately approved manual review path.
- AI requests are paced at least 20 seconds apart within the browser session and retain the existing server quotas. Send attempts stay at 1–30/day/device (default 10), at least two minutes apart, with the 24-hour identical-reply guard and 30-day comment fingerprints. The UI counts down a send gap instead of requesting another user click.
- Every possible send still uses the original durable ledger reservation and one-shot DOM submission. Only a matching self reply under the same parent is counted as observed. An uncertain outcome, CAPTCHA/site warning, unsupported editor/recipient, provider error or invalid session stops the remaining batch; no automatic resend or hidden fallback.
- Preparing a batch can add unsent jobs to RAM, but cannot submit, make paid inference, change cookies, or consume the send ledger. Cancelling the dialog does not authorize any of those actions.

## Diagnostics and compatibility

Delivery errors now name the stage (open Reply, fill, ready, submit or observe). A DOM timeout explicitly pauses the operation. The structure-only report retains `last_delivery_issue` (operation, code, `not_submitted` or `uncertain`) even after another read-only inspection. Optional batch diagnostics contain only counts and a fixed phase, not account names, URLs, comment/draft text, AI facts, HTML, cookies or tokens.

This is a native queue/control change. No TikTok selector, recipient check, CAPTCHA handling, private endpoint, backend function, database schema, provider configuration or secret is changed. It does **not** establish a fix for an unreported live delivery/layout failure: a page whose recipient/editor is not recognized will still stop safely, now with clearer diagnostics. Real-device recipient/editor/delivery acceptance remains necessary; no paid AI/public-comment smoke test is performed by the agent.

## Regression and release gates

- Existing offline DOM/privacy/send and contrast checks plus batch wiring/diagnostic privacy guards: 31 cases.
- New JVM tests: 12 batch-policy, 14 fake-clock/AI/sender runner, and 5 Compose confirmation/action/progress cases. They cover one approval, frozen bounded targets, all-input draft stamps, no unsafe reroll, quota/spacing/duplicates, cancellation, uncertain stop, context changes, model/provider failures and non-misleading result counts.
- CI must pass `assembleDebug`/`testDebugUnitTest` and all existing backend regressions on the exact source head.
- Source version 167/0.5.54; the OTA manifest stays on shipped 166/0.5.53 until the signed APK is published and its metadata/digest verified. The follow-up OTA-only update preserves `forceUpdate=true` and `minSupportedVersionCode=1`. Do not replace existing pinned APKs.
