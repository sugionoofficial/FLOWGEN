# Google Flow Motion / ingredient-locked duration — 0.5.59 (172)

## What changed in the new inspection

The requested Motion task was Omni 1.2 Flash / Ingredients / 9:16 / x1 /
**10 seconds** / 720p. Flow's summary and its ingredient-duration label both
showed **9 dtk**, with a **27-credit** quote. Bahan was already selected and
recognized, upload/references were marked verified, model identity remained
unobservable, and **Generate had not been clicked**.

This differs from the 10-second/30-credit localization case fixed in 0.5.58.
The orchestrator spent 15 duration checks seeking a selectable 10-second option,
then emitted `INLINE_DURATION_ACCEPTED` with `durationAccepted=9`. The separate
reference lock and native policy still required the original 10 seconds, so the
proposal stayed null and the 21st reference check returned
`REFERENCE_SETTINGS_UNVERIFIED`.

An offline regression against the previous code reproduced that sequence using
the existing sanitized Indonesian fixture with its duration/quote set to 9/27.
The raw report was not saved. Its overlay HTML was truncated and partly
Markdown-corrupted; reconstructed controls remain explicitly documented in the
fixture. The installed APK version was not included in the supplied report.

The Motion trim UI already permits a selected segment between one second and
the ten-second request cap. A file shorter than the target, sample/container
boundaries, or provider duration interpretation can produce a shorter reported
lock, but **the report does not establish which happened to this private file**.
No media was fetched, trimmed, padded, duplicated or uploaded during diagnosis.
The fix does not guess duration from 27 credits or claim a provider render,
balance, charge or precise source-file duration was verified.

## Requested versus proposed duration

The original task remains **10 seconds**. The narrow reference-only exception
can propose a separately observed whole-second ingredient duration of **1–10**,
never longer than the requested Motion cap. That is not a new model-duration
catalog and does not certify provider support beyond the actually inspected UI.

A proposal still requires all existing evidence:

- foreground single Motion/video/Ingredients task requesting the supported
  Omni model and x1; no bulk/background approval;
- model identity genuinely unobservable, not a wrong/ambiguous model or a
  visible model selector/menu;
- verified references, exact expected video/image chip counts, no busy chip,
  one visible reference-settings panel, selected Video/Bahan/x1;
- exact requested ratio/resolution/output, a unique visible credit quote and
  no insufficient-credit warning;
- the **visible ingredient-duration label and composer summary must agree**.
  A plain, missing, hidden, ambiguous, out-of-cap or conflicting duration does
  not qualify. An enabled selectable-duration button prevents treating a
  shorter value as this reference-only lock;
- a matching snapshot stable for at least 400 ms. Changing duration at an
  unchanged price still restarts this interval; an unreadable intermediate
  snapshot cannot count as stable evidence.

The reference proposal is read **before** generic duration retries. It carries
`requestedDuration=10`, `duration=9`, `durationSource=ingredient` and the observed
quote for the supplied shape. Nothing is submitted at this stage. The request
object, output and model identity are not silently changed.

## Explicit native choice and final gate

For the shorter-duration case, the native dialog is headed **Durasi dan model
Flow perlu konfirmasi**. It explains that the requested model remains
unverified, displays requested 10 seconds versus observed 9 seconds, says that
accepting will use **9, not 10**, and shows the actual parameters/credit quote.
It offers the existing **Batal** / **Gunakan setelan Flow** choices.

Native validation checks the original requested duration, ingredient provenance,
observed duration bounds, task, model request, ratio/resolution, x1, credit quote
and foreground eligibility. It stores the approved duration with the native
token/quote in RAM only. The verified-settings callback also requires this
native approval before progressing to the final Generate check.

The JS approval and final `verify`/`consume` calls bind the approved duration as
well as task/page/requested parameters/references/quote. Supplying the correct
token and price without the native duration, or supplying 10 instead of 9,
cannot authorize a click. Changing both displayed durations at the same price
also invalidates the current check. Detached panel evidence can only invalidate
an existing receipt, never supply a new duration/model authorization.

Approval still expires after 30 seconds and permits one inspected click, not a
forceable/native second-click retry. Cancel, page/task/reference/parameter/quote
drift, pause/navigation or retry reset require fresh permission. No response
is not consent. The ten-second/equal-duration path keeps the same explicit
unknown-model dialog. Credits never provide evidence of model identity.

Outside this narrow exception, Motion does **not** use the generic
`INLINE_DURATION_ACCEPTED` fallback. An exact model identity alone cannot
certify a conflicting or unreadable Motion duration. A real 10-second control
can still be selected, but the updated summary must agree; a stale checked
button cannot override a nine-second summary or wait indefinitely. Final
Generate independently checks this duration boundary.

## History, form and diagnostics

- `taskDuration` is unchanged. After an approved submission, history's
  `duration` is the approved provider-reported value; `requested_duration`
  preserves the original request. `provider_duration` and
  `duration_source=ingredient_user_approved` identify the evidence source.
  This is not a measurement of the rendered media's exact file length.
- All four history metadata writers use the same recording helper. Submitted
  audit duration survives process recovery, but the native token/consent duration
  does not. Legacy approved records could only have the original ten seconds;
  recovery does not create permission for another submission. An in-flight
  callback records that dispatched attempt's duration/quote, not mutable consent
  that may have been cleared on pause; another task's callback is ignored.
- The model remains **Flow (model tidak ditampilkan)** with the requested model
  separately recorded. There is no claim that Omni was observed.
- The form keeps its ten-second target and existing estimates; it now labels
  the credit table as an estimate and explains the separate reference-duration
  confirmation. No model list, price table, upload, trim, audio, subscription or
  MaxAdz behavior changes.
- ANALISIS UI FLOW adds APK version and `referenceSettings` containing only
  numeric requested/summary/ingredient durations plus an allowlisted reason.
  Proposal diagnostics include both durations but omit the approval token.
  The rest of the existing raw inspection may still contain private data;
  avoid publishing it in full.

## Validation and release procedure

```sh
npm install --prefix .cache/browser-test-deps --no-save --package-lock=false jsdom@26.1.0
node --test tools/test-google-flow-models.mjs tools/test-tiktok-browser.mjs
```

Local result: **105 Flow + 31 TikTok checks passed**, zero failures/skips. The
22 additional Flow cases cover the new pre-submit stop, explicit 9s consent,
English/Indonesian locks, cancel, missing/wrong native duration, same-price
changes, snapshot stability, caps, hidden/mismatched/selectable durations,
parameter/reference/quote guards, expiry, exact-model Motion behavior, the
final independent duration gate, diagnostics and native source integration.
These execute the shipped helpers and Kotlin-embedded JS with synthetic DOM;
Android native integration assertions are source-level, not device tests.

The JVM policy suite adds nine cases for native eligibility/bounds, original
request immutability, accurate consent copy and history duration. CI now requires
**21 FlowReferencePolicyTest + 21 FlowVideoParamsTest** cases and the existing
**9 admin state + 10 Compose** cases with zero failures/errors/skips. Android
compilation/JVM execution runs in CI; this workspace has no Java/Gradle.

The initial source PR run compiled far enough to execute the JVM tests but
failed when Robolectric's separate Maven downloader could not fetch its Android
9 runtime jar (`IOException`). This is not a passing Android gate, and the
available annotation did not establish the HTTP/network root cause. Test-only
SDK 28 and compile-resource SDK 35 jars for the existing Robolectric 4.14.1 are
now explicitly resolved by separate Gradle configurations and copied into the
ignored build directory. Robolectric uses those jars offline; missing jars fail
rather than skip tests. No test assertion, SDK level, timeout or APK dependency
is relaxed. CI annotations expose suite counts and retain both ends of a failed
stack so future resolver errors remain diagnosable. The final source head must
pass all the same gates before publication.

Source PR CI and exact-main signed publication must succeed before a separate
manifest-only OTA PR. Release tag, public asset digest/notes and manifest bytes
are checked; existing published APKs/tags are never overwritten. No schema,
server deployment, production account or payment mutation is needed.

## Updated-device acceptance

No authenticated phone/Flow session, private media URL or paid generation was
accessed by the coding agent. Offline/CI results cannot prove every live layout.

Start a **new foreground Motion task** after updating. For the reported shape,
expect a native dialog showing requested 10 seconds, Flow 9 seconds, x1, 720p,
9:16, the current quote (27 in this report), and an unknown model warning.

- **Batal** must send nothing. Accept only if the actual duration/cost and
  unobserved model are acceptable. If exactly ten seconds is required, decline
  rather than accepting a nine-second task; this fix does not pad or repeat
  the private source video to force the provider's duration.
- Changing the quote/references/settings, leaving the screen or allowing consent
  to expire must stop the current authorization. No duplicate upload or x4
  substitution should occur.
- After an accepted submission, history should show the approved duration with
  the requested value retained separately, never label the model verified Omni.
- If another guard stops the task, share the APK version and sanitized
  `referenceSettings`/status fields first; avoid raw signed media links/prompts.
