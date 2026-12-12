# Vixz Player Surface & Swipe Gestures Guide

This document describes the spatial touch zones and gesture behavior implemented by the Android video player ([PlayerGestureModifier.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/player/PlayerGestureModifier.kt) and [YouTubePlayerView.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/YouTubePlayerView.kt)) and the separate vertical Shorts player ([ShortsPlayerView.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/ShortsPlayerView.kt)).

---

## 1. Standard Player 5-Zone Gesture Surface (`PlayerGestureModifier.kt`)

Tap actions and vertical/horizontal drag actions use distinct horizontal zones across the player surface:

```
+---------------------------------------------------------------------------------------------------+
|                                   STANDARD VIDEO PLAYER SURFACE                                   |
|                                                                                                   |
|  DRAG ZONES (Vertical 1-Finger Drag, unzoomed):                                                   |
|  [   0% – 25%   ]               [       25% – 75%       ]               [   75% – 100%   ]        |
|  LEFT EDGE                      MIDDLE DEADZONE                         RIGHT EDGE                |
|  ☀️ Screen Brightness           (Vertical drag ignored)                 🔊 Media Volume           |
|  (1% to 100%)                                                           (0% to 100%)              |
|                                                                                                   |
|  TAP ZONES (1-Finger Tap):                                                                        |
|  [       0% – 38%       ]       [       38% – 62%       ]       [       62% – 100%       ]        |
|  LEFT FLANK                     CENTER ZONE                     RIGHT FLANK                       |
|  ⏪ Single Tap: -10s Rewind     ⏯️ Single Tap (220ms):          ⏩ Single Tap: +10s Forward       |
|  (Stacks -20s, -30s... <=600ms)    Play/Pause or Wake Controls  (Stacks +20s, +30s... <=600ms)    |
|                                 ⛶ Double Tap (<=320ms):                                           |
|                                    Reset Zoom (if >1.02x) or Fullscreen                           |
|                                                                                                   |
|  ANYWHERE:                                                                                        |
|  - Horizontal 1-Finger Drag (unzoomed): Seek / Scrub across min(duration, 90s)                    |
|  - 2-Finger Pinch: Zoom 1.0x – 5.0x + Pan (snaps back to 1.0x on release if <= 1.05x)             |
|  - 1-Finger Drag (while Zoom > 1.02x): 2D Viewport Pan (takes priority over edge/scrub drags)     |
+---------------------------------------------------------------------------------------------------+
```

---

## 2. Detailed Standard Player Behavior

### Pinch-to-Zoom & 2D Pan (`PlayerGestureModifier.kt:148-153, 349-405`)
- **Two-Finger Pinch:** Place 2 fingers anywhere to scale between **1.0x** and **5.0x** while panning simultaneously. Edge brightness, volume, and scrub drags are suppressed during pinch.
- **Auto-Reset Snap:** On finger release after pinching, if zoom is `<= 1.05f`, scale snaps back to `1.0f` and pan resets to `(0, 0)`.
- **Zoomed Panning Priority:** When `zoomScale > 1.02f` (and not actively pinching), any 1-finger drag anywhere on screen (including left/right edges) pans the zoomed frame with boundary clamping and consumes the gesture before brightness/volume/scrub detection.

### Left & Right Edge Vertical Drags (`PlayerGestureModifier.kt:412-492`)
- **Left Edge (`xRatio <= 0.25f`):** Vertical 1-finger drag adjusts window brightness (`0.01f..1.0f`, i.e., **1% to 100%**) and displays the [PlayerBrightnessHUD](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/YouTubePlayerView.kt#L1420-L1424).
- **Right Edge (`xRatio >= 0.75f`):** Vertical 1-finger drag adjusts Android `STREAM_MUSIC` volume (**0% to 100%**) and displays [PlayerVolumeHUD](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/YouTubePlayerView.kt#L1427-L1430).
- **Center Deadzone (`0.25f < xRatio < 0.75f`):** Vertical drags are intentionally ignored in the standard player to prevent accidental queue switches.

### Horizontal Scrub / Seek (`PlayerGestureModifier.kt:444-513`)
- **1-Finger Horizontal Drag (`absX > touchSlop && absX > absY * 1.15f`, unzoomed):** Scrubs across up to `min(duration, 90_000ms)` proportional to horizontal swipe distance, showing a live target timestamp badge and seeking on release.

### Single-Tap Flank Seeking (`PlayerGestureModifier.kt:161-245`)
- **Left Zone (`xRatio < 0.38f`):** A **single tap** immediately rewinds **-10s**; consecutive taps within `600ms` accumulate `-20s`, `-30s`, etc.
- **Right Zone (`xRatio > 0.62f`):** A **single tap** immediately fast-forwards **+10s**; consecutive taps within `600ms` accumulate `+20s`, `+30s`, etc.

### Center Zone Play/Pause, Auto-Hide & Fullscreen (`PlayerGestureModifier.kt:247-312`, `YouTubePlayerView.kt:452-459`)
- **Single Tap (`0.38f..0.62f`, `220ms` debounce):** Cancels if a second tap begins within `320ms` (`< 0.25w` apart).
  - When controls have auto-hidden (`3000ms` timer in `YouTubePlayerView.kt:454-458`, active whether playing or paused) and playback is paused, the first center tap wakes the controls cleanly without unpausing.
  - Otherwise toggles Play / Pause in ExoPlayer or the WebView fallback element.
- **Double Tap (`0.38f..0.62f`, within `320ms`):** If zoomed (`> 1.02f`), resets zoom and pan back to `1.0x`; otherwise toggles Fullscreen.

---

## 3. Shorts Player Gesture Engine ([ShortsPlayerView.kt](file:///e:/Documents/GitHub/Youtube/app/src/main/java/com/example/ui/components/ShortsPlayerView.kt#L649-L712))

Vertical Shorts use a dedicated gesture layer separate from `playerGestureEngine`:

| Action | Gesture | Behavior |
|---|---|---|
| **Play / Pause** | Single tap anywhere | Toggles native `ExoPlayer` or Shorts WebView `<video>` playback |
| **Seek ±5s** | Double-tap left or right half (`w / 2`) | Seeks `-5s` (left half) or `+5s` (right half) |
| **Next / Previous Short** | Vertical drag anywhere (`±35px` threshold) | Drag up (`totalDragAmount < -35f`) -> Next Short; Drag down (`> +35f`) -> Previous Short |
