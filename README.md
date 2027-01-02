# Scrollix

**Mindful Screen Limits & Healthy Focus for Android**

Scrollix is an offline-first Android app built with Kotlin and Jetpack Compose that tracks short-video vertical scrolling (`Reels`, `Shorts`, `Spotlight`, and supported browser equivalents), enforces per-app daily time and scroll limits, locks distracting apps behind a Focus overlay, and requires your device's own lock-screen credential plus an intentional reason before granting a temporary unlock window.

All tracking data stays strictly on your device—Scrollix requests **no `INTERNET` permission** and sends nothing to external servers.

---

## Key Features

- **Preloaded & Custom App Limits:** Preloads **Instagram** and **YouTube** by default (including `youtube.com` and `instagram.com` in supported browsers). Any app—including preloaded defaults—can be removed persistently across restarts, or added alongside Facebook, Snapchat, or any installed app from **App Limits → + Add App**.
- **Focus Lock Popup Over Home & Stay Extensions:** When a limit is reached or a locked app is reopened (icon, Recents, notification, or link), Scrollix immediately returns Home (`GLOBAL_ACTION_HOME`), pauses background media, and shows a single modal Focus popup over the Home screen with **Stay** (`+5` or `+10` minutes for time limits, `+5` or `+10` reels for reel limits, confirmed with your phone's PIN, pattern, password, or biometric) and **Back** (stays on Home while keeping the app locked until local midnight).
- **Samsung-Style Floating Edge Shortcut:** An optional, semi-translucent `10dp` handle docked flush along the left or right screen edge. Tap or swipe inward to view a compact live usage popup across your tracked apps without leaving your current app.
- **7-Day Baseline & Weekly Digital Reports:** Observes your natural habits for the first 7 days before enforcing limits (with an instant *"Start enforcing now"* option), then generates Monday–Sunday summaries of time saved, scrolls avoided, focus hours, and week-over-week trends.
- **Smart Usage Warnings & Break Reminders:** Alerts at `50%`, `80%`, `90%`, and `100%` of daily limits, plus heads-up reminders with 10-minute snooze after 15 minutes of continuous scrolling.
- **Offline Privacy & Tamper Protection:** Zero `INTERNET` or `SYSTEM_ALERT_WINDOW` permissions, race-free `Room` (SQLite) storage with rolling 7-day data retention cleanup, `ClockGuard` time-tamper resilience, and one-tap Screen-Time CSV export.

---

## Visual Preview

| Onboarding & Privacy | Dashboard | App Limits | Weekly Report |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/01_onboarding.png" width="190" alt="Onboarding"/> | <img src="docs/images/02_dashboard.png" width="190" alt="Dashboard"/> | <img src="docs/images/03_limits.png" width="190" alt="App Limits"/> | <img src="docs/images/04_weekly_report.png" width="190" alt="Weekly Report"/> |

| Docked Edge Handle | Quick Usage Popup | Settings |
| :---: | :---: | :---: |
| <img src="docs/images/05_edge_handle.png" width="210" alt="Edge Handle"/> | <img src="docs/images/06_quick_popup.png" width="210" alt="Quick Usage Popup"/> | <img src="docs/images/07_settings.png" width="210" alt="Settings"/> |

---

## Download & Install on Android Mobile

Install **Scrollix** directly on any Android 11+ (API 30–34) phone without a PC:

1. **Download the APK:** Open [GitHub Releases](https://github.com/Farsinahmed/Scrollix/releases) on your phone and download the latest `Scrollix-v1.2.4.apk`.
2. **Install the APK:** Tap the downloaded file in your **Downloads** folder (if prompted, tap **Settings → Allow from this source**, then **Install**).
3. **Unlock Restricted Settings (Android 13 / 14+):** Before enabling Accessibility, open **Phone Settings → Apps → Scrollix → `⋮` (top-right menu) → Allow restricted settings** and confirm with your device PIN or biometric.
4. **Finish 2-Step Setup:** Open **Scrollix**, tap **Continue** on the Privacy screen, allow **Accessibility Service** (and optionally Notifications / Battery Unrestricted), and tap **Finish Setup**.

For detailed instructions, OEM battery settings, or ADB installation, see the [Direct APK Install Guide](docs/INSTALL_APK.md) and [Phone Brand Battery Guide](docs/BATTERY_AND_OEM_GUIDE.md).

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
| [Direct APK Install Guide](docs/INSTALL_APK.md) | Phone-only installation from GitHub Releases, Restricted Settings unlock (Android 13/14+), and one-time setup |
| [Features Guide](docs/FEATURES.md) | End-user walkthrough of Onboarding, Dashboard, App Limits, Focus Lock, Weekly Report, Floating Edge Handle, and Settings |
| [Privacy & Known Limitations](docs/PRIVACY_AND_LIMITATIONS.md) | Zero-network design, exact event fields read vs. never collected, 7-day rolling retention, and honest technical boundaries |
| [Phone Brand Battery Guide](docs/BATTERY_AND_OEM_GUIDE.md) | Samsung, Xiaomi, OnePlus/OPPO/Realme, Vivo, and Pixel background settings to prevent OS kills |
| [Tech Stack & Permissions](docs/TECH_STACK.md) | Complete dependency breakdown, Android permission mapping, and security/privacy design choices |
| [Architecture Overview](docs/ARCHITECTURE.md) | 5-module layout, tracking engine, state machines, Room database schema, and navigation flow |
| [Setup & Build Guide](docs/SETUP_GUIDE.md) | Prerequisites, Gradle debug/release APK build commands, ADB installation, and troubleshooting |
| [Changelog](CHANGELOG.md) | Release history and feature summary (`v1.2.4`) |
