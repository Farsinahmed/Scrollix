**Spike results pending**

# Scrollix

Scrollix is an offline-only Android self-control application (`minSdk = 30`, `targetSdk = 34`) built with Kotlin, Jetpack Compose (Material 3), Hilt, Room (WAL mode), DataStore, WorkManager, and Coroutines/Flow. It tracks short-video app usage and vertical scrolling for Instagram, YouTube, Facebook, and Snapchat without reading screen content, enforces daily time and scroll limits with a full-screen accessibility focus overlay, and unlocks temporarily after device lock-screen authentication and an intentional reason prompt.

## Install

Debug and release builds use distinct application IDs (`applicationIdSuffix = ".debug"` on debug vs the base ID on release), distinct launcher labels (`Scrollix Debug` vs `Scrollix`), and distinct `${applicationId}.fileprovider` authorities. Because of this:
- Debug and release builds can be installed side by side on the same phone with **separate local databases** and **separate Accessibility Settings entries**.
- A release APK signed with a different keystore than an earlier install of the same `applicationId` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. The only fix is to uninstall the existing build first (which deletes all local app data).
- Before installing a release build for real use, create a release keystore **once** with `keytool`, back it up securely **outside** this repository, and never regenerate it:

```powershell
keytool -genkeypair -v -keystore C:\secure\scrollix-release.jks -alias scrollix -keyalg RSA -keysize 2048 -validity 10000
```

Configure the keystore in `local.properties` (git-ignored) or environment variables (`SCROLLIX_KEYSTORE_PATH`, `SCROLLIX_KEYSTORE_PASSWORD`, `SCROLLIX_KEY_ALIAS`, `SCROLLIX_KEY_PASSWORD`):

```properties
scrollix.keystore.path=C:\\secure\\scrollix-release.jks
scrollix.keystore.password=<store-password>
scrollix.key.alias=scrollix
scrollix.key.password=<key-password>
```

If keystore properties are absent, `./gradlew assembleRelease` falls back to debug signing for local verification only and emits a build warning.

### Build & Install Commands

```powershell
# Debug APK (includes Debug Spike service in src/debug)
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk

# Release APK (R8 minified, log-stripped, zero debug spike code)
.\gradlew.bat assembleRelease
adb install -r app\build\outputs\apk\release\app-release.apk
```

> **Schema Note:** Room schema version is `1` with no migrations before first release. If you previously installed an older development build with an earlier v1 schema, uninstall it before installing the latest build.

## Permissions & Restricted Settings

1. **In-App Disclosure**: Scrollix displays an explicit privacy disclosure before requesting permissions:
   > "Android delivers window-change events from all apps. Scrollix reads only the app's package name and ignores everything from apps it does not track. No screen content is read."
2. **Android 13+ Restricted Settings (Sideloaded APKs)**:
   - Open **App info** (`Settings > Apps > Scrollix` or **Open App Info** in onboarding) -> tap the **three-dot menu** -> **Allow restricted settings** -> confirm your screen lock.
3. **Accessibility Service**: Enable **Scrollix** in Accessibility Settings. (In debug builds, a separate **Scrollix Spike (debug only)** entry also exists; enabling both triggers a dual-service warning.)
4. **Usage Access (Optional)**: Granting `PACKAGE_USAGE_STATS` enables periodic foreground-time reconciliation (`Time accuracy: enhanced`). Skipping it leaves tracking working via accessibility events (`Time accuracy: standard`).
5. **Notifications**: Optional; warning, break reminder, and unlock fallback channels use `IMPORTANCE_HIGH` so heads-up popups appear over apps. If denied, alerts appear as in-app Dashboard banners and Strategy 2 notification fallback is skipped in favor of Strategy 3 (in-app Dashboard **Unlock**).
6. **Battery Optimization & Lock Screen Check**: Set battery usage to **Unrestricted** and verify `KeyguardManager.isDeviceSecure` is true.

## Phone Brand Battery Settings

Some manufacturers aggressively stop background or accessibility services by default. For reliable tracking and focus enforcement:
- Set Scrollix battery usage to **No restrictions** or **Unrestricted** (`Settings > Apps > Scrollix > Battery`).
- Enable **Auto-start** / **Background activity** if your phone brand provides that toggle.
- Lock Scrollix in the **Recents** screen if your launcher offers app pinning/locking.

## How Scroll Counting Works

- **Allowed `AccessibilityEvent` fields & Web Browser URL-bar matching**: For native apps, Scrollix reads only `eventType`, `packageName`, `eventTime`, `scrollDeltaX`, and `scrollDeltaY` and never reads on-screen feed text. Only when a supported web browser (`Chrome`, `Firefox`, `Samsung Internet`, `Edge`, `Brave`, `Opera`, `Vivaldi`) is in the foreground, `BrowserUrlReader` inspects only the browser's address-bar node in memory against `WebHostMatcher` (`youtube.com` / `youtu.be` -> YouTube, `instagram.com` -> Instagram) without logging or storing any URL, attributing time, scrolls, and Focus Lock to that app.
- **Dynamic toggling & `UNKNOWN` bootstrap**: `TYPE_WINDOW_STATE_CHANGED` stays enabled to detect app switches (with neutral windows `com.android.systemui`, active IME, and system dialogs ignored, and a 600 ms exit confirmation delay). `TYPE_VIEW_SCROLLED` is enabled in `UNKNOWN` (on service connect, restart, or screen unlock) and while a supported app is confirmed foreground, and disabled immediately when another app is confirmed foreground or the screen turns off.
- **Direction classifier & retroactive bursts**: `ScrollDirectionClassifier` classifies samples as `VERTICAL` (`|dy| >= minVerticalDeltaPx` and `|dy| >= 2 * |dx|`), `HORIZONTAL`, `DIAGONAL`, or `UNKNOWN` (`dx == 0 && dy == 0`). `HORIZONTAL` and `DIAGONAL` samples are ignored. Qualifying bursts (`>= 2` vertical samples within 5 seconds, debounced at 400 ms default) count the first event retroactively so a 2-event burst counts 2 and a 5-swipe sequence counts 5.
- **All vertical UI labels**: Scroll counts are labeled `scrolls (approx.)` everywhere.

## Calibration Guide & How to Apply Spike Results

1. Open **Settings > Debug & Calibration** and select one of the 4 apps.
2. Tap **Start 20s Calibration**, switch to the target app, and swipe naturally while counting your real swipes.
3. Return to Scrollix and enter your real swipe count:
   - `0.8 .. 1.25`: `GOOD`
   - `0.5 ..< 0.8` or `> 1.25 .. 2.0`: `APPROXIMATE`
   - `< 0.5` or `> 2.0`: `UNRELIABLE` (scroll limit disabled in `AUTO` mode; time tracking and time limits stay active).
4. **How to apply spike results**: After running `docs/SPIKE_INSTRUCTIONS.md` on a real phone and filling `docs/SPIKE_RESULTS.md`, update only `AppCatalog.orderedApps[*].defaultThresholdConfig` and `defaultReliability` in `core/model/src/main/kotlin/com/scrollix/core/model/AppCatalog.kt` with no code changes elsewhere.

## Testing

- **Release manifest tests (`app/src/test/kotlin/com/scrollix/app/ReleaseManifestHygieneTest.kt`)**:
  - `releaseMergedManifestHasOnlyAllowlistedPermissionsAndExportedComponents` targets the **release** merged manifest (`processReleaseMainManifest`), enforcing the exact permission allowlist, zero `INTERNET` / `SYSTEM_ALERT_WINDOW` / `QUERY_ALL_PACKAGES` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, backup exclusion, explicit `android:exported`, and zero spike components.
  - `debugManifestAddsOnlySpikeAndDebugToolingComponentsAndNoExtraPermissions` compares **debug** vs **release** merged manifests.
  - Gradle task `verifyReleaseNoSpike` checks the release merged manifest, R8 mapping, and release APK `.dex` entries for absence of `com.scrollix.app.spike`, `SpikeAccessibilityService`, and debug-only warning logic.
- **Unit & Robolectric tests**: Run `./gradlew check` across `:core:model`, `:core:database`, `:core:domain`, `:core:data`, and `:app` (`testDebugUnitTest` and `testReleaseUnitTest`).
- **Instrumented test (`app/src/androidTest/kotlin/com/scrollix/app/LockFlowInstrumentedTest.kt`)**: Compiled and executed via `.\gradlew.bat connectedDebugAndroidTest` on a local Android 14 (`API 34`, `google_apis/x86_64`, WHPX-accelerated) emulator (`scrollix_api34`): `:app:connectedDebugAndroidTest` ran `LockFlowInstrumentedTest#simulatedScrollsTriggerFocusOverlay` (1 passed, 0 failed); full physical-device 4-app verification steps are in `MANUAL_TEST_CHECKLIST.md`.

## Limitations

1. **Counting is approximate**: Without reading screen content, all vertical scrolling in a tracked app is counted (including home feed and comments), not only Reels or Shorts.
2. **Variants, clones, and other users are not tracked**: Instagram Lite, YouTube Go, Facebook Lite, cloned apps, work-profile copies, and secondary Android users use different package names or user contexts and are not tracked. Adding another package requires one `AppCatalog` entry plus a calibration pass.
3. **Web browsers and third-party clients**: Supported Android web browsers (`Chrome`, `Firefox`, `Samsung Internet`, `Edge`, `Brave`, `Opera`, `Vivaldi`) detect `youtube.com` / `youtu.be` and `instagram.com` via memory-only URL-bar host matching; unlisted custom browsers, in-app WebViews, `m.facebook.com`, and third-party clients are not tracked or locked.
4. **Self-control tool, not parental control**: Force-stop, uninstall, disabling the accessibility service, and clearing app data in system settings bypass the lock. Scrollix is a self-control tool, not parental control.
5. **Picture-in-picture, background audio, floating windows, and split-screen**: Picture-in-picture, background audio, and floating windows are not tracked, and in split-screen only the focused window's package is seen.
6. **Audio focus, media pause, and compact focus popup**: Showing the compact Focus Lock popup card requests transient audio focus (`AUDIOFOCUS_GAIN_TRANSIENT`) and dispatches `KEYCODE_MEDIA_PAUSE`, which also pauses other media such as music; some apps ignore the key event while the compact popup with **Close** and **Unlock** remains centered on screen.
7. **UNKNOWN bootstrap & toggle latency**: The first moments after an unlock or service restart may be tracked from the first event (`UNKNOWN` bootstrap). Scroll events are enabled only while a tracked app is in the foreground, adding a small toggle latency.
8. **Phone brand background kills**: Phone brands may stop background services; see **Phone brand battery settings** above.
9. **Sideloading vs Play Store targetSdk**: `targetSdk 34` is suitable for sideloaded installs. Publishing on the Play Store would require the `targetSdk` level Google requires at that time, a Data Safety form, and an Accessibility Service declaration, which are out of scope.
10. **In-memory UsageStats bootstrap inspection**: `UsageStats` events of other packages are read in memory only, in one place (`UsageBootstrapHintReader.readBootstrapHint`), strictly to identify the current foreground package during `UNKNOWN` bootstrap, and foreign package names are discarded immediately without being stored or logged.

## Assumptions & Deviations

- **Assumptions**:
  - Release signing falls back to debug signing locally when keystore credentials are not configured in `local.properties` or environment variables.
  - Because `docs/SPIKE_RESULTS.md` has not yet been populated from a physical device, `AppCatalog` retains the initial defaults (`allowUnknownDirection = true`, `countingMode = AUTO`, `minVerticalDeltaPx = 40`, and `spikeOverlayLaunchSupported = null`).
- **Deviations**:
  - AndroidX libraries (`work-runtime-ktx`, `biometric`, `core-ktx`, `profileinstaller`) automatically merge `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, and `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` plus 3 system-permission-protected components (`SystemJobService`, `DiagnosticsReceiver`, `ProfileInstallReceiver`); `ReleaseManifestHygieneTest` enforces this exact allowlist on the release merged manifest rather than stripping required library entries.
  - Per REVISED 3/4/7 refinements, Room schema v1 uses split race-free `daily_usage` columns (`accessibility_ms`, `system_ms`, `a11y_ms_at_reconcile`, `reconciled_at_elapsed`, `tracking_gap_ms`), derives lock state without a stored `locked` boolean (`lock_state` stores `unlocked_until_elapsed` and `boot_count`), adds `flush_checkpoint` for single-transaction atomic flushes, and makes `TrackingForegroundService` optional behind `TrackingEngine` hosted by `ScrollixAccessibilityService`.
  - `LockFlowInstrumentedTest` ran and passed on the local WHPX-accelerated Android 14 (`API 34`, `google_apis/x86_64`) emulator (`scrollix_api34`). Because Instagram, Facebook, and Snapchat are absent on the stock Google APIs emulator image, full 4-app swipe calibration and end-to-end physical-device verification are captured in `MANUAL_TEST_CHECKLIST.md`.
  - Per user request: replaced the full-screen `MATCH_PARENT` focus overlay with a compact centered popup dialog card (`Close` and `Unlock`), upgraded warning/break channels to `IMPORTANCE_HIGH` heads-up popups, filtered Scrollix's own overlay window-change events to stop expiry flicker, and enabled browser-only URL-bar matching (`canRetrieveWindowContent="true"` gated inside `BrowserUrlReader`) for `youtube.com`/`youtu.be` and `instagram.com`.
