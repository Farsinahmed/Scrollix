# Tech Stack & Permissions

This document details the languages, libraries, architectural tooling, and Android system permissions actually configured in **Scrollix** (`gradle/libs.versions.toml`, `app/build.gradle.kts`, `core/*/build.gradle.kts`, and `app/src/main/AndroidManifest.xml`).

---

## Build Toolchain & Core Platform

| Component | Version / Config | Purpose |
| --- | --- | --- |
| **Kotlin** | `2.0.21` | Primary programming language across all 5 modules (`kotlin-android`, `kotlin-jvm`, `kotlin-compose`, `kotlin-serialization`) |
| **Android Gradle Plugin (AGP)** | `8.7.2` | Android application & library module builds, R8 release minification (`isMinifyEnabled = true`, `isShrinkResources = true`) |
| **Java Toolchain** | JDK `21` | Bytecode target (`JVM_21`) across Android and pure-Kotlin JVM modules |
| **KSP** | `2.0.21-1.0.27` | Fast annotation processing for Hilt and Room |
| **SDK Targets** | `minSdk = 30`, `targetSdk = 34`, `compileSdk = 34` | Supports Android 11 through Android 14 behaviors (including Foreground Service `specialUse` and Restricted Settings UX) |

---

## UI & Navigation

| Library | Version | Role in Scrollix |
| --- | --- | --- |
| **Jetpack Compose BOM** | `2024.10.01` | Declarative UI across all screens (`ui`, `ui-graphics`, `material3`, `material-icons-extended`) |
| **Activity Compose** | `1.9.3` | Hosts Compose inside `MainActivity` (`FragmentActivity`) |
| **Navigation Compose** | `2.8.3` | Single-activity bottom bar and modal routes (`onboarding`, `dashboard`, `limits`, `report`, `settings`, `unlock`) |
| **Lifecycle Runtime & ViewModel Compose** | `2.8.7` | State collection (`collectAsState`), `ON_RESUME` permission refresh hooks, and `ProcessLifecycleOwner` foreground checks |

---

## Architecture, DI & Concurrency

| Library | Version | Role in Scrollix |
| --- | --- | --- |
| **Dagger Hilt** | `2.52` | Compile-time dependency injection (`@HiltAndroidApp`, `@AndroidEntryPoint`, `@HiltViewModel`, `@Singleton` engines/repositories) |
| **AndroidX Hilt Navigation & Work** | `1.2.0` | `hiltViewModel()` injection in Compose routes and `@HiltWorker` dependency injection for WorkManager jobs |
| **Kotlin Coroutines & Flow** | `1.9.0` | Reactive UI streams, thread-safe `Mutex` coordination inside `TrackingEngine`, and non-blocking database writes |
| **Kotlinx Serialization JSON** | `1.7.3` | Structured encoding/decoding for per-app preference maps in DataStore and internal export models |

---

## Storage, Security & Background Scheduling

| Library | Version | Role in Scrollix |
| --- | --- | --- |
| **Room (SQLite, WAL mode)** | `2.6.1` | Structured local storage for usage totals, sessions, locked focus intervals, unlock reasons, baselines, weekly reports, and checkpoints (`exportSchema = true`) |
| **DataStore Preferences** | `1.1.1` | Reactive storage for user preferences (`unlockDurationMin`, break/warning settings, `floatingShortcutEnabled`, baseline opt-out, onboarding state) |
| **SharedPreferences** (`scrollix_onboarding_prefs`) | Android SDK | Synchronous read/write companion flag for `isOnboardingComplete` to eliminate cold-start route flicker |
| **WorkManager** | `2.9.1` | Periodic `DailyMaintenanceWorker` (00:05 local time) and `WeeklyReportWorker` (Sunday 20:00 local time) |
| **AndroidX Biometric** | `1.1.0` | Device-credential unlock via `BiometricPrompt` (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`) with zero custom PIN storage |

---

## Testing Stack

| Tool | Version | Usage |
| --- | --- | --- |
| **JUnit 4** | `4.13.2` | Pure JVM domain & model tests (`:core:model`, `:core:domain`) and Android unit tests |
| **Robolectric** | `4.13` | Fast JVM testing of Room DAOs, `TrackingEngine`, `SettingsViewModel`, `OnboardingViewModel`, and `AccessibilityEvent` policy |
| **Kotlinx Coroutines Test** | `1.9.0` | Deterministic `StandardTestDispatcher` scheduling for timers and asynchronous state machines |
| **Mockito Core** | `5.14.2` | Mocking Android platform objects such as `AccessibilityEvent` in strict getter policy tests |
| **Compose UI Test & AndroidX Test** | BOM `2024.10.01` / `1.6.1` | Debug widget assertions and connected instrumented verification (`LockFlowInstrumentedTest`) |

---

## Android System Permissions

Declared in `app/src/main/AndroidManifest.xml` (verified against a strict release allowlist in `ReleaseManifestHygieneTest`):

| Permission / Capability | Type | Purpose in Scrollix |
| --- | --- | --- |
| `BIND_ACCESSIBILITY_SERVICE` | Service Binding | Powers `ScrollixAccessibilityService` to detect supported foreground apps/browser domains, count vertical scroll bursts, render the Focus Lock overlay, and render the optional docked Edge Handle (`TYPE_ACCESSIBILITY_OVERLAY`) |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_SPECIAL_USE` | Normal / FGS (API 34) | Optional keep-alive `TrackingForegroundService` with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` notification |
| `POST_NOTIFICATIONS` | Runtime (API 33+) | Smart usage warnings (`50/80/90/100%`), 15-minute break reminders, Sunday weekly reports, and Strategy 2 fallback unlock alerts |
| `RECEIVE_BOOT_COMPLETED` | Normal | Triggers `BootReceiver` to re-schedule WorkManager maintenance jobs and invalidate pre-reboot unlock windows |
| `PACKAGE_USAGE_STATS` (`Usage Access`) | Special (Optional) | Optional foreground usage-time reconciliation (`UsageStatsReconciler`) and one-shot in-memory bootstrap foreground hint (`UsageBootstrapHintReader`) |

### Deliberately Forbidden Permissions

Scrollix excludes and explicitly blocks these permissions in automated tests (`ReleaseManifestHygieneTest`):
- **`INTERNET`** — Guarantees zero telemetry, analytics, or network data exfiltration.
- **`SYSTEM_ALERT_WINDOW`** — Both Focus Lock popups and the Floating Edge Handle render exclusively via `TYPE_ACCESSIBILITY_OVERLAY`.
- **`QUERY_ALL_PACKAGES`** — Package visibility is restricted via `<queries>` strictly to the 4 tracked apps (`Instagram`, `YouTube`, `Facebook`, `Snapchat`).
