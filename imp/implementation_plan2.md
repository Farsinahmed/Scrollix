# Scrollix — Implementation Plan (REVISED 2)

## 1. Architecture Overview (REVISED 2)

Scrollix is an offline-only Android application (`minSdk = 30`, `targetSdk = 34`) built with Kotlin, Jetpack Compose (Material 3), Hilt, Room (WAL mode), DataStore, WorkManager, and Coroutines/Flow following a layered **MVVM + Repository** architecture across 5 Gradle modules.

```mermaid
flowchart TD
    UI["Compose UI & ViewModels (:app)"] --> Domain["Domain Engines & Rules (:core:domain)"]
    UI --> Data["Repositories & DataStore (:core:data)"]
    Services["AccessibilityService, ForegroundService, LockManager, Workers (:app)"] --> Domain
    Services --> Data
    Data --> DB["Room SQLite WAL (:core:database)"]
    Data --> Models["AppCatalog, Models & DateKeyUtils (:core:model)"]
    Domain --> Models
    DB --> Models
```

### Key Architectural Decisions (REVISED 2)
- **Accessibility Event Scope & Zero-Content Policy (REVISED 2)**: `ScrollixAccessibilityService` sets `canRetrieveWindowContent = false`, `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, and `accessibilityEventTypes="typeWindowStateChanged|typeViewScrolled"` with **no** `android:packageNames` filter so exit transitions (Home, Recents, other apps) are reliably detected. `onAccessibilityEvent` reads ONLY `eventType`, `packageName`, and `eventTime` (never `getSource()`, `getText()`, `getContentDescription()`, or `getClassName()`). Non-foreground or unsupported `TYPE_VIEW_SCROLLED` events are dropped on the first line before any allocation or logging.
- **Foreground State Machine with 600 ms Exit Confirmation (REVISED 2)**: `ForegroundWindowStateMachine` in `:core:domain` handles `TYPE_WINDOW_STATE_CHANGED` from all packages. Supported packages start/continue sessions immediately; neutral packages (`com.android.systemui`, current IME via `Settings.Secure.DEFAULT_INPUT_METHOD`, system dialogs) change nothing; other packages end the active session only after a 600 ms confirmation delay (cancelled if a supported or neutral event arrives within 600 ms).
- **Focus Overlay Behavior & Exact-Time Locking (REVISED 2)**: When a locked app enters the foreground (or becomes locked), `LockManager` / `FocusOverlayController`:
  1. Dispatches `KEYCODE_MEDIA_PAUSE` (`ACTION_DOWN` then `ACTION_UP`) via `AudioManager.dispatchMediaKeyEvent` to stop audio/video playback underneath.
  2. Displays an opaque full-screen `TYPE_ACCESSIBILITY_OVERLAY` (no `canRequestFilterKeyEvents` / `onKeyEvent`; system Back routes to the underlying app).
  3. Provides two buttons: **"Unlock"** (the sole trigger that launches `MainActivity` unlock route) and **"Close"** (`performGlobalAction(GLOBAL_ACTION_HOME)`).
  4. Removes the overlay on non-neutral non-locked foreground switch or a 5-second watchdog when no locked/neutral event arrives while another package is foreground, falling back to `GLOBAL_ACTION_HOME` if overlay attachment fails.
  5. Schedules an exact `elapsedRealtime`-based coroutine timer (`remainingMs = limit - used`) on foreground entry (re-scheduled on flush/reconciliation) and evaluates scroll limits on every counted scroll.
- **ClockGuard Projected Clock & Recovery (REVISED 2)**: `ClockGuard` maintains `projectedWall = lastSeenWall + (elapsedNow - lastSeenElapsed)`. While boot & process persist, `effectiveDate` uses `projectedWall`'s local date and ignores wall-clock drift > 2 minutes (`CLOCK_SUSPECT`, banner `"Date/time changed. Scrollix is using its internal timer."`), recovering automatically if wall clock returns within 2 minutes. Across reboots (`BOOT_COUNT` changed), wall clock is accepted only within `-1..+1` day of `lastSeenDate`; outside that range it stays `CLOCK_SUSPECT` on `lastSeenDate` and offers a `SettingsGate`-protected **"Re-sync date tracking"** action. Maintenance (cleanup, baseline, report) skips while `CLOCK_SUSPECT`.
- **Android 13+ Restricted Settings Guidance (REVISED 2)**: Onboarding includes a pre-Accessibility step explaining App Info -> three-dot menu -> Allow restricted settings with a button to `ACTION_APPLICATION_DETAILS_SETTINGS`, repeated if Accessibility remains blocked/greyed out.
- **Strict Manifest Hygiene, Backup Exclusion & Safe Export (REVISED 2)**:
  - Source manifest declares only the 5 permissions (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `PACKAGE_USAGE_STATS`). Merged-manifest test uses an explicit **allowlist** (the 5 declared + exact library-merged permissions documented by library) and fails on anything else (`INTERNET`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`).
  - `allowBackup="false"`, `fullBackupContent="false"`, and `dataExtractionRules` excluding cloud backup and device transfer.
  - R8 strips `android.util.Log` in release builds; no package names/timestamps/events logged in release.
  - CSV/JSON export writes to `cacheDir`, shares via `FileProvider`, and deletes temporary files after sharing or on next app start.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `ScrollReliability` (`GOOD`, `APPROXIMATE`, `UNRELIABLE`), `ClockStatus` (`NORMAL`, `CLOCK_SUSPECT`), domain models, `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (version 1, WAL mode, exported schema, **no migrations**, no `fallbackToDestructiveMigration`), 8 Room entities + `(date, package_name)` indices, DAOs, in-memory DAO tests, and anti-destructive-migration check. |
| `:core:domain` | Kotlin/JVM Library (REVISED 2) | Pure unit-tested engines: `ForegroundWindowStateMachine` (600ms exit confirmation & neutral windows), `ScrollBurstDetector` (400ms debounce + retroactive 1st-event rule), `ScrollSessionTracker`, `CalibrationClassifier` (`GOOD` / `APPROXIMATE` / `UNRELIABLE`), `LimitEvaluator`, `WarningThresholdEvaluator`, `ClockGuard` (projected clock & reboot recovery), `FocusIntervalCalculator` (union of overlapping intervals + midnight splitting), `UsageStatsReconciler` (pairing, open/orphan/duplicate/out-of-order/1s continuity), `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) (REVISED 2) | `SettingsDataStore` (including `ClockGuard` state, `lastMaintenanceSkipReason`, calibration reliability per app), repositories, `Mutex`-serialized idempotent `MaintenanceRepository`, `DataExportManager` (`cacheDir` + cleanup). |
| `:app` | Android Application (REVISED 2) | `ScrollixApplication`, `MainActivity` (`BiometricPrompt` without `setNegativeButtonText`), `ScrollixAccessibilityService` (all-package window events, immediate drop of non-foreground scroll events, starts `TrackingForegroundService`), `FocusOverlayController` (media pause, opaque overlay, Unlock/Close, 5s watchdog), `TrackingForegroundService` (screen/time receivers, exact timer, 5-min UsageStats check, effective-date-change maintenance trigger), `LockManager`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper` (4 distinct channels + denied-notification dashboard fallback), `DailyMaintenanceWorker`, `WeeklyReportWorker`, `FileProvider`, merged-manifest allowlist test, all 7 Compose screens + Event Diagnostics, and `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED 2)

### Milestone 0 — Toolchain & Repository Setup (DONE)
- `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) installed.
- Git repository initialized.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (REVISED 2)
- Gradle Kotlin DSL multi-module skeleton, `gradle/libs.versions.toml`, Gradle wrapper, `local.properties`.
- `:core:model` with `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `ScrollReliability`, `ClockStatus`, domain models, `DateKeyUtils`.
- Build, run tests, commit.

### Milestone 2 — Room Database (`:core:database`) (REVISED 2)
- Schema version 1, exported schema (`schemas/`), WAL mode, **no placeholder migrations**, no `fallbackToDestructiveMigration` (verified by a unit test scanning `:core:database` sources).
- All 8 entities with `(date, package_name)` indices and DAOs, plus in-memory Room DAO tests (including overlapping/midnight-split `locked_interval` queries).
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED 2)
- `ForegroundWindowStateMachine` (600 ms exit confirmation, neutral windows, split-screen, Home/Recents).
- `ScrollBurstDetector` (400 ms debounce + retroactive 1st-event rule).
- `ScrollSessionTracker`, `CalibrationClassifier` (`UNRELIABLE` < 0.5 or > 2.0; `APPROXIMATE` 0.5..0.8 or 1.25..2.0; `GOOD` otherwise).
- `ClockGuard` (projected wall clock, `CLOCK_SUSPECT`, auto-recovery within 2 min, reboot `-1..+1` day rule, protected re-sync).
- `FocusIntervalCalculator` (daily union across apps, midnight splitting, open interval clipping).
- `UsageStatsReconciler` (pairing `MOVE_TO_FOREGROUND`/`MOVE_TO_BACKGROUND`, clipping open intervals, orphaned background, duplicate foreground, out-of-order sorting, 1s continuous switch, filtering to 4 packages, >15s drift, `ClockGuard` skip).
- `SettingsGate`, `LimitEvaluator`, `WarningThresholdEvaluator`, `BaselineCalculator` (post-18:00 extension), `WeeklyReportCalculator` (`N/A` first week, `Partial week (N days)`, >= 4 days rule, missed Sunday on Monday before cleanup), `RetentionCleanupPlanner`.
- Comprehensive JVM unit tests for every rule. Build, run tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`) (REVISED 2)
- `SettingsDataStore`, `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `Mutex`-guarded idempotent `MaintenanceRepository` (skipping while `CLOCK_SUSPECT`), `DataExportManager` (`cacheDir` + `FileProvider` temp cleanup).
- Unit tests, build, commit.

### Milestone 5 — Native Services, LockManager, Overlays & Workers (`:app`) (REVISED 2)
- Manifest (`allowBackup="false"`, `fullBackupContent="false"`, `dataExtractionRules`, `FileProvider`, `BIND_ACCESSIBILITY_SERVICE`, `specialUse` FGS, exact 5 declared permissions) + merged-manifest allowlist test + R8 release log stripping.
- `ScrollixAccessibilityService` (no `packageNames` filter, zero content access, immediate drop of non-foreground scroll events, diagnostics counter, starts `TrackingForegroundService`).
- `FocusOverlayController` (`KEYCODE_MEDIA_PAUSE`, opaque full-screen overlay, Unlock/Close buttons, 5s watchdog, `GLOBAL_ACTION_HOME` fallback).
- `TrackingForegroundService` (screen/time receivers, exact-time coroutine timer, scroll-limit check on every scroll, 5-min UsageStats reconciliation, effective-date-change maintenance trigger).
- `NotificationHelper` (4 channels: service low, warnings default, break high, report default), `BootReceiver`, `PackageChangeReceiver`, `DailyMaintenanceWorker`, `WeeklyReportWorker`.
- Build, run unit tests + manifest allowlist test, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED 2)
- Onboarding (honest window-event & all-vertical-scroll disclosure -> Android 13+ Restricted Settings step -> Accessibility -> optional Usage Access -> Notifications -> Battery Optimization -> `isDeviceSecure` check).
- Dashboard (CLOCK_SUSPECT banner, denied-notifications fallback banners & hint, reliability class + `"scrolls (approx.)"` labels, `"Time accuracy: standard/enhanced"`).
- App Limits (`SettingsGate`, disables scroll limit if `UNRELIABLE`).
- Unlock Screen (`BiometricPrompt` without `setNegativeButtonText` + Intention question).
- Weekly Report (`N/A`, `Partial week`, baseline banner, Compose `Canvas` charts, union focus hours).
- Settings (`SettingsGate` including protected `"Re-sync date tracking"`, `cacheDir` + `FileProvider` CSV/JSON export, Delete All Data).
- Debug & Calibration (Simulate scroll events, 20s Scroll calibration + reliability classification, 20s Event diagnostics panel).
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED 2)
- `LockFlowInstrumentedTest` with simulated scroll events.
- Check WHPX/HAXM availability (`systeminfo` / `emulator -accel-check`) or attached USB device; verify overlay -> Unlock tap -> Activity launch on device/emulator if available, and record exact method used in `README.md`.
- Write `MANUAL_TEST_CHECKLIST.md` and `README.md` (setup, restricted settings, permissions, scroll counting, calibration, `Limitations` covering PiP/background audio/split-screen/self-control/sparse scroll events, and `Deviations`).
- Final build (`./gradlew assembleDebug`), unit tests, DAO tests, commit.
