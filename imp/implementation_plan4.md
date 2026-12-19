# Scrollix — Implementation Plan (REVISED 4)

## 1. Architecture Overview (REVISED 4)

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

### Key Architectural Decisions (REVISED 4)
- **Foreground `UNKNOWN` Bootstrap & Dynamic Scroll Toggling (REVISED 4)**:
  - `ForegroundWindowStateMachine` supports `UNKNOWN` and `KNOWN(package)`. Enters `UNKNOWN` on `onServiceConnected`, engine restart, and `ACTION_USER_PRESENT`.
  - In `UNKNOWN`, both `TYPE_WINDOW_STATE_CHANGED` and `TYPE_VIEW_SCROLLED` remain enabled. Resolution occurs on: (1) non-neutral `TYPE_WINDOW_STATE_CHANGED`, (2) `TYPE_VIEW_SCROLLED` from package `P` (proving `P` has a visible window, counting the scroll if `P` is supported), or (3) optional `PACKAGE_USAGE_STATS` bootstrap hint (last event in past 60 min across all packages in memory only; keeps only a supported active foreground package and discards everything else immediately).
  - Transitioning to `KNOWN(non-supported)` calls `setScrollEvents(false)` immediately; resolving to a locked supported app shows the focus overlay immediately. Tracking time starts only upon resolution, never retroactively. Neutral window events leave `UNKNOWN` unchanged.
- **Race-Free `daily_usage` Storage & `effectiveForegroundMs` (REVISED 4)**:
  - `daily_usage` stores `accessibility_ms` (written solely by engine flush increments), `system_ms` (nullable, replaced solely by UsageStats reconciler), `a11y_ms_at_reconcile` (nullable snapshot), `reconciled_at_elapsed` (nullable), `scroll_count`, and `tracking_gap_ms`. Both writers run in separate Room transactions and never read-modify-write each other's columns.
  - Pure `:core:domain` `effectiveForegroundMs(row)` returns `accessibility_ms` if `system_ms == null` or `|system_ms - a11y_ms_at_reconcile| <= 15s`, else `system_ms + (accessibility_ms - a11y_ms_at_reconcile)`.
- **Live Usage in Limits & Doze-Safe Exact Timers (REVISED 4)**:
  - `usedMs = effectiveForegroundMs(row) + liveSegmentMs`. Scroll limits evaluate `storedScrollCount + liveScrollCount` on every counted scroll.
  - Exact timers never trust `delay()` across Doze: remaining time is recomputed from `ElapsedClock` on flush, `ACTION_USER_PRESENT`, foreground change, reconciliation, and when a timer fires (re-scheduling instead of locking if `usedMs < limitMs`).
- **Tracking Health, Heartbeat & Phone-Brand Kills (REVISED 4)**:
  - `TrackingEngine` updates an in-memory + `flush_checkpoint`-persisted heartbeat (`elapsedRealtime`, `bootCount`, `openSessionPackage`) on every flush.
  - `TrackingHealthEvaluator` computes `OK`, `SERVICE_DISABLED`, or `SERVICE_NOT_RUNNING` (enabled in settings, screen on, heartbeat >= 60s old). Dashboard shows actionable banners (`ACTION_ACCESSIBILITY_SETTINGS` or `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`).
  - Gaps > 2 minutes since last heartbeat while a session was open discard the stale segment and increment `daily_usage.tracking_gap_ms`; dashboard shows `"Tracking was off for N min today"` when `N >= 5`.
- **Single-Transaction Atomic Flush & Derived Lock State (REVISED 3/4)**:
  - Room schema stays version 1 (no migrations, no `fallbackToDestructiveMigration`), modified directly before release.
  - `LockState` stores only `(package_name, unlocked_until_elapsed, boot_count)` without a stored `locked` boolean.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`, `BootstrapHint`, domain models (`DailyUsage` with split columns + `trackingGapMs`, `FlushCheckpoint` with heartbeat + open session, `LockState` without `locked`), `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, no migrations, no `fallbackToDestructiveMigration`), 8 required tables + `flush_checkpoint`, race-free separate column update DAO methods, in-memory DAO & rollback tests. |
| `:core:domain` | Kotlin/JVM Library (REVISED 4) | Pure engines (`WallClock`, `ElapsedClock`, `BootInfo`): `ForegroundWindowStateMachine` (`UNKNOWN` + 600ms exit + bootstrap hint), `EffectiveUsageCalculator`, `ScrollBurstDetector` (400ms + retroactive 1st-event), `ScrollSessionTracker`, `CalibrationClassifier`, `LimitEvaluator` (live segment + live scrolls), `UnlockTokenManager`, `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) (REVISED 4) | `SettingsDataStore`, atomic flush transaction & separate reconciler transaction in `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider`). |
| `:app` | Android Application (REVISED 4) | `TrackingEngine` (`@Singleton`), `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `UNKNOWN` on connect), `UsageBootstrapHintReader` (optional 60m query), `FocusOverlayController`, `TrackingForegroundService` (optional keep-alive), `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (4 channels), Workers, merged-manifest allowlist test, 7 Compose screens (with Restricted Settings & `"Keep Scrollix running"` onboarding steps, health & gap banners, Event Diagnostics), `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED 4)

### Milestone 0 — Toolchain & Repository Setup (DONE)
- `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) installed; Git initialized.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (REVISED 4)
- Gradle Kotlin DSL skeleton, `gradle/libs.versions.toml`, `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, enums (`ScrollReliability`, `ClockStatus`, `TrackingHealthState`, `UnlockFlowState`), `BootstrapHint`, updated `DailyUsage`/`FlushCheckpoint`/`LockState` models, `DateKeyUtils`.
- Build, run `:core:model:test assembleDebug`, commit.

### Milestone 2 — Room Database (`:core:database`) (REVISED 4)
- Schema version 1 (`daily_usage` with `accessibility_ms`, `system_ms`, `a11y_ms_at_reconcile`, `reconciled_at_elapsed`, `scroll_count`, `tracking_gap_ms`; `flush_checkpoint` with heartbeat & `open_session_package`; `lock_state` without `locked` boolean; plus remaining tables & indices), WAL mode, schema export, anti-destructive-migration test.
- Separate non-racy DAO transactions for engine flush vs UsageStats reconciliation, plus Robolectric in-memory DAO tests.
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED 4)
- All pure engines + API-isolation source scan test + full JVM test suite covering:
  - `UNKNOWN` bootstrap (hint present, scroll resolution, non-supported disable, stale hint, locked hint, neutral event no-op)
  - `effectiveForegroundMs` (interleaved flush/reconcile, 15s threshold, post-reconcile growth, null `system_ms`)
  - Live usage & Doze-safe timer recomputation (`ElapsedClock` fake tests)
  - `TrackingHealthEvaluator` & `TrackingGapCalculator` (>2m vs <=2m, restart heartbeat)
  - All REVISED 3 rules (600ms exit, retroactive scroll + 80ms post-enable, `ClockGuard` & timezone, `FocusIntervalCalculator` union + midnight split, `UsageStatsReconciler` pairing, `SettingsGate`, `UnlockTokenManager`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`).
- Build, run tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`) (REVISED 4)
- Atomic flush transaction + gap detection + heartbeat persistence + separate reconciler transaction + rollback/kill tests + `Mutex` maintenance + `cacheDir`/`FileProvider` export.
- Build, run tests, commit.

### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`) (REVISED 4)
- Manifest + merged-manifest allowlist test + R8 log stripping.
- `TrackingEngine`, `ScrollixAccessibilityService` (`UNKNOWN` bootstrap, `UsageBootstrapHintReader`, `setScrollEvents`), `FocusOverlayController`, `TrackingForegroundService` (optional), `NotificationHelper`, Receivers, Workers.
- Build, run unit + Robolectric tests, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 4)
- All 7 Compose screens + ViewModels including Restricted Settings & `"Keep Scrollix running"` onboarding steps, health banners, `"Tracking was off for N min today"`, notification-denied banners, `"scrolls (approx.)"`, Event Diagnostics, and `SettingsGate`.
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED 4)
- `LockFlowInstrumentedTest`, virtualization/device check, `MANUAL_TEST_CHECKLIST.md`, `README.md` (with Phone brand battery settings, Limitations, schema v1 uninstall note, Deviations).
- Final build & test pass, commit.
