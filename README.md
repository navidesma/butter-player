<p align="center">
  <img src="assets/readme/app-icon.png" width="76" height="76" alt="Butter Player app icon">
</p>

<h1 align="center">Butter Player</h1>

<p align="center"><strong>Plays smooth as butter.</strong></p>

<p align="center">
  <a href="https://github.com/navidesma/butter-player/releases/latest/download/butter-player.apk"><img src="assets/readme/download-apk.svg" width="172" height="48" alt="Download APK"></a>
</p>

<p align="center">
  <a href="https://github.com/navidesma/butter-player/releases">GitHub Releases</a>
  · <a href="https://navidesma.com/projects/butter-player">Product page</a>
  · <a href="README.fa.md" lang="fa" dir="rtl">راهنمای فارسی</a>
  · <a href="https://navidesma.com/fa/projects/butter-player" lang="fa" dir="rtl">صفحهٔ فارسی</a>
</p>

<p align="center">
  <img src="assets/readme/banner.svg" width="640" alt="Breakfast illustration with toast shaped around a butter play button">
</p>

A lightweight Android player for videos on your phone or tablet. It uses your device’s built-in decoders, starts with hardware acceleration, and comes ready for Persian subtitles.

**Android 10+ · 4.7 MB APK · Arm and x86, 32-bit and 64-bit**

## Screenshots

<p align="center">
  <a href="assets/readme/playback.jpg"><img src="assets/readme/playback.jpg" width="68%" alt="Landscape playback with the timeline, rotation control, and Tracks button visible."></a>
  <a href="assets/readme/library.jpg"><img src="assets/readme/library.jpg" width="30%" alt="Video library showing thumbnails, folder navigation, and saved playback progress."></a>
</p>

<p align="center">
  <a href="assets/readme/persian-subtitles.jpg"><img src="assets/readme/persian-subtitles.jpg" width="68%" alt="Full-screen playback with two lines of Persian subtitles in Vazirmatn."></a>
  <a href="assets/readme/tracks.jpg"><img src="assets/readme/tracks.jpg" width="30%" alt="Tracks sheet with a Persian subtitle track selected and options for external subtitles."></a>
</p>

## Features

- **Hardware-first playback.** Play local MP4 and MKV files with H.264 or HEVC when supported by your device. If a compatible built-in software decoder is available, you can approve it for the current video session.
- **Built-in Persian subtitle support.** Right-to-left rendering and Vazirmatn are preconfigured. Choose an embedded track or open an external SRT, WebVTT, ASS, or SSA file.
- **Local library and resume.** Browse folders, search by filename, and return to the same position with your saved audio and subtitle choices.
- **Gesture controls.** Swipe to seek, double-tap to skip five seconds, or hold for 2× playback. Adjust brightness and volume with vertical swipes.
- **Picture-in-picture and optional background audio.** Watch in Android’s mini player or enable audio-only playback while the app is in the background.
- **Built-in updater.** Check for releases in **Settings → Updates**. Butter Player verifies the APK before handing it to Android for installation approval.

## Build from source

Use JDK 24 and Android SDK Platform 36.1. Set `ANDROID_HOME` or configure the SDK location in `local.properties`, then build with the Gradle wrapper:

```powershell
.\gradlew.bat :app:assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk` and installs as **Butter Player Dev**. See the [development notes](DEVELOPMENT.md) for SDK setup, signing, tests, and device validation, and the [roadmap](ROADMAP.md) for project scope.

## License

Butter Player is distributed under the [MIT License](LICENSE). Vazirmatn is distributed under the [SIL Open Font License 1.1](app/src/main/resources/META-INF/Vazirmatn-OFL.txt).
