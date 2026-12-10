# TikTok browser text contrast — v0.5.53 (166)

## Cause and fix

The standalone browser Activity installed a dark Material color scheme but drew its root with `Column.background`. A color scheme alone does not supply `LocalContentColor`. Plain `Text` therefore inherited black, making the browser title, selected-account label and queue/history headings unreadable against the dark native UI. Some controls remained readable because Material components supplied their own content colors.

`TikTokBrowserTheme` now supplies an explicit opaque foreground/background pair through a full-size root `Surface`. Main text is `#F4F4F7`; secondary text is `#C5C5D0`. Background, panel and reply-card colors remain dark. Cyan action buttons retain a contrasting dark foreground rather than forcing all text white. Reply cards explicitly provide their own readable content color, and the startup/error screen uses the same theme.

This applies only to FLOWGEN's native browser controls. It does not inject colors into TikTok, alter login/CAPTCHA, change DOM inspection or public-send behavior, modify AI services, or add any cookie/logout/storage-clearing operation. No database migration or edge-function deployment is needed.

## Regression coverage

- Offline browser suite: 27 existing DOM/safety cases plus native-theme wiring and palette-contrast checks (29 total).
- Eight new Robolectric/Compose tests check actual text-layout colors: system light/dark modes, normal-text contrast of at least 4.5:1, reply-card inheritance, startup error and close action, text input/label, primary-button contrast/disabled state, and review-dialog text.
- Android compilation and JVM UI tests run in CI; this sandbox has no local Android SDK/JVM. The tests do not log into TikTok or send public replies.

## Publication

Source version is 166 / 0.5.53. Keep the existing v0.5.52 APK and OTA manifest pinned until the new signed APK is published. Then update only `update/update.json` to the new verified asset URL and SHA-256, preserving `forceUpdate=true` and `minSupportedVersionCode=1`. Existing published assets must not be replaced.

Physical-device confirmation of the corrected colors remains distinct from CI/UI regression success. This contrast-only release makes no new claim about live TikTok editor or delivery compatibility.
