# Scrollix Device Spike Instructions (Milestone 1.5)

Use this guide to test real accessibility scroll events and the Android 14 overlay Unlock launch on a physical device.

## 1. Install the Debug APK
1. Build or copy `app/build/outputs/apk/debug/app-debug.apk` to your phone (or install over USB with `adb install -r app/build/outputs/apk/debug/app-debug.apk`).
2. Open **Scrollix** once.

## 2. Allow Restricted Settings (Android 13+)
Apps sideloaded from an APK file are blocked from Accessibility until you explicitly allow restricted settings:
1. Open **Settings > Apps > Scrollix** (App info).
2. Tap the **three-dot menu** in the top-right corner.
3. Tap **Allow restricted settings** and confirm with your screen lock.

## 3. Enable Scrollix Accessibility Service
1. In Scrollix, tap **Accessibility**.
2. Select **Scrollix** and turn it **On**.
3. Return to Scrollix and verify **Service connected: yes**.

## 4. 2-Minute Script Per App
For each installed app below, spend ~2 minutes doing the following, then return to Scrollix to inspect the counters:

1. **Instagram (`com.instagram.android`)**
   - Open Reels and swipe vertically ~10 times.
   - Open the Home feed and scroll vertically ~10 times.
   - Swipe horizontally through Stories or a carousel post ~5 times.
2. **YouTube (`com.google.android.youtube`)**
   - Open Shorts and swipe vertically ~10 times.
   - Open the Home feed and scroll vertically ~10 times.
   - Swipe horizontally on a shelf or tab ~5 times.
3. **Facebook (`com.facebook.katana`)**
   - Open Reels and swipe vertically ~10 times.
   - Open the Home feed and scroll vertically ~10 times.
   - Swipe horizontally on a carousel/Stories strip ~5 times.
4. **Snapchat (`com.snapchat.android`)**
   - Open Spotlight and swipe vertically ~10 times.
   - Swipe horizontally between Camera / Chat / Spotlight tabs ~5 times.

## 5. Overlay Launch Test (Android 14 BAL Check)
1. In Scrollix, tap **Overlay in 3s**.
2. Immediately switch to another app (e.g. YouTube or Home).
3. Wait for the dark **Scrollix Focus Overlay (Spike)** to appear.
4. Tap **Unlock** and verify Scrollix opens and shows:
   `Overlay Unlock tap launched MainActivity successfully.`
5. Repeat **Overlay in 3s** and tap **Close** to verify returning to Home.

## 6. Send Back Results
1. Tap **Copy summary** in Scrollix.
2. Paste the copied plain-text summary (and note whether overlay Unlock worked) into your reply or `docs/SPIKE_RESULTS.md`.
