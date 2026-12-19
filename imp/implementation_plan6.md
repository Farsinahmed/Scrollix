# Scrollix — Implementation Plan (REVISED 6)

## 1. Architecture Overview (REVISED 6)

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
    Data --> Models["AppCatalog, ScrollDirectionClassifier, Models & DateKeyUtils (:core:model)"]
    Domain --> Models
    DB --> Models
```

### Key Architectural Decisions (REVISED 6)
- **Single Shared Direction Classifier in `:core:model` (REVISED 6)**:
  - `ScrollDirectionClassifier.classify(dx: Int, dy: Int, minVerticalDeltaPx: Int): ScrollDirection` lives in `:core:model` with no Android or clock dependencies:
    - `UNKNOWN` if `dx == 0 && dy == 0`
    - `VERTICAL` if `|dy| >= minVerticalDeltaPx && |dy| >= 2 * |dx|`
    - `HORIZONTAL` if `|dx| > 0 && |dx| > 2 * |dy|`
    - `DIAGONAL` otherwise (including vertical samples below `minVerticalDeltaPx`)
  - Both `ScrollBurstDetector` (`:core:domain`) and the `app/src/debug` spike call `ScrollDirectionClassifier.classify(...)` directly with zero duplicate logic.
- **Release-Targeted Merged-Manifest Tests & Spike Exclusion Check (REVISED 6)**:
  - Permission allowlist and `android:exported` allowlist tests run strictly against the **release** merged manifest (`processReleaseMainManifest`).
  - A separate debug-variant manifest test asserts that debug adds only `src/debug` spike components (if any) and zero extra permissions relative to release.
  - A Gradle release verification task (and release manifest test) fails the build if the release merged manifest contains any component or class from `com.scrollix.app.spike`.
- **All REVISED 5 Rules Preserved**:
  - `ScrollSample(packageName, elapsedMs, dx, dy)` extracted in `:app` from `eventType`, `packageName`, `eventTime`, `scrollDeltaX`, `scrollDeltaY` only; `UNKNOWN` foreground bootstrap with 60m `UsageStatsManager` hint; dynamic `setScrollEvents`; `TrackingEngine` `@Singleton` + optional `TrackingForegroundService`; single-use `UnlockToken`; derived `LockState`; `AudioFocus` + `KEYCODE_MEDIA_PAUSE`; race-free `daily_usage` split columns (`effectiveForegroundMs`); pure `WallClock`/`ElapsedClock`/`BootInfo` in `:core:domain`; `ClockGuard`; Room v1 atomic flush transactions; and `TrackingHealthState`.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library (REVISED 6) | `AppCatalog`, `ScrollDirectionClassifier` (+ direction unit tests), `ScrollThresholdConfig` (`minVerticalDeltaPx = 40`, `allowUnknownDirection = true`), `ScrollSample`, `ScrollDirection`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), 8 required tables + `flush_checkpoint`, race-free separate column updates, in-memory DAO & rollback tests. |
| `:core:domain` | Kotlin/JVM Library | Pure engines (`WallClock`, `ElapsedClock`, `BootInfo`): `ForegroundWindowStateMachine`, `ScrollBurstDetector` (calling `ScrollDirectionClassifier` + retroactive 1st-event), `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator`, `UnlockTokenManager`, `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) | `SettingsDataStore`, atomic flush & separate reconciler transactions in `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider`). |
| `:app` | Android Application (REVISED 6) | `app/src/debug` Device Spike (Milestone 1.5, calling `ScrollDirectionClassifier`, excluded from release), `TrackingEngine`, `ScrollixAccessibilityService`, `FocusOverlayController`, `TrackingForegroundService`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper`, Workers, release merged-manifest allowlist & no-spike tests + debug-vs-release manifest diff test, AccessibilityEvent getter allowlist test, 7 Compose screens + Event Diagnostics, `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED 6)

### Milestone 0 — Toolchain & Repository Setup (DONE)
### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (DONE + REVISED 6 update)
- Add `ScrollDirectionClassifier` + comprehensive direction tests in `:core:model`.
### Milestone 1.5 — Device Spike (`:app` debug source set + docs) (DONE + REVISED 6 update)
- Update `SpikeDiagnosticsStore` to call `ScrollDirectionClassifier.classify`, removing duplicate classification logic.
### Milestone 2 — Room Database (`:core:database`)
- Schema version 1, exported schema, WAL mode, no migrations, no `fallbackToDestructiveMigration` (verified by unit test), all 8 tables + `flush_checkpoint`, race-free DAO transactions, Robolectric in-memory DAO & rollback tests.
### Milestone 3 — Core Domain Engines (`:core:domain`)
- Pure engines + API-isolation source scan test + full JVM unit test suite (`ScrollBurstDetector` calls `ScrollDirectionClassifier`).
### Milestone 4 — Data & Repository Layer (`:core:data`)
- Atomic flush transaction + gap detection + heartbeat + separate reconciler transaction + rollback/kill tests + `Mutex` maintenance + `cacheDir`/`FileProvider` export.
### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`) (REVISED 6)
- Release merged-manifest permission & `android:exported` allowlist tests, separate debug-variant manifest diff test, and Gradle release check failing if `com.scrollix.app.spike` appears in release merged manifest.
- `TrackingEngine`, `ScrollixAccessibilityService`, `FocusOverlayController`, `TrackingForegroundService`, `NotificationHelper`, Receivers, Workers, AccessibilityEvent getter allowlist + Robolectric mock tests.
### Milestone 6 — Compose Material 3 UI Screens (`:app`)
- All 7 Compose screens + ViewModels.
### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED 6)
- `LockFlowInstrumentedTest`, `MANUAL_TEST_CHECKLIST.md`, `README.md` (including `Testing` section documenting which variant each manifest test targets, `Limitations`, and `Deviations`).
