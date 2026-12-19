# Changelog

All notable changes and releases for **Scrollix**.

---

## [1.0.0] — Initial Production Release

### Highlights
- **Short-Video Tracking & Focus Enforcement:** Supports **Instagram**, **YouTube**, **Facebook**, and **Snapchat** (plus `youtube.com` and `instagram.com` in supported browsers) with independent daily time limits and direction-filtered vertical scroll limits.
- **Minimal 2-Step Onboarding:** Clean Privacy & Disclosure page followed by a single consolidated Permissions Checklist (`Allowed` / `Pending` status pills and direct `Allow` controls) with persistent one-time completion (`isOnboardingComplete`). Contextual permission prompts appear only when interacting with a feature whose permission was revoked.
- **Redesigned App Limits Screen:** White-and-emerald cards featuring custom vector logos for all 4 apps, circular progress rings, mint progress bars, quick enable/disable switches, and an `Edit Limit` modal dialog guarded by `SettingsGate`.
- **Samsung-Style Floating Edge Handle:** Optional, semi-translucent `10dp` handle docked flush to the left or right screen edge (`TYPE_ACCESSIBILITY_OVERLAY`, no `SYSTEM_ALERT_WINDOW` needed). Drag anywhere along the edges or tap/swipe inward to open the live **Today's Usage** popup; collapses cleanly on System Back, outside tap, or `Close`.
- **Focus Lock & Intentional Unlock:** Opaque Focus overlay with media pause (`AUDIOFOCUS_GAIN_TRANSIENT` + `KEYCODE_MEDIA_PAUSE`), device lock-screen verification (`BiometricPrompt`), intentional unlock reason prompt (*Study*, *Communication*, *Entertainment*, *Other*), and monotonic `elapsedRealtime` 10-minute unlock windows.
- **Baseline Observation & Weekly Digital Reports:** 7-day observe-only baseline (with *Start enforcing now* override), Monday–Sunday summaries of time saved, scrolls avoided, screen-on focus hours, week-over-week comparisons, and Compose Canvas charts.
- **Privacy, Offline Hygiene & Export:** Zero `INTERNET` permission, rolling 7-day SQLite cleanup, `ClockGuard` time-tamper resilience, User-centric Screen-Time CSV export via `FileProvider`, custom squircle app branding, and R8-minified release build hygiene.
