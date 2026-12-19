# Scrollix Device Spike Results

**Spike results pending**

Fill this template after running `docs/SPIKE_INSTRUCTIONS.md` on a physical device.
Findings map directly to `AppCatalog.orderedApps[*].defaultThresholdConfig` (`ScrollThresholdConfig`) and `defaultReliability` in `core/model/src/main/kotlin/com/scrollix/core/model/AppCatalog.kt` with no code changes elsewhere.

## Device Info
- **Device model / Android version**: `<fill>`
- **Overlay Unlock tap launches MainActivity**: `yes / no`
- **Overlay Close button returns Home**: `yes / no`

## Per-App Findings

| App | Package | Scroll events emitted? | Deltas (`dx`/`dy`) filled? | Typical `|dy|` range | Horizontal carousel separated? | Suggested `ScrollThresholdConfig` adjustment |
| --- | --- | --- | --- | --- | --- | --- |
| Instagram | `com.instagram.android` | `yes / no` | `yes / no` | `<min - max>` | `yes / no` | `debounceMs=400, minVerticalDeltaPx=40, allowUnknownDirection=true` |
| YouTube | `com.google.android.youtube` | `yes / no` | `yes / no` | `<min - max>` | `yes / no` | `debounceMs=400, minVerticalDeltaPx=40, allowUnknownDirection=true` |
| Facebook | `com.facebook.katana` | `yes / no` | `yes / no` | `<min - max>` | `yes / no` | `debounceMs=400, minVerticalDeltaPx=40, allowUnknownDirection=true` |
| Snapchat | `com.snapchat.android` | `yes / no` | `yes / no` | `<min - max>` | `yes / no` | `debounceMs=400, minVerticalDeltaPx=40, allowUnknownDirection=true` |

## Pasted Copied Summary

```text
<paste "Copy summary" output here>
```
