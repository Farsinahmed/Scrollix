# Scrollix Build Progress

This file tracks milestone execution so work can resume cleanly across sessions alongside `docs/SPEC.md` and the Implementation Plan.

## Milestone 0 — Toolchain & Repository Setup
- **Status**: done
- **Summary**: Installed `android` CLI and Android SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`), initialized Git repository.
- **Next step**: Completed.

## Milestone 1 — Project Skeleton, Version Catalog & `:core:model`
- **Status**: done
- **Commits**: `82f12f1` (skeleton & `:core:model`), `72f86a5` (`ScrollDirectionClassifier` extraction)
- **Tests run & result**: `./gradlew :core:model:test assembleDebug` — PASSED (`AppCatalogAndDateKeyTest`, `ScrollDirectionClassifierTest`).
- **Decisions**: Multi-module Gradle Kotlin DSL with version catalog; pure `ScrollDirectionClassifier` shared across `:core:domain` and `app/src/debug`.
- **Next step**: Completed.

## Milestone 1.5 — Device Spike (`:app` debug source set + docs)
- **Status**: done
- **Commit**: `e163324`
- **Tests run & result**: `./gradlew :core:model:test assembleDebug assembleRelease` — PASSED (spike kept in `app/src/debug`, excluded from release).
- **Decisions**: Created `docs/SPIKE_INSTRUCTIONS.md` and `docs/SPIKE_RESULTS.md`. Will separate `SpikeAccessibilityService` in Milestone 5 so both services have distinct labels/XMLs in debug while release keeps only `ScrollixAccessibilityService`.
- **Next step**: Completed.

## Milestone 2 — Room Database (`:core:database`)
- **Status**: done
- **Commit**: `c8d581f`
- **Tests run & result**: `./gradlew :core:model:test :core:database:testDebugUnitTest assembleDebug` — PASSED (`ScrollixDatabaseDaoTest`, `DatabaseHygieneTest`).
- **Decisions**: Schema version 1 with exported `1.json`, WAL mode, no migrations, no `fallbackToDestructiveMigration`, race-free split column updates in `DailyUsageDao`, and `flush_checkpoint` table for single-transaction atomic flushes.
- **Next step**: Complete Milestone 3 (`:core:domain`) and commit.

## Milestone 3 — Core Domain Engines (`:core:domain`)
- **Status**: done
- **Commit**: `b3cea1b`
- **Tests run & result**: `./gradlew :core:model:test :core:domain:test :core:database:testDebugUnitTest assembleDebug` — PASSED (`DomainApiIsolationTest`, `ForegroundWindowStateMachineTest`, `ScrollBurstDetectorTest`, `LimitEvaluatorTest`, `ClockGuardTest`, `FocusIntervalCalculatorTest`, `UsageStatsReconcilerTest`, `SettingsGateAndUnlockTest`, `ScrollSessionTrackerAndHealthTest`, `BaselineReportAndRetentionTest`).
- **Decisions**: Kept all domain rules pure using `WallClock`/`ElapsedClock`/`BootInfo` abstractions; added Strategy 3 in-app fallback & notification-denied skip to `UnlockLaunchStrategy`.
- **Next step**: Implement `:core:data` (Milestone 4).

## Milestone 4 — Data & Repository Layer (`:core:data`)
- **Status**: done
- **Commit**: `ee86324`
- **Tests run & result**: `./gradlew :core:model:test :core:domain:test :core:database:testDebugUnitTest :core:data:testDebugUnitTest assembleDebug` — PASSED (`UsageRepositoryTransactionTest`, `MaintenanceAndExportTest`).
- **Decisions**: Added `kotlin.serialization` plugin to `:core:data`; `FlushCheckpoint` stored in Room for single-transaction atomic flushes; `DataExportManager` writes solely to `cacheDir/exports`.
- **Next step**: Execute Milestone 5a (build configuration, manifest, `DebugWarningProvider`, and manifest/source-scan tests).

## Milestone 5a — Build Config, Manifest & Hygiene Tests
- **Status**: done
- **Commit**: `7fad21c`
- **Tests run & result**: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyReleaseNoSpike assembleDebug assembleRelease` — PASSED (6 debug unit tests + release unit test + `verifyReleaseNoSpike`).
- **Decisions**: `app/build.gradle.kts` configures `.debug` applicationIdSuffix and `"Scrollix Debug"` label; `DebugWarningProvider` Hilt interface isolates debug warning logic from release; `verifyReleaseNoSpike` inspects both release merged manifest and R8 `mapping.txt`. Noted `docs/SPIKE_RESULTS.md` as `"Spike results pending"`.
- **Next step**: Implement Milestone 5b (`TrackingEngine`, `ScrollixAccessibilityService`, `UsageBootstrapHintReader`, timers, receivers, reconciliation).

## Milestone 5b — TrackingEngine, Accessibility Service, Timers & Reconciliation
- **Status**: done
- **Commit**: `b002d17`
- **Tests run & result**: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyReleaseNoSpike assembleDebug assembleRelease` — PASSED (8 debug unit tests including `TrackingEngineTest`, release unit test, `verifyReleaseNoSpike`).
- **Decisions**: `TrackingEngine` uses `Mutex` + `suspend` internal test entrypoints for deterministic Robolectric testing without background-thread leaks.
- **Next step**: Implement Milestone 5c (`FocusOverlayController`, 3 unlock strategies, `PendingIntent` hygiene, `NotificationHelper`, `TrackingForegroundService`, `BootReceiver`, `PackageChangeReceiver`, Workers).

## Milestone 5c — Overlay, Unlock Strategies, Notifications, Keep-Alive & Workers
- **Status**: done
- **Commit**: `7ea0de0`
- **Tests run & result**: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyReleaseNoSpike assembleDebug assembleRelease` — PASSED (12 debug unit tests + release unit test + `verifyReleaseNoSpike`).
- **Decisions**: `FocusOverlayController` accepts `uiContext` defaulting to `service` for clean Robolectric view inflation while keeping `service` for `WindowManager` and `AudioManager`. `NotificationHelper` manages 5 channels (`service`, `warnings`, `break`, `report`, `unlock`).
- **Next step**: Implement Milestone 6 (all 7 Compose UI screens + ViewModels).

## Milestone 6 — Compose Material 3 UI Screens
- **Status**: done
- **Commit**: `35fd612`
- **Tests run & result**: `./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyReleaseNoSpike assembleDebug assembleRelease` — PASSED (13 debug unit tests including `DashboardUnlockButtonTest`, release unit test, `verifyReleaseNoSpike`).
- **Decisions**: Placed Compose UI Robolectric test (`DashboardUnlockButtonTest`) in `app/src/testDebug` since `ui-test-manifest` is debug-only. All 7 Compose screens and ViewModels implemented and checked off above.
- **Next step**: Complete Milestone 7 (`LockFlowInstrumentedTest`, `README.md`, `MANUAL_TEST_CHECKLIST.md`, `ReadmeLimitationsTest`, `TraceabilityCheckTest`, `./gradlew check`, APK size verification, and `docs/FINAL_REPORT.md`).

## Milestone 7 — Instrumented Test, Verification, Traceability & Documentation
- **Status**: done
- **Commit**: Pending final commit after verification.
- **Tests run & result**: `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest verifyReleaseNoSpike` — PASSED (104 total test executions across all 5 modules, 0 failures, 0 skipped; Lint passed; `verifyReleaseNoSpike` confirmed release manifest, R8 mapping, and release DEX contain zero spike code).
- **Decisions**: `LockFlowInstrumentedTest` compiled into `app-debug-androidTest.apk` because no USB device is attached and host lacks confirmed WHPX/HAXM acceleration; on-device steps captured in `MANUAL_TEST_CHECKLIST.md`.
- **Next step**: All milestones complete. See `docs/FINAL_REPORT.md`.
  - **Onboarding**:
    - [x] Honest disclosure (`eventType, packageName, eventTime, scrollDeltaX, scrollDeltaY` + all vertical scrolling in tracked apps)
    - [x] Android 13+ Restricted Settings step (`ACTION_APPLICATION_DETAILS_SETTINGS`)
    - [x] Accessibility service step (with greyed-out fallback instructions)
    - [x] Optional Usage Access step (`PACKAGE_USAGE_STATS`)
    - [x] Notifications permission step (`POST_NOTIFICATIONS`)
    - [x] Battery optimization step (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, no `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`)
    - [x] `"Keep Scrollix running"` brand battery guidance step
    - [x] `KeyguardManager.isDeviceSecure` verification gate
  - **Dashboard**:
    - [x] Health banners (`SERVICE_DISABLED`, `SERVICE_NOT_RUNNING`) with settings buttons
    - [x] `DebugWarningProvider` dual-service warning banner (debug only)
    - [x] `CLOCK_SUSPECT` banner (`"Date/time changed. Scrollix is using its internal timer."` + `"Re-sync date tracking"`)
    - [x] Denied-notifications warning/break banners + persistent hint
    - [x] `"Background keep-alive unavailable"` note when FGS unavailable
    - [x] `"Time accuracy: standard"` / `"Time accuracy: enhanced"` note
    - [x] `"Tracking was off for N min today"` banner when `N >= 5`
    - [x] `"Limits start on <date>"` + `"Collecting baseline: day X of 7"` + `"Start enforcing now"` confirmation dialog during observe-only
    - [x] Per-app cards with progress bars, `"scrolls (approx.)"` / `"not available for this app"` (`TIME_ONLY`), reliability badge, derived lock status, and Strategy 3 `"Unlock"` button ONLY when derived state is locked and not `observeOnly`
  - **App Limits**:
    - [x] Select among the 4 supported apps
    - [x] Daily time limit (min) & scroll limit (hidden/disabled in `TIME_ONLY`), enable/disable toggle
    - [x] `SettingsGate` protection for raising limits or disabling/removing app (lowering allowed without auth)
    - [x] Immediate lock/unlock re-evaluation on mid-day change; session invalidation on leave
  - **Unlock Screen**:
    - [x] Single-use 60s `UnlockToken` validation (launcher open without token never opens unlock)
    - [x] App name & today's stats
    - [x] `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`, no `setNegativeButtonText`) + `isDeviceSecure` check
    - [x] `UnlockFlowState` handling (`AUTH_CANCELLED` -> Home, `AUTH_FAILED` -> retry, `AUTH_LOCKED_OUT` -> Close)
    - [x] Mandatory Intention question (`Study`, `Communication`, `Entertainment`, `Other` + optional note)
    - [x] State discard on leaving/back/process death; direct relaunch of unlocked app via `getLaunchIntentForPackage(pkg)`
  - **Weekly Report**:
    - [x] Current & previous week views with Compose `Canvas` charts
    - [x] `"Collecting baseline: day X of 7"` banner during baseline
    - [x] `"N/A"` on first week or unavailable baseline; `"Partial week (N days)"` label
    - [x] `"Focus time counts only the time your phone was in use while an app was locked."`
  - **Settings**:
    - [x] Unlock duration (`SettingsGate`), break interval, warning thresholds, per-app `CountingMode` & scroll sensitivity
    - [x] `"Start enforcing now"` (unprotected) & `"Re-sync date tracking"` (`SettingsGate`)
    - [x] CSV/JSON export (`cacheDir` + `FileProvider`) & `"Delete all data now"` (`SettingsGate`)
  - **Debug & Calibration**:
    - [x] `DebugWarningProvider` dual-service banner (debug only)
    - [x] `"scroll events enabled: yes/no"` & delivered scroll events/min counter
    - [x] `minVerticalDeltaPx` & `allowUnknownDirection` controls with Reset
    - [x] Simulate scroll events tool
    - [x] 20-second Scroll calibration (`GOOD`/`APPROXIMATE`/`UNRELIABLE`)
    - [x] 20-second Event Diagnostics (`TYPE_WINDOW_STATE_CHANGED`, `TYPE_VIEW_SCROLLED`, `VERTICAL`/`HORIZONTAL`/`UNKNOWN`, `min`/`max |dy|`)
- **Next step**: Milestone 7 complete and verified on local Android 34 emulator (`scrollix_api34`).

## Milestone 7 & Local Emulator Execution (`scrollix_api34`)
- **Status**: Done
- **Checks & Verification**:
  - `.\gradlew.bat connectedDebugAndroidTest` on local Android 14 (`API 34`, `google_apis/x86_64`, WHPX) AVD `scrollix_api34`: PASSED (`:app:connectedDebugAndroidTest` 1/1 passed: `LockFlowInstrumentedTest#simulatedScrollsTriggerFocusOverlay`; fixed missing `androidTestImplementation(libs.androidx.test.runner)` in `core/database/build.gradle.kts`).
  - Installed `app\build\outputs\apk\debug\app-debug.apk` onto `emulator-5554` (`com.scrollix.app.debug`) and cold-launched `com.scrollix.app.debug/com.scrollix.app.MainActivity` cleanly (`mCurrentFocus` confirmed foreground).
- **Decisions & Deviations**:
  - Instagram, Facebook, and Snapchat are absent on `google_apis/x86_64` (only stock `com.google.android.youtube` is preinstalled), so real multi-app calibration and full manual checklist execution stay in `MANUAL_TEST_CHECKLIST.md`.
