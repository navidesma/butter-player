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

5. **Open videos from other apps (file association / Open with).** Let file managers, galleries, and other apps hand a local video to Light Player through Android's `ACTION_VIEW`. The activity declares filters narrowed to local `content:` and `file:` URIs with a video MIME type, plus the Matroska container types so MKV handoffs resolve; `application/octet-stream` and the `BROWSABLE` category both stay out of the filters — no untyped binaries and no browser handoff are intended. A cold start opens the shared video directly, and a warm start switches to the new video through the same selection pipeline while the current video's progress is saved. The launcher, the library, and the document picker stay unchanged. A URI that is not local, is not video, or cannot be read stays in the library with one concise message. The activity runs as a single task so a second `ACTION_VIEW` never starts a second playback instance, and a cold handoff's intent is delivered only on a fresh launch so an activity recreation never reopens a video the user has left.

   **Status:** implemented and emulator-verified on `LightPlayer_API36` and `LightPlayer_API29`. 9 JVM tests cover the intent-resolution rules. `test-media/validate_open_with.ps1` (ignored) encodes the full pass as 38 checks: system intent resolution (video and Matroska match, BROWSABLE, octet-stream, and image do not, the chooser still offers Photos), cold handoff straight into playback, cold handoff resuming from saved progress, warm handoff switching videos with the first video's progress in Room, a repeat same-URI handoff reloading the file, a Matroska handoff, the launcher intent leaving the paused player untouched, an unreadable URI (no read grant) staying in the library with **Could not open this video.**, a non-video declared type and a non-local scheme each showing their distinct message, the message clearing on Refresh, and unchanged launcher and document-picker entries. `test-media/probe_recreation_handoff.ps1` (ignored) adds 16 checks: a config-change recreation does not re-deliver a cold handoff the user has left, a fresh cold start still hands off afterward, and a bad warm handoff leaves the playing video untouched and surfaces its message on return to the library. Two real bugs surfaced during the first run and were fixed: the consumer's `LaunchedEffect` was keyed on the pending-target state it cleared itself, which cancelled the provider check at its first suspension and silently dropped cold handoffs; and the library's loading effect cleared the message unconditionally on first composition, which wiped a cold-start rejection message in the same frame it was set — the clear now lives at Refresh and video selection. A follow-up review made three more fixes: the manifest filter dropped its `BROWSABLE` category (no browser caller contract), cold handoffs are delivered only on a fresh launch so a config-change recreation cannot reopen a video the user has left, and a message set by a failed warm handoff survives the return to the library instead of being cleared with it — that clear was turning the only feedback for that path into silence. Physical verification on the Xiaomi Pad 7 and a physical Android 10 device is pending.

6. **Add playback settings: picture-in-picture mini player and audio-only background play.** Add the app's first settings surface with two defaults: the Android picture-in-picture mini player is **on**, and audio-only background play is **off**. Closing the PiP window pauses playback unless background play is enabled; when it is enabled, playback continues as audio after the PiP window closes. Whenever neither applies, playback keeps pausing when the app loses the foreground, as it does today.

   **Status:** implemented and Android 16 emulator-verified; physical verification is deferred. `test-media/validate_service_lifecycle.ps1` (git-ignored) drove the full matrix on `LightPlayer_API36`: with background playback on and the mini player off, the foreground app runs no service and posts no notification, Home keeps the audio playing through a foreground `mediaPlayback` service with its notification up, and returning stops the service, removes the notification, and re-initializes the video decoder without reloading the file or losing position; with both settings on, Home enters the mini player, dismissing it hands audio to the service with no decoder re-initialization while the video track stays disabled, and the return cleans up the same way; the screen-lock path keeps audio playing with the service foreground and stops it on return; and with the defaults (mini player on, background playback off) Home enters the mini player with no service or notification behind it. 44 of the script's 54 checks passed. The remaining gap is the notification's **Stop** action: the run confirmed the notification is up during background audio but could not tap Stop, because uiautomator dumps of this AVD's shade omit the media-notification row entirely (the same wall the earlier `probe_notif_stop` probes hit), so the three checks behind it — Stop stopping playback, releasing the service, and removing the notification — were skipped. A follow-up review closed that gap through an invocation path the shade does not gate: `test-media/validate_end_stop.ps1` (git-ignored, 61 checks, 0 failures) drives Stop as the same `startService` intent the action's PendingIntent carries on the review's own `LPReview_EndStop_API36` AVD, and Stop stops playback and releases the service, the notification, and the session with nothing recreated. The same pass verified the end-of-audio cleanup — a clip that finishes in the background retires the service and notification instead of lingering on finished content, and a later system Play replays with the service back — and the notification's play/pause title following every transition. It also surfaced and fixed a defect behind the Stop path: Stop runs while the activity is only stopped, not destroyed, so the surviving composition stayed attached to the released controller — a frozen player screen where re-selecting the video never played; the composition now re-attaches to a fresh controller once the app is visible again, landing the user in the library. A real notification-shade tap on Stop, the API-29 lifecycle pass, and physical verification remain pending.

7. **Add an internal updater against GitHub Releases.** The app checks a GitHub Releases source for a newer signed APK, downloads it, and hands the downloaded file to Android's package installer, which asks for the user's install permission and confirmation. A manual **Open GitHub Releases** action is the fallback whenever the automatic check, the download, or the installer handoff is unavailable or declined. Implement and validate against a private test release source with signed fixture APKs first; only after those checks pass does the updater point at the public repository.

   **Status:** not started.

8. **Structure navigation and player transitions.** Replace the ad-hoc screen swaps between the library, the player, and settings with one navigation graph and back stack, so Back and Up behave consistently across all three screens, and add an animated transition into and out of playback — a shared-element or motion-consistent handoff from the tapped library row to the player surface. The single-task `ACTION_VIEW` handoff, the per-screen orientation policy, the config-change rotation handling, and the English/LTR interface pin must survive the restructure unchanged.

   **Status:** not started. Worked in parallel with Milestone 9 from a separate worktree off the shared baseline, not stacked on top of it; physical verification is deferred.

9. **Integrated Android quality pass.** Run one consolidated quality gate over the whole app: hold the zero-error, zero-`NewApi` lint baseline, complete an accessibility audit (touch targets, content labels, contrast, TalkBack), re-run the Persian/RTL and interface-locale-pin checks, verify large-screen compat mode and resize/fold behavior under the restricted-resizability opt-out, check ANR and strict-mode health plus startup and scroll performance, and re-run the milestone regression corpus end to end on both emulators before the physical devices pick it up.

   **Status:** not started. Worked in parallel with Milestone 8 from a separate worktree off the shared baseline; physical verification is deferred.

## Publication decisions for the public repository

These choices are settled; treat them as durable:

- The public repository starts from a clean snapshot of the current source. The existing Git history, with its development narrative and validation notes, stays private.
- The snapshot excludes the release signing key, its password properties, and any references to private refs, machine-local paths, or internal tooling. Nothing in the public snapshot may expose the private repository's identity or history.
- The existing self-signed release signer stays in the private repository; it rotates only if the public snapshot would otherwise expose it.
- Updates stay internal during development: the updater checks the private test source and signed fixtures, and no public release is published without explicit approval.

## post-0.0.0 candidates

After the compatibility and decoding milestones, consider the following addition if real use shows a need:

- subtitle timing offset for out-of-sync external files;

Before treating the release candidate as reliable on the Xiaomi Pad 7, validate its screen-awake rule, immersive/system-bar transitions, media-button behavior, and Persian external-subtitle folder matching/rendering.
