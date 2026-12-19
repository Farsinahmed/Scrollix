# Privacy Policy, Data Retention & Known Limitations

Scrollix is built to help you break mindless scrolling loops **without surrendering personal data**. This page documents exactly what data Scrollix reads, how long it stays on your phone, and the intentional technical boundaries of the app.

---

## 1. Zero-Network & Zero-Account Guarantee
- **No `INTERNET` permission:** Verified by automated release manifest checks (`ReleaseManifestHygieneTest`). Scrollix literally cannot make network calls, send analytics, crash reports, telemetry, or cloud backups (`android:allowBackup="false"`, `android:fullBackupContent="false"`).
- **100% On-Device Storage:** All metrics live locally in an encrypted-by-OS SQLite `Room` database (`scrollix.db`) and Preferences `DataStore` inside Scrollix's private app sandbox.

---

## 2. Exactly What Scrollix Reads vs. Never Collects

### What Scrollix Reads
- **Tracked Apps (`Instagram`, `YouTube`, `Facebook`, `Snapchat`):** Only `eventType`, `packageName`, `eventTime`, and numeric scroll deltas (`scrollDeltaX`, `scrollDeltaY`).
- **Supported Web Browsers (`youtube.com`, `instagram.com`):** On supported browsers (Chrome, Firefox, Samsung Internet, Edge, Brave, Opera, Vivaldi), Scrollix inspects only the browser's address-bar resource ID in memory to detect whether you are viewing YouTube or Instagram.
- **Usage Access (Optional):** Reads `MOVE_TO_FOREGROUND` / `MOVE_TO_BACKGROUND` events strictly for the 4 tracked packages every 5 minutes to keep foreground screen-time accurate, plus a one-shot in-memory foreground check on service wake.

### What Scrollix NEVER Reads or Stores
- Screen text, captions, comments, posts, or video titles inside social apps
- Usernames, passwords, messages, or notifications
- Non-browser screen content or raw browser URLs / full browsing history (matched hosts are resolved in memory only and immediately discarded)
- Media files, camera, microphone, location, or contacts

---

## 3. Data Retention & Export
- **Rolling 7-Day Auto Cleanup:** Every night (00:05 local time via `DailyMaintenanceWorker`, plus catch-up on app start and effective-date changes), Scrollix deletes raw daily rows (`daily_usage`, `scroll_session`, `unlock_reason`, `locked_interval`) where `date <= today - 7 days`, holding only today plus the previous 6 days.
- **Aggregated Summaries Kept Locally:** Only your per-app 7-day baseline row and the latest 2 `weekly_report` summary rows are retained for week-over-week comparisons.
- **Instant Local Wipe:** Tap **Settings → Delete all app data** (protected by your phone lock screen) to erase all usage history, sessions, intervals, baselines, reports, and unlock reasons immediately.
- **CSV Backup:** **Settings → Export Screen-Time CSV** writes a temporary summary file inside private `cacheDir`, shares it via Android `FileProvider`, and cleans up temporary export files automatically.

---

## 4. Known Limitations
1. **Approximate Vertical Scroll Counting:** Because Scrollix never reads feed content, all qualifying vertical scrolling inside a tracked app (including home feeds and comment drawers) is counted as approximate scrolls (`scrolls (approx.)`). Horizontal carousels and diagonal gestures are filtered out.
2. **Clones, Lite Apps & Multi-User Profiles:** Alternative packages (`Instagram Lite`, `YouTube Go`, `Facebook Lite`), cloned apps, work-profile copies, and secondary Android users use distinct package scopes and are not tracked.
3. **Browser Coverage:** Web tracking applies only to the address-bar resource IDs listed in `WebBrowserCatalog` for `youtube.com` / `instagram.com`. Other browsers or third-party clients are not tracked.
4. **PiP, Floating Windows & Split-Screen:** Picture-in-picture, background audio, and multi-window overlays report focus only for the active focused window package.
5. **Media Pause Side Effects:** Showing the Focus Lock overlay requests transient `USAGE_MEDIA` audio focus and dispatches `KEYCODE_MEDIA_PAUSE`, which can pause concurrent background audio (e.g., music); some apps ignore pause keys, though the opaque Focus card hides the app screen.
6. **Service Connect / Unlock Latency:** Scroll event delivery starts once a tracked app enters the foreground or after the initial `UNKNOWN` state resolves on wake/unlock.
7. **Self-Control Tool (Not Parental Control):** Because Android lets the device owner disable Accessibility Services, force-stop apps, clear app data, or uninstall apps in system settings, Scrollix is designed as a mindful self-control tool rather than tamper-proof parental control.
