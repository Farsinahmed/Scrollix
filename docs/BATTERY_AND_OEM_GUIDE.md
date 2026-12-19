# Phone Brand Battery & Background Setup Guide

Android phone manufacturers aggressively stop background services and Accessibility Services to save battery. If Scrollix stops counting scrolls, fails to lock an app on time, or hides the Floating Edge Handle unexpectedly, apply the matching steps for your phone brand below.

---

## General Checklist (All Android Phones)
1. **Battery Optimization:** Set Scrollix to **Unrestricted** or **No restrictions**.
2. **App Locking in Recents:** Lock/pin Scrollix in your Recent Apps overview if your launcher supports it.
3. **Auto-Start / Background Activity:** Allow Scrollix to run in the background without sleeping.

---

## Brand-Specific Steps

### Samsung (One UI)
1. **Settings → Apps → Scrollix → Battery →** select **Unrestricted**.
2. **Settings → Battery and device care → Battery → Background usage limits → Never auto sleeping apps →** tap **`+`** and add **Scrollix**.
3. Open **Recents**, tap the **Scrollix app icon** at the top of its card, and select **Keep open** (if available).

### Xiaomi / Redmi / POCO (MIUI / HyperOS)
1. **Settings → Apps → Manage apps → Scrollix → Battery saver →** select **No restrictions**.
2. On the same **App info** screen, enable **Autostart** (or **Background autostart**).
3. Open **Recents**, long-press the **Scrollix** card, and tap the **Padlock (`🔒`)** icon so *Clear All* does not kill the service.
4. Ensure **Other permissions → Display pop-up windows while running in the background** is enabled if offered on your MIUI build.

### OnePlus / OPPO / Realme (OxygenOS / ColorOS / Realme UI)
1. **Settings → Apps → App management → Scrollix → Battery usage →** enable **Allow background activity** and **Allow auto launch** (disable *Auto optimize*).
2. Open **Recents →** tap **`⋮`** on Scrollix's card → **Lock**.

### Vivo / iQOO (FuntouchOS / OriginOS)
1. **Settings → Apps → See all apps → Scrollix → Battery →** select **Unrestricted**.
2. **iManager / Settings → Background power consumption →** set Scrollix to **High background power usage** and enable **Autostart**.

### Google Pixel / Stock Android (Android 11–14)
1. **Settings → Apps → Scrollix → App battery usage →** select **Unrestricted**.
2. On Android 13/14+ sideloaded installs, verify **App info → `⋮` → Allow restricted settings** was completed so Accessibility stays permitted.
3. If Android displays a persistent *"App pausing"* or *Unused apps* toggle under App info, disable **Pause app activity if unused**.
