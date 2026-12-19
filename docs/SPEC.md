# Scrollix — Complete Product & Engineering Specification

## 1. Product Summary
Scrollix is an offline-only Android self-control application (`minSdk = 30`, `targetSdk = 34`) that counts short-video scrolling, enforces per-app daily time and scroll limits, and locks an app behind a focus overlay when a limit is reached. Unlocking requires the device's own lock-screen credential (PIN, pattern, password, or biometric) plus a stated intention reason. All data remains strictly on the device. Android only; no iOS code.

### Supported Apps (Priority Order, Single `AppCatalog` Config)
1. Instagram: `com.instagram.android`
2. YouTube: `com.google.android.youtube`
3. Facebook: `com.facebook.katana`
4. Snapchat: `com.snapchat.android`

## 2. Technology Stack
- Kotlin, Jetpack Compose (Material 3), single-activity (`MainActivity` extending `FragmentActivity`), MVVM + Repository
- 5 Gradle modules (`:core:model`, `:core:database`, `:core:domain`, `:core:data`, `:app`) using Gradle Kotlin DSL and version catalog (`gradle/libs.versions.toml`)
- Room (SQLite, WAL mode, schema version 1, exported schema, no migrations before first release, never `fallbackToDestructiveMigration`)
- DataStore Preferences for settings
- Hilt for dependency injection
- Kotlin Coroutines + Flow
- WorkManager for scheduled maintenance and weekly report jobs

## 3. Privacy, Permissions & Manifest Rules
- **No `INTERNET` permission**, no analytics SDKs, no crash SDKs.
- **No `SYSTEM_ALERT_WINDOW` permission**. Focus screen is shown via `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` attached to `ScrollixAccessibilityService`.
- **No `QUERY_ALL_PACKAGES` permission**. Only the 4 supported packages are declared inside `<queries>`.
- **No `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` permission**. Battery guidance opens `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`.
- **Declared `<uses-permission>` elements (source manifest)**:
  1. `android.permission.FOREGROUND_SERVICE`
  2. `android.permission.FOREGROUND_SERVICE_SPECIAL_USE`
  3. `android.permission.POST_NOTIFICATIONS`
  4. `android.permission.RECEIVE_BOOT_COMPLETED`
  5. `android.permission.PACKAGE_USAGE_STATS` (`tools:ignore="ProtectedPermissions"`)
- **Merged-manifest tests**: Run against the **release** merged manifest using an explicit allowlist (the 5 declared permissions + documented library-merged permissions). Always fail on `INTERNET`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`, or any unlisted permission. A separate debug-variant check verifies debug only adds `src/debug` spike components (if any) and zero extra permissions. Release builds must contain zero components/classes from `com.scrollix.app.spike`.
- **Explicit `android:exported`**: `exported="true"` ONLY for the launcher `MainActivity`, `ScrollixAccessibilityService` (`android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`), and `BootReceiver`. All other components (`TrackingForegroundService`, `PackageChangeReceiver`, `FileProvider`, WorkManager services) must have `exported="false"`.
- **Auto Backup exclusion**: `android:allowBackup="false"`, `android:fullBackupContent="false"`, and `android:dataExtractionRules` excluding all cloud backup and device transfer domains.
- **Release build hardening**: R8 minify + resource shrinking enabled; `android.util.Log` stripped by R8; zero logging of package names, timestamps, or events in release. Release keystore paths/passwords read from `local.properties` or environment variables (never committed), falling back to debug signing with a build warning when absent.
- **Debug/Release coexistence**: Debug builds use `applicationIdSuffix = ".debug"`, `versionNameSuffix = "-debug"`, and `"Scrollix Debug"` launcher label (`resValue`), while release builds use `"Scrollix"`. `FileProvider` uses `${applicationId}.fileprovider`. No main source or manifest literal may hard-code the `applicationId`.

## 4. Accessibility Policy & Foreground State Machine
- `canRetrieveWindowContent = false`, `android:notificationTimeout="50"`, no `android:packageNames` filter, `accessibilityEventTypes="typeWindowStateChanged|typeViewScrolled"`, no `canRequestFilterKeyEvents`.
- **Allowed `AccessibilityEvent` accessors (explicitly enforced)**: `eventType`, `packageName`, `eventTime`, `scrollDeltaX`, `scrollDeltaY`. Never call `getSource()`, `getText()`, `getContentDescription()`, `getClassName()`, `getContentChangeTypes()`, `fromIndex`, `toIndex`, or `itemCount`.
- **Disclosure statement (UI & README)**: `"Android delivers window-change events from all apps. Scrollix reads only the app's package name and ignores everything from apps it does not track. No screen content is read."` Plus explicit explanation that Scrollix counts all vertical scrolling inside tracked apps (feeds, comments, Reels/Shorts).
- **Dynamic scroll event toggling**: `TYPE_WINDOW_STATE_CHANGED` stays always enabled. `TYPE_VIEW_SCROLLED` is enabled via `setScrollEvents(true)` in `UNKNOWN` and while a supported app is the confirmed foreground package, and disabled (`setScrollEvents(false)`) when confirmed foreground is an unsupported app or the screen turns off. First-line drop in `onAccessibilityEvent` remains as a second safety layer.
- **`UNKNOWN` bootstrap state**:
  - Entered on `onServiceConnected`, engine restart, and `ACTION_USER_PRESENT`.
  - Both event types stay enabled in `UNKNOWN`.
  - Resolution: non-neutral `TYPE_WINDOW_STATE_CHANGED` -> `KNOWN(package)`; `TYPE_VIEW_SCROLLED` from `P` -> `KNOWN(P)` (and counted if supported); optional `PACKAGE_USAGE_STATS` 60-minute bootstrap hint (last `ACTIVITY_RESUMED`/`MOVE_TO_FOREGROUND` across all packages in memory only, keeping only a supported active foreground package and discarding all foreign package names) -> `KNOWN(hint)`. Neutral window events leave `UNKNOWN` unchanged.
  - Tracking time starts at resolution, never retroactively. If resolved to a locked supported app, focus overlay appears immediately.
- **600 ms exit confirmation & Neutral Windows**:
  - `NeutralWindowConfig` treats `com.android.systemui`, `android`, permission controllers, and active IME (`Settings.Secure.DEFAULT_INPUT_METHOD`) as neutral; they do not end an active session or cancel an active overlay.
  - Switching to a non-neutral unsupported package arms a 600 ms exit confirmation timer; cancelled if a supported or neutral event arrives within 600 ms.
- **Screen state**: `ACTION_SCREEN_OFF` pauses tracking, flushes pending counters, cancels timers, and closes screen-on `locked_interval` rows; `ACTION_USER_PRESENT` enters `UNKNOWN` and resumes only when unlocked.

## 5. Scroll Counting, Direction & Calibration Rules
- `ScrollSample(packageName, elapsedMs, dx, dy)` is extracted before entering `:core:domain`.
- `ScrollDirectionClassifier.classify(dx, dy, minVerticalDeltaPx)`:
  - `UNKNOWN` if `dx == 0 && dy == 0`
  - `VERTICAL` if `|dy| >= minVerticalDeltaPx && |dy| >= 2 * |dx|`
  - `HORIZONTAL` if `|dx| > 0 && |dx| > 2 * |dy|`
  - `DIAGONAL` otherwise (including `|dy| < minVerticalDeltaPx`)
- `HORIZONTAL` and `DIAGONAL` samples are ignored.
- `VERTICAL` samples count via debounced burst (default `400 ms`), requiring `>= 2` qualifying samples within `5 seconds`, with **retroactive counting of the 1st event** when the 2nd arrives so a 2-event burst counts 2 and a 5-swipe sequence counts 5.
- `UNKNOWN` samples count only when `allowUnknownDirection == true`, capping reliability at `APPROXIMATE` until calibrated.
- **Calibration & CountingMode**:
  - 20-second calibration computes `ratio = countedScrolls / realScrolls`:
    - `< 0.5` or `> 2.0` -> `UNRELIABLE`
    - `0.5 ..< 0.8` or `> 1.25 .. 2.0` -> `APPROXIMATE`
    - `0.8 .. 1.25` -> `GOOD`
  - `CountingMode` per app: `AUTO` (default; resolves `GOOD`/`APPROXIMATE` -> `SCROLL_AND_TIME`, `UNRELIABLE` -> `TIME_ONLY`), `SCROLL_AND_TIME`, `TIME_ONLY`.
  - In `TIME_ONLY`: scroll limit is disabled and hidden in App Limits, scroll count shows `"not available for this app"`, warnings & break reminders use foreground time only (without the 30s scroll-gap rule), and weekly `"scrolls avoided"` excludes that app.
  - All counted UI scroll displays label values as `"scrolls (approx.)"`.

## 6. Tracking Engine, Keep-Alive, Health & Flush Atomicity
- `TrackingEngine` (`@Singleton` in `:app`) is the primary tracking owner, started by `ScrollixAccessibilityService.onServiceConnected` and stopped in `onUnbind`. It registers runtime receivers (`ACTION_SCREEN_OFF`, `ACTION_USER_PRESENT`, `ACTION_TIME_CHANGED`, `ACTION_TIMEZONE_CHANGED`) on connect and unregisters on disconnect.
- `TrackingForegroundService` (`foregroundServiceType="specialUse"`) is an optional best-effort keep-alive started inside `try/catch` (`ForegroundServiceStartNotAllowedException`, `SecurityException`). Failure does not crash tracking and displays `"Background keep-alive unavailable"` on the dashboard.
- **Flush triggers**: every 10s, foreground app change, `ACTION_SCREEN_OFF`, `onUnbind`, `onInterrupt`, `onDestroy`.
- **Single-transaction flush**: Each flush writes `daily_usage` increments, `scroll_session` rows, and `flush_checkpoint` (including heartbeat `elapsedRealtime`, `bootCount`, `openSessionPackage`) in one Room transaction.
- **Tracking health & gaps**:
  - `TrackingHealthEvaluator`: `OK` if service enabled and (`screenOff` or heartbeat < 60s old on same boot); `SERVICE_DISABLED` if missing from `ENABLED_ACCESSIBILITY_SERVICES`; `SERVICE_NOT_RUNNING` if enabled, screen on, and heartbeat >= 60s old or stale boot.
  - If a flush finds a gap > 2 minutes since last heartbeat with an open session, discard the stale open segment and add the gap length to `daily_usage.tracking_gap_ms`. Dashboard shows `"Tracking was off for N min today"` when `N >= 5`.

## 7. Race-Free Usage Storage & UsageStats Reconciliation
- `daily_usage` columns: `accessibility_ms`, `system_ms` (nullable), `a11y_ms_at_reconcile` (nullable), `reconciled_at_elapsed` (nullable), `scroll_count`, `tracking_gap_ms`. Engine flush only increments `accessibility_ms`, `scroll_count`, `tracking_gap_ms`; UsageStats reconciler only updates `system_ms`, `a11y_ms_at_reconcile`, `reconciled_at_elapsed` in separate Room transactions.
- `effectiveForegroundMs(row)` = `accessibility_ms` if `system_ms == null` or `|system_ms - a11y_ms_at_reconcile| <= 15s`; otherwise `system_ms + (accessibility_ms - a11y_ms_at_reconcile)`.
- `PACKAGE_USAGE_STATS` is optional in onboarding (`"Time accuracy: standard"` when ungranted). When granted, `UsageStatsReconciler` queries `MOVE_TO_FOREGROUND`/`MOVE_TO_BACKGROUND` strictly for the 4 packages (at most every 5 min, at service start, and at daily maintenance), handles open/orphaned/duplicate/out-of-order events and <=1s continuous switches, and skips intervals flagged by `ClockGuard`.

## 8. Derived Lock State, Timers, Overlay & Unlock Flow
- **Derived lock state** (no stored `locked` boolean): `isLocked(pkg, nowElapsed, bootCount) = !observeOnly && enabled && ((usedMs >= timeLimitMs) || (scrollLimitEnabled && usedScrolls >= scrollLimit)) && !(nowElapsed < unlockedUntilElapsed && bootCount == storedBootCount)`.
- **Live usage & Doze-safe timers**: `usedMs = effectiveForegroundMs + liveSegmentMs`; scroll limits evaluate `storedScrolls + liveScrolls` on every counted scroll. Both `limitTimer` and `unlockExpiryTimer` recompute remaining time from `ElapsedClock` on flush, `ACTION_USER_PRESENT`, foreground change, reconciliation, limit changes, and when a timer fires (re-scheduling if woken early).
- **Focus overlay**:
  1. Request `AUDIOFOCUS_GAIN_TRANSIENT` (`USAGE_MEDIA`).
  2. Dispatch `KEYCODE_MEDIA_PAUSE` (`ACTION_DOWN`, `ACTION_UP`).
  3. Attach opaque full-screen `TYPE_ACCESSIBILITY_OVERLAY` (`FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_NOT_FOCUSABLE | FLAG_HARDWARE_ACCELERATED`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`, never `FLAG_NOT_TOUCHABLE`).
  4. Buttons (48dp+ TalkBack-labeled): `"Unlock"` (creates single-use 60s `UnlockToken(pkg, elapsed, nonce)` with unique `requestCode` derived from nonce, cancelling any previous token's `PendingIntent` and notification, and executes `UnlockLaunchStrategy`:
     - Strategy 1: send `PendingIntent` (`FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT`, nonce extra).
     - Strategy 2: if Strategy 1 throws or `MainActivity` fails to reach `RESUMED` within 1.5s or `docs/SPIKE_RESULTS.md` indicates `overlay_launch = no`, post a high-importance `"Unlock"` channel notification carrying the same `PendingIntent` (unless notifications are denied, in which case Strategy 2 is skipped) and update overlay text to `"Open the Scrollix notification to unlock"`.
     - Strategy 3: always available in-app unlock via `"Unlock"` button on the Dashboard card of every locked app (absent in observe-only mode). Overlay always shows `"Or open Scrollix and tap Unlock"`, and makes this primary text when notifications are denied.) and `"Close"` (`GLOBAL_ACTION_HOME`).
  5. Re-creates on `onConfigurationChanged`; removes on non-neutral non-locked foreground change or 5s watchdog; abandons audio focus and cancels Unlock notification on removal; falls back to `GLOBAL_ACTION_HOME` if overlay fails to attach. Never auto-launches `MainActivity` without a tap or opens unlock on plain launcher start without a token.
- **Debug dual-service warning**: In debug builds only, `SpikeAccessibilityService` (`"Scrollix Spike (debug only)"`) and `ScrollixAccessibilityService` (`"Scrollix"`) have distinct labels/XML descriptions. `src/main` defines a Hilt-injected `DebugWarningProvider` interface (`getDualServiceWarning(): String?`) with `DebugWarningProviderImpl` in `src/debug` (checking `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` for both components and returning `"Both the spike service and the real service are on. Turn one off to avoid double counting."`) and a no-op `DebugWarningProviderImpl` in `src/release` always returning `null`. Release APK/manifest checks verify no `SpikeAccessibilityService`, `com.scrollix.app.spike`, or real dual-service check ships in release.

## 12. UI Screens & Required Elements
1. **Onboarding**: Plain-language disclosure (`eventType, packageName, eventTime, scrollDeltaX, scrollDeltaY` + all vertical scrolling in tracked apps) -> Android 13+ Restricted Settings step (`ACTION_APPLICATION_DETAILS_SETTINGS`) -> Accessibility service (with greyed-out fallback instructions) -> optional Usage access -> Notifications -> Battery optimization (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) -> `"Keep Scrollix running"` brand battery guidance -> `KeyguardManager.isDeviceSecure` verification gate.
2. **Dashboard**: Health banners (`SERVICE_DISABLED`, `SERVICE_NOT_RUNNING`), `DebugWarningProvider` dual-service banner (debug only), `CLOCK_SUSPECT` banner (`"Date/time changed. Scrollix is using its internal timer."` + `"Re-sync date tracking"`), denied-notifications warning/break banners + hint, `"Background keep-alive unavailable"` note, `"Time accuracy: standard/enhanced"`, `"Tracking was off for N min today"` (`N >= 5`), `"Limits start on <date>"` + `"Collecting baseline: day X of 7"` + `"Start enforcing now"` confirmation dialog during observe-only, per-app cards (`"scrolls (approx.)"`, `"not available for this app"` in `TIME_ONLY`, reliability badge, derived lock status, and Strategy 3 `"Unlock"` button ONLY when derived state is locked & not `observeOnly`).
3. **App Limits**: Select from the 4 supported apps, configure daily time limit (min) & scroll limit (hidden/disabled in `TIME_ONLY`), toggle enabled, `SettingsGate` protection for raising limits or disabling/removing app, immediate lock/unlock re-evaluation on mid-day change, session invalidation on leaving screen.
4. **Unlock Screen**: App name, today's usage stats, single-use 60s `UnlockToken` check, `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`, no `setNegativeButtonText`), `UnlockFlowState` handling (`AUTH_CANCELLED` -> Home, `AUTH_FAILED` -> retry, `AUTH_LOCKED_OUT` -> Close), mandatory Intention question (`Study`, `Communication`, `Entertainment`, `Other` + optional text note), state discard on leaving/back/process death, direct relaunch of app via `getLaunchIntentForPackage(pkg)`.
5. **Weekly Report**: Current & previous week views, Compose `Canvas` bar/comparison charts, `"Collecting baseline: day X of 7"`, `"N/A"` on first week or unavailable baseline, `"Partial week (N days)"`, `"Focus time counts only the time your phone was in use while an app was locked."`.
6. **Settings**: Unlock duration (`SettingsGate`), break reminder interval, warning thresholds, per-app `CountingMode` & scroll sensitivity, `"Start enforcing now"` (unprotected), `"Re-sync date tracking"` (`SettingsGate`), CSV/JSON export (`cacheDir` + `${context.packageName}.fileprovider`), `"Delete all data now"` (`SettingsGate`).
7. **Debug & Calibration**: `DebugWarningProvider` dual-service banner (debug only), `"scroll events enabled: yes/no"`, delivered scroll events/min, `minVerticalDeltaPx` & `allowUnknownDirection` controls with Reset, Simulate scroll events, 20s Scroll calibration (`GOOD`/`APPROXIMATE`/`UNRELIABLE`), 20s Event Diagnostics (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_VIEW_SCROLLED`, `VERTICAL`/`HORIZONTAL`/`UNKNOWN`, `min`/`max |dy|`).
- **Unlock flow & Intention**:
  - `AUTH_PENDING -> AUTH_FAILED / AUTH_CANCELLED / AUTH_LOCKED_OUT / AUTH_OK -> REASON_PENDING -> UNLOCKED`.
  - Uses `BiometricPrompt` with `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` (no `setNegativeButtonText`). Blocks if `KeyguardManager.isDeviceSecure` is false.
  - Mandatory reason (`Study`, `Communication`, `Entertainment`, `Other` + optional note). Leaving/back/process death discards state. Saving reason writes `unlockedUntilElapsed = elapsedNow + unlockDurationMs` and `bootCount`, removes overlay, finishes `MainActivity`, and launches the app via `getLaunchIntentForPackage(pkg)` with `FLAG_ACTIVITY_NEW_TASK`.

## 9. Smart Warnings, Break Reminders & Gated Settings
- **Warnings**: Notifications at 50%, 80%, 90%, 100% of active limits (once per threshold/app/day), suppressed during `OBSERVE_ONLY`. When `POST_NOTIFICATIONS` is denied, displayed as in-app dashboard banners + hint.
- **Break reminders**: Continuous session (gaps < 30s, or foreground time in `TIME_ONLY`) triggers a `HIGH`-priority notification after 15 continuous minutes with 10-minute snooze.
- **Notification channels**: service (`LOW`), usage warnings (`DEFAULT`), break reminder (`HIGH`), weekly report (`DEFAULT`), unlock fallback (`HIGH`).
- **Gated settings (`SettingsGate`)**: Raising time/scroll limit, disabling/removing a tracked app, changing unlock duration, deleting all data, and `"Re-sync date tracking"` require `BiometricPrompt` (granting a 2-minute `elapsedRealtime` session cleared on leaving Settings/App Limits) and block if `isDeviceSecure` is false. Lowering limits, viewing screens, and `"Start enforcing now"` require no authentication.

## 10. ClockGuard & Timezone Protection
- `:core:domain` uses injected `WallClock`, `ElapsedClock`, and `BootInfo` interfaces (zero direct `System.currentTimeMillis()`, `SystemClock`, `Settings.Global`, or `TimeZone.getDefault()` calls).
- Projected clock: `projectedWall = lastSeenWall + (elapsedNow - lastSeenElapsed)`. `effectiveDate = max(localDate(projectedWall), lastSeenDate)` in every state so westward timezone travel never moves dates backwards and shows no banner.
- Wall drift > 2 minutes while boot unchanged enters `CLOCK_SUSPECT` (banner: `"Date/time changed. Scrollix is using its internal timer."`), recovering automatically when drift returns <= 2 minutes.
- Across reboots (`bootCount` changed), wall clock within `-1..+1` day of `lastSeenDate` is accepted; outside that range stays `CLOCK_SUSPECT` on `lastSeenDate` with `"Re-sync date tracking"` action. Maintenance skips while `CLOCK_SUSPECT`.

## 11. Baseline Observe-Only, Weekly Reports & Retention
- **Baseline window**: 7 date keys starting on `installDate` (or `installDate + 1` if installed at/after 18:00 local time, marking install day partial).
- **Observe-only mode**: `observeOnly = effectiveDate < baselineEndDate && !skipObserve`. Locks, overlay, limit warnings, and unlock flow are OFF; tracking, scroll counting, dashboard, and break reminders stay ON. Dashboard shows `"Limits start on <date>"` and `"Collecting baseline: day X of 7"`.
- **`"Start enforcing now"`**: Unprotected action setting `skipObserve = true`. Finalizes baseline if `>= 3` full tracked days exist; otherwise marks baseline `UNAVAILABLE` (weekly report shows `"N/A"` for saved time and scrolls avoided).
- **Focus hours**: Sum of daily union lengths of screen-on `locked_interval` ranges (split across local midnight when written; overlapping apps counted once; open intervals clipped at report time).
- **Weekly report (Sunday 20:00 + catch-up)**: Monday–Sunday aggregation; first week shows `"N/A"` deltas; partial week shows `"Partial week (N days)"`; deltas computed only when both weeks have `>= 4` tracked days; missed Sunday report generated on Monday before retention cleanup.
- **Retention cleanup (Daily 00:05 + startup + date change)**: `Mutex`-guarded, ordered `(1) missed Sunday report -> (2) baseline finalization -> (3) delete rows where date <= effectiveDate - 7 days` (for `daily_usage`, `scroll_session`, `unlock_reason`, `locked_interval`), keeping latest 2 `weekly_report` rows and never deleting days needed for uncomputed baseline/report or future dates.
- **Export & Delete All**: CSV/JSON written to `cacheDir`, shared via `FileProvider`, deleted after share or on next app start. `"Delete all data now"` is `SettingsGate`-protected.
