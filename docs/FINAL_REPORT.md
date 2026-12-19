# Scrollix — Final Build & Verification Report

**Spike results pending**

## 1. Milestone Summary
- **Milestone 0**: Installed `android` CLI and Android 34 SDK (`platforms;android-34`, `build-tools;34.0.0`, `platform-tools`), initialized Git repository.
- **Milestone 1** (`82f12f1`, `72f86a5`): Built 5-module Gradle Kotlin DSL project (`:core:model`, `:core:database`, `:core:domain`, `:core:data`, `:app`), version catalog (`gradle/libs.versions.toml`), `AppCatalog` (Instagram, YouTube, Facebook, Snapchat in priority order), `ScrollDirectionClassifier`, `ScrollThresholdConfig`, `NeutralWindowConfig`, `DateKeyUtils`, and domain models.
- **Milestone 1.5** (`e163324`): Built isolated debug-only Device Spike in `app/src/debug`, `docs/SPIKE_INSTRUCTIONS.md`, and `docs/SPIKE_RESULTS.md`.
- **Milestone 2** (`c8d581f`): Built Room WAL database (`ScrollixDatabase`, schema v1, exported `1.json`, no migrations, no `fallbackToDestructiveMigration`), 9 tables (`tracked_app`, `daily_usage`, `scroll_session`, `lock_state`, `locked_interval`, `unlock_reason`, `baseline`, `weekly_report`, `flush_checkpoint`), race-free column DAOs, and Robolectric DAO + hygiene tests.
- **Milestone 3** (`b3cea1b`): Built pure `:core:domain` engines with injected `WallClock`, `ElapsedClock`, and `BootInfo` (`ForegroundWindowStateMachine` with `UNKNOWN` bootstrap + 600 ms exit confirmation + neutral windows, `ScrollBurstDetector` with retroactive 1st-event rule, `ScrollSessionTracker`, `CalibrationClassifier`, `EffectiveUsageCalculator`, `LimitEvaluator`, `UnlockTokenManager`, 3-strategy `UnlockLaunchStrategy`, `TrackingHealthEvaluator`, `TrackingGapCalculator`, `WarningThresholdEvaluator`, `ClockGuard`, `FocusIntervalCalculator`, `UsageStatsReconciler`, `SettingsGate`, `BaselineCalculator`, `WeeklyReportCalculator`, `RetentionCleanupPlanner`) + API-isolation scan test.
- **Milestone 4** (`ee86324`): Built `SettingsDataStore`, single-transaction atomic flush + separate reconciler in `UsageRepository`, `LockRepository` (screen-on midnight-split `locked_interval`), `BaselineRepository`, `ReportRepository`, `Mutex`-guarded `MaintenanceRepository`, `DataExportManager` (`cacheDir` + `FileProvider`), and Robolectric transaction/maintenance tests.
- **Milestone 5a** (`7fad21c`): Configured debug/release coexistence (`applicationIdSuffix = ".debug"`, `"Scrollix Debug"` vs `"Scrollix"`, `${applicationId}.fileprovider`), R8 minify & log stripping, release signing with debug fallback, separate `SpikeAccessibilityService` (`"Scrollix Spike (debug only)"`), Hilt-bound `DebugWarningProvider` (`src/debug` vs `src/release` no-op), and manifest/source-scan/mocked-`AccessibilityEvent` tests.
- **Milestone 5b** (`b002d17`): Built `TrackingEngine`, `ScrollixAccessibilityService` (dynamic `setScrollEvents`, `UNKNOWN` bootstrap, zero-content extraction), `UsageBootstrapHintReader`, `AndroidClockModule`, exact Doze-safe timers, runtime receivers, 5-min reconciliation, and `TrackingEngineTest`.
- **Milestone 5c** (`7ea0de0`): Built `FocusOverlayController` (`AUDIOFOCUS_GAIN_TRANSIENT`, `KEYCODE_MEDIA_PAUSE`, opaque cutout flags, 48dp TalkBack Unlock/Close, 5s watchdog, rotation re-attach, `PendingIntent` hygiene, 3-strategy unlock), `NotificationHelper` (5 channels), optional `TrackingForegroundService` (`specialUse`), `BootReceiver`, `PackageChangeReceiver`, `DailyMaintenanceWorker` (00:05), `WeeklyReportWorker` (Sunday 20:00), and `OverlayAndUnlockFlowTest`.
- **Milestone 6** (`35fd612`): Built all 7 Jetpack Compose Material 3 screens & ViewModels (`OnboardingScreen`, `DashboardScreen`, `AppLimitsScreen`, `UnlockScreen`, `WeeklyReportScreen`, `SettingsScreen`, `DebugScreen`) + `DeviceAuthHelper` (`BiometricPrompt` without `setNegativeButtonText`) + `DashboardUnlockButtonTest`.
- **Milestone 7**: Built `LockFlowInstrumentedTest`, `README.md`, `MANUAL_TEST_CHECKLIST.md`, `ReadmeLimitationsTest`, `TraceabilityCheckTest`, DEX-level `verifyReleaseNoSpike`, and this report.

## 2. Automated Verification & Test Counts
All checks executed via `./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest verifyReleaseNoSpike`:
- **`:core:model:test`**: 11 tests passed (`AppCatalogAndDateKeyTest`: 4, `ScrollDirectionClassifierTest`: 7).
- **`:core:domain:test`**: 40 tests passed (`BaselineReportAndRetentionTest`: 4, `ClockGuardTest`: 4, `DomainApiIsolationTest`: 1, `FocusIntervalCalculatorTest`: 3, `ForegroundWindowStateMachineTest`: 7, `LimitEvaluatorTest`: 7, `ScrollBurstDetectorTest`: 4, `ScrollSessionTrackerAndHealthTest`: 4, `SettingsGateAndUnlockTest`: 4, `UsageStatsReconcilerTest`: 2).
- **`:core:database`** (`testDebugUnitTest` + `testReleaseUnitTest`): 7 tests x 2 variants = 14 test executions passed (`DatabaseHygieneTest`: 2, `ScrollixDatabaseDaoTest`: 5).
- **`:core:data`** (`testDebugUnitTest` + `testReleaseUnitTest`): 5 tests x 2 variants = 10 test executions passed (`MaintenanceAndExportTest`: 2, `UsageRepositoryTransactionTest`: 3).
- **`:app:testDebugUnitTest`**: 15 tests passed (`AccessibilityEventExtractionTest`: 1, `AccessibilityEventPolicyTest`: 2, `DashboardUnlockButtonTest`: 1, `DebugWarningProviderTest`: 1, `OverlayAndUnlockFlowTest`: 4, `ReadmeLimitationsTest`: 1, `ReleaseManifestHygieneTest`: 2, `TraceabilityCheckTest`: 1, `TrackingEngineTest`: 2).
- **`:app:testReleaseUnitTest`**: 14 tests passed (`AccessibilityEventExtractionTest`: 1, `AccessibilityEventPolicyTest`: 2, `DebugWarningProviderReleaseTest`: 1, `OverlayAndUnlockFlowTest`: 4, `ReadmeLimitationsTest`: 1, `ReleaseManifestHygieneTest`: 2, `TraceabilityCheckTest`: 1, `TrackingEngineTest`: 2).
- **Total test executions**: **104 passed, 0 failed, 0 skipped**.
- **`:app:lintDebug` & `:app:verifyReleaseNoSpike`**: PASSED. Verified zero occurrences of `com.scrollix.app.spike`, `SpikeAccessibilityService`, `SpikeScreen`, `DebugSpikeActivity`, and `warningIfBothEnabled` across the release merged manifest, R8 mapping, and release DEX bytecode.
- **Instrumented test (`LockFlowInstrumentedTest`)**: Executed via `.\gradlew.bat connectedDebugAndroidTest` against the local WHPX-accelerated Android 14 (`scrollix_api34`, `google_apis/x86_64`) emulator — `:app:connectedDebugAndroidTest` passed **1/1** (`LockFlowInstrumentedTest#simulatedScrollsTriggerFocusOverlay`), and `:core:data` / `:core:database` passed with 0 instrumented tests (`core/database/build.gradle.kts` includes `androidTestImplementation(libs.androidx.test.runner)`). Full 4-app physical-device checks remain in `MANUAL_TEST_CHECKLIST.md`.

## 3. Output Artifacts & APK Sizes
- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk` — **63,823,817 bytes (60.87 MB)**
- **Release APK**: `app/build/outputs/apk/release/app-release.apk` — **3,819,121 bytes (3.64 MB)**
- **AndroidTest APK**: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` — **2,330,808 bytes (2.22 MB)**

## 4. Deviations & Assumptions
- **AndroidX merged manifest entries**: `work-runtime-ktx`, `biometric`, `core-ktx`, and `profileinstaller` automatically merge `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, and 3 permission-protected components (`SystemJobService`, `DiagnosticsReceiver`, `ProfileInstallReceiver`). `ReleaseManifestHygieneTest` enforces this exact allowlist rather than stripping library internals.
- **Lint `ForegroundServiceType` suppression**: `@SuppressLint("ForegroundServiceType")` is applied on `TrackingForegroundService.onStartCommand` because AGP 8.7.2's Lint detector does not recognize `specialUse` even though `AndroidManifest.xml` declares `android:foregroundServiceType="specialUse"` and `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`.
- **Release signing fallback**: Without keystore credentials in `local.properties` or environment variables, `assembleRelease` falls back to debug signing for local verification.
- **Spike pending**: `docs/SPIKE_RESULTS.md` has placeholder fields, so `AppCatalog` uses default `ScrollThresholdConfig` values (`minVerticalDeltaPx = 40`, `allowUnknownDirection = true`, `countingMode = AUTO`).

## 5. Install Commands & Physical Phone Action List

```powershell
# Install Debug build (includes Scrollix Spike (debug only))
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk

# Install Release build (R8 minified, no spike code)
.\gradlew.bat assembleRelease
adb install -r app\build\outputs\apk\release\app-release.apk
```

### What You Must Do on a Real Phone
1. **Create & back up release keystore once** (before installing release builds for real use):
   `keytool -genkeypair -v -keystore C:\secure\scrollix-release.jks -alias scrollix -keyalg RSA -keysize 2048 -validity 10000`
   and configure `scrollix.keystore.*` in `local.properties` or environment variables.
2. **Run the Device Spike** (`docs/SPIKE_INSTRUCTIONS.md`) using the debug APK (`Scrollix Spike (debug only)`), paste results into `docs/SPIKE_RESULTS.md`, and adjust `AppCatalog.kt` defaults if needed.
3. **Run the Manual Test Checklist** (`MANUAL_TEST_CHECKLIST.md`) on a physical Android 13/14 phone (including restricted settings, overlay rotation, direct return to unlocked app, 10-minute re-lock, screen-off pause, brand battery kill recovery, clock-tamper test, and weekly report).
4. **Optional USB instrumented run**: Connect your phone with USB debugging enabled and run `.\gradlew.bat connectedDebugAndroidTest` (already verified on the local Android 14 `scrollix_api34` emulator).
