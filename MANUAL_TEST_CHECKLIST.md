# Scrollix Manual Test Checklist (Physical Android 14 Device)

Use this checklist on a real Android 13/14 phone with Instagram, YouTube, Facebook, and Snapchat installed.

## 1. Installation & Permissions
- [ ] Build and install the debug APK (`adb install -r app/build/outputs/apk/debug/app-debug.apk`).
- [ ] Verify launcher shows **Scrollix Debug** and opens Onboarding.
- [ ] Read and accept the disclosure screen.
- [ ] Follow **Android 13+ Restricted Settings**: open **App info > three-dot menu > Allow restricted settings** and confirm screen lock.
- [ ] Enable **Scrollix** in Accessibility Settings (do NOT enable **Scrollix Spike (debug only)** at the same time; also verify briefly enabling both triggers the dual-service warning on Dashboard & Debug screens, then turn the spike service back off).
- [ ] Grant Usage Access (optional), Notifications, and set Battery Optimization to **Unrestricted**.
- [ ] Verify lock screen check passes (`KeyguardManager.isDeviceSecure == true`).

## 2. Dynamic Scroll Event Toggle & Calibration
- [ ] Open **Settings > Debug & Calibration**.
- [ ] Confirm `"scroll events enabled: no"` when a non-tracked app or launcher was last foreground, and `"scroll events enabled: yes"` inside the 4 tracked apps (inspect via live status / Event Diagnostics).
- [ ] Run the 2-minute spike in `docs/SPIKE_INSTRUCTIONS.md` or 20-second **Scroll calibration** for Instagram, YouTube, Facebook, and Snapchat; verify classification (`GOOD`, `APPROXIMATE`, or `UNRELIABLE`).

## 3. Limits, Focus Overlay & Unlock Flow
- [ ] Set a low limit (e.g., 1 min or 5 scrolls) in **App Limits** (verify lowering needs no auth; raising requires device credential).
- [ ] Open Instagram Reels / YouTube Shorts and exceed the limit.
- [ ] Verify media pauses (`AudioFocus` + `KEYCODE_MEDIA_PAUSE`) and the opaque full-screen Focus Overlay appears immediately.
- [ ] Rotate the phone while the overlay is visible and verify the overlay re-renders cleanly across rotation/cutout.
- [ ] Tap **Unlock** on the overlay:
  - Verify Strategy 1 opens Scrollix Unlock screen (or Strategy 2 Unlock notification / Strategy 3 Dashboard **Unlock** appears).
  - Verify `BiometricPrompt` accepts phone PIN/pattern/password/biometric.
  - Select an intention reason (e.g., `Study`) and confirm **Scrollix returns you directly into the unlocked app**.
- [ ] Stay inside the unlocked app for 10 minutes and confirm the Focus Overlay **re-locks automatically** at 10 minutes without leaving the app.

## 4. Screen State, Bootstrap & Brand Battery Kill Recovery
- [ ] Lock the phone (`power` button) while inside a supported app, unlock the phone, and confirm tracking resumes within one scroll (`UNKNOWN` bootstrap).
- [ ] Lock and unlock the phone while a locked app is in the foreground and confirm the overlay reappears without switching apps.
- [ ] Restart the accessibility service in system settings while a supported app is open and confirm tracking resumes within one scroll.
- [ ] Swipe Scrollix away from Recents, wait 5 minutes, reopen Scrollix Dashboard, and confirm tracking health banner / recovery and `"Tracking was off for N min today"` if a gap > 2 min occurred.

## 5. Clock Protection & Weekly Report
- [ ] Set device date forward by +1 day while tracking is active; confirm Dashboard shows `"Date/time changed. Scrollix is using its internal timer."` and daily counters do NOT reset early.
- [ ] Restore time and use **Settings > Re-sync date tracking** (confirm biometric/PIN gate).
- [ ] Open **Report** tab and confirm baseline status (`"Collecting baseline: day X of 7"`), `Canvas` chart rendering, `"N/A"` on first week, and `"Focus time counts only the time your phone was in use while an app was locked."`.
