# Changelog

All notable changes and releases for **Scrollix**.

---

## [1.2.4] — Dashboard Notifications Bell & Dedicated Notifications Page

### Highlights
- **Dashboard Bell Button with Live Badge:** Added a notification bell button in the top-right bar of the Dashboard showing a live badge count of recent alerts while keeping the main Dashboard view focused on today's summary and app cards.
- **Dedicated Notifications Page:** Tapping the Bell opens a dedicated **Notifications** page (`NotificationsScreen`) listing incoming **Usage Warnings**, **Break Reminders**, **App Locked** alerts, and **Weekly Report** notifications with timestamps, **Snooze 10m** / **Dismiss** / **Clear all** actions, and persistent history across restarts.
- **Restart Alert Deduplication:** Restored sent daily threshold warning keys (`WarningThresholdEvaluator.restoreSentKeys`) across process restarts so dismissed usage warnings do not re-fire after an app kill or reboot.

---

## [1.1.4] — Live YouTube Shorts Panel Sync, Lock Bounce & Stay Fixes, IG+YT Defaults

### Highlights
- **Live YouTube Shorts Counting & Floating Panel Updates:** Added `YouTubeShortsTransitionTracker` using structural `TYPE_WINDOW_CONTENT_CHANGED` events on `reel_recycler` (`bounds`/`childCount`, zero text or `contentDescription`) to count each forward Short transition immediately in real time while suppressing trailing duplicate `TYPE_VIEW_SCROLLED` events.
- **Lock Enforcement & Stay Extension Fixes:** Fixed lock-bounce cooldown handling (`300ms`), cleared foreground main-activity suppression immediately on external app transitions, bootstrapped active-window tracking without losing `TYPE_VIEW_SCROLLED` during transient unsupported windows, and skipped redundant Room writes when no locked intervals are open.
- **Preloaded Instagram & YouTube Only + Persistent Removal:** Replaced the 4-app preload with **Instagram** and **YouTube** only; removing any app (including preloaded defaults) now stays removed across restarts via one-time default seeding, while **+ Add App** supports adding any installed app (including Facebook and Snapchat) with optional time and scroll limits.

---

## [1.1.3] — Exact Visible-Reel Swipe Counting & Forward-Only Pager Tracking

### Highlights
- **Exact Visible-Reel Counting on Instagram Reels:** Locks scroll counting to `com.instagram.android:id/clips_viewer_view_pager` and increments `+1` only when `fromIndex` advances forward (`fromIndex > highestVisibleIndex`). Eliminates phantom idle counts from background `android:id/list` recyclers, double-counting when one swipe splits past `debounceMs`, partial snap-backs, and backward swipes.
- **Forward-Only YouTube Shorts Pager Filtering:** Restricts native YouTube scroll events to `com.google.android.youtube:id/reel_recycler` with forward-only (`dy > 0`) direction checks so backward swipes and non-pager lists do not count.
- **Lower Background Event Overhead:** Disables `TYPE_WINDOW_CONTENT_CHANGED` monitoring on native Instagram and YouTube sessions (keeping it strictly for supported browsers).

---

## [1.1.2] — Home Lock Bounce, Accurate Per-Reel Counting & Single Side Panel

### Highlights
- **Immediate Home Bounce & Single Lock Popup:** Reopening a locked app (icon, Recents, notification, or link) or hitting a limit mid-session immediately executes `GLOBAL_ACTION_HOME` and shows one modal Focus popup over the Home screen with **Stay** (extends +5/+10 minutes or reels after screen lock, then launches the app) and **Back** (remains on Home), eliminating in-app entry and repeat loops.
- **Accurate Once-Per-Reel Swipe Counting:** Added continuous fling-tail quiet-gap suppression (`settleGapMs`), disabled `(0, 0)` `UNKNOWN` UI/replay counting on Instagram, YouTube, Facebook, and custom apps, tightened short-form sheet blockers, and anchored `+5` / `+10` reel extensions at `0` used upon grant.
- **Single In-App Side Panel Control:** Keeps the floating side panel off until enabled inside Scrollix Settings (including after restart) and adds a clear note in Onboarding and Settings reminding users to leave Android's system `"Scrollix shortcut"` toggle off.

---

## [1.1.1] — Single-Source Tracking, Instant Reel/Time Blocking & Stay Extensions

### Highlights
- **Single Source of Truth Across App, Side Panel & Blocker:** Removed divergent `UsageStats` bucket inflation so Dashboard, App Limits, the Floating Edge panel, and Focus lock enforcement all read the same live Accessibility-backed counters and snapshot (`TrackingEngine.usageSnapshot`), with one-time cleanup of prior inflated totals.
- **Instant Time & Reel Blocking:** Active foreground time and short-form vertical swipes enforce limits immediately mid-session (without waiting 7 days of observe-only mode by default) and self-heal screen-interactive recovery after device unlock.
- **Modal Focus Popup (`Stay` & `Back`):** Displays a compact lock popup over the blocked app with **Back** (goes Home and re-locks on reopen) and **Stay** (`+5` or `+10` minutes when locked by time, `+5` or `+10` reels when locked by scrolls), confirmed via your phone's screen lock (`BiometricPrompt` / Android 10 fallback).
- **Consistent Midnight Resets:** Locks, counters, and extensions reset cleanly on local midnight.

---

## [1.1.0] — Add Custom Apps, Live Flow Updates & Short-Form Filtering

### Highlights
- **Add Any Installed App:** Search installed launchable apps from **App Limits → + Add App** and restrict time, general vertical swipes, or both.
- **Short-Form Feed Filtering:** Restricted native scroll counting on Instagram Reels and YouTube Shorts views plus supported browser Shorts/Reels URLs, while refreshing UI cards live via Flows.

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
