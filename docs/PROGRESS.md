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
- **Status**: in_progress
- **Next step**: Fix `ScrollSessionTrackerAndHealthTest` 15-minute activity stepping, update `UnlockLaunchStrategy` for Strategy 3 & denied-notifications handling, run all Milestone 3 tests, and commit.
