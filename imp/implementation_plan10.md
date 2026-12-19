# Scrollix — Implementation Plan (REVISED 10)

This standalone plan implements the complete specification in `docs/SPEC.md` across 5 Gradle modules (`:core:model`, `:core:database`, `:core:domain`, `:core:data`, `:app`) and 8 milestones. `docs/SPEC.md` is the single source of truth for all functional and UI details.

## 1. Architecture Overview

Scrollix is an offline-only Android application (`minSdk = 30`, `targetSdk = 34`) built with Kotlin, Jetpack Compose (Material 3), Hilt, Room (WAL mode), DataStore, WorkManager, and Coroutines/Flow following a layered **MVVM + Repository** architecture.

```mermaid
flowchart TD
    UI["Compose UI & ViewModels (:app)"] --> Domain["Pure Domain Engines (:core:domain)"]
    UI --> Data["Repositories & DataStore (:core:data)"]
    UI --> DbgWarn["DebugWarningProvider (Hilt: src/debug vs src/release no-op)"]
    Engine["TrackingEngine @Singleton (:app)"] --> Domain
    Engine --> Data
    A11y["ScrollixAccessibilityService (Primary Host)"] --> Engine
    A11y --> Overlay["FocusOverlayController (AudioFocus + MediaPause + Overlay + 3-Strategy Unlock)"]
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
| `:core:model` | Kotlin/JVM Library | `AppCatalog`, `ScrollDirectionClassifier`, `ScrollThresholdConfig`, `CountingMode`, `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), 9 entities (`tracked_app`, `daily_usage`, `scroll_session`, `lock_state`, `locked_interval`, `unlock_reason`, `baseline`, `weekly_report`, `flush_checkpoint`), `(date, package_name)` indices, race-free DAOs, Robolectric tests. |
| `:core:domain` | Kotlin/JVM Library | Pure engines (`WallClock`, `ElapsedClock`, `BootInfo`): `ForegroundWindowStateMachine`, `ScrollBurstDetector`, `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator`, `UnlockTokenManager`, `UnlockLaunchStrategy` (3 strategies), `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) | `SettingsDataStore`, `UsageRepository` (single-transaction atomic flush + separate reconciler transaction), `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `${context.packageName}.fileprovider`). |
| `:app` | Android Application | `app/src/debug` Device Spike (`SpikeAccessibilityService` `"Scrollix Spike (debug only)"`, `DebugWarningProviderImpl` checking both enabled services) vs `app/src/release` (`DebugWarningProviderImpl` no-op returning `null`), `DebugWarningProvider` Hilt interface in `src/main`, `TrackingEngine`, `ScrollixAccessibilityService` (`"Scrollix"`), `UsageBootstrapHintReader`, `FocusOverlayController`, `TrackingForegroundService`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (5 channels), Workers, R8 minified release config + signing fallback, release manifest & spike-class exclusion checks, 7 Compose screens, `LockFlowInstrumentedTest`, `TraceabilityCheck`. |

---

## 3. Milestones

### Milestone 0 — Toolchain & Repository Setup (DONE)
### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (DONE)
### Milestone 1.5 — Device Spike (`:app` debug source set + docs) (DONE)
### Milestone 2 — Room Database (`:core:database`) (DONE)
### Milestone 3 — Core Domain Engines (`:core:domain`) (DONE)
### Milestone 4 — Data & Repository Layer (`:core:data`) (IN PROGRESS)
- Complete unit/Robolectric tests, verify build, commit, update `docs/PROGRESS.md`.

### Milestone 5 — Native Services, Manifest, Overlay & Workers (`:app`, split into 5a / 5b / 5c) (REVISED 10)
- **5a — Build Config, Manifest & Hygiene Tests**:
  - Read `docs/SPIKE_RESULTS.md` (empty -> keep defaults & add `"Spike results pending"`).
  - Configure debug & release coexistence (`applicationIdSuffix = ".debug"`, `versionNameSuffix = "-debug"`, `"Scrollix Debug"` vs `"Scrollix"` `resValue`, `${applicationId}.fileprovider`), R8 minify + resource shrinking + log stripping, `local.properties`/env keystore signing with debug fallback warning.
  - Separate `SpikeAccessibilityService` (`"Scrollix Spike (debug only)"`, distinct description XML) in `src/debug` from `ScrollixAccessibilityService` (`"Scrollix"`) in `src/main`.
  - Add Hilt-bound `DebugWarningProvider` in `src/main` with `DebugWarningProviderImpl` in `src/debug` (real dual-service check) and `src/release` (no-op returning `null`), plus unit tests for both and release APK/manifest check ensuring no `SpikeAccessibilityService`, `com.scrollix.app.spike`, or debug warning logic exists in release.
  - Add release merged-manifest permission & `android:exported` allowlist tests, debug-vs-release manifest diff test, no-hardcoded-applicationId test, and `AccessibilityEvent` getter allowlist source-scan + Robolectric mock tests.
  - Build, test, commit, update `docs/PROGRESS.md`.
- **5b — TrackingEngine, Accessibility Service, Timers & Reconciliation**:
  - Implement `TrackingEngine` (`@Singleton`), `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `UNKNOWN` bootstrap, `notificationTimeout="50"`, first-line drop, `onConfigurationChanged`, diagnostics counters), `UsageBootstrapHintReader` (60m query), runtime receivers (`ACTION_SCREEN_OFF`, `ACTION_USER_PRESENT`, `ACTION_TIME_CHANGED`, `ACTION_TIMEZONE_CHANGED`), exact `limitTimer` + `unlockExpiryTimer` with Doze wakeup re-check, 5-min `UsageStats` reconciliation, effective-date-change maintenance trigger.
  - Write unit/Robolectric tests for engine without FGS, flush on unbind, receiver lifecycle, timer reschedule/expiry, and reconciliation. Build, test, commit, update `docs/PROGRESS.md`.
- **5c — Overlay, 3 Unlock Strategies, Notifications, Keep-Alive & Workers**:
  - Implement `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT`, `KEYCODE_MEDIA_PAUSE`, opaque cutout flags without `FLAG_NOT_TOUCHABLE`, 48dp TalkBack Unlock/Close, `"Or open Scrollix and tap Unlock"` hint, 5s watchdog, rotation re-attach, `GLOBAL_ACTION_HOME` fallback), 3-strategy unlock launch + `PendingIntent` hygiene (unique `requestCode`, cancellation on new token / expiry / unlock / removal), `NotificationHelper` (5 channels including high-priority Unlock channel), `TrackingForegroundService` (optional best-effort `specialUse` keep-alive), `BootReceiver`, `PackageChangeReceiver`, `DailyMaintenanceWorker` (00:05), `WeeklyReportWorker` (Sunday 20:00).
  - Write unit/Robolectric tests for overlay flags, rotation, audio focus abandon, `PendingIntent` cancellation, and 3 unlock strategies. Build, test, commit, update `docs/PROGRESS.md`.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 10)
- Before starting Milestone 6, write the full screen-element checklist into `docs/PROGRESS.md` from `docs/SPEC.md` and tick items off into `docs/TRACEABILITY.md`:
  1. **Onboarding**: Honest disclosure -> Android 13+ Restricted Settings (`ACTION_APPLICATION_DETAILS_SETTINGS`) -> Accessibility service (with greyed-out fallback instructions) -> optional Usage access -> Notifications -> Battery optimization (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) -> `"Keep Scrollix running"` brand guidance -> `KeyguardManager.isDeviceSecure` verification gate.
  2. **Dashboard**: Health banners (`SERVICE_DISABLED`, `SERVICE_NOT_RUNNING`), `DebugWarningProvider` dual-service warning (debug only), `CLOCK_SUSPECT` banner, denied-notifications warning/break banners + hint, `"Background keep-alive unavailable"` note, `"Time accuracy: standard/enhanced"`, `"Tracking was off for N min today"` (`N >= 5`), `"Limits start on <date>"` + `"Collecting baseline: day X of 7"` + `"Start enforcing now"` dialog, per-app cards (`"scrolls (approx.)"`, `"not available for this app"` in `TIME_ONLY`, reliability badge, lock state, and Strategy 3 `"Unlock"` button ONLY when derived state is locked & not `observeOnly`).
  3. **App Limits**: Select from 4 apps, time & scroll limits (hiding/disabling scroll limit in `TIME_ONLY`), `SettingsGate` for raising limits/disabling app, immediate lock/unlock on mid-day change, session invalidation on leave.
  4. **Unlock Screen**: Single-use 60s `UnlockToken` validation, `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`, no `setNegativeButtonText`), `UnlockFlowState` handling, mandatory Intention question (`Study`, `Communication`, `Entertainment`, `Other` + optional note), state discard on leaving/process death, direct relaunch via `getLaunchIntentForPackage(pkg)`.
  5. **Weekly Report**: Current & previous week views, Compose `Canvas` charts, `"Collecting baseline: day X of 7"`, `"N/A"` first week/unavailable, `"Partial week (N days)"`, `"Focus time counts only the time your phone was in use while an app was locked."`.
  6. **Settings**: Unlock duration (`SettingsGate`), break interval, warning thresholds, per-app `CountingMode` & scroll sensitivity, `"Start enforcing now"`, `"Re-sync date tracking"` (`SettingsGate`), CSV/JSON export (`cacheDir` + `${context.packageName}.fileprovider`), `"Delete all data now"` (`SettingsGate`).
  7. **Debug & Calibration**: `DebugWarningProvider` dual-service banner (debug only), `"scroll events enabled: yes/no"`, delivered scroll events/min, `minVerticalDeltaPx` & `allowUnknownDirection` with Reset, Simulate scroll events, 20s Scroll calibration (`GOOD`/`APPROXIMATE`/`UNRELIABLE`), 20s Event Diagnostics (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_VIEW_SCROLLED`, `VERTICAL`/`HORIZONTAL`/`UNKNOWN`, `min`/`max |dy|`).
- Build, run tests, commit, update `docs/PROGRESS.md`.

### Milestone 7 — Instrumented Test, Verification, Traceability & Documentation
- Implement `LockFlowInstrumentedTest`, check virtualization/device, run `./gradlew check`, `./gradlew assembleDebug`, `./gradlew assembleRelease`, release manifest & spike-class absence tests, `ReadmeLimitationsTest`, `TraceabilityCheck`.
- Write `MANUAL_TEST_CHECKLIST.md`, `README.md`, and `docs/FINAL_REPORT.md`; report APK sizes; final commit.
