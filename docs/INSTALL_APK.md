# Direct Phone APK Installation Guide

Use this guide if you are installing **Scrollix** directly on your Android phone (Android 11 / API 30 or newer) from a release `.apk` file without using Android Studio or ADB.

---

## Step 1: Download the APK
1. Open the **Releases** page of [https://github.com/Farsinahmed/Scrollix](https://github.com/Farsinahmed/Scrollix) in your phone's browser.
2. Download the latest `Scrollix-v1.0.0.apk` file to your device's **Downloads** folder.

---

## Step 2: Allow Installing Unknown Apps
When you tap the downloaded `.apk` file:
1. If Android prompts *"For your security, your phone currently isn't allowed to install unknown apps from this source"*, tap **Settings**.
2. Toggle **Allow from this source** ON for your browser or Files app.
3. Go back and tap **Install**.

> **Updating from a previous install:** Always install releases signed by the same release key. If Android refuses an update with *"App not installed as package appears to be invalid"* (or `INSTALL_FAILED_UPDATE_INCOMPATIBLE`), uninstall the previous build first (which clears local app data), then install the new APK cleanly.

---

## Step 3: Unlock Android 13 / 14+ Restricted Settings (Sideloaded APKs)
On Android 13 and Android 14+, sideloaded `.apk` apps are initially blocked from enabling Accessibility Services until explicitly unlocked:
1. Open Android **Settings → Apps → See all apps → Scrollix**.
2. Tap the **three-dot menu (`⋮`)** in the top-right corner of the **App info** screen.
3. Tap **Allow restricted settings** and authenticate with your phone's PIN, pattern, password, or biometric.

*(If you don't see the `⋮` menu yet, first try toggling Scrollix in **Accessibility Settings** once—Android will show the restricted-settings notice, and the `⋮ → Allow restricted settings` option will then appear under App info.)*

---

## Step 4: Complete One-Time Setup
Launch **Scrollix** and complete the quick 2-step setup:
1. **Step 1 — Privacy & Disclosure:** Read what is and isn't collected, then tap **Continue**.
2. **Step 2 — Essential Permissions Checklist:**
   - **Accessibility Service (Required):** Tap **Allow** → find **Scrollix** → toggle ON.
   - **Notifications (Recommended):** Tap **Allow** for usage warnings and break reminders.
   - **Device Screen Lock:** Confirm your phone already has a screen lock (PIN, pattern, password, or biometric). Scrollix relies on Android's lock screen and stores no PIN of its own.
   - **Unrestricted Battery (Recommended)** & **Usage Access (Optional):** Grant for consistent background tracking and improved daily time reconciliation.
   - Tap **Finish Setup**.

Every time you open Scrollix afterward, it will launch straight to your **Dashboard**.

---

## Next Recommended Reading
- If tracking stops after closing apps from Recents, follow [Phone Brand Battery & Background Guide](BATTERY_AND_OEM_GUIDE.md).
- To learn how every feature works, read the [Features Guide](FEATURES.md).
