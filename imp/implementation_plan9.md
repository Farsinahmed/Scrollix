# Scrollix — Implementation Plan (REVISED 9)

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
| `:core:model` | Kotlin/JVM Library | `AppCatalog` (4 apps in priority order), `ScrollDirectionClassifier` (+ direction tests), `ScrollThresholdConfig` (`minVerticalDeltaPx = 40`, `allowUnknownDirection = true`, `countingMode = CountingMode.AUTO`), `CountingMode`, `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), all 8 core tables + `flush_checkpoint`, race-free separate column updates on `daily_usage`, in-memory DAO & rollback tests, anti-destructive-migration check. |
| `:core:domain` | Kotlin/JVM Library | Pure engines using injected `WallClock`, `ElapsedClock`, and `BootInfo` (verified by source scan): `ForegroundWindowStateMachine` (`UNKNOWN` bootstrap + 600ms exit confirmation + neutral windows), `ScrollBurstDetector` (400ms debounce + retroactive 1st-event rule), `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator` (derived lock state + live segment + observe-only + `CountingMode`), `UnlockTokenManager`, `UnlockLaunchStrategy` (Strategy 1 PendingIntent, Strategy 2 Unlock notification skipped if notifications denied, Strategy 3 in-app Dashboard unlock), `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator` (screen-on union + midnight split), `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator` (post-18:00 extension + early skip >=3 days / `UNAVAILABLE`), `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) | `SettingsDataStore` (including `skipObserveBaseline`, `perAppCountingMode`), atomic single-transaction flush (`daily_usage`, `scroll_session`, `flush_checkpoint`) + separate reconciler transaction in `UsageRepository`, `LockRepository` (derived lock + screen-on `locked_interval` lifecycle), `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `${applicationId}.fileprovider` temp cleanup). |
| `:app` | Android Application | `app/src/debug` Device Spike (`SpikeAccessibilityService` labeled `"Scrollix Spike (debug only)"` + dual-service warning when both spike and real services are enabled, excluded from release), `applicationIdSuffix = ".debug"` + `versionNameSuffix = "-debug"` + `"Scrollix Debug"` label in debug vs `"Scrollix"` in release, `TrackingEngine` (`@Singleton`), `ScrollixAccessibilityService` (labeled `"Scrollix"`), `UsageBootstrapHintReader` (60m query), `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT` + `KEYCODE_MEDIA_PAUSE` + opaque cutout overlay + 48dp TalkBack Unlock/Close + `"Or open Scrollix and tap Unlock"` hint + 5s watchdog + rotation handling + `PendingIntent` hygiene), `TrackingForegroundService` (optional `specialUse` keep-alive), `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (5 channels including high-priority Unlock channel), Workers, R8 minified release config + signing fallback, release manifest & spike-exclusion & no-literal-applicationId tests, AccessibilityEvent getter allowlist test, 7 Compose screens + Event Diagnostics, `LockFlowInstrumentedTest`, `TraceabilityCheck`. |

---

## 3. Milestones

### Milestone 0 — Toolchain & Repository Setup (DONE)
- Install `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) and initialize Git.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (DONE)
- Create multi-module Gradle Kotlin DSL files, `gradle/libs.versions.toml`, `AppCatalog`, `ScrollDirectionClassifier` + unit tests, `ScrollThresholdConfig` (including `CountingMode`), `NeutralWindowConfig`, enums, domain models (`DailyUsage`, `FlushCheckpoint`, `LockState`, `Baseline`, `WeeklyReport`), `DateKeyUtils`.
- Build, run `:core:model:test assembleDebug`, commit.

### Milestone 1.5 — Device Spike (`:app` debug source set + docs) (DONE — refined in Milestone 5 for separate `SpikeAccessibilityService`)
- Build debug-only spike in `app/src/debug` using `:core:model` only + `docs/SPIKE_INSTRUCTIONS.md` and `docs/SPIKE_RESULTS.md`.
- Build the debug APK (`./gradlew assembleDebug`), commit.

### Milestone 2 — Room Database (`:core:database`) (DONE)
- Implement `ScrollixDatabase` (version 1, WAL mode, exported schemas in `core/database/schemas/`, no migrations, no `fallbackToDestructiveMigration`), all 9 entities, `(date, package_name)` indices, race-free DAOs, Robolectric in-memory DAO tests, and anti-destructive-migration test.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED 9)
- Define `WallClock`, `ElapsedClock`, and `BootInfo` interfaces + source-scan test verifying `:core:domain` never calls `System.currentTimeMillis()`, `SystemClock`, `Settings.Global`, or `TimeZone.getDefault()`.
- Implement and unit-test every pure engine:
  - `ForegroundWindowStateMachine`, `ScrollBurstDetector`, `ScrollSessionTracker`, `CalibrationClassifier`, `CountingModeResolver`, `EffectiveUsageCalculator`, `LimitEvaluator`.
  - `UnlockTokenManager` (60s single-use nonce token, unique `requestCode` derivation, flow states).
  - `UnlockLaunchStrategy` (REVISED 9): Strategy 1 (`PendingIntent.send()`), Strategy 2 (Unlock notification fallback, skipped when `notificationsAllowed == false`), Strategy 3 (`InAppFallback` / Dashboard `"Unlock"` button, always available; `"Or open Scrollix and tap Unlock"` always shown on overlay and elevated to primary text when notifications are denied).
  - `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`.
- Build, run all JVM tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`)
- Implement `SettingsDataStore`, `UsageRepository` (single-transaction flush + gap handling + separate reconciler transaction), `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, and `DataExportManager` (`cacheDir` + `${context.packageName}.fileprovider`).
- Write unit/Robolectric tests, build, commit.

### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`) (REVISED 9)
- Read `docs/SPIKE_RESULTS.md` at start of Milestone 5 (keep defaults + `"Spike results pending"` if empty; apply in `AppCatalog` if filled).
- Configure `app/build.gradle.kts` (`applicationIdSuffix = ".debug"`, `versionNameSuffix = "-debug"`, `"Scrollix Debug"` vs `"Scrollix"`, `${applicationId}.fileprovider`, R8 minify + resource shrinking + log stripping, `local.properties`/env keystore signing with debug fallback warning).
- Separate `SpikeAccessibilityService` in `app/src/debug` (`"Scrollix Spike (debug only)"`, distinct description XML) from real `ScrollixAccessibilityService` in `app/src/main` (`"Scrollix"`); add debug-only dual-service warning helper (`DebugAccessibilityWarning`) checking `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` for both components and showing `"Both the spike service and the real service are on. Turn one off to avoid double counting."` (absent in release).
- Tests: release merged-manifest permission & `android:exported` allowlist tests, release no-spike check, debug-vs-release manifest diff test, no-literal-applicationId test, `AccessibilityEvent` getter allowlist test + Robolectric mocked-`AccessibilityEvent` test, `PendingIntent` cancellation & hygiene tests, and dual-service debug warning test.
- Implement `TrackingEngine`, `ScrollixAccessibilityService`, `FocusOverlayController` (3-strategy unlock, `PendingIntent` cancellation on new token / expiry / unlock / overlay removal), `TrackingForegroundService`, `NotificationHelper` (5 channels), Receivers, Workers.
- Build, run tests, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 9)
- Implement all 7 Compose screens + ViewModels:
  - Onboarding, Dashboard (including Strategy 3 `"Unlock"` button on locked app cards only when derived state is locked & not `observeOnly`, plus dual-service debug warning banner in debug builds), App Limits, Unlock Screen, Weekly Report, Settings, Debug & Calibration (plus dual-service debug warning banner in debug builds).
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification, Traceability & Documentation
- Implement `LockFlowInstrumentedTest` with simulated scroll events.
- Check virtualization/device; compile or run `connectedDebugAndroidTest` and record method used.
- Write `MANUAL_TEST_CHECKLIST.md`, `README.md` (with `"Spike results pending"`, `Install`, `Phone brand battery settings`, `How to apply spike results`, `Testing`, all 10 `Limitations`, `Assumptions`, `Deviations`), `ReadmeLimitationsTest`, `TraceabilityCheck`, and `docs/FINAL_REPORT.md`.
- Verify `./gradlew check`, `./gradlew assembleDebug`, `./gradlew assembleRelease`, release APK size, and absence of spike package in release APK; final commit.
