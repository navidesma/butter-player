# Light Player roadmap

Light Player is a native-first, local Android video player for phones and tablets. Keep it simple, lightweight, and reliable by using Android's native playback stack and prioritizing hardware video decoding. The Xiaomi Pad 7 remains the reference device for hardware playback.

## supported video formats

mp4, mkv, (any other major video format you think should be supported and it is easy for us to implement)

## supported codecs

x264, x264, 10 bit variant of x264 and x265, multi audio channel variants

## target OS and minimum android version

Android 10 (API 29) is the build's `minSdk`. The app targets API 36 and compiles with Android SDK Platform 36.1. API 29 introduced platform flags for hardware-accelerated and software-only codecs. Milestone 1 is implemented and emulator-verified. Physical-device verification is pending.

## video decoding policy

- Start every playback session with Android's hardware video decoders. If hardware cannot play the video and a software decoder can handle it, offer an explicit **Play once with software decoding** action.
- If the first hardware video decoder fails to initialize, Media3 retries the device's other hardware decoders before playback fails. Only initialization walks the hardware list: a decoder that fails mid-stream is not retried on another hardware decoder, and the selector still excludes software decoders until approval, so the fallback can only land on hardware. An approved software retry initializes exactly one software decoder — the first Media3 picks — and never falls through to a second one silently. Audio renderer initialization is unchanged. Device validation of this fallback is pending.
- Approval applies to the current playback session. Pausing, resuming, or seeking stays within that session. Reopening a video or selecting another one starts with hardware decoding again. An approved retry after a mid-video hardware failure resumes from the failure position.
- Keep a **Software decoding** indicator visible with the playback controls while a software decoder is actively decoding.
- Start with Android's built-in software video codecs. Evaluate bundled decoders only if representative files reveal a coverage gap.

## UI

it should be simple elegant, we can use as many android defaults as we want we don't care about the UI being special

## expected features

- good enough file explorer that can scan videos
- being able to resume video from where we were watching, also show how much of a video we have watched and also mark the last video that we have watched
- support subtitles, built in videos or seperate ones, be able to pickup subtitle automatically when it has the same name as the video and also a subtile picker, use Vazirmatn persian font by default which will be provided.
- quick timeline navigation, doable tap to move 5 seconds back and forth, also high performant navigation when swiping, holding hand for 2x speed.
- multi audio and multi subtitle stack support (not that we show both of them but to switch between them)
- portrait library by default and a manually locked player orientation: a labelled Rotate control toggles portrait/landscape independent of the device sensor, and a brief tappable suggestion offers to rotate to the orientation the device is held in while a video plays

## implementation direction

- Build a native Kotlin/Jetpack Compose app using Media3/ExoPlayer and Android `MediaCodec`.
- UI work must follow `AI_DESIGN_GUIDELINES.md`. Keep the interface practical, compact, accessible, and Persian/RTL-ready; use Vazirmatn for subtitles when its font asset is added.

## Milestones

1. **Bring the existing player to Android 10.** Lower `minSdk` to 29, check platform API usage, and adapt MediaStore permissions for Android 10–12 and Android 13 onward. Check library access on grant and denial, opening a file through the system picker, and saved playback progress on Android 10 and 16 emulators. Verify hardware playback and unsupported-video handling on a physical Android 10 device and the Xiaomi Pad 7 before claiming support.

   **Status:** implemented and emulator-verified. Lint reported zero `NewApi` findings. The app requests `READ_EXTERNAL_STORAGE` on API 29–32, capped at API 32 in the manifest, and `READ_MEDIA_VIDEO` on API 33 and later. The `LightPlayer_API29` and `LightPlayer_API36` AVDs passed library grant and denial, document-picker AVC playback, `MediaStore` folder scanning, saved-progress resume with **Start over**, and HEVC Main 10 rejection. Verification on a physical Android 10 device and the Xiaomi Pad 7 is pending.
2. **Add one-session software video playback.** Implement the approval action and the persistent indicator defined above. Test a file that actually uses a software decoder, including approval, dismissal, a retry at the saved failure position, and reopening the file. Verify that supported videos continue to select hardware and that files with no usable decoder show a clear error.

   **Status:** implemented. On `LightPlayer_API36`, AV1 verified approval, dismissal, the persistent indicator, and replay with the same decoder. H.264 verified that the next file starts in hardware. HEVC Main 10 verified the no-decoder error when the software decoder's advertised profiles exclude the track. System Play stayed blocked while approval was pending and after dismissal. All 24 JVM tests passed, both APKs built, and the release signature verified. A disposable Android 16 AVD verified the mid-video failure-position retry through a temporary error-callback injection at 5036 ms of hardware AVC playback: the MediaSession position froze and system Play stayed blocked during approval, playback resumed on `c2.android.avc.decoder` at exactly the failure position, Room held progress there until approval, and the **Software decoding** badge stayed visible; the hook was removed and the disposable AVD deleted afterward. Physical validation — a genuine mid-stream hardware failure, a file with no matching software MIME type, and checks on the Xiaomi Pad 7 and a physical Android 10 device — is deferred at the user's direction and remains pending.
3. **Run release regression checks.** Build debug and signed release APKs, run the unit tests and release vital lint, and verify the release APK signature. On the Pad 7, exercise representative MP4 and MKV files, AVC and HEVC playback, track switching, subtitles, playback controls, and saved progress. Confirm that installing the signed APK over the previous build preserves the library state and playback data.

   **Status:** the PC-side matrix passed at `a9bb7d1` on a fresh offline Gradle run: 24 JVM tests passed, debug and signed release APKs assembled, release vital lint passed, debug lint reported zero errors and zero `NewApi` findings, and `apksigner` verified the release signature. The physical Pad 7 regression pass, the physical Android 10 checks, and the device-dependent questions in the ignored `test-media/REGRESSION_SET.md` remain pending.
4. **Lock orientation per screen.** Keep the library portrait by default and give the player a manually locked portrait/landscape choice through a labelled **Rotate** control, independent of the device sensor. While a video plays, briefly offer a tappable **Rotate to …** suggestion for the orientation the device is held in. Keep the explicit orientation working on Android 16 large screens.

   **Status:** implemented and emulator-verified; physical verification is pending. 40 JVM tests pass, 12 of them covering the orientation mapping and suggestion logic. On `LightPlayer_API36` and `LightPlayer_API29` (both sw800dp), the library opens portrait, the Rotate control toggles the lock with playback state preserved across the configuration change, the suggestion appears only after a stable opposite device orientation and never repeats for a replayed sensor reading, and the library returns to portrait after leaving the player. The activity declares `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` so `screenOrientation` and `setRequestedOrientation()` keep working when targeting API 36; a controlled A/B confirmed the opt-out is load-bearing. Physical checks on the Xiaomi Pad 7 and a physical Android 10 device — the Rotate control, suggestion timing against the real accelerometer (the emulator checks injected sensor values), and the letterboxed compat-mode presentation — remain pending.

## post-0.0.0 candidates

After the compatibility and decoding milestones, consider the following addition if real use shows a need:

- subtitle timing offset for out-of-sync external files;

Before treating the release candidate as reliable on the Xiaomi Pad 7, validate its screen-awake rule, immersive/system-bar transitions, media-button behavior, and Persian external-subtitle folder matching/rendering.
