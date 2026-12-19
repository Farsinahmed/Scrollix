# Setup & Installation Guide

This guide covers prerequisites, building debug or release APKs locally, installing Scrollix on a physical Android phone or emulator, and completing first-time setup.

---

## Prerequisites

- **OS:** Windows, macOS, or Linux
- **JDK:** Java `21`
- **Android SDK:** `compileSdk = 34`, Platform Tools (`adb`), Build Tools compatible with AGP `8.7.2`
- **Target Device / Emulator:** Android 11+ (API `30`–`34`) with a device screen lock (PIN, pattern, password, or biometric) enabled if you want to unlock locked apps

---

## Building from Source

From the project root directory:

### 1. Run Verification & Unit Tests
```bash
./gradlew check
```
*(On Windows PowerShell, use `.\gradlew.bat check`.)*

### 2. Build the Debug APK
Debug builds use `applicationId = "com.scrollix.app.debug"` and launcher label **Scrollix Debug**, allowing coexistence with release builds:
```bash
./gradlew assembleDebug
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### 3. Build the Release APK (Minified with R8)
Release builds use `applicationId = "com.scrollix.app"`, launcher label **Scrollix**, R8 shrinking/obfuscation, and debug-exclusion checks (`verifyReleaseNoSpike`):
```bash
./gradlew assembleRelease
```
Output APK: `app/build/outputs/apk/release/app-release.apk`

> **Signing Note:** If no custom keystore is configured in local environment properties (`SCROLLIX_KEYSTORE_PATH`, etc.), local builds fall back to the debug signing key. Never commit `.jks` / `.keystore` files or passwords to version control (they are excluded by `.gitignore`). For real personal installs, generate a keystore once with `keytool`, back it up outside the repository, and keep using the same key—installing a release APK signed with a different key causes `INSTALL_FAILED_UPDATE_INCOMPATIBLE` until the prior install is removed.

---

## Installing via ADB

Connect your Android phone (with USB Debugging enabled) or start an API 30–34 emulator, then install:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Or for release:
```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

---

## First-Time Onboarding Setup (One-Time)

Scrollix walks through a minimal **2-step setup** on first launch only:

1. **Step 1 — Privacy & Disclosure:** Review the offline-only disclosure and tap **Continue**.
2. **Step 2 — Essential Permissions Checklist:**
   - **Accessibility Service (Required for tracking & locks):** Tap **Allow** to open Android Accessibility Settings and enable **Scrollix**.
     - *Sideloaded APK on Android 13+?* If Scrollix is greyed out, tap **App Info** (link appears on the checklist row if needed) → tap the **⋮** menu (top right) → **Allow restricted settings**, then return and enable Accessibility.
   - **Notifications (Recommended):** Tap **Allow** for usage alerts and break nudges.
   - **Device Screen Lock:** Verify your phone already has a PIN, pattern, password, or biometric set.
   - **Unrestricted Battery (Recommended)** & **Usage Access (Optional):** Grant for highest background stability and time reconciliation accuracy.
   - Tap **Finish Setup**. Every subsequent launch opens straight to the **Dashboard**.

---

## Troubleshooting

| Issue | Fix |
| --- | --- |
| **Scrollix greyed out in Accessibility Settings (Android 13/14+)** | Open **Settings → Apps → Scrollix → ⋮ (top right) → Allow restricted settings**, authenticate with your phone PIN, then return to Accessibility Settings and toggle Scrollix ON. |
| **Background tracking stops after closing the app** | Set Scrollix battery usage to **Unrestricted / No restrictions**, allow auto-start if offered by your OEM (Xiaomi/OnePlus/Samsung/Vivo), and lock Scrollix in your Recents screen if supported. |
| **Floating edge handle doesn't appear after toggling ON** | Ensure the **Scrollix** Accessibility Service is enabled (not only Notifications). If toggled ON while Accessibility was off, follow the prompt to enable Accessibility and return—the toggle activates automatically. |
| **Swiping from the screen edge triggers Android Back instead of the Edge Handle** | Touch directly on the slim translucent handle pill along the edge; `systemGestureExclusionRects` reserves that vertical strip so drags and inward pulls stay responsive. |
| **APK install fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`** | The existing install was signed with a different key. Uninstall the previous Scrollix build first, then install again. |
