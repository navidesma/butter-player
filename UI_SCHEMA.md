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

- Video fills the available window and preserves its aspect ratio; the application does not force orientation.
- A control overlay appears on entry and after a single tap. It hides automatically while playing.
- While the overlay is visible, Android's status and navigation bars are visible. When the overlay hides during active playback, both system bars hide for immersive video; Library always restores them.
- The overlay has one central **Play** or **Pause** action, a concise filename, a timeline, elapsed/duration labels, and one **Tracks** entry point.
- Timeline dragging keeps the overlay visible, changes the visual position immediately, and seeks only on release using closest-sync seeking to avoid repeated expensive decoder seeks.
- Swipe horizontally across the unobstructed video area to update the video at the target time during the drag. Seeks are rate-limited to keep the decoder responsive, with one final precise seek on release. A live timestamp preview appears above the central playback action while the swipe is active. The overlay controls keep touch priority, so the Library, Tracks, playback action, and timeline remain directly usable while shown.
- Swipe vertically on the left side of the unobstructed video area to adjust brightness. The selected app-window brightness is saved once the gesture ends and restored for later videos and app launches; it is not a per-video setting.
- Swipe vertically on the right side to adjust Android's media volume. Both vertical gestures show their current percentage while active.
- Double-tap the unobstructed middle left or right video region to seek backward or forward five seconds. These gesture regions remain active while controls are shown; the central action, track button, timeline, and other bottom controls retain touch priority.
- Hold while playing to temporarily use 2× playback; release restores normal speed.
- The screen stays awake only while the player is actively playing. Pausing restores controls and lets Android's normal screen timeout apply.
- Leaving the foreground pauses playback, including minimizing the app and locking the device. Returning leaves the video paused for an explicit resume.
- The active player exposes a MediaSession for audio focus and system media buttons while the app is open.
- Playback requires a hardware video decoder. A video track that exceeds advertised hardware capabilities or has no supported hardware decoder stops playback, including its audio, and shows a concise hardware-support error. Software audio codecs remain permitted. Library thumbnail extraction is separate and uses Android's platform-managed frame extraction.
- A concise playback error appears in the control area when the selected file cannot decode. Play, Start over, and timeline seeking are disabled while an error is shown; Library remains available to choose another file.

## Resume playback

- Progress is stored locally against the stable Android document URI, with no account or network synchronization.
- The player records progress every five seconds and when playback stops or the user selects another file.
- When reopening a document with a saved position at least ten seconds from both the start and the end, playback resumes automatically.
- A small **Start over** action appears above the left side of the timeline for three seconds; selecting it restarts playback at zero. Near-complete videos begin from the start without that action.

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
- Playback controls and the track sheet use Material controls with visible interaction feedback.
- Subtitle rendering uses Vazirmatn, including Persian/RTL external subtitle text.
- The layout adapts to Android 16 tablet window sizes; it does not rely on a locked orientation.
