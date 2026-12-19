# Scrollix — Implementation Plan (REVISED 7)

This standalone plan implements the complete specification in `docs/SPEC.md` across 5 Gradle modules (`:core:model`, `:core:database`, `:core:domain`, `:core:data`, `:app`) and 8 milestones.

## 1. Architecture Overview

Scrollix is an offline-only Android application (`minSdk = 30`, `targetSdk = 34`) built with Kotlin, Jetpack Compose (Material 3), Hilt, Room (WAL mode), DataStore, WorkManager, and Coroutines/Flow following a layered **MVVM + Repository** architecture.

```mermaid
flowchart TD
    UI["Compose UI & ViewModels (:app)"] --> Domain["Pure Domain Engines (:core:domain)"]
    UI --> Data["Repositories & DataStore (:core:data)"]
    Engine["TrackingEngine @Singleton (:app)"] --> Domain
    Engine --> Data
    A11y["ScrollixAccessibilityService (Primary Host)"] --> Engine
    A11y --> Overlay["FocusOverlayController (AudioFocus + MediaPause + Overlay)"]
    FGS["TrackingForegroundService (Optional Keep-Alive)"] -.-> Engine
    Workers["WorkManager & Receivers (:app)"] --> Data
    Data --> DB["Room SQLite WAL (:core:database)"]
    Data --> Models["AppCatalog, ScrollDirectionClassifier, Models & DateKeyUtils (:core:model)"]
    Domain --> Models
    DB --> Models
```

## 2. Module List

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog` (4 apps in priority order), `ScrollDirectionClassifier` (+ direction tests), `ScrollThresholdConfig` (`minVerticalDeltaPx = 40`, `allowUnknownDirection = true`, `countingMode = CountingMode.AUTO`), `CountingMode`, `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), all 8 core tables + `flush_checkpoint`, race-free separate column updates on `daily_usage`, in-memory DAO & rollback tests, anti-destructive-migration check. |
| `:core:domain` | Kotlin/JVM Library | Pure engines using injected `WallClock`, `ElapsedClock`, and `BootInfo` (verified by source scan): `ForegroundWindowStateMachine` (`UNKNOWN` bootstrap + 600ms exit confirmation + neutral windows), `ScrollBurstDetector` (400ms debounce + retroactive 1st-event rule), `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator` (derived lock state + live segment + observe-only + `CountingMode`), `UnlockTokenManager`, `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator` (screen-on union + midnight split), `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator` (post-18:00 extension + early skip >=3 days / `UNAVAILABLE`), `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) | `SettingsDataStore` (including `skipObserveBaseline`, `perAppCountingMode`), atomic single-transaction flush (`daily_usage`, `scroll_session`, `flush_checkpoint`) + separate reconciler transaction in `UsageRepository`, `LockRepository` (derived lock + screen-on `locked_interval` lifecycle), `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider` temp cleanup). |
| `:app` | Android Application | `app/src/debug` Device Spike (excluded from release), `TrackingEngine` (`@Singleton`), `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `UNKNOWN` bootstrap, zero-content accessors), `UsageBootstrapHintReader` (60m query), `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT` + `KEYCODE_MEDIA_PAUSE` + opaque cutout overlay + 48dp TalkBack Unlock/Close + 5s watchdog + rotation handling), `TrackingForegroundService` (optional `specialUse` keep-alive), `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (4 channels), Workers, R8 minified release config + signing fallback, release manifest & spike-exclusion tests, AccessibilityEvent getter allowlist test, 7 Compose screens + Event Diagnostics, `LockFlowInstrumentedTest`, `TraceabilityCheck`. |

---

## 3. Milestones

### Milestone 0 — Toolchain & Repository Setup (DONE)
- Install `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) and initialize Git.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (DONE)
- Create multi-module Gradle Kotlin DSL files, `gradle/libs.versions.toml`, `AppCatalog`, `ScrollDirectionClassifier` + unit tests, `ScrollThresholdConfig` (including `CountingMode`), `NeutralWindowConfig`, enums, domain models (`DailyUsage`, `FlushCheckpoint`, `LockState`, `Baseline`, `WeeklyReport`), `DateKeyUtils`.
- Build, run `:core:model:test assembleDebug`, commit.

### Milestone 1.5 — Device Spike (`:app` debug source set + docs) (DONE)
- Build debug-only spike in `app/src/debug` using `:core:model` only: accessibility service (`canRetrieveWindowContent = false`, no `packageNames`, `setScrollEvents` toggle, `ScrollDirectionClassifier`) + Compose spike screen (per-app counts, `VERTICAL`/`HORIZONTAL`/`UNKNOWN`, min/max `|dy|`, `"Copy summary"`, `TYPE_ACCESSIBILITY_OVERLAY` Unlock/Close launch test) + `docs/SPIKE_INSTRUCTIONS.md` and `docs/SPIKE_RESULTS.md`.
- Build debug & release APKs, commit.

### Milestone 2 — Room Database (`:core:database`)
- Implement `ScrollixDatabase` (version 1, WAL mode, exported schemas in `core/database/schemas/`, no migrations, no `fallbackToDestructiveMigration`).
- Implement all 9 entities (`tracked_app`, `daily_usage` with `accessibility_ms`, `system_ms`, `a11y_ms_at_reconcile`, `reconciled_at_elapsed`, `scroll_count`, `tracking_gap_ms`, `scroll_session`, `lock_state` with `unlocked_until_elapsed` and `boot_count` only, `locked_interval`, `unlock_reason`, `baseline` with `unavailable`, `weekly_report` with nullable `saved_ms`/`scrolls_avoided`/`deltas` and `tracked_days`, `flush_checkpoint` with heartbeat & open session) and `(date, package_name)` indices.
- Implement race-free DAOs (`addAccessibilityFlush` vs `@Transaction applySystemReconciliation`, `WeeklyReportDao.trimToLatestTwo`, `deleteOlderOrEqual`).
- Write Robolectric in-memory DAO tests (all CRUD, race-free column isolation, rolling retention query, transaction rollback) and a unit test failing if `fallbackToDestructiveMigration` is referenced.
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`)
- Define `WallClock`, `ElapsedClock`, and `BootInfo` interfaces + source-scan test verifying `:core:domain` never calls `System.currentTimeMillis()`, `SystemClock`, `Settings.Global`, or `TimeZone.getDefault()`.
- Implement and unit-test every pure engine:
  - `ForegroundWindowStateMachine`: `UNKNOWN` bootstrap, `KNOWN(pkg)`, neutral windows, 600 ms exit delay, split-screen transitions.
  - `ScrollBurstDetector`: calls `ScrollDirectionClassifier`, 400 ms debounce, `>= 2` within 5 s, retroactive 1st-event rule, 80 ms post-enable burst, `allowUnknownDirection` handling.
  - `ScrollSessionTracker`: `< 30 s` gap (or foreground time in `TIME_ONLY`), 15-min break trigger, 10-min snooze.
  - `CalibrationClassifier` & `CountingModeResolver`: `GOOD`, `APPROXIMATE`, `UNRELIABLE`; `AUTO` -> `SCROLL_AND_TIME` / `TIME_ONLY`.
  - `EffectiveUsageCalculator`: race-free `effectiveForegroundMs(row)` with 15s threshold and post-reconcile delta.
  - `LimitEvaluator`: derived `isLocked(pkg, nowElapsed, bootCount)` respecting `observeOnly`, `CountingMode`, live segment + live scrolls, midnight rollover, mid-day limit changes, boot count expiry, and Doze-safe remaining time calculation.
  - `UnlockTokenManager`: 60s single-use nonce token, supported + locked validation, `UnlockFlowState` transitions.
  - `ClockGuard`: projected wall clock, `CLOCK_SUSPECT`, auto-recovery <= 2 min, reboot `-1..+1` day rule, westward timezone travel without banner, protected re-sync.
  - `FocusIntervalCalculator`: daily union of screen-on `locked_interval` ranges, midnight splitting, open-interval clipping.
  - `UsageStatsReconciler`: pairing `MOVE_TO_FOREGROUND`/`MOVE_TO_BACKGROUND` strictly for the 4 apps, open/orphaned/duplicate/out-of-order/1s continuous switches, >15s drift, `ClockGuard` skip.
  - `SettingsGate`: 2-minute `elapsedRealtime` session, `isDeviceSecure` enforcement, leaving-screen invalidation.
  - `TrackingHealthEvaluator` & `TrackingGapCalculator`: `OK` / `SERVICE_DISABLED` / `SERVICE_NOT_RUNNING`, > 2 min gap detection.
  - `WarningThresholdEvaluator`, `BaselineCalculator` (7 days + post-18:00 extension + early skip >= 3 days vs `UNAVAILABLE`), `WeeklyReportCalculator` (`N/A` first week, `Partial week (N days)`, >= 4-day delta gate, `TIME_ONLY` scroll exclusion, missed Sunday on Monday before cleanup), `RetentionCleanupPlanner`.
- Build, run all JVM tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`)
- Implement `SettingsDataStore` (including `skipObserveBaseline`, `perAppCountingMode`, `perAppReliability`, `perAppScrollDebounceMs`, `perAppMinVerticalDeltaPx`, `perAppAllowUnknownDirection`, `installTimestampMs`, `installDateKey`).
- Implement `UsageRepository` (single Room transaction per flush writing `daily_usage`, `scroll_session`, and `flush_checkpoint`; discarding stale open session on restart gap > 2 min + recording `tracking_gap_ms`; separate reconciler transaction), `LockRepository` (derived lock state + screen-on `locked_interval` open/close/midnight-split), `BaselineRepository`, `ReportRepository`, `Mutex`-guarded idempotent `MaintenanceRepository` (skipping while `CLOCK_SUSPECT`, running Sunday report -> baseline finalization -> retention cleanup in order), and `DataExportManager` (`cacheDir` + `FileProvider` cleanup).
- Write unit/Robolectric tests for atomic rollback, stale session discard after simulated kill, interleaved flush/reconcile, maintenance ordering/skip, and export formatting.
- Build, run tests, commit.

### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`)
- Configure `AndroidManifest.xml` (all `android:exported` explicit; release R8 minify + resource shrinking + log stripping + `local.properties`/env keystore signing with debug fallback warning) and add tests:
  - Release merged-manifest permission allowlist + `android:exported` allowlist tests (`processReleaseMainManifest`).
  - Release merged-manifest no-spike check wired into `check` and `assembleRelease`.
  - Debug-vs-release manifest diff test.
  - `AccessibilityEvent` getter allowlist source-scan test + Robolectric mocked-`AccessibilityEvent` `ScrollSample` extraction test.
- Implement `TrackingEngine` (`@Singleton`, registers runtime receivers on connect / unregisters on disconnect, `UNKNOWN` bootstrap + `UsageBootstrapHintReader` 60m query, exact `limitTimer` + `unlockExpiryTimer` with Doze wakeup re-check, scroll limit on every scroll, 5-min UsageStats reconciliation, effective-date-change maintenance trigger).
- Implement `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `notificationTimeout="50"`, first-line drop, `onConfigurationChanged`, diagnostics counters).
- Implement `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT`, `KEYCODE_MEDIA_PAUSE`, opaque cutout flags without `FLAG_NOT_TOUCHABLE`, 48dp TalkBack Unlock/Close, 5s watchdog, rotation re-attach, `GLOBAL_ACTION_HOME` fallback, Robolectric overlay tests).
- Implement `TrackingForegroundService` (optional best-effort `specialUse` keep-alive), `NotificationHelper` (4 distinct channels), `BootReceiver`, `PackageChangeReceiver`, `DailyMaintenanceWorker` (00:05), and `WeeklyReportWorker` (Sunday 20:00).
- Build, run all unit + Robolectric + manifest tests, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`)
- Implement all 7 Compose screens + ViewModels:
  1. **Onboarding**: Honest disclosure (`eventType, packageName, eventTime, scrollDeltaX, scrollDeltaY` + all vertical scrolling in tracked apps) -> Android 13+ Restricted Settings step (`ACTION_APPLICATION_DETAILS_SETTINGS`) -> Accessibility service (with greyed-out fallback instructions) -> optional Usage access -> Notifications -> Battery optimization (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) -> `"Keep Scrollix running"` brand battery guidance -> `KeyguardManager.isDeviceSecure` verification gate.
  2. **Dashboard**: Health banners (`SERVICE_DISABLED`, `SERVICE_NOT_RUNNING`), `CLOCK_SUSPECT` banner, denied-notifications warning/break banners + hint, `"Background keep-alive unavailable"` note, `"Time accuracy: standard/enhanced"`, `"Tracking was off for N min today"` (`N >= 5`), `"Limits start on <date>"` + `"Collecting baseline: day X of 7"` + `"Start enforcing now"` confirmation dialog during observe-only, per-app cards (`"scrolls (approx.)"`, `"not available for this app"` in `TIME_ONLY`, reliability badge, lock state).
  3. **App Limits**: Select from the 4 apps, configure time & scroll limits (hiding/disabling scroll limit in `TIME_ONLY`), `SettingsGate` for raising limits or disabling apps, immediate unlock/lock evaluation on mid-day change, session invalidation on leaving screen.
  4. **Unlock Screen**: Single-use 60s `UnlockToken` validation, `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`, no `setNegativeButtonText`), `UnlockFlowState` handling (`AUTH_CANCELLED` -> Home, `AUTH_FAILED` -> retry, `AUTH_LOCKED_OUT` -> Close), mandatory Intention question (`Study`, `Communication`, `Entertainment`, `Other` + optional note), state discard on leaving/process death, direct launch of unlocked app via `getLaunchIntentForPackage(pkg)`.
  5. **Weekly Report**: Current & previous week views, Compose `Canvas` charts, `"Collecting baseline: day X of 7"`, `"N/A"` on first week / unavailable baseline, `"Partial week (N days)"`, `"Focus time counts only the time your phone was in use while an app was locked."`.
  6. **Settings**: Unlock duration (`SettingsGate`), break interval, warning thresholds, per-app `CountingMode` & scroll sensitivity, `"Start enforcing now"` (unprotected), `"Re-sync date tracking"` (`SettingsGate`), CSV/JSON export (`cacheDir` + `FileProvider`), `"Delete all data now"` (`SettingsGate`).
  7. **Debug & Calibration**: `"scroll events enabled: yes/no"`, delivered scroll events/min, `minVerticalDeltaPx` & `allowUnknownDirection` controls with Reset, Simulate scroll events, 20-second Scroll calibration (`GOOD`/`APPROXIMATE`/`UNRELIABLE`), 20-second Event Diagnostics (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_VIEW_SCROLLED`, `VERTICAL`/`HORIZONTAL`/`UNKNOWN`, `min`/`max |dy|`).
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification, Traceability & Documentation
- Implement `LockFlowInstrumentedTest` with simulated scroll events.
- Check virtualization (`systeminfo` / `emulator -accel-check`) or attached USB device; run `connectedDebugAndroidTest` if supported/attached, or compile `assembleDebugAndroidTest` and record exact method used in `README.md`.
- Build release APK (`./gradlew assembleRelease`), run `./gradlew check` (including release manifest tests & no-spike check), record final APK size, and confirm `com.scrollix.app.spike` is absent from the release APK.
- Finalize `docs/TRACEABILITY.md` and run `TraceabilityCheck` verifying every row maps to existing code and test methods.
- Write `MANUAL_TEST_CHECKLIST.md` and `README.md` (setup, `keytool` + `assembleRelease` + `adb install -r`, restricted settings, phone brand battery settings, permissions, scroll counting, calibration, how to apply spike results, Testing variant breakdown, Limitations, Assumptions & Deviations).
- Final build, test pass, and commit.
