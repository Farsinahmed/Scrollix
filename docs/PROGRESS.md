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
- **Status**: in_progress
- **Next step**: Implement `NotificationHelper`, `FocusOverlayController`, `TrackingForegroundService`, receivers, WorkManager jobs, and overlay/PendingIntent Robolectric tests.
