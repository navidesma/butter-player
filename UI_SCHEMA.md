# Light Player UI Schema

This document covers the Android library, player interaction model, and local resume prompt. It does not cover settings screens.

## Library

- The app uses a dark teal theme centered on `#097969`; primary controls, selection, progress, and Android accent surfaces use this color, while deep teal surfaces preserve contrast for video metadata and controls.
- The application opens to **Library**. It requests Android's scoped video-media access only when the user chooses to browse the device.
- With access, it reads `MediaStore` videos into their real relative-path hierarchy. A folder appears only when it or a descendant contains a video; opening it shows only its direct child folders and direct videos, never a flattened all-media list. Each video row shows a lazy-loaded 16:9 preview from 30% through the video, filename, duration, and watched percentage/progress bar when local progress exists. A neutral thumbnail placeholder remains when Android cannot decode a preview frame.
- The last opened folder is restored after relaunch. **Up** is the explicit parent-folder control; Android Back is consumed on every library page, so it neither changes folder nor closes the application.
- **Search videos** filters only the direct videos in the current folder by filename. A labelled **Clear** action resets the query; a concise empty result appears when nothing matches. Moving between folders clears the query.
- **Sort** uses one menu with **Newest** (default), **Name**, and **Duration** choices for the direct videos in the current folder. It is hidden when that folder has no direct videos.
- The latest watched item is marked **Last played** inside its own folder; document-picker selections remain retained through their persisted URI grant but are not placed into the folder hierarchy.
- **Open video** always opens the Android document picker and remains available when access is denied or no media is found.
- **Refresh** reloads the scoped media list and local progress, so videos copied to the device while the app is open appear immediately.
- Selecting a video opens the existing player. The labelled **Library** control and Android Back return to the current folder after saving the current position.

## Entry state

- The empty state has one primary action: **Open video**.
- It reports whether the device exposes hardware H.264 and H.265 decoders, but does not promise support for every profile or container combination.
- The Android system document picker is the entry point for local media files.

## Active player

- Video fills the available window and preserves its aspect ratio. Orientation in the player is a manual choice, not a sensor choice: see [Orientation](#orientation).
- A control overlay appears on entry and after a single tap. It hides automatically while playing.
- While the overlay is visible, Android's status and navigation bars are visible. When the overlay hides during active playback, both system bars hide for immersive video; Library always restores them.
- The overlay anchors **Library** top-leading, keeps one central **Play** or **Pause** action, and bottom-anchors one unit: a concise filename, a timeline with aligned elapsed/duration labels, and a grouped **Rotate** + **Tracks** row beneath it. The central action is a fixed-size 72×56dp touch target identical in the Play and Pause states, centered in the region between the top row and the bottom unit; transient messages (the software offer, a playback error, **Start over**) render at the bottom-leading of that region, so they never move a persistent control. Transient feedback (swipe timestamp, brightness/volume percentage, 2×, double-tap label) anchors 72 dp above or below the central action, and that offset shrinks when the region is too short for it — a short landscape can leave less room than twice 72 dp between the action and the persistent controls — so a chip's own bounds stay inside the region; the action's touch target stays clear above all.
- The timeline is a wide rounded track with a thumb and a generous touch target. Dragging horizontally moves the playhead one to one with the finger. Lifting the finger upward without releasing progressively slows the drag: positioning switches to relative horizontal deltas scaled by a factor that falls off continuously with the lift height, so vertical movement never moves the playhead and lowering the finger back to the bar restores full speed without a jump. A timestamp of the dragged position appears above the timeline only while the drag is held. The timeline seeks once on release, using exact seeking for that single commit so the playhead lands precisely where it was released; all other seek paths (swipe-seek, Start over, resume, external subtitle attach) keep the player's closest-sync default. Tapping the track places the playhead at the tapped point. Timeline dragging keeps the overlay visible and changes the visual position immediately; a cancelled drag (pointer cancellation, blocked playback mid-drag, or leaving the player) releases the position without seeking.
- Keyboard arrows step the timeline by 1% of the duration, Home/End jump to the ends, and the adjustable slider semantics remain available to accessibility services; each step or adjustment commits immediately.
- Swipe horizontally across the unobstructed video area to update the video at the target time during the drag. Seeks are rate-limited to keep the decoder responsive, with one final precise seek on release. A live timestamp preview appears just above the central playback action while the swipe is active, anchored to the central action so it never overlaps it. The overlay controls keep touch priority, so the Library, Tracks, playback action, and timeline remain directly usable while shown.
- Swipe vertically on the left side of the unobstructed video area to adjust brightness. The selected app-window brightness is saved once the gesture ends and restored for later videos and app launches; it is not a per-video setting.
- Swipe vertically on the right side to adjust Android's media volume. Both vertical gestures show their current percentage while active, in the feedback slot just above the central playback action.
- Double-tap the unobstructed middle left or right video region to seek backward or forward five seconds. One deliberate double tap always seeks exactly once and never toggles the controls or the central action; a transient label just below the central playback action names the signed amount and the resulting position for three seconds, anchored to the central action so it never overlaps or moves it. Continued taps keep stepping one interval each within the double-tap window (a triple tap moves twice, a four-tap burst three times), and a tap that lands after the window is a fresh single tap that toggles the overlay. Each step commits with the same exact seeking as a timeline release, so a step lands where it asked even in long-GOP media where closest-sync seeking would snap back to the keyframe the playhead already sits on. `ExoPlayer` reports each requested target immediately, so the accumulation and any later seek path (timeline, swipe, session, Start over) share one source of truth and a rapid burst never resumes from a stale request. A second finger landing cancels the open sequence, since a multi-pointer touch is not a double tap. The gesture regions remain active while controls are shown; the central action, track button, timeline, and other bottom controls retain touch priority over the regions their own touch targets occupy — including the fixed touch target around the central Play/Pause action, so a double tap that starts on a control belongs to that control and never seeks.
- Hold while playing to temporarily use 2× playback; release restores normal speed. The **2×** indicator shares the feedback slot just above the central playback action.
- The screen stays awake only while the player is actively playing. Pausing restores controls and lets Android's normal screen timeout apply.
- Leaving the foreground pauses playback, including minimizing the app and locking the device. Returning leaves the video paused for an explicit resume.
- The active player exposes a MediaSession for audio focus and system media buttons while the app is open. System Play, media buttons, and session seeking are ignored while a software-decoding offer is pending or a playback error is shown, so they cannot resume audio-only playback; normal playback responds to them as usual.
- Playback starts with a hardware video decoder. A video track that exceeds advertised hardware capabilities or has no supported hardware decoder stops playback, including its audio, and either offers a one-session software retry or shows the hardware-support error. Software audio codecs remain permitted. Library thumbnail extraction is separate and uses Android's platform-managed frame extraction.
- When hardware decoding fails, **Play once with software decoding** and **Not now** appear if an Android software decoder matches the video MIME type and its advertised profiles include the track's profile when both are known. While the offer is pending, Play, the timeline, and brightness and volume swipes are disabled. Library and Tracks remain available. Approving reloads the video at the failure position and shows **Software decoding** once a software decoder is active. Dismissing leaves the hardware-support error with playback stopped. If the software decoders advertise profiles and none matches the track, the player shows the no-decoder error.
- The approval covers only the current playback session: pause, resume, and seeking keep it, while reopening the same file or selecting another one restarts hardware-only. The offer and the approved retry always belong to the video that failed, so a pending approval cannot apply to a different file.
- While a software video decoder is active, a **Software decoding** indicator appears above the Library control while the playback controls are shown; it disappears with the controls and returns with them, and it clears when playback ends, a decoding failure occurs, or a new file starts. It returns when the same approved session plays again (after system Play restarts the ended session, even when the decoder is reused and no new initialization fires).
- A concise playback error appears below the central action, above the filename, when the selected file cannot decode, including when an approved software retry fails or no decoder on the device can play the file. Play, Start over, and timeline seeking are disabled while an error is shown; Library remains available to choose another file.

## Resume playback

- Progress is stored locally against the stable Android document URI, with no account or network synchronization.
- The player records progress every five seconds and when playback stops or the user selects another file.
- When reopening a document with a saved position at least ten seconds from both the start and the end, playback resumes automatically.
- A small **Start over** action appears at the leading side below the central action, above the filename, for three seconds; selecting it restarts playback at zero. Near-complete videos begin from the start without that action.

## Orientation

- The library opens in portrait by default and returns to portrait whenever the user leaves the player.
- In the player, orientation is manually locked and ignores the device sensor: a labelled **Rotate** control in the grouped bottom row (beside **Tracks**) toggles between portrait and landscape. Rotation is applied as an Android configuration change the app already handles, so live playback, the MediaSession, progress, and saved settings survive it without restarting the file.
- When the device is physically held in the orientation the player is not locked to, the player briefly shows a tappable **Rotate to …** suggestion near the top of the video area, including while the playback controls are hidden. Selecting it rotates to the orientation the device is held in. The suggestion expires after a few seconds and never repeats for a replayed unchanged sensor reading, whether it expired, a manual rotate flipped the lock, or backgrounding intervened. When the device stably returns to the orientation the player is locked to, any still-visible suggestion is dismissed as stale, and the next stable move to the opposite orientation raises a fresh one. A manual rotate, returning to the library, or backgrounding also clears a visible suggestion immediately.
- On Android 16 (API 36) large screens the app declares the supported `PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` opt-out so its explicit orientation requests keep working; see [README](README.md) for the limits of that opt-out.

## Tracks

- **Tracks** opens one bottom sheet with audio and subtitle choices.
- One audio track can be active. Subtitle tracks can be selected or disabled.
- The selected audio track and subtitle choice are restored per video URI. This includes **No subtitles** and a manually picked external subtitle whose persisted Android URI remains available; if a remembered embedded track no longer exists, playback uses the media default instead.
- Track labels prefer nonblank embedded labels, then language, then a short numbered fallback.
- The same sheet provides **Pick subtitle** for SRT, WebVTT, ASS, and SSA files; the selected file is attached at the current playback position and selected over an embedded default subtitle.
- **Choose subtitle folder** retains a scoped folder grant. When a later video has the same basename as a supported subtitle in that folder, the external subtitle is attached automatically.
- The selected external filename is shown with a **Clear external subtitle** action. The sheet scrolls or expands when its track list exceeds the available space.

## Accessibility and layout

- Text actions remain labelled; icons do not replace labels in the initial slice.
- The interface language and layout direction are fixed to English and left-to-right regardless of the device locale: `MainActivity.attachBaseContext` wraps the activity's resources in the interface locale and `setContent` pins Compose's layout direction. Interface text has no translations to switch between, so this is not a per-app-language feature; system UI and other apps are untouched.
- Time and count readouts (durations, elapsed time, double-tap feedback, percentages) render with ASCII digits and separators on every device locale, because every interface-facing `String.format` passes the interface locale explicitly.
- User content keeps its own script and direction: filenames and embedded metadata titles render as stored, and Persian/RTL subtitle cues keep their bidi shaping inside the left-to-right view.
- Playback controls and the track sheet use Material controls with visible interaction feedback. The timeline renders in the theme's colors and keeps its thumb and focus ring inside its touch target.
- Subtitle rendering uses Vazirmatn, including Persian/RTL external subtitle text.
- The layout adapts to Android 16 tablet window sizes; orientation is an explicit per-screen choice (see [Orientation](#orientation)) rather than something the UI must handle in every state, but no playback or library screen assumes a fixed orientation.
