# Scrollix — Implementation Plan (REVISED 3)

## 1. Architecture Overview (REVISED 3)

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

### Key Architectural Decisions (REVISED 3)
- **Dynamic Scroll Event Toggling & Zero-Content Accessibility (REVISED 3)**:
  - `ScrollixAccessibilityService` sets `canRetrieveWindowContent = false`, `android:notificationTimeout="50"`, `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, and no `android:packageNames` filter.
  - `TYPE_WINDOW_STATE_CHANGED` stays always enabled to detect entering/leaving any app; `TYPE_VIEW_SCROLLED` is dynamically toggled via `setScrollEvents(true)` ONLY while `ForegroundWindowStateMachine` has a confirmed supported foreground app, and disabled (`setScrollEvents(false)`) when exit confirmation completes or screen turns off.
  - `onAccessibilityEvent` reads ONLY `eventType`, `packageName`, and `eventTime`, dropping non-foreground/unsupported `TYPE_VIEW_SCROLLED` events on the first line before any allocation or logging.
- **TrackingEngine Ownership & Optional Keep-Alive Service (REVISED 3)**:
  - `TrackingEngine` (`@Singleton` in `:app`) owns the foreground state machine, scroll burst detector, session tracker, flush loop, exact limit & unlock-expiry timers, `ClockGuard` checkpoints, `UsageStats` reconciliation schedule, and date-change maintenance trigger.
  - `ScrollixAccessibilityService` is the primary lifecycle host (`onServiceConnected` starts `TrackingEngine` and registers runtime receivers `ACTION_SCREEN_OFF`, `ACTION_USER_PRESENT`, `ACTION_TIME_CHANGED`, `ACTION_TIMEZONE_CHANGED`; `onUnbind` flushes and stops it).
  - `TrackingForegroundService` is an optional best-effort keep-alive started inside `try/catch` for `ForegroundServiceStartNotAllowedException` and `SecurityException`; if unavailable, tracking continues and the dashboard shows `"Background keep-alive unavailable"`.
  - Flushes execute on `onUnbind`, `onInterrupt`, `onDestroy`, `ACTION_SCREEN_OFF`, foreground app changes, and every 10 seconds.
- **Derived Lock State & Exact Timers (REVISED 3)**:
  - No stored `locked` boolean is used as truth. `isLocked(pkg, nowElapsed, bootCount) = (usage >= limit) && !(nowElapsed < unlockedUntilElapsed && bootCount == storedBootCount)`. `lock_state` stores only `(package_name, unlocked_until_elapsed, boot_count)`. `locked_interval` records focus ranges when derived state transitions.
  - Crossing midnight into a new `effectiveDate` automatically unlocks apps. Changing limits mid-day immediately re-evaluates lock state and exact timers (`limitTimer`, `unlockExpiryTimer`).
- **Single-Use UnlockToken & Complete Unlock Flow (REVISED 3)**:
  - Tapping `"Unlock"` on the overlay creates an in-memory `UnlockToken(packageName, createdElapsed, nonce)` (60s TTL, single-use, verified against supported & currently locked apps).
  - `UnlockFlowState`: `AUTH_PENDING -> AUTH_FAILED / AUTH_CANCELLED / AUTH_LOCKED_OUT / AUTH_OK -> REASON_PENDING -> UNLOCKED`. Leaving before saving reason discards state. Saving reason writes `unlockedUntilElapsed` + `bootCount`, removes overlay, finishes `MainActivity`, and launches the app via `packageManager.getLaunchIntentForPackage(pkg)` + `FLAG_ACTIVITY_NEW_TASK`.
- **Media Stop, Audio Focus & Resilient Overlay (REVISED 3)**:
  - Showing overlay: (a) requests `AUDIOFOCUS_GAIN_TRANSIENT` (`USAGE_MEDIA`), (b) dispatches `KEYCODE_MEDIA_PAUSE` (`ACTION_DOWN`, `ACTION_UP`), (c) attaches opaque full-screen `TYPE_ACCESSIBILITY_OVERLAY` (`FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_NOT_FOCUSABLE | FLAG_HARDWARE_ACCELERATED`, `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS`, never `FLAG_NOT_TOUCHABLE`).
  - Two 48dp+ TalkBack-labeled buttons: `"Unlock"` and `"Close"` (`GLOBAL_ACTION_HOME`). Re-creates on `onConfigurationChanged`, uses 5s watchdog, abandons audio focus on removal.
- **Pure Clock Abstraction & Timezone Handling (REVISED 3)**:
  - `:core:domain` uses injected `WallClock`, `ElapsedClock`, and `BootInfo` interfaces exclusively (zero direct `System.currentTimeMillis()`, `SystemClock`, `Settings.Global`, or `TimeZone.getDefault()` calls, verified by a source-scan unit test).
  - `effectiveDate = max(localDate(projectedWall), lastSeenDate)` in every state so flying west/timezone change never moves date backwards and shows no false tamper banner.
- **Atomic Flush Transaction (REVISED 3)**:
  - Each flush writes `daily_usage`, `scroll_session`, and `flush_checkpoint` in a single Room transaction, and discards stale open sessions after a process kill.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `UnlockFlowState`, domain models (`LockState` without `locked` boolean, `FlushCheckpoint`, `WeeklyReport`), `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, **no migrations**, no `fallbackToDestructiveMigration`), 8 required tables + `flush_checkpoint` for single-transaction flush atomicity, DAOs, in-memory DAO & rollback tests, anti-destructive-migration check. |
| `:core:domain` | Kotlin/JVM Library (REVISED 3) | Pure engines injected with `WallClock`, `ElapsedClock`, `BootInfo`: `ForegroundWindowStateMachine`, `ScrollBurstDetector`, `ScrollSessionTracker`, `CalibrationClassifier`, `LimitEvaluator` (derived lock state), `UnlockTokenManager`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`, plus API-isolation source scan test. |
| `:core:data` | Android Library (Hilt + DataStore) (REVISED 3) | `SettingsDataStore`, atomic transactional flush in `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider` cleanup). |
| `:app` | Android Application (REVISED 3) | `TrackingEngine` (`@Singleton`), `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `onConfigurationChanged`), `FocusOverlayController` (AudioFocus + `KEYCODE_MEDIA_PAUSE` + overlay + watchdog), `TrackingForegroundService` (optional keep-alive), `LockManager`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (4 channels), `DailyMaintenanceWorker`, `WeeklyReportWorker`, merged-manifest allowlist test, 7 Compose screens, `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED 3)

### Milestone 0 — Toolchain & Repository Setup (DONE)
- `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) installed; Git initialized.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (REVISED 3)
- Gradle Kotlin DSL skeleton, `gradle/libs.versions.toml`, `DateKeyUtils`, `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, `UnlockFlowState`, domain models (`LockState(packageName, unlockedUntilElapsed, bootCount)`, `FlushCheckpoint`, `WeeklyReport`).
- Build, run `:core:model:test assembleDebug`, commit.

### Milestone 2 — Room Database (`:core:database`) (REVISED 3)
- Schema version 1, exported schema (`schemas/`), WAL mode, no migrations, no `fallbackToDestructiveMigration` (enforced by unit test).
- All 8 tables + `flush_checkpoint` entity for atomic flush transactions, `(date, package_name)` indices, DAOs, and Robolectric in-memory DAO + rollback tests.
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED 3)
- `WallClock`, `ElapsedClock`, `BootInfo` abstractions + source-scan test forbidding `System.currentTimeMillis()`, `SystemClock`, `Settings.Global`, `TimeZone.getDefault()` in `:core:domain`.
- `ForegroundWindowStateMachine` (600 ms exit delay, neutral windows, split-screen).
- `ScrollBurstDetector` (400 ms debounce, retroactive 1st-event rule, 80 ms post-enable burst test).
- `LimitEvaluator` (derived `isLocked`, midnight rollover, mid-day limit raise/lower, boot count expiry).
- `UnlockTokenManager` (60s TTL, single-use nonce, supported+locked validation, flow states).
- `ClockGuard` (projected wall clock, `CLOCK_SUSPECT`, timezone west/east without banner, reboot `-1..+1` day rule, protected re-sync).
- `FocusIntervalCalculator`, `UsageStatsReconciler`, `CalibrationClassifier`, `ScrollSessionTracker`, `SettingsGate`, `WarningThresholdEvaluator`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`.
- Full JVM test suite. Build, run tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`) (REVISED 3)
- Atomic single-transaction flush (`daily_usage`, `scroll_session`, `flush_checkpoint`) + rollback test + stale open session discard after simulated process kill.
- `SettingsDataStore`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider`).
- Build, run tests, commit.

### Milestone 5 — Native TrackingEngine, Accessibility, Overlay & Workers (`:app`) (REVISED 3)
- `AndroidManifest.xml` + merged-manifest allowlist test + R8 log stripping.
- `TrackingEngine` (`@Singleton`, receivers registered on connect / unregistered on disconnect, exact `limitTimer` + `unlockExpiryTimer`, flush triggers, works without FGS).
- `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `notificationTimeout="50"`, first-line drop, `onConfigurationChanged`).
- `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT`, `KEYCODE_MEDIA_PAUSE`, opaque cutout-covering flags without `FLAG_NOT_TOUCHABLE`, 48dp TalkBack buttons, Unlock/Close, 5s watchdog, rotation re-attach test).
- `TrackingForegroundService` (best-effort optional keep-alive), `NotificationHelper` (4 channels), `BootReceiver`, `PackageChangeReceiver`, Workers.
- Build, run unit + Robolectric tests, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 3)
- All 7 screens + ViewModels reflecting REVISED 3 honesty statements, Android 13+ restricted settings, `"scrolls (approx.)"`, `"Background keep-alive unavailable"` note, `"scroll events enabled: yes/no"` + per-minute counter + Event diagnostics in Debug, gated settings, and direct app relaunch after unlock.
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED 3)
- `LockFlowInstrumentedTest` + virtualization/device check.
- `MANUAL_TEST_CHECKLIST.md` and `README.md` (with all Limitations & Deviations).
- Final build & test pass, commit.
