# Scrollix

**Mindful Screen Limits & Healthy Focus for Android**

Scrollix is an offline-first Android app built with Kotlin and Jetpack Compose that tracks short-video vertical scrolling (`Reels`, `Shorts`, `Spotlight`, and supported browser equivalents), enforces per-app daily time and scroll limits, locks distracting apps behind a Focus overlay, and requires your device's own lock-screen credential plus an intentional reason before granting a temporary unlock window.

All tracking data stays strictly on your device—Scrollix requests **no `INTERNET` permission** and sends nothing to external servers.

---

## Key Features

- **Per-App Time & Scroll Limits:** Set independent daily time (minutes) and vertical scroll limits for **Instagram**, **YouTube**, **Facebook**, and **Snapchat** (including `youtube.com` and `instagram.com` in supported browsers).
- **Focus Lock Overlay & Device-Credential Unlock:** When either limit is reached, Scrollix pauses background media and displays an opaque `TYPE_ACCESSIBILITY_OVERLAY` Focus screen. Unlocking requires authentication via your phone's existing PIN, pattern, password, or biometric (`BiometricPrompt`) plus selecting an intentional reason (*Study*, *Communication*, *Entertainment*, or *Other*).
- **Samsung-Style Floating Edge Shortcut:** An optional, semi-translucent `10dp` handle docked flush along the left or right screen edge. Tap or swipe inward to view a compact live usage popup across all four apps without leaving your current app.
- **7-Day Baseline & Weekly Digital Reports:** Observes your natural habits for the first 7 days before enforcing limits (with an instant *"Start enforcing now"* option), then generates Monday–Sunday summaries of time saved, scrolls avoided, focus hours, and week-over-week trends.
- **Smart Usage Warnings & Break Reminders:** Alerts at `50%`, `80%`, `90%`, and `100%` of daily limits, plus heads-up reminders with 10-minute snooze after 15 minutes of continuous scrolling.
- **Offline Privacy & Tamper Protection:** Zero `INTERNET` or `SYSTEM_ALERT_WINDOW` permissions, race-free `Room` (SQLite) storage with rolling 7-day data retention cleanup, `ClockGuard` time-tamper resilience, and one-tap Screen-Time CSV export.

---

## Tech Stack Summary

- **Language & Build:** Kotlin `2.0.21`, Java `21` toolchain, Gradle Kotlin DSL with Version Catalog (`gradle/libs.versions.toml`), AGP `8.7.2`
- **UI:** Jetpack Compose (BOM `2024.10.01`), Material 3, Navigation Compose, Canvas-based custom charts & mindful stickers
- **Architecture:** Single-activity MVVM + Repository across a 5-module workspace (`:app`, `:core:model`, `:core:database`, `:core:domain`, `:core:data`)
- **DI & Async:** Dagger Hilt (`2.52`), Kotlin Coroutines & Flow (`1.9.0`)
- **Persistence & Scheduling:** Room (`2.6.1`, SQLite WAL mode), Preferences DataStore (`1.1.1`), WorkManager (`2.9.1`), AndroidX Biometric (`1.1.0`)

---

## App Requirements

| Requirement | Details |
| --- | --- |
| **Platform** | Android only |
| **Minimum SDK** | Android 11 (API level `30`) |
| **Target / Compile SDK** | Android 14 (API level `34`) |
| **Essential Permissions** | **Accessibility Service** (`BIND_ACCESSIBILITY_SERVICE`), **Device Screen Lock** (PIN/Pattern/Password/Biometric) |
| **Recommended Permissions** | **Notifications** (`POST_NOTIFICATIONS`), **Unrestricted Battery**, **Usage Access** (`PACKAGE_USAGE_STATS`, optional for reconciled time accuracy) |
| **Explicitly Excluded Permissions** | No `INTERNET`, no `SYSTEM_ALERT_WINDOW`, no `QUERY_ALL_PACKAGES` |

---

## Documentation

| Document | Contents |
| --- | --- |
| [Tech Stack & Permissions](docs/TECH_STACK.md) | Complete dependency breakdown, Android permission mapping, and security/privacy design choices |
| [Architecture Overview](docs/ARCHITECTURE.md) | 5-module layout, tracking engine, state machines, Room database schema, and navigation flow |
| [Setup & Installation Guide](docs/SETUP_GUIDE.md) | Prerequisites, APK build commands, first-time device setup, and troubleshooting |
| [Features Guide](docs/FEATURES.md) | End-user walkthrough of Onboarding, Dashboard, App Limits, Focus Lock, Weekly Report, Floating Edge Handle, and Settings |
