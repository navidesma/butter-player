# Light Player

An Android 16-only, local-first tablet video player. The initial target is the Xiaomi Pad 7; playback uses Media3/ExoPlayer with Android's platform `MediaCodec` path and no bundled software-decoder extensions.

Current development version: `0.0.0`.

## Current slice

- Opens to a local folder-first library that reads Android `MediaStore` videos after the user grants scoped video-media access. It shows only folders with videos, then only the videos directly inside the opened folder; search and newest/name/duration sorting apply within that folder. The last-played video is marked in its own folder, the last opened folder is restored after relaunch, and the document picker remains available for individual files.
- Generates compact, lazy-loaded video thumbnail frames from 30% through each video in the local library. At most two frame extractions run at once and off-screen requests cancel while waiting; files whose preview frame cannot decode retain a neutral placeholder.
- Uses an adaptive launcher icon with Android themed-icon support.
- Opens local video files with the Android system document picker.
- Accepts standard video types plus Matroska document types, allowing MKV selection.
- Plays through the platform `MediaCodec` decoder stack with Media3 decoder fallback and extensions disabled. Hardware-backed video decoding is verified on the Xiaomi Pad 7 for the tested H.264 and HEVC samples; the app does not currently reject a platform-selected software codec for an unsupported or unusual format.
- Logs selected video decoder, decoder initialization, initial buffering, first-frame rendering, and dropped-frame intervals under the `LightPlayerPlayback` log tag for physical-device performance checks.
- Shows the system's embedded subtitle rendering and a concise playback error if decoding fails.
- Supports external SRT, WebVTT, ASS, and SSA subtitles through the Tracks sheet. A subtitle folder can be retained for automatic same-name matching under Android scoped storage.
- Uses a compact custom playback overlay with play/pause, release-to-seek timeline scrubbing that remains visible while held, real-time horizontal swipe-to-seek, left-side brightness and right-side media-volume swipes, five-second double-tap seeking, hold-for-2× playback, and embedded track selection. Playback brightness is saved app-wide, rather than per video.
- Keeps the screen awake only during active playback. Video uses immersive system bars while controls are hidden; tapping to reveal controls also reveals safely inset status and navigation bars. Library keeps both bars visible without overlapping its header.
- Pauses playback when the app loses foreground visibility, including Home/backgrounding and tablet lock; background video playback is intentionally out of scope.
- Uses an active MediaSession for audio focus and system media-button control while the app is open.
- Saves local playback progress every five seconds and when playback pauses or a new file is chosen. Reopening a sufficiently watched document resumes automatically and briefly offers **Start over** above the timeline.
- Remembers each video's selected audio track and subtitle choice, including **No subtitles** and manually selected external subtitle files, then restores them when that video is reopened.
- Uses Vazirmatn for Media3 subtitle rendering, including external subtitles.

## Build and run

1. Open this folder in Android Studio, or install Android SDK platform 36.1 and use the Studio-bundled JDK 21.
2. Let Android Studio create `local.properties` with the local SDK location if it is absent.
3. Build with:

   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```

4. Install `app\build\outputs\apk\debug\app-debug.apk` on an Android 16 device or the `Pixel_Tablet` AVD.

For the optimized, signed personal release APK, run `.\gradlew.bat :app:assembleRelease`. R8 minification and resource shrinking are enabled. The output is `app\build\outputs\apk\release\app-release.apk`, ready for manual installation on an Android 16 device. Its self-signed keystore and signing configuration are intentionally tracked at `signing/light-player-release.jks` and `release-signing.properties` so future builds can update an installed copy. Keep both files unchanged and private to this personal project.

`test-media/` is intentionally ignored by Git. It holds local samples only.

## Validation notes

The Android 16 `Pixel_Tablet` AVD was used to build, install, launch, select, and play the 1080p H.264 MKV sample with embedded subtitles. It selected `c2.goldfish.h264.decoder`.

The same emulator rendered later-video thumbnails at 30% of duration for its H.264 and standard HEVC samples. Its 10-bit HEVC sample used the neutral thumbnail fallback, consistent with that AVD's known decoder limitation.

The same emulator was used to verify local resume persistence: after H.264 playback passed the ten-second threshold, force-stopping the app and reopening the same document restored the saved position automatically. **Start over** appeared for three seconds and restarted playback at zero when selected. This validates the local data flow and UI; final playback-quality validation remains a physical-device task.

The same emulator failed the 10-bit HEVC sample in `c2.goldfish.hevc.decoder`. This is an AVD codec limitation, not evidence about the Xiaomi Pad 7. The remaining audio-track, external-subtitle, seeking, and gesture checks were later confirmed on the physical tablet.

The emulator accepted the provided SRT through the new subtitle picker, reloaded the active video at its current position, and exposed the file as a Media3 text track. Persian subtitle appearance and automatic same-name folder matching were later confirmed on the physical tablet.

The emulator also scanned a nested `MediaStore` fixture as folders rather than a flat video list, restored the selected folder after force-stop and relaunch, and confirmed Android Back leaves the library folder unchanged.

The same emulator verified horizontal swipe seeking on the H.264 sample: the video updates while the gesture is in progress through rate-limited seeks, lands precisely on release, and leaves the visible Library and Tracks controls functional.

The same emulator verified left-side vertical brightness adjustment and persistence through app preferences, and right-side vertical Android media-volume adjustment. Both gestures displayed their current percentage during the drag.

Physical Xiaomi Pad 7 validation on Android 16 succeeded for the current playback slice:

- The library requested scoped video access, scanned the tablet's local MKV collection, and saved a played item into **Last played** after returning from playback.
- 1080p H.264/AVC MKV used `c2.qti.avc.decoder` and rendered 110 frames over the sampled five-second interval with zero drops.
- 720p 10-bit HEVC Main 10 MKV used `c2.qti.hevc.decoder` and rendered 108 frames over the sampled five-second interval with zero drops.

The same physical device was used to open the player-control overlay, list embedded audio and subtitle tracks, and verify right-side double-tap seeking while the overlay remained visible.

The Pad 7 also verified real-time horizontal swipe seeking, left-side brightness adjustment with saved app-wide brightness, and right-side Android media-volume adjustment. The H.264 stream briefly buffered after the continuous seek, then resumed playback normally.

The remaining Pad 7 interaction checks passed: embedded subtitle selection, matching external SRT selection, persisted-folder automatic matching and Persian rendering, audio-track switching, release-to-seek timeline scrubbing, five-second double-tap seeking, and hold-for-2× playback. The display stayed awake only during active playback; immersive/system-bar transitions and MediaSession media-button pause/resume also passed.

The latest Pad 7 regression check also confirmed that the live swipe-seek timestamp appears above the central playback action, and that opening a video through a fresh document-picker URI starts near zero rather than at the video end. No playback errors were logged during the check.

The current Pad 7 performance instrumentation reported `c2.qti.hevc.decoder`, 115 ms decoder initialization, first-frame rendering, and 543 ms initial buffering for the sampled HEVC video. The test video was then paused.

## Next considerations

The current slice is intentionally feature-light and is a validated `0.0.0` release candidate on the Xiaomi Pad 7.

Possible follow-up feature: subtitle timing offset. It is not committed scope; choose it only after normal use exposes a real need.
