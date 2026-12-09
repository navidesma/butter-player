# Light Player — Agent Guide

This file is concise project boot memory. It records current product and implementation decisions; it is not a changelog or a full specification.

## Purpose

Light Player is a native-first, lightweight local video player for Android phones and tablets, with a simple Persian-ready interface. Reliable hardware video decoding is the priority. The Xiaomi Pad 7 (Snapdragon 7+ Gen 3 / Adreno 732) is the reference device.

## Current state

- An Android application module builds debug and signed, optimized release APKs. The current development version is `0.0.0` (version code 1) with `minSdk 29` and `targetSdk 36`. The earlier Android 16-only hardware-only release was installed and hash-verified on the physical Pad 7.
- The app opens to a scoped-storage `MediaStore` folder browser with lazy 30%-duration thumbnail previews, per-folder filename search and newest/name/duration sorting, last-played markers, progress information, and manual refresh. Thumbnail frame extraction is limited to two concurrent requests and queued off-screen requests cancel cleanly. It remembers the last opened folder and consumes Android Back in the library; use the explicit **Up** action for parent navigation. The document picker remains available for individual files. Playback uses Media3/ExoPlayer over the platform `MediaCodec` stack, renders video through `PlayerView`, and displays embedded subtitles supplied by the selected video.
- The player core provides a compact custom overlay: play/pause, closest-sync release-to-seek timeline scrubbing that keeps controls visible until release, rate-limited real-time horizontal swipe-to-seek with a live timestamp preview, left-side brightness and right-side media-volume swipes, five-second double-tap seeking, hold-for-2× playback, and a bottom sheet for embedded audio/subtitle selection. Brightness uses an app-window override saved globally in SharedPreferences, not per video; volume controls Android's media stream.
- The Compose design system uses a dark teal color scheme centered on `#097969`; use `LightPlayerTheme` and Material semantic colors rather than hardcoded UI colors. Keep the player canvas and subtitle content treatment black/white for video readability.
- Player position updates run at 250 ms only while controls are visible and playback is active; listener callbacks keep paused or hidden-control states idle. `PlaybackDiagnostics.kt` logs decoder selection/initialization, input format details, buffering, first frames, and dropped frames under `LightPlayerPlayback` for real-device performance checks. These metrics do not measure sustained power or thermal behavior.
- Playback uses an active MediaSession with audio-focus handling and media-button support while the app is open. The screen stays awake only during active playback, and the player pauses whenever the activity loses foreground visibility; background video playback is intentionally unsupported. Player controls and the library are inset below visible Android system bars, while uninterrupted playback uses immersive system bars.
- Playback progress and per-video track preferences are stored locally in Room. Reopening a partially watched document resumes automatically and briefly offers **Start over** above the timeline; data is keyed by the persisted document URI and is not synchronized externally. Selected audio, subtitle, explicit **No subtitles**, and manually picked external subtitle choices restore when available.
- External SRT, WebVTT, ASS, and SSA files can be selected from Tracks. A persisted scoped subtitle-folder grant enables automatic same-basename matching for later video selections; manual selections preserve the current playback position. Media3 subtitle rendering uses Vazirmatn.
- The library requests the version-specific MediaStore read permission: `READ_EXTERNAL_STORAGE` (manifest `maxSdkVersion="32"`) on Android 10–12 and `READ_MEDIA_VIDEO` on Android 13 and later. The document picker remains usable for individual videos even when library access is denied; on Android 14+ the system also installs the `READ_MEDIA_VISUAL_USER_SELECTED` companion permission, but the app does not yet offer distinct partial-access handling.
- The document picker accepts normal video MIME types and Matroska types so MKV files are selectable on devices/providers that do not classify MKV as `video/*`.
- The launcher uses an adaptive icon with a dedicated monochrome vector so Android themed icons can tint it consistently.
- `ROADMAP.md` is the source of truth for product scope and expected capabilities.
- `AI_DESIGN_GUIDELINES.md` is mandatory for all UI and interaction design.
- Local video samples are present under ignored `test-media/`; Vazirmatn TTF font files are versioned under `ttf/`.

## Platform and architecture decisions

- Android 10 (API 29) is the agreed minimum and the current `minSdk`. Keep `targetSdk 36` and compile with Android SDK Platform 36.1. A full debug lint pass with `minSdk 29` reports no `NewApi` findings; the only lint errors are the 46 pre-existing Media3 `UnsafeOptInUsageError` entries.
- Use Kotlin, Jetpack Compose, Media3/ExoPlayer, and Android `MediaCodec`. The current `HardwareVideoDecoding.kt` filters out software video codecs and rejects unsupported video, while audio selection and thumbnail extraction are platform-managed. The planned software video path requires explicit approval for each playback session and a persistent indicator while active. `ROADMAP.md` defines the approval scope and rollout order.
- Use Media3's `MediaSession` for active foreground system playback integration. Background playback and a persistent media notification require a separate playback-service product decision; do not imply they are currently supported.
- Use Android 10 and 16 emulators for compatibility and UI checks. Validate playback on real devices, including the Xiaomi Pad 7 and a physical Android 10 device for the compatibility milestone. The initial Pad 7 checks selected `c2.qti.avc.decoder` for the 1080p H.264 sample and `c2.qti.hevc.decoder` for the 720p HEVC Main 10 sample, with zero dropped frames in each sampled five-second interval.
- The player should start with MP4 and MKV containers; H.264/AVC and H.265/HEVC playback; multiple audio and subtitle tracks; embedded and external subtitles; and local resume/progress data. Codec and container support is capability-dependent, so unsupported combinations must fail clearly rather than be promised universally.
- Subtitle rendering must support Persian/RTL text and use Vazirmatn. Source TTF files are kept in `ttf/`; Regular, Medium, SemiBold, and Bold are copied to `app/src/main/res/font/` for the Android app.
- Use scoped MediaStore access for library discovery and the system document picker for individual files. For the Android 10 compatibility milestone, use the version-specific library read permission on API 29–32 and `READ_MEDIA_VIDEO` on API 33 and later.

## Android development and emulator notes

- Use the committed Gradle wrapper once the Android project is created.
- Build with JDK 24, the committed Gradle 8.14.8 wrapper, and Android SDK Platform 36.1. `README.md` documents SDK discovery and the process-local Windows communication-pipe workaround.
- On the current Windows machine, the standalone SDK includes Android 10 and 16 Google APIs x86-64 images. Both `LightPlayer_API29` and the newly created `LightPlayer_API36` AVDs are configured and reached boot completion; `LightPlayer_API36` was created with `avdmanager` (`pixel_tablet` device, `system-images;android-36;google_apis;x86_64`).
- If a future local development service must be reached from the emulator, use `http://10.0.2.2:<port>/`; `localhost` in the emulator refers to the emulator itself. For a USB-connected physical device, `adb reverse tcp:<port> tcp:<port>` permits use of `http://127.0.0.1:<port>/`.
- Keep machine-local proxy and SDK configuration out of version control. Per the user's explicit personal-use decision, the self-signed release key and its configuration are versioned at `signing/light-player-release.jks` and `release-signing.properties`; preserve them so later APKs can update an installed copy.

## Design requirements

- Read and apply `AI_DESIGN_GUIDELINES.md` before designing or implementing any UI.
- Keep the interface concise, information-dense, predictable, and accessibility-first. Avoid marketing-page aesthetics, decorative gradients, excessive cards, shadows, oversized rounded corners, and unnecessary animation.
- Every playback or library screen must make its primary action obvious and provide loading, empty, error, disabled, and success feedback where relevant.

## Important files

- `ROADMAP.md` — product scope and feature expectations.
- `README.md` — current implementation, local build, and emulator-validation notes.
- `UI_SCHEMA.md` — current entry, player-control, track-selection, and accessibility behavior.
- `DB_SCHEMA.dbml` — local Room playback-progress schema.
- `AI_DESIGN_GUIDELINES.md` — mandatory product UI philosophy and review process.
- `app/` — Android application module; `MainActivity.kt` owns the minimal document-picker/player flow.
- `ttf/` — versioned Vazirmatn TTF source assets (Regular, Medium, SemiBold, Bold, and additional weights).
- `test-media/` — ignored local playback samples and diagnostic artifacts. The current local corpus contains synthetic AVC 8-bit, AVC High 10, and HEVC Main 10 MP4 samples with AAC audio; broader real-media checks used files already on the tablet.
- `AGENTS.md` — this guide.

## Validation

- Build with `gradlew.bat :app:assembleDebug` for device testing and `gradlew.bat :app:assembleRelease` to validate the signed, optimized release APK at `app/build/outputs/apk/release/app-release.apk`.
- Run `gradlew.bat :app:testDebugUnitTest` for local JVM tests of the hardware-only video selector and unsupported-video rejection; no emulator is required.
- The hardware-only policy passed eight local JVM tests, debug/signed release builds including release vital lint, and physical Pad 7 checks: AVC and HEVC Main 10 played on Qualcomm hardware; an unsupported AVC High 10 sample with AAC audio was rejected, released audio, and disabled Play/Start over/seeking. The signed release updated the installed app in place without clearing data.
- Physical thermal profiling on October 8–9, 2026 compared ten minutes each of the previously installed release and the hardware-only release using the same 1080p-class HEVC Main 10 file. Both already used `c2.qti.hevc.decoder`, dropped zero video frames, and reported thermal status 0. The user's unusual heating was not reproduced. `README.md` records measurements and limitations; local traces/logs are ignored under `test-media/thermal-check/`. Read **Current temperatures from HAL** in `dumpsys thermalservice`: cached temperatures on this tablet are stale and misleading. GPU busy counters are accessible, but GPU clocks and battery current were permission-restricted; dedicated decoder utilization and exact power were not measured.
- Test playback behavior and subtitle rendering with representative real media files on the Xiaomi Pad 7 before calling a feature complete.
- The `Pixel_Tablet` Android 16 AVD successfully played the 1080p H.264 MKV sample with embedded subtitles using `c2.goldfish.h264.decoder`. Its 10-bit HEVC playback failed in `c2.goldfish.hevc.decoder`; treat this as an emulator limitation and do not use it to assess the Xiaomi Pad 7.
- The `Pixel_Tablet` Android 16 AVD saved H.264 progress, resumed automatically after a force-stop and reopening the same document, displayed **Start over** for three seconds, and restarted playback at zero when that action was chosen.
- The `Pixel_Tablet` Android 16 AVD accepted the supplied SRT in the external-subtitle picker, reloaded the H.264 video at its current position, and exposed the file as a selectable Media3 text track. The folder-match and Persian subtitle-rendering paths were later confirmed on the physical tablet.
- The `Pixel_Tablet` Android 16 AVD rendered library thumbnails for H.264 and standard HEVC samples. Its 10-bit HEVC sample used the neutral thumbnail fallback, consistent with the AVD decoder limitation.
- The `Pixel_Tablet` Android 16 AVD also generated later-video thumbnail frames at 30% of duration for H.264 and standard HEVC samples; extraction can take several seconds for the first visible rows.
- The `Pixel_Tablet` Android 16 AVD scanned nested MediaStore fixtures as a folder hierarchy, restored the selected folder after force-stop/relaunch, and kept Android Back inert in the library. Physical-tablet validation of this new library flow remains pending.
- The `Pixel_Tablet` Android 16 AVD upgraded the existing Room database through the track-preferences migration, persisted an explicit **No subtitles** choice for an embedded-subtitle video, and invoked the saved-preference restore callback after reopening that video.
- The `Pixel_Tablet` Android 16 AVD changed its active MediaSession from playing to paused after both Home/backgrounding and screen lock.
- The `Pixel_Tablet` Android 16 AVD previewed real-time horizontal seeking, left-side brightness adjustment with a saved app-wide brightness preference, and right-side media-volume adjustment. The visible Library and Tracks controls remained usable after these gesture additions.
- The physical Xiaomi Pad 7 (model `2410CRP4CG`, Android 16) successfully granted library media access, scanned its local MKV collection, saved/returned progress through **Last played**, and played a 720p HEVC item through `c2.qti.hevc.decoder` with zero dropped video frames during a five-second sampled interval. Earlier physical testing also confirmed the 1080p H.264 sample through `c2.qti.avc.decoder` and a 720p HEVC Main 10 sample through `c2.qti.hevc.decoder`.
- The current Pad 7 build also kept its display awake while playing, entered immersive playback after the controls timed out, restored visible system bars with safely inset Library/player controls, and responded to media-button pause/resume.
- On the Pad 7, a persisted subtitle-folder grant successfully attached and rendered a matching same-basename Persian external subtitle automatically.
- On the physical Pad 7, the player-control overlay displayed correctly, the track sheet listed the embedded audio/subtitle choices, and a right-side double tap advanced playback while the overlay remained visible.
- The remaining physical Pad 7 interaction matrix also passed: embedded subtitle selection, matching external SRT selection, audio-track switching, timeline release-to-seek, five-second double-tap seeking, and hold-for-2× playback all worked correctly.
- The physical Pad 7 also passed real-time horizontal swipe seeking, including a brief post-seek buffer before playback resumed, and showed the brightness/volume percentage feedback for the left/right vertical gestures. Its app-wide brightness preference persisted after the gesture, and media-volume changes reached the Android media stream.
- A later Pad 7 regression check confirmed the swipe-seek timestamp stayed above the central playback action, and a fresh document-picker video began near zero rather than jumping to its end. No playback errors appeared in the device logs.
- The current performance diagnostics check on the Pad 7 selected `c2.qti.hevc.decoder`, initialized it in 115 ms, rendered the first frame, and completed initial buffering in 543 ms. The player was paused afterward.
- The `LightPlayer_API29` AVD (Android 10) validated the Milestone 1 compatibility work with disposable, PyAV-generated samples (`test-media/generate_compat_samples.py`): the debug and signed release APKs install; the merged manifest requests `READ_EXTERNAL_STORAGE` with the API 32 cap; the system storage dialog appears and both grant and denial keep the app usable; denial still allows document-picker playback through `OMX.android.goldfish.h264.decoder`; granting scans the nested `MediaStore` folder hierarchy with rendered 30% thumbnails (verified by screenshot pixel analysis); mid-video progress survives `am force-stop` and resumes with **Start over**; and the HEVC Main 10 sample is rejected with the clear hardware-support error while a subsequent H.264 selection recovers normally. No app crashes appeared.
- The `LightPlayer_API36` AVD (Android 16, created on this machine for this milestone) re-validated the same flows on the new minimum-compatible-and-up path: `READ_MEDIA_VIDEO` (plus the system-added `READ_MEDIA_VISUAL_USER_SELECTED`) is requested and `READ_EXTERNAL_STORAGE` is not installed; the Android 14+ three-option permission dialog works with "Allow all" and "Don't allow"; document-picker playback uses `c2.goldfish.h264.decoder`; `MediaStore` folders, saved-progress resume, and HEVC Main 10 rejection all behaved identically, with no crashes. Media pushed for these checks was removed and the app uninstalled afterward.
- Put local playback samples in the ignored `test-media/` directory. Do not commit media files, subtitles, screenshots containing personal information, or codec-test artifacts.

## Pending

- **Milestone 1 physical verification is pending.** Verify hardware decoder selection and unsupported-video handling for the `minSdk 29` build on a physical Android 10 device and the Xiaomi Pad 7. Complete this before claiming physical Android 10 support.
- Follow the remaining [roadmap milestones](ROADMAP.md#milestones) for one-session software video playback and release regression checks.
- Full physical validation of the folder browser and remembered track preferences remains pending; folder navigation and restoration of the existing folder across the signed update succeeded during decoder testing. Ignored synthetic five-second samples at `test-media/hardware-policy-avc.mp4`, `hardware-policy-hevc-main10.mp4`, and `hardware-policy-avc-high10.mp4` include AAC audio and passed hardware-policy checks; temporary tablet copies were removed afterward. Investigate the intermittent heating when a session actually reproduces it. Hardware-only decoding is validated but is not a demonstrated heat fix; scheduling and brightness behavior are unchanged. The user explicitly requires physical-tablet testing without emulation for this work.
- Collect a small legal test corpus covering MP4/MKV, AVC/H.264 8-bit and 10-bit, HEVC/H.265 (including Main 10), multiple audio tracks, embedded subtitles, and matching external Persian subtitle files.
- Potential post-`0.0.0` addition, only if real use demonstrates the need: subtitle timing offset. Keep the player feature-light unless the user promotes it.
