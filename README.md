# Light Player

An Android 16-only, local-first tablet video player. The initial target is the Xiaomi Pad 7; playback uses Media3/ExoPlayer with Android's platform `MediaCodec` path and no bundled software-decoder extensions.

Current development version: `0.0.0`.

## Current slice

- Opens to a local folder-first library that reads Android `MediaStore` videos after the user grants scoped video-media access. It shows only folders with videos, then only the videos directly inside the opened folder; search and newest/name/duration sorting apply within that folder. The last-played video is marked in its own folder, the last opened folder is restored after relaunch, and the document picker remains available for individual files.
- Generates compact, lazy-loaded video thumbnail frames from 30% through each video in the local library. At most two frame extractions run at once and off-screen requests cancel while waiting; files whose preview frame cannot decode retain a neutral placeholder.
- Uses an adaptive launcher icon with Android themed-icon support.
- Opens local video files with the Android system document picker.
- Accepts standard video types plus Matroska document types, allowing MKV selection.
- Plays through the platform `MediaCodec` decoder stack with hardware-only video decoding and Media3 decoder fallback and extensions disabled. Software video codecs are excluded; video formats without a supported hardware track are rejected with a clear error instead of continuing with audio alone. Audio codec selection remains platform-managed. Hardware playback and unsupported-video rejection have been verified on the physical Xiaomi Pad 7.
- Logs selected video decoder, input format (resolution, frame rate, bitrate, codec string, and color information), decoder initialization, initial buffering, first-frame rendering, and dropped-frame intervals under the `LightPlayerPlayback` log tag for physical-device performance checks. Format logging runs on format changes, not per frame.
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

1. Open this folder in Android Studio, or install Android SDK platform 36.1 and use JDK 21 (Studio-bundled or standalone).
2. Let Android Studio create `local.properties` with the local SDK location if it is absent.
3. Build with:

   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```

4. Install `app\build\outputs\apk\debug\app-debug.apk` on an Android 16 device or the `Pixel_Tablet` AVD.

Run `:app:testDebugUnitTest` for local JVM checks of hardware-only video selection and unsupported-track rejection; these tests do not start a device or emulator.

If Windows Gradle fails with `Unable to establish loopback connection` and a stack trace mentioning `UnixDomainSockets.connect`, set the process-local `JAVA_TOOL_OPTIONS` to `-Djdk.net.unixdomain.tmpdir=<absolute path to a nonexistent directory>`. Java's communication pipe then falls back to TCP. Keep this workaround and machine-local proxy settings outside version control.

For the optimized, signed personal release APK, run `.\gradlew.bat :app:assembleRelease`. R8 minification and resource shrinking are enabled. The output is `app\build\outputs\apk\release\app-release.apk`, ready for manual installation on an Android 16 device. Its self-signed keystore and signing configuration are intentionally tracked at `signing/light-player-release.jks` and `release-signing.properties` so future builds can update an installed copy. Keep both files unchanged and private to this personal project.

`test-media/` is intentionally ignored by Git. It holds local samples only.

## Validation notes

The hardware-only policy passes eight local JVM tests, debug and signed release builds, and the release's vital lint checks. The signed release also passed physical Pad 7 playback and rejection checks on October 8–9, 2026: synthetic AVC 8-bit and HEVC Main 10 files used `c2.qti.avc.decoder` and `c2.qti.hevc.decoder`, respectively. AVC High 10 with AAC audio showed the hardware-support error, stopped playback, released audio, and disabled Play, Start over, and seeking while keeping Library usable. Selecting a supported video afterward recovered normally. Updating in place retained the existing library folder and playback data. The installed APK's SHA-256 matched `app/build/outputs/apk/release/app-release.apk`; the tablet received the signed, optimized release build.

### Physical playback and thermal comparison

Two ten-minute runs compared the previously installed signed release with the hardware-only release on the same 1080p-class HEVC Main 10 movie (actual encoded frame size 1920×804, approximately 24 fps, six-channel AAC). Playback ran at 1× over approximately the same section, with start positions about five seconds apart. USB power remained connected, brightness stayed at 50%, controls hid normally, and the display selected 48 Hz.

| Measurement | Previously installed release | Hardware-only release |
| --- | --- | --- |
| Video decoder | `c2.qti.hevc.decoder` | `c2.qti.hevc.decoder` |
| Average app CPU, one-core equivalent | 35.8% | 36.8% |
| Average app CPU, total eight-core capacity | 4.47% | 4.60% |
| Dropped video frames in codec interval reports | 0 | 0 |
| Battery temperature, start → finish | 33°C → 35°C | 35°C → 35°C |
| Highest Android thermal status | 0 | 0 |

Thirty-second Perfetto scheduling traces recorded about 11.7 app CPU seconds in both builds. MediaCodec/audio/video handling consumed more app CPU than the playback thread; the playback thread consumed 2.13 and 2.48 CPU seconds, respectively. The UI thread was mostly idle. These traces do not establish Media3's scheduling as the cause of the reported heating. Software AAC decoding and activity in `media.swcodec` are compatible with hardware-only **video** decoding.

The user reported normal or mild warmth during this test, so the intermittent heating was not reproduced. This is not a demonstrated heat reduction: the previous release already used hardware for this file, the second run began warmer, and USB charging affects power and temperature. Dedicated video-decoder utilization and exact power were not measured. GPU busy counters were readable, but GPU clocks and battery current were permission-restricted. Use **Current temperatures from HAL** in `dumpsys thermalservice`; this tablet's cached temperatures are stale. Traces, samples, and logs remain local in ignored `test-media/thermal-check/`; temporary files on the tablet were removed. No emulator was used.

### Earlier playback and interaction checks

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

The current slice is intentionally feature-light. The hardware-only policy passed physical Xiaomi Pad 7 checks. The intermittent heating still needs investigation during a session that actually reproduces it; scheduling and brightness behavior are unchanged.

Possible follow-up feature: subtitle timing offset. It is not committed scope; choose it only after normal use exposes a real need.
