# Google Flow Motion / Indonesian settings — 0.5.58 (171)

## Finding and reproduction

The new inspection stopped **before Generate**, not at a proven provider render
failure. Upload and references were marked verified; the composer showed
**Video / 720p / 10 dtk / 9:16 / x1**. The selected mode was **Bahan** and the
visible quote was **30 kredit**. No model name/selector was observable and no
reference-settings proposal had been created. The installed APK version was
not included in the report.

The settings orchestrator already recognized Bahan as Ingredients. The separate
final `video-settings.js` lock, however, required the exact English selected
label `ingredients`. It therefore rejected the otherwise matching localized
snapshot before the existing unknown-model consent dialog could be offered.

An executable regression using the shipped helper and actual Kotlin-embedded
settings script reproduced the same sequence on the old code:

```text
VIDEO_MODE_CONTROL_WAIT
VIDEO_MODE_SET
REFERENCE_SETTINGS_WAIT (20 times)
REFERENCE_SETTINGS_UNVERIFIED (21st reference check)
```

With the fix, the same sanitized fixture reaches
`REFERENCE_MODEL_APPROVAL_REQUIRED` after a stable snapshot, without model
selection clicks, output changes or a Generate click. A simulated native
approval then reaches `REFERENCE_SETTINGS_VERIFIED` and allows one mocked DOM
submission only. This is an **offline state-machine reproduction**, not proof
that a live provider job succeeds on the affected device.

## Narrow repair

- Canonicalize only **whole visible selected labels**: Bahan / Ingredient(s) /
  Material(s) map to Ingredients. Gambar maps to Image, and Frame / Frames /
  Bingkai map to Frames so conflicting localized selections still fail closed.
  Merely seeing the word Bahan in the ingredient-duration description cannot
  prove the selected mode. Hidden, missing or unselected controls do not count.
- Use the shared visible-summary parser for the settings duration record, so
  `10 dtk`, `10 detik` and `10s` all record `10`, instead of a blank duration.
- Do not change reference upload/insertion, requested output, model catalog,
  pricing estimates, subscription rules, the backend or any provider account.

The previous boundaries from [0.5.56](google-flow-motion-0.5.56.md) remain:

1. Exact model identity, when observable, is still mandatory on its normal
   path. Wrong versions, conflicting identities or an unselected model menu
   cannot obtain the reference-only exception.
2. The exception still requires a Motion/video/Ingredients task requesting
   Omni 1.2 Flash / x1 / 10s, exact ratio/resolution/duration/output, verified
   references with the expected video/image chip counts, no busy references,
   one visible settings panel and a visible unique credit quote.
3. **30 credits is not evidence of Omni 1.2, an account balance or affordability.**
   Insufficient-credit warnings still block; output cannot silently become x4.
4. The foreground native dialog must explicitly disclose the unknown model,
   exact settings and quote. Batal or no approval sends nothing. Bulk/background
   execution cannot approve. Native RAM-only approval must match the JS receipt.
5. Approval remains task/page/parameter/quote/reference-bound, expires after
   30 seconds, is invalidated by drift/reset/navigation/pause and is consumed
   once. No forced or second-click retry is added. A new attempt needs fresh
   consent. History remains **Flow (model tidak ditampilkan)**, not verified Omni.

## Sanitized fixture and regression coverage

`tools/fixtures/google-flow-reference-settings-id.html` contains only UI
structure and localized labels. The original overlay HTML was truncated; its
later controls are **representative reconstructions** from the text/summary,
not a complete captured DOM. There are no private project/task IDs, original
prompt or filenames, signed URLs, media, credentials or authenticated state.
The English x4/120-credit fixture remains to guard the earlier output-first fix.

```sh
npm install --prefix .cache/browser-test-deps --no-save --package-lock=false jsdom@26.1.0
node --test tools/test-google-flow-models.mjs tools/test-tiktok-browser.mjs
```

Local result: **83 Flow + 31 TikTok checks passed**, zero failures or skips.
The 17 new Flow cases include the localized pre-submit failure, dtk/detik
recording, explicit versus page-only approval, one-click behavior, x4 to x1,
credit warnings, selected/hidden/contradictory labels, parameter/cost/reference
mismatches, wrong/ambiguous model controls and consent invalidation. Existing
English, image, Veo, Frames, exact-model and retry-guard coverage still runs.
No test contacts Google Flow or performs a paid generation.

Android compilation/JVM validation runs in CI because this workspace has no
local Java/Gradle installation. The existing required report gates include
21 `FlowVideoParamsTest`, 12 `FlowReferencePolicyTest`, 9 `AdminListLoadStateTest`
and 10 `AdminSubscriptionUiTest` cases, with no failures/errors/skips. Source CI
and main signed publication must pass before the separate manifest-only OTA
change. Published APK assets/tags are not overwritten.

## Affected-device acceptance

No private media URL was fetched and no authenticated Flow session, live bill,
phone or paid generation was tested by the coding agent.

After updating, start a **new** Motion attempt in the foreground rather than
reusing the old stopped browser state. For this reference-only layout:

- Verify x1, the two references, 720p, 10 seconds and 9:16 without duplicate
  uploads. An observable exact Omni model should continue on the ordinary path.
- If the model stays hidden, the native **Nama model tidak ditampilkan** dialog
  should appear instead of 21 settings waits. Review the actual current cost
  and only choose **Gunakan setelan Flow** if those settings and an unknown
  model are acceptable. Choosing **Batal** must not submit anything.
- Changing references/settings/cost, leaving the screen or allowing approval
  to expire must stop this authorization. Remaining credit warnings must stop
  rather than cause blind retries or increased output.
- If the live UI differs, use ANALISIS UI FLOW again. The report may contain
  private media URLs and prompts; do not publish the full raw dump. Offline
  fixtures cannot guarantee compatibility with every account-specific layout.
