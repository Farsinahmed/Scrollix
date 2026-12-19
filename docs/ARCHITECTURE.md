# Architecture Overview

Scrollix follows a **Single-Activity MVVM + Repository** architecture split across **5 Gradle modules** to keep pure business rules platform-independent and fast to test on the JVM.

---

## Module Structure

```text
Scrollix/
├── core/
│   ├── model/       Pure Kotlin domain models, AppCatalog, WebBrowserCatalog, ScrollDirectionClassifier, DateKeyUtils
│   ├── domain/      Pure Kotlin rules (LimitEvaluator, ClockGuard, ForegroundWindowStateMachine, ScrollBurstDetector,
│   │                FocusIntervalCalculator, BaselineCalculator, WeeklyReportCalculator, SettingsGate, UnlockTokenManager)
│   ├── database/    Room database (SQLite WAL), 9 entities, DAOs, exported v1 schema
│   └── data/        Repositories (Usage, Lock, Baseline, Report, Maintenance), SettingsDataStore, DataExportManager
└── app/             Jetpack Compose UI, ViewModels, Hilt DI modules, ScrollixAccessibilityService,
                     TrackingEngine, FocusOverlayController, FloatingShortcutController, WorkManager workers, BroadcastReceivers
```

### Dependency Flow

```text
:app  ──▶  :core:data  ──▶  :core:database  ──▶  :core:model
  │              │                                    ▲
  └──────────────┴────────▶  :core:domain  ───────────┘
```

Pure rules inside `:core:model` and `:core:domain` have **zero Android framework dependencies** and receive abstracted `WallClock`, `ElapsedClock`, and `BootInfo` interfaces (verified by `DomainApiIsolationTest`).

---

## Runtime Engine & Data Flow

### 1. Accessibility Event Pipeline (`ScrollixAccessibilityService` → `TrackingEngine`)
1. `ScrollixAccessibilityService` binds as the primary tracking host (`onServiceConnected`) and configures `canRetrieveWindowContent = true` (used exclusively inside supported browsers' address-bar view IDs via `BrowserUrlReader` to match `youtube.com` / `instagram.com` in memory without ever persisting URLs).
2. **Dynamic Event Filtering:** `TYPE_VIEW_SCROLLED` and `TYPE_WINDOW_CONTENT_CHANGED` events are toggled ON only when a tracked native app or supported browser is active (`UNKNOWN` bootstrap or confirmed tracked package) and immediately dropped otherwise.
3. **Foreground State Machine (`ForegroundWindowStateMachine`):**
   - Enters `UNKNOWN` on connect or screen unlock (`ACTION_USER_PRESENT`) and optionally checks an in-memory 60-minute `UsageStatsManager` bootstrap hint.
   - Ignores neutral overlays (`com.android.systemui`, active IME keyboard) so notification shades and keyboards do not break active tracking sessions.
   - Uses a `600 ms` exit confirmation window so transient dialogs do not prematurely end a session.
4. **Scroll Direction & Burst Counting:**
   - Extracts only `packageName`, `eventTime`, `scrollDeltaX`, and `scrollDeltaY` into `ScrollSample`.
   - `ScrollDirectionClassifier` filters out horizontal carousels and diagonal gestures; `ScrollBurstDetector` debounces swipes (`400 ms` default) and retroactively counts the initial swipe of a qualifying burst.

### 2. Atomic Buffering & Usage Reconciliation
- Pending foreground time and scroll counts stay in memory and flush atomically in a single Room transaction every `10 seconds`, on foreground app changes, on `ACTION_SCREEN_OFF`, and on service disconnect.
- **Race-Free Columns:** `DailyUsageEntity` isolates `accessibility_ms` (engine flushes) from `system_ms` / `a11y_ms_at_reconcile` (periodic 5-minute `UsageStatsReconciler`), and `EffectiveUsageCalculator` combines them safely without write races.

### 3. Derived Lock State & Unlock Flow
- Lock status is never persisted as a stale boolean flag; `LimitEvaluator.isLocked()` derives it dynamically:
  - `(effectiveUsage >= limit) AND NOT (elapsedNow < unlockedUntilElapsed AND bootCount unchanged)`
- Exact coroutine timers inside `TrackingEngine` trigger at limit exhaustion and re-lock at unlock window expiry—always re-checked against `SystemClock.elapsedRealtime()` to survive Doze.
- **Three-Strategy Unlock Launch (`FocusOverlayController` + `UnlockTokenManager`):**
  1. Direct single-use `PendingIntent` (`UnlockToken` nonce valid for 60 seconds) launched on tap of `"Unlock"`.
  2. High-priority notification fallback on Strategy 1 timeout/failure (skipped if notifications are denied).
  3. Direct in-app `"Unlock"` button on locked Dashboard cards.

### 4. Docked Edge Handle (`FloatingShortcutController`)
- Observed reactively from `SettingsDataStore.floatingShortcutEnabled` and `TrackingEngine.liveState`.
- Displays a `10dp` translucent tab docked flush to either screen edge using `TYPE_ACCESSIBILITY_OVERLAY` with `systemGestureExclusionRects` so edge-back gestures do not block drags or inward pull-out swipes.
- Tapping or swiping inward fetches a live `TrackingEngine.getQuickUsageSnapshot()` and opens the Quick Usage panel; System Back (`OnBackInvokedCallback` / `dispatchKeyEvent`), `"Close"`, or tapping outside collapses back to the edge tab.

### 5. ClockGuard & Background Maintenance
- `ClockGuard` detects wall-clock tampering (`|wallDelta - elapsedDelta| > 2 minutes` or unexpected post-reboot date jumps) while treating normal timezone travel monotonically so dates never roll backwards.
- `MaintenanceRepository` (protected by a mutex and triggered by `DailyMaintenanceWorker`, `WeeklyReportWorker`, app launch, and effective-date rollovers) executes in strict order:
  1. Catch up any missed Sunday report.
  2. Finalize day-8 baseline averages (or early skip baselines with ≥ 3 days).
  3. Prune raw daily rows older than 7 days (`date <= today - 7 days`), keeping baselines and the latest 2 weekly reports.

---

## Database Schema (`ScrollixDatabase` v1, SQLite WAL)

| Entity / Table | Purpose |
| --- | --- |
| `tracked_app` | App catalog metadata, enabled flag, daily time & scroll limits |
| `daily_usage` | Isolated `accessibility_ms`, `system_ms`, `scroll_count`, and `tracking_gap_ms` keyed by `(date, package_name)` |
| `scroll_session` | Continuous scroll session spans (reset after 30s inactivity) |
| `lock_state` | Active unlock window (`unlocked_until_elapsed`, `boot_count`) per app |
| `locked_interval` | Screen-on focus intervals merged by `FocusIntervalCalculator` for weekly focus hours |
| `unlock_reason` | Saved intentional unlock choices (`Study`, `Communication`, `Entertainment`, `Other` + optional note) |
| `baseline` | Per-app 7-day baseline averages (`avg_daily_ms`, `avg_daily_scrolls`) |
| `weekly_report` | Aggregated Monday–Sunday metrics and percentage deltas |
| `flush_checkpoint` | Heartbeat (`elapsedRealtime`, `bootCount`, `lastSeenDate`, `clockSuspect`) for tamper & gap detection |

---

## Screens & Navigation (`MainActivity`)

- **Cold Launch Gate:** Checks `SettingsDataStore.isOnboardingCompleteSync()` (backed by `SharedPreferences` + DataStore) immediately after a brief branded splash view (`ScrollixSplashView`) so returning users skip directly to **Dashboard**.
- **Bottom Navigation Routes:** `DashboardScreen` ⇄ `AppLimitsScreen` ⇄ `WeeklyReportScreen` ⇄ `SettingsScreen`.
- **Overlay / Auth Route:** `UnlockScreen` (opened via valid single-use `UnlockToken` nonce for BiometricPrompt + intentional unlock reason selection).
