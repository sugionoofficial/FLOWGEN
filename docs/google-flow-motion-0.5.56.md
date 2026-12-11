# Google Flow Motion / Ingredients — 0.5.56 (169)

## What the supplied inspection established

The reference video and image were attached, and upload/reference verification
had already succeeded. The requested task was Omni 1.2 Flash, Ingredients,
9:16, **x1**, 10 seconds, 720p. The settings panel had no readable model
identity/selector. The composer still showed **x4**, a **120-credit** quote and
an insufficient-credit warning. No Generate command was sent. The state machine
spent its attempts finding a model selector before ever attempting the output
control, then stopped at `INLINE_MODEL_NOT_FOUND`.

This does **not** establish the active model, the account balance, the correct
price of a different setting, or whether x1 will be affordable. In particular,
“Video”, ingredient duration and a price are not model identities.

The committed fixture is structural and sanitized. Some controls after the
truncated part of the supplied overlay were reconstructed from its text, not
captured as complete DOM. No real project/task/account identifiers, prompt,
reference filenames, signed media URLs, media content, cookies or login state
are included.

## Corrected ordering and output boundary

- Motion preconfigures settings before uploading its video references, which
  can change/hide Flow's model controls. It still rechecks after upload; an old
  pre-upload receipt does not become a permanent proof of the active model.
- Already-verified references skip the preliminary upload phase. The existing
  reference insertion checks remain in place; a missing chip is reinserted from
  the asset list, rather than treated as evidence that upload failed.
- Output is applied **before** waiting for model controls. It must match the
  requested number exactly; x10 cannot satisfy x1. Only unique, enabled,
  inspected output controls in a settings/menu scope are clicked.
- There is no `INLINE_OUTPUT_ACCEPTED` fallback and no mutation of requested
  output from the current Flow summary or from observed failure-card counts.
  An unresponsive/ambiguous/disabled output control stops without Generate.
- A credit warning is evaluated again after output/parameter changes and at
  final submission. An x4 warning is not taken to prove that x1 is unaffordable.
  A warning that remains for the configured task stops with a credit-specific
  message. Existing price estimates in the form are not changed or newly
  certified by this release.

## Missing model identity is not model verification

The exact-model path still uses `__fgFlowModels` and its scoped, short-lived
receipt. Wrong versions/variants, disabled controls, ambiguous evidence and
unverified selection never fall back to a similarly named model. The legacy
second/native-click path also rechecks exact identity, requested output and
credit warning; without proof it only monitors the already-sent command.

The special reference-only layout has an **explicit alternative**, not an Omni
alias: a native dialog headed **“Nama model tidak ditampilkan”**, offering
**Batal** or **Gunakan setelan Flow**. It says the requested model has not been
verified, displays the actual observed parameters and credit quote, and asks
permission to use those Flow settings for this one task.

The dialog is available only for a single foreground Motion task requesting
Omni 1.2 / Ingredients / 10s / x1 with actual video references. A normal task's
hidden WebView is temporarily exposed for this required native interaction;
it is not limited to staff inspection mode. Bulk/unattended tasks cannot grant
this permission. No dialog choice is made by automation, and lack of a response
never counts as approval.

`video-settings.js` requires all of the following before proposing consent:

1. HTTPS on the Flow host and unobservable model identity — not a wrong,
   conflicting or ambiguous identity, and not a visible model trigger/menu.
2. Exactly one visible reference-settings panel with selected Video,
   Ingredients and x1, the ingredient-based 10-second duration, and an exact
   composer ratio/resolution/duration/output match.
3. A unique **visible** credit quote, no insufficient-credit warning, verified
   references, exact expected video/image chip counts and no busy reference.
4. A stable snapshot for at least 400 ms; a pending proposal expires in five
   minutes. Changes during a dialog are rechecked, not accepted as a new quote.

An approval lasts at most 30 seconds, is bound to the task, page, requested
parameters, quote, composer/anchor and exact reference nodes, and is consumed
by **one** inspected Generate click. Native RAM-only consent must match the JS
receipt; calling the JS approval function alone is insufficient. Reference
mutations, parameter/price drift, reopening controls, navigation, leaving the
activity, cancellation, task changes and retry resets invalidate permission.
Consent is not stored in preferences, history, localStorage or sessionStorage.
There is no native/force-click retry for this reference-approved submission.
A later attempt must obtain fresh consent.

History stores `requested_model` separately. A reference-approved result is
labelled **“Flow (model tidak ditampilkan)”**, with
`model_selection=flow_reference_user_approved`, `model_identity_verified=false`
and `provider_quoted_credits`. Exact automatic submissions retain verified
identity; detected manual submissions are explicitly unverified rather than
being certified merely because something started. Audit/history flags can
survive process recovery, but they are not reusable execution permission.

## Regression validation

Run the DOM suites without accounts or provider calls:

```sh
npm install --prefix .cache/browser-test-deps --no-save --package-lock=false jsdom@26.1.0
node --test tools/test-google-flow-models.mjs tools/test-tiktok-browser.mjs
```

The Flow suite executes the actual Kotlin-embedded settings, Generate and
native-retry JavaScript plus both shipped helpers. It covers the supplied
reference-only shape, x4 → x1 ordering, no-op/covered/ambiguous controls,
remaining/new credit warnings, unknown-model consent, expiry/scope/reference
mutations, page-only forged approval, native retry guards, already-verified
references, and image/Veo/Frames/exact-model regressions. Native lifecycle,
history and output immutability also have source-level integration assertions;
these are not Android instrumentation tests.

CI additionally runs `:app:assembleDebug :app:testDebugUnitTest`. The report gate
requires at least **21 FlowVideoParamsTest + 12 FlowReferencePolicyTest** cases,
with zero failures/errors/skips, and uploads the XML reports. It then signs and
publishes the new APK only on main. The OTA manifest is updated separately
**after** the signed release asset/digest and exact-merge CI are verified.
Existing published tags/APK bytes are never replaced.

## Device acceptance / limits

No authenticated Flow session or paid generation was accessed by the coding
agent. Offline DOM tests and a successful Android build cannot prove that all
current account-specific layouts work on a physical device.

On the updated device:

- Start the same Motion task and confirm that x1 is installed before any
  model/credit error; references must not be duplicated.
- If Flow exposes Omni 1.2, verify the normal exact-model path. If the supplied
  reference-only panel recurs, verify the native dialog and its actual quote.
  **Batal must send nothing.** Accept only if the displayed settings/cost and
  the explicitly unknown model are acceptable.
- Keep the task open. Verify that changing references, quote or parameters,
  leaving/navigating the activity, or taking too long invalidates consent.
- A remaining insufficient-credit warning must stop, not trigger a blind
  retry. Approval must not allow x4 or label the result as verified Omni.
- Check an image task, Veo, Frames, and reference reinsertion. If the live DOM
  differs, use ANALISIS UI FLOW; diagnostics omit the approval token. Avoid
  publishing the full report's signed media URLs or personal information.
