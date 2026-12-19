# Scrollix — Implementation Plan (REVISED)

## 1. Architecture Overview (REVISED)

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

### Key Architectural Decisions (REVISED)
- **Single-Activity Navigation + User-Triggered Unlock Launch (REVISED)**: `MainActivity` extends `FragmentActivity` (required for `BiometricPrompt`) and hosts the single Jetpack Compose `NavHost`. `ScrollixAccessibilityService` / `LockManager` **never** auto-launches `MainActivity` when a locked app opens; instead it displays an opaque full-screen `TYPE_ACCESSIBILITY_OVERLAY` focus screen. Only tapping the overlay's **"Unlock"** button launches `MainActivity` (`FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TOP`, `EXTRA_UNLOCK_PACKAGE`) to the Unlock screen.
- **Privacy-First Accessibility & Honest Scroll Counting (REVISED)**: `ScrollixAccessibilityService` sets `canRetrieveWindowContent = false`, declares `android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"`, filters `packageNames` to the 4 apps in `AppCatalog`, and reads only `eventType`, `packageName`, and monotonic/wall timestamps. Without reading content, it counts all vertical scrolling in those apps (home feed, comments, Reels/Shorts), so all UI scroll counters are labeled `"scrolls (approx.)"` and disclosed upfront.
- **Non-`SYSTEM_ALERT_WINDOW` Blocking (REVISED)**: Focus lock screen is rendered via `WindowManager` with `TYPE_ACCESSIBILITY_OVERLAY`. It handles Back (`GLOBAL_ACTION_HOME`), Home, Recents, and removal when the locked app leaves the foreground, using `performGlobalAction(GLOBAL_ACTION_HOME)` as fallback if overlay attachment fails.
- **Clock Tampering Protection (REVISED)**: Unlock expiry uses `SystemClock.elapsedRealtime()` (`unlockedUntilElapsed`) plus `Settings.Global.BOOT_COUNT`. `ClockGuard` compares `wallDelta` vs `elapsedDelta` at every flush (flagging `|wallDelta - elapsedDelta| > 2 minutes`), listens to `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED`, and enforces monotonic `effectiveDate = max(candidateDate, lastSeenDate)` so daily counters never reset early and future dates are never deleted/finalized.
- **Screen State & Neutral Windows (REVISED)**: `TrackingForegroundService` pauses tracking on `ACTION_SCREEN_OFF` and resumes only on `ACTION_USER_PRESENT` when unlocked and a supported app is in foreground. `NeutralWindowConfig` ignores `com.android.systemui`, the active IME (`Settings.Secure.DEFAULT_INPUT_METHOD`), and system dialogs so notifications/keyboard do not end active sessions.
- **Optional UsageStats Reconciliation (REVISED)**: `PACKAGE_USAGE_STATS` is optional during onboarding. When granted, `UsageStatsReconciler` queries `MOVE_TO_FOREGROUND` / `MOVE_TO_BACKGROUND` strictly for the 4 packages (at most every 5 min, at service start, and at daily maintenance), overrides `daily_usage.foreground_ms` if drift exceeds 15 seconds (skipping `ClockGuard`-flagged intervals), while keeping scroll counts accessibility-based.
- **Gated Settings (REVISED)**: `SettingsGate` requires `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`) for raising limits, disabling/removing a tracked app, changing unlock duration, or deleting all data, with a 2-minute `elapsedRealtime` settings session invalidated on leaving Settings/App Limits.
- **Strict Manifest Permissions & Android 14 FGS (REVISED)**: `TrackingForegroundService` uses `foregroundServiceType="specialUse"` with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`. Source manifest declares only `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, and `PACKAGE_USAGE_STATS` (`tools:ignore="ProtectedPermissions"`). No `INTERNET`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`, or `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.

---

## 2. Module List (5 Modules)

| Module | Type | Responsibility |
| --- | --- | --- |
| `:core:model` | Kotlin/JVM Library | `AppCatalog` (4 supported packages & priority order), `ScrollThresholdConfig`, `NeutralWindowConfig`, domain models (`TrackedApp`, `DailyUsage`, `ScrollSession`, `LockState`, `LockedInterval`, `UnlockReason`, `Baseline`, `WeeklyReport`, `AppSettings`), `DateKeyUtils`. |
| `:core:database` | Android Library (Room + KSP) | `ScrollixDatabase` (WAL mode, schema export), 8 Room `@Entity` tables with `(date, package_name)` indices, DAOs, `Migrations`, and Room in-memory DAO + migration tests. |
| `:core:domain` | Kotlin/JVM Library (REVISED) | Pure unit-tested engines: `ScrollBurstDetector` (with retroactive 1st-event rule), `ScrollSessionTracker`, `LimitEvaluator`, `WarningThresholdEvaluator`, `ClockGuard`, `NeutralWindowDetector`, `UsageStatsReconciler` (pure interval math), `SettingsGate`, `BaselineCalculator` (including post-18:00 install extension), `WeeklyReportCalculator` (N/A first week, partial week >= 4-day rule), `RetentionCleanupPlanner`. |
| `:core:data` | Android Library (Hilt + DataStore) (REVISED) | `SettingsDataStore` (including `ClockGuard` state and `installTimestamp`), `UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `MaintenanceRepository`, `DataExportManager`. |
| `:app` | Android Application (REVISED) | `ScrollixApplication`, `MainActivity`, `ScrollixAccessibilityService` (starts `TrackingForegroundService` on connect), `FocusOverlayController`, `TrackingForegroundService` (screen/time receivers, 5-min UsageStats reconciliation trigger), `LockManager`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper`, `DailyMaintenanceWorker`, `WeeklyReportWorker`, `SettingsAuthHelper`, merged-manifest permission test, all 7 Compose UI screens + ViewModels, and `LockFlowInstrumentedTest`. |

---

## 3. Milestones (REVISED)

### Milestone 0 — Toolchain & Repository Setup (DONE)
- `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`) installed.
- Git repository initialized.

### Milestone 1 — Project Skeleton, Version Catalog & `:core:model` (REVISED)
- Create Gradle Kotlin DSL files, `gradle/libs.versions.toml`, Gradle wrapper, `local.properties`, and all 5 module skeletons.
- Implement `:core:model`: `AppCatalog`, `ScrollThresholdConfig`, `NeutralWindowConfig`, domain models (`LockState` with `unlockedUntilElapsed` and `bootCount`; `WeeklyReport` with nullable deltas and `trackedDays`), and `DateKeyUtils`.
- Build, run unit tests, commit.

### Milestone 2 — Room Database (`:core:database`) (REVISED)
- Implement all 8 Room entities with `(date, package_name)` indices, WAL mode, schema export (`schemas/`), and `Migrations` (including `lock_state` with `unlocked_until_elapsed` + `boot_count`, `weekly_report` with nullable deltas + `tracked_days`).
- Write in-memory Room DAO tests and migration tests (running on Robolectric JVM).
- Build, run tests, commit.

### Milestone 3 — Core Domain Engines (`:core:domain`) (REVISED)
- `ScrollBurstDetector`: 400 ms debounce + `>= 2` vertical events within 5s with **retroactive counting of the 1st event**.
- `ScrollSessionTracker`: `< 30s` gap continuous session, 15-min break reminder, 10-min snooze, pause/reset support.
- `ClockGuard`: `wallDelta` vs `elapsedDelta` (> 2 min tamper detection), monotonic `effectiveDate`, forward-jump protection, boot-count & `elapsedRealtime` unlock expiry.
- `NeutralWindowDetector`: ignores `com.android.systemui`, active IME, and system dialogs; handles split-screen transitions.
- `UsageStatsReconciler`: pure interval math strictly for the 4 packages, >15s drift threshold, skips clock-flagged intervals.
- `SettingsGate`: `requireAuth(action)` with 2-minute `elapsedRealtime` session, `isDeviceSecure` enforcement, leaving-screen invalidation.
- `LimitEvaluator` & `WarningThresholdEvaluator`.
- `BaselineCalculator`: days 1–7 (or days 2–8 if installed after 18:00 local time), partial install day marking.
- `WeeklyReportCalculator`: `"N/A"` on first week, `"Partial week (N days)"`, >= 4 tracked days requirement for delta %, Sunday missed report recovery on Monday before cleanup.
- `RetentionCleanupPlanner`: `date <= effectiveDate - 7 days` with guards for uncomputed baseline/report and never deleting future dates.
- Full JVM unit tests covering every scenario in A, C, D, E, G, H. Build, run tests, commit.

### Milestone 4 — Data & Repository Layer (`:core:data`) (REVISED)
- `SettingsDataStore` (persisting settings + `ClockGuard` checkpoint + install timestamp/date + `bootCount` snapshots).
- Repositories (`UsageRepository`, `LockRepository`, `BaselineRepository`, `ReportRepository`, `MaintenanceRepository`) enforcing strict ordering: (a) missed Sunday report if due, (b) baseline finalization check, (c) retention cleanup with guard.
- `DataExportManager` (CSV/JSON export and Delete All Data).
- Unit tests for repository logic and maintenance ordering. Build, run tests, commit.

### Milestone 5 — Native Services, LockManager, Overlays & Workers (`:app`) (REVISED)
- `AndroidManifest.xml` with strict permission declarations (plus merged-manifest test verifying no `INTERNET`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`, or undeclared permissions).
- `ScrollixAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`, `canRetrieveWindowContent = false`, starts `TrackingForegroundService` on connect) + `FocusOverlayController` (opaque full-screen `TYPE_ACCESSIBILITY_OVERLAY`, Back -> Home, Home/Recents removal, `GLOBAL_ACTION_HOME` fallback, Unlock button launches `MainActivity` unlock route ONLY on tap).
- `TrackingForegroundService` (`specialUse` FGS, registers `ACTION_SCREEN_OFF`, `ACTION_USER_PRESENT`, `ACTION_TIME_CHANGED`, `ACTION_TIMEZONE_CHANGED`, 10s batch flush, 5-min `UsageStatsReconciler` schedule).
- `LockManager`, `BootReceiver`, `PackageChangeReceiver`, `NotificationHelper`, `DailyMaintenanceWorker` (00:05), `WeeklyReportWorker` (Sunday 20:00).
- Build, run unit tests + merged manifest check, commit.

### Milestone 6 — Compose Material 3 UI Screens (`:app`) (REVISED)
- Implement all 7 screens + ViewModels:
  1. Onboarding (honest disclosure including home-feed/comments explanation -> Accessibility -> optional Usage access -> Notifications -> Battery optimization settings intent -> `KeyguardManager.isDeviceSecure` gate).
  2. Dashboard (`"scrolls (approx.)"` labels, `"Time accuracy: standard/enhanced"` note, persistent Accessibility disabled & insecure lock screen banners).
  3. App Limits (protected by `SettingsGate` for raising limits or disabling apps; lowering limits allowed immediately; invalidates session on leave).
  4. Unlock Screen (`BiometricPrompt` + mandatory Intention question before 10-min `elapsedRealtime` unlock starts).
  5. Weekly Report (current & previous week, `"N/A"` first week, `"Partial week (N days)"`, `"Collecting baseline: day X of 7"`, Compose `Canvas` charts).
  6. Settings (`SettingsGate` for unlock duration change & Delete All Data; CSV/JSON export; break interval, warning thresholds, per-app scroll sensitivity).
  7. Debug & Calibration (Simulate scroll events + 20s Scroll calibration).
- Build, run tests, commit.

### Milestone 7 — Instrumented Test, Verification & Documentation (REVISED)
- `LockFlowInstrumentedTest` with simulated scroll events.
- Check hardware virtualization availability (`systeminfo` / `emulator -accel-check`); if WHPX/HAXM is unavailable, skip emulator setup and verify via physical device or document exact verification method in `README.md`. Verify overlay -> Unlock tap -> Activity launch if device/emulator is available.
- Write `README.md` (setup, permissions, scroll counting, calibration, `Limitations` including self-control vs parental control / force-stop / uninstall / all-vertical-scroll honesty, and `Deviations`) and `MANUAL_TEST_CHECKLIST.md`.
- Final full `./gradlew assembleDebug`, unit tests, DAO tests, commit.

---

## 4. Technical Risks & Mitigations (REVISED)

| Risk | Impact | Mitigation |
| --- | --- | --- |
| **Background Activity Launch (BAL) restrictions on Android 14** | Service-initiated `startActivity` silently blocked | Never auto-launch `MainActivity` from `ScrollixAccessibilityService`; show `TYPE_ACCESSIBILITY_OVERLAY` first and launch `MainActivity` only from user tap on the overlay's Unlock button. |
| **System clock / timezone tampering or reboot during unlock** | Premature counter reset, extended unlock window, or accidental retention deletion | Use `elapsedRealtime()` + `BOOT_COUNT` for unlock expiry, `ClockGuard` delta checks (`> 2 min`), monotonic `effectiveDate`, and `ClockGuard` skip on UsageStats reconciliation. |
| **AndroidX library manifest merger adding permissions** | Merged manifest test fails on unexpected permissions | Keep source manifest to exact 5 permissions, strip unnecessary library permissions (`ACCESS_NETWORK_STATE`, etc.) via `tools:node="remove"` where safe, and verify exact merged manifest via automated test; document any unavoidable AndroidX permission (e.g. `USE_BIOMETRIC` for `BiometricPrompt`) in `Deviations`. |
| **Scroll counting across non-Reels vertical feeds** | Home feeds & comments inflate Reels/Shorts counts | Clearly label `"scrolls (approx.)"` everywhere, disclose in Onboarding & README, and apply retroactive 2-event burst + 400 ms debounce + per-app calibration. |
| **No WHPX/HAXM on host for API 34 emulator** | Cannot run `connectedDebugAndroidTest` on local emulator | Check virtualization support first; use physical USB device if connected or compile `assembleDebugAndroidTest` + execute `MANUAL_TEST_CHECKLIST.md` and record method used in `README.md`. |
