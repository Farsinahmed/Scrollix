# Scrollix — Implementation Plan (REVISED 5)

## 1. Architecture Overview (REVISED 5)

Scrollix is an offline-only Android application (`minSdk = 30`, `targetSdk = 34`) built with Kotlin, Jetpack Compose (Material 3), Hilt, Room (WAL mode), DataStore, WorkManager, and Coroutines/Flow following a layered **MVVM + Repository** architecture across 5 Gradle modules.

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
    Data --> Models["AppCatalog, Models & DateKeyUtils (:core:model)"]
    Domain --> Models
    DB --> Models
```

### Key Architectural Decisions (REVISED 5)
- **Widened Zero-Content Accessibility Policy & Scroll Direction (REVISED 5)**:
  - `ScrollixAccessibilityService` reads ONLY `eventType`, `packageName`, `eventTime`, and the numeric fields `scrollDeltaX` and `scrollDeltaY`. Still never calls `getSource()`, `getText()`, `getContentDescription()`, `getClassName()`, `getContentChangeTypes()`, or `fromIndex`/`toIndex`/`itemCount`. Enforced by a Robolectric mocked-`AccessibilityEvent` test and an explicit source-scan test with an allowlist of getters.
  - Service extracts `ScrollSample(packageName, elapsedMs, dx, dy)` before passing to `:core:domain`.
  - `ScrollBurstDetector` classifies direction per sample:
    - `VERTICAL`: `|dy| > 0 && |dy| >= 2 * |dx|` (must also meet `|dy| >= minVerticalDeltaPx`, default 40)
    - `HORIZONTAL`: `|dx| > 0 && |dx| > 2 * |dy|` (ignored, never starts/extends bursts)
    - `UNKNOWN`: `dx == 0 && dy == 0` (counted only if `allowUnknownDirection` is true, capping app reliability at `APPROXIMATE` until calibrated)
    - `DIAGONAL`: mixed ratio `< 2` (ignored)
- **Device Spike Milestone 1.5 (REVISED 5)**:
  - Implemented directly after Milestone 1 using only `:core:model` and living in the `debug` source set (`app/src/debug/...`) so it is excluded from release builds and nothing is removed from the real app.
  - Includes an in-memory per-app diagnostic screen (`window-state` count, scroll events/min, `VERTICAL`/`HORIZONTAL`/`UNKNOWN` counts, `min`/`max |dy|`, `"Copy summary"` clipboard button, and an overlay `"Unlock"` launch test), plus `docs/SPIKE_INSTRUCTIONS.md` and `docs/SPIKE_RESULTS.md` template.
  - `ScrollThresholdConfig` defaults in `AppCatalog` remain directly tunable from `SPIKE_RESULTS.md` without structural code changes elsewhere.
- **Strict Explicit `android:exported` Allowlist (REVISED 5)**:
  - Every component declares `android:exported` explicitly. `exported = true` ONLY for: launcher `MainActivity`, `ScrollixAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`), and `BootReceiver`. All other components (`TrackingForegroundService`, `PackageChangeReceiver`, `FileProvider`, WorkManager services) have `exported = false`. Verified by merged-manifest unit test.
- **All REVISED 4 Rules Preserved**:
  - `UNKNOWN` foreground bootstrap with 60m `UsageStatsManager` hint, dynamic `setScrollEvents`, `TrackingEngine` `@Singleton` + optional `TrackingForegroundService`, single-use `UnlockToken`, derived `LockState` without stored `locked` boolean, `AudioFocus` + `KEYCODE_MEDIA_PAUSE`, race-free `daily_usage` split columns (`effectiveForegroundMs`), pure `WallClock`/`ElapsedClock`/`BootInfo` in `:core:domain`, `ClockGuard`, Room v1 atomic flush transactions, and `TrackingHealthState`.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog`, `ScrollThresholdConfig` (`minVerticalDeltaPx = 40`, `allowUnknownDirection = true`), `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), 8 required tables + `flush_checkpoint`, race-free separate column updates, in-memory DAO & rollback tests. |
| `:core:domain` | Kotlin/JVM Library | Pure engines (`WallClock`, `ElapsedClock`, `BootInfo`): `ForegroundWindowStateMachine`, `ScrollBurstDetector` (with `ScrollDirection` classifier + retroactive 1st-event), `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator`, `UnlockTokenManager`, `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) | `SettingsDataStore`, atomic flush & separate reconciler transactions in `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider`). |
| `:app` | Android Application | `app/src/debug` Device Spike (Milestone 1.5, excluded from release), `TrackingEngine`, `ScrollixAccessibilityService`, `FocusOverlayController`, `TrackingForegroundService`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper`, Workers, merged-manifest permission & exported allowlist tests, AccessibilityEvent getter allowlist test, 7 Compose screens + Event Diagnostics, `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED 5)

### Milestone 0 — Toolchain & Repository Setup (DONE)
- `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) installed; Git initialized.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (REVISED 5)
- Gradle Kotlin DSL skeleton, `gradle/libs.versions.toml`, `AppCatalog`, `ScrollThresholdConfig` (including `minVerticalDeltaPx` and `allowUnknownDirection`), `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, enums, domain models, `DateKeyUtils`.
- Build, run `:core:model:test assembleDebug`, commit.

### Milestone 1.5 — Device Spike (`:app` debug source set + docs) (NEW — REVISED 5)
- Minimal debug-only spike using `:core:model` only: accessibility service (`canRetrieveWindowContent = false`, no `packageNames`, `setScrollEvents` toggle, `ScrollSample` extraction) + Compose spike screen (per-app window-state counts, scroll events/min, `VERTICAL`/`HORIZONTAL`/`UNKNOWN` counts, min/max `|dy|`, `"Copy summary"` clipboard button, `TYPE_ACCESSIBILITY_OVERLAY` Unlock/Close launch test).
- Build debug APK (`./gradlew assembleDebug`), write `docs/SPIKE_INSTRUCTIONS.md` and `docs/SPIKE_RESULTS.md` template, run tests, commit.

### Milestone 2 — Room Database (`:core:database`) (REVISED 5)
- Schema version 1, exported schema, WAL mode, no migrations, no `fallbackToDestructiveMigration` (verified by unit test).
- All 8 tables + `flush_checkpoint`, race-free DAO transactions, Robolectric in-memory DAO & rollback tests.
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED 5)
- Pure engines + API-isolation source scan test + full JVM unit test suite covering direction classification (`VERTICAL`/`HORIZONTAL`/`DIAGONAL`/`UNKNOWN` + `minVerticalDeltaPx` + `allowUnknownDirection` cap at `APPROXIMATE` + retroactive burst), `UNKNOWN` bootstrap, `effectiveForegroundMs`, Doze-safe timers, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `UnlockTokenManager`, `TrackingHealthEvaluator`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`.
- Build, run tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`) (REVISED 5)
- Atomic flush transaction + gap detection + heartbeat + separate reconciler transaction + rollback/kill tests + `Mutex` maintenance + `cacheDir`/`FileProvider` export.
- Build, run tests, commit.

### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`) (REVISED 5)
- Strict manifest + merged-manifest permission & `android:exported` allowlist tests + `AccessibilityEvent` getter allowlist source-scan test + Robolectric mocked-`AccessibilityEvent` `ScrollSample` extraction test + R8 log stripping.
- `TrackingEngine`, `ScrollixAccessibilityService` (integrating real engine while keeping `src/debug` spike intact), `FocusOverlayController`, `TrackingForegroundService`, `NotificationHelper`, Receivers, Workers.
- Build, run tests, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 5)
- All 7 Compose screens + ViewModels including updated disclosure text (`eventType, packageName, eventTime, scrollDeltaX, scrollDeltaY`), Restricted Settings & `"Keep Scrollix running"` onboarding steps, health & gap banners, `"scrolls (approx.)"`, Event Diagnostics with `VERTICAL`/`HORIZONTAL`/`UNKNOWN` and `min`/`max |dy|`, `minVerticalDeltaPx` & `allowUnknownDirection` toggles with reset, and `SettingsGate`.
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED 5)
- `LockFlowInstrumentedTest`, virtualization/device check, `MANUAL_TEST_CHECKLIST.md`, `README.md` (including variant/clone limitation note, audio/media behavior, toggle latency, optional FGS, schema v1 uninstall note, Deviations).
- Final build & test pass, commit.
