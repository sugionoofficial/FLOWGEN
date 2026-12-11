# Google Flow: active models and exact selection — 0.5.55 (168)

## Scope and evidence

The user reports that **Omni 1.1 Flash has disappeared** and selecting **Omni 1.2 Flash fails**. Repository inspection found an obsolete default/fallback and several inconsistent browser paths: narrowly detected model popups, substring matching, badge-sensitive labels, menu-closure-as-success and an indefinitely cached `modelConfirmed` flag.

These are code defects addressed here, **not proof of the exact DOM/error encountered in the user's account**. No authenticated current Flow DOM, Google account credentials, live generation or paid credit usage was involved. Model availability and provider prices were not independently re-verified.

## Form and task policy

- Supported video list: **Omni 1.2 flash**, **Veo 3.1 lite**. Default: Omni 1.2. Motion: Omni 1.2 only, 10 seconds / one output.
- Generate, Motion and Bulk share the same list, normalization and existing cost estimates. Bulk no longer displays the retired three-video Omni 1.1 allowance. Omni 1.2 retains two videos/account, also limited by account credit ÷ per-video estimate; bulk eligibility remains credit ≥ 50.
- History reuse migrates a retired/missing model in the editable form, shows a notice and recomputes parameters/credit **before** the user presses Generate. Credit fitting normalizes even when credit is unknown or already sufficient.
- Execution is different from form migration: an old queued task with Omni 1.1, an unknown version/variant or a non-Motion model in a Motion task is rejected. It is not silently converted to a more expensive model. Supported spelling/case/whitespace is canonicalized without changing identity.
- Existing Omni 1.2 estimates per output: 360p/6s = 6, 720p/6s = 18, 360p/10s = 10, 720p/10s = 30. Motion: 360p = 10, 720p = 30. Veo remains 8s, no selectable resolution, 10 credits. These are retained repository estimates, not a new upstream pricing assertion.
- Ratios, Frames/Ingredients/reference handling, image models, per-plan/free-account access and MaxAdz/TikTok/backend behavior are not redefined.

## Browser model adapter

`app/src/main/assets/google-flow/model-picker.js` is injected alongside the existing inspection layer in both settings configuration and final Generate validation.

1. Parse exact **family + version + variant**. Case, whitespace/nonbreaking spaces, icon ligatures and known New/Baru/selection badges are presentation, not identity. `1.20`, Flash Lite/Fast/Pro, a family-only label or contradictory accessible labels do not match Omni 1.2 Flash.
2. Find visible model triggers and scoped popup choices: Material/model panels, `menu`, `listbox`, `radiogroup`, dialog/bottom-sheet/overlay roots, and `aria-controls`/`aria-owns` linked popups. Handle `option`, `menuitemradio`, radio, buttons and nested interactive controls; don't click an outer multi-model wrapper or an unrelated history/content button.
3. Require a unique, enabled exact choice. The model-specific click requires the existing inspector's **OK** result; its generic forced overlay/animation fallback is not used for model changes.
4. Confirm an exact visible trigger/summary or unique checked option. A dispatched click or closed menu is insufficient. A failed/no-op selection is bounded and stops with an actionable reason rather than silently falling back to another model.
5. For video drawers whose closed summary omits the model, retain a **30-second** receipt from visible evidence. It is bound to task, type, model, origin/project, summary and the same composer control. Changed observed source, reopening/clicking its controls, missing/replaced anchor, expiry or a conflicting visible model invalidates it. This is not an unlimited global boolean.
6. Seal only after the model popup/drawer closes. The final Generate gate checks the current task and receipt again. Upload delays (e.g. Frames) cause re-inspection/reconfiguration, not stale acceptance. This cannot prove invisible provider state; unsupported or unobservable layouts must stop.
7. Inspection diagnostics include bounded model-option labels/keys, visible selected identity and a reason (missing, disabled, ambiguous, unverified). The model helper does not access prompts, cookies, credentials, storage, hidden application state, network endpoints or native bridges. It refuses actions outside HTTPS `flow.google.com`.

The surrounding existing ratio/resolution/duration/output handling remains in place. This release does not claim that every pre-existing fallback for those parameters is strict; the **model** can no longer be accepted through a fuzzy fallback.

## Regression checks

```sh
npm install --prefix .cache/browser-test-deps --no-save --package-lock=false jsdom@26.1.0
node --test tools/test-google-flow-models.mjs tools/test-tiktok-browser.mjs
# Android SDK + Java 17 + configured Gradle are required for this command:
gradle --no-daemon :app:assembleDebug :app:testDebugUnitTest
```

- **40 Google Flow Node cases** execute the shipped helper and actual Kotlin-embedded settings/Generate scripts against isolated representative DOM fixtures. Includes listbox/options, linked popups, nested controls, badges, disabled/ambiguous/missing models, no-op/wrong-version clicks, task/page/TTL/anchor changes, fresh Frames evidence after upload delay, legacy checked model controls, inline/drawer image and Veo compatibility, and unchanged ratio/resolution/duration/output application.
- **21 JVM tests** in `FlowVideoParamsTest` cover model retirement and exact execution validation, History/form migration, Locale-independent identity, unknown/sufficient-credit early returns, existing cost tables, Motion/Veo constraints, Bulk defaults/credit limits and subscription gates.
- **31 existing TikTok Node cases** remain unchanged and run alongside the Flow fixtures locally. Existing backend/checkout/MaxAdz/TikTok/Android regressions remain CI dependencies.
- The new `Google Flow model selection tests` CI job is required by the Android compile job. Android CI explicitly validates the new JVM report (≥21 tests, zero failures/errors/skips) and uploads unit-test XML reports.
- Local sandbox has no Java/Android SDK. JVM/Compose/build verification therefore comes from **exact-head GitHub CI**, not a claimed local Android run.

## On-device acceptance after update

1. Install 0.5.55 (168). Open Generate → Google Flow → Video: Omni 1.2 Flash is default, Omni 1.1 is not selectable. Check the displayed credit estimate for the selected account/parameters.
2. Reuse an Omni 1.1 History item: confirm the migration notice and visible Omni 1.2 parameters before submitting. An already queued obsolete task should instead stop and ask for a new selection.
3. With an account that actually offers Omni 1.2, choose an affordable combination. Watch the inspected model option and actual selected label. Only a verified selection should reach Generate. **This step uses provider credit when the user submits; it was not performed by the coding agent.**
4. Check Motion and Frames with user-owned references, then an image and Veo task if desired/available. Confirm the visible selected parameters and resulting task model.
5. If the exact model is absent/disabled or the site uses an unknown layout, expect a stopped task (not another model). Use the in-app last status and **ANALISIS UI FLOW** for diagnosis; review/redact any broader existing inspection output before sharing. The model diagnostics added here are restricted to model controls, but the app's older full DOM inspection facility is broader.

## Publication sequence

Source PR → all exact-head checks → merge → signed new-version APK → verify release/tag/asset/digest and preserve prior assets → separate manifest-only OTA PR → checks/merge → verify remote `update/update.json`. Keep `forceUpdate=true` and `minSupportedVersionCode=1`; never overwrite the already published 0.5.54 APK. No backend deployment is required.
