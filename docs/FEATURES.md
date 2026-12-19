# Features Guide

An end-to-end overview of Scrollix's user-facing screens and controls.

---

## 1. One-Time Minimal Onboarding
- **Step 1 (Mindful Focus & Privacy):** Transparent summary explaining what events Scrollix reads (event type, package name, timestamp, vertical/horizontal scroll deltas, and in-memory URL matching on supported browsers for `youtube.com` / `instagram.com`) and what it never collects.
- **Step 2 (Permissions Checklist):** Single screen displaying **Accessibility Service**, **Notifications**, **Device Screen Lock**, **Unrestricted Battery**, and **Usage Access (Optional)** with live `Allowed` / `Pending` pills and direct **Allow** buttons.
- Once **Finish Setup** is tapped, onboarding is saved persistently and never re-shown on subsequent launches. Revoked permissions are only requested in context if you use a feature that needs them.

---

## 2. Dashboard
- **Daily Summary Card:** Shows today's total screen time across tracked apps, approximate scroll count (`scrolls (approx.)`), and tracking accuracy badge (*Enhanced usage accuracy active* when Usage Access is granted, or *Standard usage tracking*).
- **Baseline Observation Banner (Days 1–7):** During the initial 7-day baseline window, displays `Collecting baseline: day X of 7` and `Limits start on <date>`, plus a **Start enforcing now** option if you want active locks immediately.
- **Per-App Progress Cards:** Live cards for **Instagram**, **YouTube**, **Facebook**, and **Snapchat** with brand icons, circular limit rings, mint/emerald progress bars, and status pills (`Observe-only`, `Active`, `Locked`, `Unlocked (Xm left)`, or `Paused`). Locked cards include an in-app **Unlock** button.

---

## 3. App Limits
- Dedicated card view for each of the 4 supported apps featuring custom logos, current usage vs. limits (`Daily Time Limit` and `Scrolling Limit`), progress bars, remaining time or lock state pill, an enable/disable **Switch**, and an **Edit Limit** dialog.
- **Anti-Impulse Gate (`SettingsGate`):** Lowering limits applies right away, whereas **raising a limit** or **pausing/disabling an app** requires authentication with your phone's lock screen (`BiometricPrompt`) and opens a temporary 2-minute settings session.

---

## 4. Focus Lock Overlay & Intentional Unlock
- **Focus Overlay:** When a daily time or scroll limit hits 100% (outside baseline observe-only mode), Scrollix requests transient audio focus + sends `KEYCODE_MEDIA_PAUSE` to pause playback and presents an opaque full-screen Focus overlay with **Unlock** and **Close** (Home) buttons.
- **Device Lock + Intention Gate:** Tapping **Unlock** verifies your identity via Android's system screen lock (storing zero PINs inside Scrollix), then asks *"Why do you want to open this app?"*:
  - **Study**
  - **Communication**
  - **Entertainment**
  - **Other** (with an optional short text note)
- Selecting a reason unlocks the app for your configured unlock window (default **10 minutes**), measured monotonically with `elapsedRealtime` so system clock changes or reboots cannot extend it.

---

## 5. Floating Edge Handle (Quick Usage Shortcut)
- Located at the top of **Settings → Quick Usage Shortcut**.
- When toggled ON, displays a subtle, semi-translucent `10dp` Samsung-style docked handle flush against the left or right screen edge so it never covers buttons or feeds inside other apps.
- **Drag & Edge Snap:** Drag vertically along the edge or across the screen to dock on either side.
- **Tap or Inward Swipe:** Expands a crisp white-and-emerald **Today's Usage** popup showing all 4 tracked apps, brand icons, status badges, time/scroll progress bars, a **Close** button (also closes on System Back or outside tap), and an **Open Scrollix** button.

---

## 6. Smart Usage Warnings & Break Reminders
- **Usage Warnings:** Alerts once per threshold per app per day at `50%`, `80%`, `90%`, and `100%` of daily limits.
- **Break Reminders:** Detects continuous scrolling (gaps `< 30 seconds`) and triggers a heads-up break nudge after `15 minutes` (configurable), with a **Snooze 10m** option.
- If notifications are denied, fired alerts still appear as dismissible in-app banners on the Dashboard.

---

## 7. Weekly Digital Report
- Generated automatically every **Sunday at 20:00** (or on demand) covering Monday–Sunday, with **Current Week** and **Previous Week** tabs.
- Displays **Screen Time Saved**, **Scrolls Avoided**, **Screen-On Focus Hours** (union across locked intervals while screen is active), **Total Tracked Time**, week-over-week delta percentages, and a Compose Canvas daily chart.

---

## 8. Settings & Offline Data Controls
- **Timers & Warnings:** Configure unlock duration (`1–60 min`), continuous break reminder interval (`1–120 min`), and usage warning percentages (`%`).
- **Data, Clock & Enforcement:**
  - **Start enforcing limits now** (ends baseline early)
  - **Re-sync date tracking** (gated action after unexpected clock jumps flagged by `ClockGuard`)
  - **Export Screen-Time CSV:** Generates a human-readable CSV summary (`report_type,date,app,screen_time_min,scrolls_approx,focus_min,saved_min,unlock_reason,note`) shared strictly via a temporary `cacheDir` `FileProvider` URI and deleted automatically.
  - **Delete all app data:** Biometric-gated wipe of all stored usage history, sessions, intervals, baselines, reports, and unlock reasons.
