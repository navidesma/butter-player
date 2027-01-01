# Butter Player development notes

A native-first, lightweight local video player for Android phones and tablets. The Xiaomi Pad 7 is the reference device. The [roadmap](ROADMAP.md) defines the Android 10 compatibility target and the plan for hardware-first playback with explicitly approved, one-session software video decoding.

The `1.1.1` build (version code 5) requires Android 10 (API 29) or later. Video decoding starts hardware-only; if hardware cannot play the file and the device has a built-in software decoder, the player offers a one-session **Play once with software decoding** action. The compatibility build passed Android 10 and 16 emulator checks, the software-decoding flow passed Android 16 emulator checks, and the playback-lifecycle settings (mini player, background audio) passed the Android 16 service-lifecycle matrix. Physical-device verification is pending or deferred.

## Current slice

- Opens to a local folder-first library that reads Android `MediaStore` videos after the user grants scoped video-media access. It shows only folders with videos, then only the videos directly inside the opened folder; search and newest/name/duration sorting apply within that folder. The last-played video is marked in its own folder, the last opened folder is restored after relaunch, and the document picker remains available for individual files. A one-line breadcrumb row under the header names the library root and every ancestor of the open folder — each a direct tappable step — and the current folder is the final crumb. The header keeps its title and actions on one row at 560 dp width and above and stacks them below the title on narrower windows. Android Back closes an open surface or leaves the player first. From any library folder, Back leaves the app.
- Opens a video with a short 180 ms crossfade handoff that only the library layer carries: playback composes and starts decoding without waiting for the fade, and the library fades back in over the player's last frame. The handoff follows the system animator duration scale (an instant cut at 0). Returning from the player restores the library's search query, sort choice, and list scroll exactly, clamping a scroll position whose rows no longer exist.
- Generates compact, lazy-loaded video thumbnail frames from 30% through each video in the local library. At most two frame extractions run at once and off-screen requests cancel while waiting; files whose preview frame cannot decode retain a neutral placeholder.
- Uses the butter artwork as an adaptive launcher icon with a dark teal background and a monochrome silhouette for Android themed icons. The [full-resolution source PNG](assets/branding/butter_player_bolder_texture.png) is available for reuse. The APK includes a separate, resized foreground with space for launcher masks.
- Opens local video files with the Android system document picker.
- Opens videos handed over by other apps through Android's `ACTION_VIEW` (Open with). The activity accepts local `content:` and `file:` URIs with a video or Matroska MIME type, runs as a single task so a second handoff never starts a second playback instance, and switches the warm player to the handed-over video while the current one's progress is saved. A URI that is not local, is not video, or cannot be read stays in the library with one concise message.
- Accepts standard video types plus Matroska document types, allowing MKV selection.
- Plays through Android's `MediaCodec` stack with Media3 extensions disabled. Video playback starts hardware-only. If the first hardware video decoder fails to initialize, Media3 retries the device's other hardware decoders (audio renderers keep single-decoder initialization); when every hardware decoder fails, the player stops video and audio and offers **Play once with software decoding** when a built-in decoder matches the video MIME type and any known profile against its advertised profiles. Approval lasts through pause, resume, and seeking, and an approved retry tries exactly one software decoder. Opening or reopening a file starts hardware-only, and an approved mid-video retry resumes at the failure position. The **Software decoding** indicator remains visible with the controls hidden, clears at end or failure, and returns if system Play replays the same approved session. System Play stays blocked while an offer or error is shown. Brightness and volume swipes are disabled while approval is pending. Library access remains available after a playback error.
- Logs selected video decoder, input format (resolution, frame rate, bitrate, codec string, and color information), decoder initialization, initial buffering, first-frame rendering, and dropped-frame intervals under the `ButterPlayerPlayback` log tag for physical-device performance checks. Format logging runs on format changes, not per frame.
- A selected video track can play beyond the decoder's advertised performance limits when the decoder supports its codec and profile. On the Xiaomi Pad 7, a 27-second HEVC Main recording at 1920 × 1282 and approximately 61 fps played through on the Qualcomm hardware decoder despite the capability warning. An unsupported H.264 High 10 sample stopped at 0:00 with no audio-only playback.
- Shows the system's embedded subtitle rendering and a concise playback error if decoding fails.
- Supports external SRT, WebVTT, ASS, and SSA subtitles through the Tracks sheet. A subtitle folder can be retained for automatic same-name matching under Android scoped storage.
- Uses a compact custom playback overlay with play/pause, release-to-seek timeline scrubbing that remains visible while held and commits a single exact seek on release, drag-to-scrub with progressive fine sensitivity when the finger lifts above the track, real-time horizontal swipe-to-seek, left-side brightness and right-side media-volume swipes, exact five-second double-tap seeking with immediate feedback and coalesced requests with a bounded wait during buffering, hold-for-2× playback, and embedded track selection. Video-area seeks preserve hidden controls, and a tap on a control belongs to that control. Playback brightness is saved app-wide, rather than per video.
- Keeps the screen awake only during active playback. Video uses immersive system bars while controls are hidden; tapping to reveal controls also reveals safely inset status and navigation bars. Library keeps both bars visible without overlapping its header.
- Manages screen orientation explicitly: the library is portrait by default, while the player keeps a manually locked orientation that ignores the device sensor. A labelled **Rotate** control toggles portrait/landscape, and while a video plays the player briefly raises a tappable **Rotate to …** suggestion when the device is held in the other orientation, including while the controls are hidden. Rotation is an Android configuration change the app already handles, so live playback, the MediaSession, progress, and saved settings survive it unchanged. See [Orientation on Android 16 large screens](#orientation-on-android-16-large-screens).
- Decides what happens on foreground loss through two playback settings: **Mini player** (on by default) enters Android's picture-in-picture window when Home is pressed during playback, and closing that window pauses unless **Background playback** (off by default) is on; with **Background playback** on and the mini player off, Home keeps the audio playing through a `mediaPlayback` foreground service while the video decoder is released, and returning re-initializes the video decoder without reloading the file or losing position. Whenever neither setting applies, playback pauses on foreground loss as before. The media notification carries play/pause and Stop actions; Stop releases the player, the session, and the service with nothing left running, and returning to the app afterwards lands in the library on a fresh controller rather than a dead player screen. Background audio that plays to its end retires the service and notification instead of lingering on finished content, and a later replay — a media button, a system Play — brings them back.
- Uses an active MediaSession for audio focus and system media-button control while the app is open, and during approved background audio while the foreground service holds the process. The session is bound to a forwarding player that ignores system Play, media-button resume, and session seeking while a software-decoding offer is pending or a playback error is shown; normal playback responds to them as usual.
- Saves local playback progress every five seconds and when playback pauses or a new file is chosen. Reopening a sufficiently watched document resumes automatically and briefly offers **Start over** below the central playback action.
- Remembers each video's selected audio track and subtitle choice, including **No subtitles** and manually selected external subtitle files, then restores them when that video is reopened.
- Uses Vazirmatn for Media3 subtitle rendering, including external subtitles.
- Pins the interface to English and left-to-right regardless of the Android locale, while user content (filenames, metadata titles, subtitle cues) keeps its own script and direction. Time readouts keep ASCII digits on every locale.

## Build and run

1. Install Android SDK Platform 36.1 and use JDK 24. The included Gradle 8.14.8 wrapper supports running on JDK 24.
2. Set `ANDROID_HOME` to the SDK location, set `sdk.dir` in the untracked `local.properties`, or let Android Studio configure the SDK location.
3. Build with:

   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```

4. Install `app\build\outputs\apk\debug\app-debug.apk` on an Android 10 or later device, the `ButterPlayer_API29` AVD, or the `ButterPlayer_API36` AVD.

The debug variant is the side-by-side dev build: the `debug` build type applies `applicationIdSuffix ".dev"`, so its application ID is `ir.navid.butterplayer.dev`, and a debug-only overlay at `app\src\debug\res\values\strings.xml` changes its launcher label to **Butter Player Dev**. It installs next to the release app without sharing its data. The release application ID is `ir.navid.butterplayer` and its launcher label is **Butter Player**. It installs alongside the original personal build, which keeps its own playback data.

Run `:app:testDebugUnitTest` for local JVM checks of the decoding policy: hardware-only selection and unsupported-track rejection, plus software-playback consent, profile-aware offer matching, offer matching to the current file, session reset on file change, and the approved-software selector ordering. These tests do not start a device or emulator.

`minSdk` is 29, `targetSdk` remains 36, and compilation still uses Android SDK Platform 36.1. The library reads `MediaStore` videos with version-specific access: `READ_EXTERNAL_STORAGE` (declared with `maxSdkVersion="32"`) is requested on Android 10–12, and `READ_MEDIA_VIDEO` is requested on Android 13 and later. Individual videos remain available through the system document picker regardless of library access.

If Windows Gradle fails with `Unable to establish loopback connection` and a stack trace mentioning `UnixDomainSockets.connect`, set the process-local `JAVA_TOOL_OPTIONS` to `-Djdk.net.unixdomain.tmpdir=<absolute path to a nonexistent directory>`. Java's communication pipe then falls back to TCP. Keep this workaround and machine-local proxy settings outside version control.

Build an official release with the sibling private checkout `butter-player-signing`:

```powershell
.\gradlew.bat :app:assembleRelease "-PbutterplayerSigningProperties=../butter-player-signing/release-signing.properties"
```

The signed APK is `app/build/outputs/apk/release/app-release.apk`. R8 minification and resource shrinking are enabled. The private checkout contains the PKCS#12 keystore and its signing properties. Gradle resolves the keystore path relative to the properties file. Public checkouts can build debug APKs and unsigned optimized release APKs without access to the private repository.

For GitHub Releases, attach the signed APK as `butter-player.apk` and its SHA-256 sidecar as `butter-player.apk.sha256`. The English and Persian READMEs and product pages use the latest release's APK asset directly, so keep the asset names stable. Use the version name in the release tag (for example, `v1.0.0`) and increase the Android version code for each new release.

The 1.1.0 release (version code 4) passed 127 JVM tests, debug lint with zero errors and zero `NewApi` findings, and release vital lint. Its optimized APK matched the 1.0.1 signing certificate and upgraded the published 1.0.1 APK on an Android 16 emulator with the existing video permission retained.

The 1.1.1 release (version code 5) passed 127 JVM tests, debug lint with zero errors and zero `NewApi` findings, and release vital lint. The optimized APK matched the published 1.1.0 signing certificate. App switching and permission changes were not verified on a device for this release.

The 1.1.2 release (version code 6) passed 127 JVM tests, debug lint, and release vital lint. The optimized APK matched the published 1.1.1 signing certificate and upgraded 1.1.1 on an Android 17 QPR2 emulator with video permission retained.

The 1.2.0 release (version code 7) passed 127 JVM tests, debug lint, and release vital lint. The optimized APK matched the published 1.1.2 signing certificate and upgraded 1.1.2 on an Android 16 emulator with video permission retained.

The 1.2.1 release (version code 8) passed 127 JVM tests, debug lint with zero errors and zero `NewApi` findings, and release vital lint. The optimized APK matched the published 1.2.0 signing certificate and upgraded 1.2.0 on an Android 16 emulator with video permission retained.

The original personal app used a retired signing key. Its original commits are preserved in Git history. Butter Player uses a new package and release key.

The app source is licensed under the [MIT License](LICENSE). The bundled Vazirmatn fonts keep their [SIL Open Font License 1.1](app/src/main/resources/META-INF/Vazirmatn-OFL.txt), which is included in the APK.

`test-media/` is intentionally ignored by Git. It holds local samples only.

## Orientation on Android 16 large screens

Butter Player requires explicit orientation control: the library is portrait by default and the player is manually locked to portrait or landscape. For apps targeting API 36, Android 16 ignores orientation, resizability, and aspect-ratio restrictions on displays whose smallest width is 600dp or larger — that includes `android:screenOrientation` and runtime `setRequestedOrientation()`, which would leave the Rotate control and the library's portrait default doing nothing on the reference tablet. Source: the Android 16 behavior changes and the large-screen device compatibility guide on developer.android.com.

The app therefore declares the supported opt-out on its single activity:

```xml
<activity android:screenOrientation="portrait" …>
    <property
        android:name="android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY"
        android:value="true" />
</activity>
```

Limits of this approach, from the same official documentation:

- The opt-out is **temporary**: it stops applying once the app targets API level 37. Orientation control then needs a different approach (for example, adapting the layout instead of locking orientation) before raising `targetSdk`.
- With the opt-out, a restricted activity runs in the platform's compatibility mode on large screens, so a portrait library shown on a landscape window can be letterboxed, exactly as in earlier Android versions.
- Displays under 600dp smallest width (phones) are unaffected in either case.
- The `<property>` manifest element only exists from API 31; older Android parsers skip unknown manifest elements, so declaring it is safe with `minSdk 29`. Lint's `LockedOrientationActivity` warning for the manifest lock is expected and deliberate; the project's gate remains zero errors and zero `NewApi` findings.

## Validation notes

The animated rotation suggestion was exercised over bright AVC footage on disposable Android 16 phone and Pixel Tablet emulators, including opposing edges, a tap to rotate in both directions, timeout without repetition, and animator duration scales 1 and 0. The tablet round trip used system auto-rotate off so the emulator's own display rotation did not interfere with the injected sensor readings. Physical-device verification was waived for this UI change.

The device results below predate the Butter Player package and signing change.

### Android 10 compatibility (Milestone 1)

With `minSdk` set to 29, `:app:lintDebug` passes with zero errors and zero `NewApi` findings. Scoped AndroidX opt-ins resolved all 68 Media3 `UnsafeOptInUsageError` findings. The original validation reported 18 warnings and 5 hints. The offline rerun reported 11 warnings and 5 hints, with the `GradleDependency` warnings absent. `:app:lintVitalRelease` passes as part of `:app:assembleRelease`.

When setting `sdk.dir` in a Windows `local.properties` file, use a path such as `C\:/...` to avoid the `PropertyEscape` check. `ANDROID_HOME` also works for SDK discovery.

Both emulator passes used disposable samples generated locally with PyAV (`test-media/generate_compat_samples.py`, git-ignored): 1280×720 H.264/AAC 90 s and 14 s clips plus a 90 s HEVC Main 10 clip.

On the `ButterPlayer_API29` AVD (Android 10, Google APIs x86-64):

- The debug and signed release APKs both install and launch; the merged manifest requests `READ_EXTERNAL_STORAGE` with the API 32 cap respected at install time.
- The system permission dialog reads "Allow Butter Player to access photos and media on your device?". After denial, **Open video** remains available. The picker returns a persistable URI, and playback starts through the emulator's AVC decoder (`OMX.android.goldfish.h264.decoder`), reaching the first frame and completing initial buffering in about 320–520 ms.
- Granting the permission scans `MediaStore`: the nested folder hierarchy (`Movies > butter-player-test > nested`) renders with sort and search controls, and screenshot pixel analysis confirms rendered 30%-duration thumbnails rather than flat placeholders.
- Saved progress survives `am force-stop`: after mid-video playback, re-opening the same document resumed at the saved position with **Start over** visible for three seconds.
- The HEVC Main 10 sample is rejected with "This video is not supported by the device's hardware decoder." (the Goldfish HEVC path cannot decode 10-bit); selecting the H.264 clip immediately afterward plays normally.
- No app crashes appear in logcat across the session. Media pushed for the checks was removed and the app uninstalled afterward.

On the `ButterPlayer_API36` AVD (Android 16, Google APIs x86-64, newly created on this machine):

- The merged manifest requests `READ_MEDIA_VIDEO` (plus the system-added `READ_MEDIA_VISUAL_USER_SELECTED` companion) and does **not** install `READ_EXTERNAL_STORAGE`, confirming the `maxSdkVersion="32"` cap.
- The Android 14+ three-option dialog appears ("Allow limited access / Allow all / Don't allow"). Choosing **Don't allow** leaves the picker working: a Recent-files selection plays through `c2.goldfish.h264.decoder` with the first frame rendered. **Allow all** scans the same `MediaStore` folder hierarchy.
- Saved progress survives `am force-stop`. Reopening the same document resumed at the saved position with **Start over**.
- The HEVC Main 10 sample is rejected with the same clear error and no app crash.

Milestone 1 still requires verification of hardware decoder selection and unsupported-video handling on a physical Android 10 device and the Xiaomi Pad 7.

The hardware-only policy passes eight local JVM tests, debug and signed release builds, and the release's vital lint checks. The earlier Android 16-only signed release passed physical Pad 7 playback and rejection checks on October 8–9, 2026. Synthetic AVC 8-bit and HEVC Main 10 files used `c2.qti.avc.decoder` and `c2.qti.hevc.decoder`, respectively. AVC High 10 with AAC audio showed the hardware-support error, stopped playback, released audio, and disabled Play, Start over, and seeking while keeping Library usable. Selecting a supported video afterward recovered normally. Updating in place retained the existing library folder and playback data. The installed APK's SHA-256 matched the signed release artifact used for those checks.

### One-session software decoding (Milestone 2)

The decoding policy passes 24 local JVM tests (8 pre-existing hardware-policy tests plus 16 software-playback tests covering consent, profile-aware offer matching, offer matching to the current file and request, approved-session file tracking for badge restoration, session reset on file selection, and the approved-software selector ordering) and both debug and signed release builds, including release vital lint. Unit tests run with `testOptions.unitTests.isReturnDefaultValues = true` so Media3 exceptions that read the system clock can be constructed in plain JVM tests. The codecs-string-to-profile mapping used by the offer decision is delegated to Media3's `CodecSpecificDataUtil` and is therefore covered by the device checks below, not by the JVM tests: `android.util.Pair` fields are stubbed in the local JVM environment, so unit tests cannot read the parsed profile.

Runtime checks ran on the `ButterPlayer_API36` AVD (Android 16, Google APIs x86-64) with two git-ignored PyAV samples: `compat-avc-720p.mp4` (1280×720 H.264/AAC, hardware-supported) and `compat-av1-software.mp4` (640×360 AV1/AAC, generated by `test-media/generate_av1_sample.py`). AV1 has no Goldfish hardware decoder on this AVD, so it exercises the real offer/approval path:

- The supported AVC file selects `c2.goldfish.h264.decoder` and shows no **Software decoding** indicator.
- Opening the AV1 file stops playback (audio included), saves progress, and presents **Play once with software decoding** with **Not now**; the Play action and timeline stay blocked while the offer is pending.
- Approving switches the video decoder selector to software-only and reloads at the saved position through `c2.android.av1-dav1d.decoder` (43–48 ms initialization), with the **Software decoding** indicator visible while the controls are shown and after they time out and hide.
- The approved session survives pause/resume and seeking: no decoder re-initialization or playback error occurs across those interactions. (The scripted pause/resume check was timing-sensitive because the overlay hides during playback; the single decoder-initialization log line and the post-resume indicator confirm the session continued.)
- Reopening the same AV1 file starts hardware-only again and re-offers; dismissing with **Not now** leaves the hardware-support error visible with playback stopped and Play disabled.
- Leaving the offer unanswered and selecting the AVC file instead plays it on hardware with no offer or badge, confirming a pending approval cannot start software decoding for a different file.
- A supported file played immediately after a dismissed or failed software attempt still selects hardware and recovers normally.
- No app crashes or ANRs appear in logcat across the runs. Media pushed for the checks was removed and the app uninstalled afterward.

The emulator verified the no-decoder error for a profile mismatch. A file with no matching software MIME type still needs a device check. The retry from a true mid-video hardware failure also remains unverified because the AV1 fixture fails during preparation near position zero.

A follow-up review pass on the emulator verified four fixes to the software-decoding flow with `test-media/validate_review_fixes.ps1`:

- The HEVC Main 10 sample stops with the no-decoder error and Play disabled. The software decoder advertises Main and Main Still profiles, so the player skips the retry offer for Main 10.
- System Play through the MediaSession cannot resume audio-only playback while the offer is pending or after dismissal: the session stays non-playing at position 0 after a dispatched Play, and the offer/error UI is unchanged. During normal playback the same dispatched pause/play reaches the app, pausing and resuming it as usual.
- The **Software decoding** indicator clears when approved playback reaches the end. The follow-up replay check (`test-media/validate_badge_replay.ps1`) confirmed that system Play restarts the same session and restores the indicator with the controls shown or hidden. The log showed one decoder initialization across both plays. Opening the AVC file afterward selected the hardware decoder with no indicator.
- Brightness and volume swipes while the offer is pending leave both settings unchanged: the saved brightness preference and the media-stream volume read identical before and after, whereas the same swipes during normal playback change them.

Physical verification remains pending on the Xiaomi Pad 7 and an Android 10 device. If a device plays the AV1 fixture in hardware, choose a software-only fixture based on that device's codec capabilities.

### Hardware decoder initialization fallback

If the first hardware video decoder fails to initialize, Media3 now retries the device's other hardware decoders before playback fails. This works through a `DefaultRenderersFactory` subclass (`VideoDecoderFallbackRenderersFactory`) that overrides `buildVideoRenderers` to enable Media3's decoder-initialization fallback for a video renderer subclass alone (`SoftwareCappedVideoRenderer`); the factory-wide `setEnableDecoderFallback` flag would also have changed audio renderer initialization, and `DefaultRenderersFactory` hard-wires a stock video renderer, so the builder chain is mirrored in the override. The subclass overrides the renderer's `getDecoderInfos`, the single hook that feeds codec initialization: it keeps every hardware candidate but only the first software candidate, so an approved one-session software retry tries exactly one decoder. Media3 probes format support on its own static path, so track eligibility and everything else about the player are untouched. When every hardware decoder fails, Media3 reports the first decoder's failure, so the existing offer and error messages are unchanged.

Media3 picks the fallback order itself: its video renderer takes the selector's list and stably sorts it so decoders that functionally support the format's MIME type and profile come first. A retried decoder is therefore Media3's best candidate, not a guarantee it can decode the file; a decoder that fails mid-stream is not retried on another hardware decoder.

The 28 JVM tests, `:app:lintDebug` (zero errors, zero `NewApi` findings), debug and signed release builds, release vital lint, and `apksigner` verification all pass. The JVM tests cover the selector invariants the fallback depends on (hardware-only candidates in framework order) and the candidate-limiting logic. An emulator check on the `ButterPlayer_API36` AVD exercised the fallback and the software cap with an injected init failure — a temporary, now-removed selector hook prepended a decoder with a nonexistent codec name and real capabilities: the H.264 sample fell back from the failing fake hardware decoder to `c2.goldfish.h264.decoder` and played normally, and after approving software decoding for the AV1 sample exactly one software decoder was attempted and playback failed with "The software video decoder could not start." rather than silently moving to a second software decoder. A genuine device codec failure — for example concurrent codec-instance exhaustion on a device with several hardware decoders for one MIME type — remains to be verified on the Xiaomi Pad 7 and an Android 10 device.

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

### Open with / file association (Milestone 5)

`ButterPlayer_API36` validated Android `ACTION_VIEW` handoffs end to end with `test-media/validate_open_with.ps1` (38 checks, 0 failures, git-ignored alongside its media): a `video/mp4` MediaStore URI resolves to Butter Player alongside Google Photos (so the system still offers a chooser), `application/x-matroska` resolves to Butter Player alone, a `BROWSABLE`-category view does not resolve here, and neither `application/octet-stream` nor `image/png` routes here. A cold handoff opens the player directly into `c2.goldfish.h264.decoder` playback; a cold re-handoff resumes from Room-saved progress; a warm handoff switches to the second video in the same single activity instance with the first video's progress saved; a repeat same-URI handoff reloads the file; and a Matroska handoff plays through the same path. The launcher intent while paused leaves the player screen and position untouched. An ungranted URI stays in the library with **Could not open this video.**, a declared `image/png` type shows **This file is not a video.**, an `https` URI shows **This file is not a local video.**, and the message clears on Refresh. The launcher and document-picker entries are unchanged. No crashes appeared. Note that `am start` cannot grant read permission on a nonexistent MediaStore ID (the shell itself is refused), so the unreadable case is exercised as a valid URI without a grant. PC gates: 87 JVM tests (9 new), debug and signed release APKs, `:app:lintDebug` at 14 warnings/5 hints with zero errors and no `NewApi`, and an `apksigner`-verified release signature.

A follow-up review re-validated the same matrix on `ButterPlayer_API36` and, as the API-29 complement, on `ButterPlayer_API29` (38 checks, 0 failures each) and added `test-media/probe_recreation_handoff.ps1` (16 checks, 0 failures each): a config-change recreation (dark mode) does not re-deliver a cold handoff the user has left, a fresh cold start still hands off afterward, and a bad warm handoff leaves the playing video untouched and surfaces its message on return to the library. Three fixes came out of that pass: the manifest filter dropped its `BROWSABLE` category (no browser handoff is intended), cold handoffs are delivered only on a fresh launch, and a failed warm handoff's message is no longer cleared on returning to the library.

### Playback lifecycle (Milestone 6)

`ButterPlayer_API36` validated the mini-player and background-audio lifecycle with `test-media/validate_service_lifecycle.ps1` (git-ignored, disposable): with **Background playback** on and the mini player off, the foreground app runs no service and posts no notification, Home keeps the audio playing through the `mediaPlayback` foreground service with its notification up, and returning to the app stops the service, removes the notification, and re-initializes the video decoder — position continues without reloading the file (15860 → 35289 ms across one return); with both settings on, Home enters the mini player, dragging it away hands audio to the service with zero decoder re-initializations while the video track stays disabled, and the return cleans up the same way; the screen-lock path keeps audio playing with the service foreground and stops it on return; and with the defaults (mini player on, background playback off) Home enters the mini player with no service and no notification behind it. No refused foreground-service starts appeared (`blockedStarts=0`).

The one remaining gap in that matrix was the notification's **Stop** action: the run confirmed the notification was up during background audio, but uiautomator dumps of this AVD's shade omit the media-notification row entirely, so Stop could not be tapped and the three checks behind it (stop, service release, notification removal) were skipped.

A follow-up review closed that gap through an invocation path the shade does not gate: `test-media/validate_end_stop.ps1` (git-ignored, 61 checks, 0 failures) on this review's own `LPReview_EndStop_API36` AVD drives Stop as the same `startService` intent the action's PendingIntent carries, and Stop stops playback and releases the service, the notification, and the session with nothing recreated afterward. The same pass verified the end-of-audio cleanup (a clip that finishes in the background retires the service and notification, with no unsolicited restart, and a later system Play replays with the service back), the notification's play/pause title following every pause/play transition, and the foreground return keeping a 60 s clip playing while the video decoder re-initializes without a reload. It also surfaced and fixed a defect the earlier matrix could not reach: Stop runs while the activity is only stopped, not destroyed, so the surviving composition stayed attached to the released controller — a frozen player screen where re-selecting the video never played, because every call on a released ExoPlayer is a silent no-op. The composition now re-attaches to a fresh controller once the app's window is visible again, landing the user in the library. The Stop path is verified by intent delivery, not a real notification tap; the API-29 lifecycle pass has not run, and physical verification of real PiP entry/dismissal remains deferred. PC gates: 99 JVM tests, `:app:lintDebug` lint-neutral with HEAD (17 warnings/5 hints, 0 errors, no `NewApi`), debug and signed release APKs, and an apksigner-verified release signature.

### Internal updater (Milestone 7)

The internal updater passed `test-media/validate_updater.ps1` (git-ignored, alongside its fixtures) on the disposable `LPVerify_M7_API36` AVD against a local fixture server that emulates a GitHub Releases feed over the emulator's `10.0.2.2` alias; every fixture is a debug-signed APK built from this tree, so the install path is exercised exactly as it will behave against the real repository without anything being published. A build with no feed configured states **Updates are unavailable for this build.**, keeps **Check for updates** disabled, offers no fallback link, and never contacts any feed. A configured build reports the newer release with its download size in the interface format, then: seven downloaded-file rejection bars each show their exact message and leave the installed app unchanged (wrong signing certificate, different package, a version name that disagrees with the release tag, a version code that is not newer, a file that is not a valid APK, a size that disagrees with the published asset, and an unreachable download URL), a disagreeing checksum sidecar is rejected while a matching sidecar accepts the download, an up-to-date check downloads nothing, cancelling a download returns to the release, a force-stop re-offers the verified cached file without re-downloading it, declining the system install confirmation keeps the download with the cancellation notice, and confirming installs the verified update (the installed version flips to the new version code and version name, the install-unknown-apps permission stays granted, and the updated app reports itself up to date on the same feed), with the manual fallback opening the releases page in the browser throughout. Two installer-robustness fixes came out of the pass and are both covered by it: the install confirmation now launches with its task cleared, because the install-unknown-apps consent round trip otherwise leaves the installer's task behind with the settings page on top, so a later confirmation is raised underneath it and never seen; and an install still marked in progress when the app's own activity starts again is offered back as ready with **The install did not finish.**, because a successful update kills the process first and the installer's report can fail to reach the app when the consent page covers it. The updater adds only the `INTERNET` and `REQUEST_INSTALL_PACKAGES` permissions, and every downloaded update must clear the signer, package, version, validity, size, and checksum bars before it can reach the system installer. PC gates: 118 JVM tests (19 new: the feed parser and the interface readouts), `:app:lintDebug` at 18 warnings/5 hints with 0 errors and no `NewApi`, release vital lint, a signed release build, and an apksigner-verified signature (60 emulator checks, 0 failures). Physical verification on the Xiaomi Pad 7 and a physical Android 10 device is pending.

A follow-up independent review fixed two download-cancellation defects that the pass above could not see, because both live in the window between a tap and the first progress report and in a stalled connection the scripted fast fixtures never produce: the Download control stayed enabled until the IO thread reported progress, so a second tap started a second download into the same partial file while the first job's cleanup later deleted it, and a Cancel was not a cancel — coroutine cancellation cannot interrupt a blocked socket read, so the transfer kept copying and a stalled one blocked for the full read timeout before reporting `Could not download the update.` The Downloading state now goes up on the tap itself (the control reads **Cancel** from that moment, so no second transfer can start) and `cancelDownload` drops the connection as well as the job, with an `IOException` that finds the job no longer running read as the user's own cancel. Verified emulator-only on the disposable `LPVerify_M7R_API36` AVD with `test-media/validate_updater_cancel.ps1` (git-ignored, like the fixture server's new `/stall` and `/hang` routes): 27 checks after the fix, and a controlled A/B on the same AVD against a pre-fix build reproduced all six disorders (the stalled cancel took ~30 s with a live partial file still being written, and the double tap started 2 concurrent transfers); the 60-check suite above then re-ran unchanged against the fix (60/60). PC gates after the fix: the same 118 JVM tests, `:app:lintDebug` at the unchanged 18-warning/5-hint baseline with 0 errors and no `NewApi`, release vital lint, a signed release build, and an apksigner-verified signature. Physical verification of the cancellation behavior under a real slow or stalled network remains pending.

The debug variant takes optional fixture URLs from `local.properties`. Release builds use the public `navidesma/butter-player` GitHub Releases feed and releases page, regardless of the local properties.

### Gesture seek validation

The follow-up passed 129 JVM tests, debug lint with zero errors, and the debug APK build. On Android 16, four rapid taps advanced the position from 16 to 31 seconds in an AVC sample with 10-second keyframe intervals. Double-tap and swipe feedback appeared with the timeline hidden, and the timeline stayed hidden after release. Time from gesture to the first new frame on the Xiaomi Pad 7 remains unmeasured.

### Library Back and rotation suggestion validation

On the Android 16 emulator, Back closed Settings and returned to the current folder. The next Back press returned to the launcher. Simulated turns placed the upright rotation button at opposite edges, a tap rotated playback, and laying the device flat during the stability delay cancelled the pending suggestion. The debug build and all 126 JVM tests passed, with zero lint errors.

### Integrated Android quality pass (Milestone 9)

The combined build passed 127 JVM tests, debug lint with zero errors and zero `NewApi` findings, and both APK builds. `apksigner` verified the release. The accessibility pass gave the player’s Library and timeline controls a single spoken label each, made each Settings switch row a single toggle, and raised primary text contrast on the dark surface from about 3.1:1 to 7.2:1.

- Android 10 passed 32 of 32 quality checks. Android 16 passed 31 of 32, with a 13.5 s first cold start on a fresh emulator. Three later Android 16 cold launches took 3.7–5.7 s. Both builds stayed responsive with TalkBack bound, and neither logged a Butter Player ANR or fatal exception during the quality suite. The checks inspected accessibility nodes and targets, without capturing TalkBack speech.
- A mid-playback window resize preserved the media session and decoder on both versions. Folding the Android 16 Pixel Fold emulator paused playback when the app lost the foreground. Unfolding preserved the paused position and caused no second decoder initialization.
- The Android 16 Persian-locale retry passed all checks for English/LTR controls, ASCII time readouts, a Persian filename and embedded subtitle, and timeline direction. A System UI ANR on the first attempt prevented the app from being tested until the system dialog was cleared.
- Both Android versions rendered the AVC MP4 and MKV samples and rejected unsupported combinations cleanly. The Android 16 emulator rendered 8-bit HEVC in MKV. Android 10 offered software decoding for it, and Android 16 offered software decoding for AV1. The integrated corpus checked opening and decoder selection. Full track persistence, external subtitle folder matching, and software approval were not reverified across both emulators.
- Android 10 passed background playback, foreground return, screen lock, background completion, and Stop’s visible effects through the notification shade. The scripted PiP dismissal did not close the window. The Stop session-release assertion had a harness error, and the focused retry did not reach active background playback. Android 16 had earlier verified complete Stop cleanup through intent delivery. Both integrated Open with runs covered cold and warm playback, resume, rejected URIs, and the picker, with a launcher assertion left unresolved in each harness run. A separate Android 16 foldable launch confirmed the Library and Open video controls.
- In a 30-row scroll probe, `gfxinfo` reported 109 janky frames out of 113 on Android 10 and 46 out of 77 on Android 16. These are emulator observations under concurrent load. A separate cold Open with instrumentation probe enabled main-thread StrictMode and logged eight disk-read violations during startup, from preferences initialization and updater cache-directory lookup. Startup I/O and scrolling performance remain follow-ups.

## Next considerations

The current slice is intentionally feature-light. The hardware-first policy with one-session approved software decoding passed Android 16 emulator checks and 24 local JVM tests; physical Xiaomi Pad 7 and Android 10 verification of the software path is pending. Milestone 3 covers the release regression matrix. The intermittent heating still needs investigation during a session that actually reproduces it; scheduling and brightness behavior are unchanged.

Android 14+ "Allow limited access" is not yet handled distinctly: with partial photo access the `MediaStore` query returns only the user-selected items, so the library may appear empty while `READ_MEDIA_VISUAL_USER_SELECTED` is granted. The app already shows the standard empty library in that case; treat dedicated partial-access handling as a follow-up only if real users hit it. This is the same item lint flags as `SelectedPhotoAccess`.

Possible follow-up feature: subtitle timing offset. It is not committed scope; choose it only after normal use exposes a real need.
