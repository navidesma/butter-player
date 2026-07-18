# Light Player — Agent Guide

This file is concise project boot memory. It records current product and implementation decisions; it is not a changelog or a full specification.

## Purpose

Light Player is a lightweight, local-first Android tablet video player, initially optimized for the Xiaomi Pad 7 (Snapdragon 7+ Gen 3 / Adreno 732). It should provide reliable hardware-accelerated playback of common personal video files with a simple Persian-ready interface.

## Current state

- Planning and documentation only; no Android application module exists yet.
- `ROADMAP.md` is the source of truth for product scope and expected capabilities.
- `AI_DESIGN_GUIDELINES.md` is mandatory for all UI and interaction design.
- The user has an Android 16 tablet virtual device already configured in Android Studio.
- Local video samples are present under ignored `test-media/`; Vazirmatn TTF font files are versioned under `ttf/`.

## Platform and architecture decisions

- Android baseline: `minSdk 36`, `targetSdk 36`, and `compileSdk 36` (Android 16 only). Do not add older-Android compatibility branches unless the user explicitly changes this decision.
- Build a native Kotlin Android application with Jetpack Compose and Media3/ExoPlayer backed by Android `MediaCodec` hardware decoding where available. Do not write a playback engine from scratch.
- Optimize and validate primarily against the Xiaomi Pad 7 and the existing Android 16 tablet emulator. Real-device validation is required before declaring playback, decoder, subtitle, or gesture behavior reliable.
- The player should start with MP4 and MKV containers; H.264/AVC and H.265/HEVC playback; multiple audio and subtitle tracks; embedded and external subtitles; and local resume/progress data. Codec and container support is capability-dependent, so unsupported combinations must fail clearly rather than be promised universally.
- Subtitle rendering must support Persian/RTL text and use Vazirmatn. Source TTF files are kept in `ttf/`; copy only the needed weights into Android font resources when the app module is created.
- Local media discovery must use Android's current scoped-storage/media APIs and document picker as appropriate. Do not request broad legacy-storage permissions.

## Android development and emulator notes

- Use the committed Gradle wrapper once the Android project is created.
- Build with the Android Studio-bundled JDK compatible with the selected Android Gradle Plugin, and the installed Android SDK platform 36.1 when available.
- The existing Android Studio Android 16 tablet AVD is the primary emulator target.
- If a future local development service must be reached from the emulator, use `http://10.0.2.2:<port>/`; `localhost` in the emulator refers to the emulator itself. For a USB-connected physical device, `adb reverse tcp:<port> tcp:<port>` permits use of `http://127.0.0.1:<port>/`.
- Keep machine-local proxy, SDK, and signing configuration out of version control.

## Design requirements

- Read and apply `AI_DESIGN_GUIDELINES.md` before designing or implementing any UI.
- Keep the interface concise, information-dense, predictable, and accessibility-first. Avoid marketing-page aesthetics, decorative gradients, excessive cards, shadows, oversized rounded corners, and unnecessary animation.
- Every playback or library screen must make its primary action obvious and provide loading, empty, error, disabled, and success feedback where relevant.

## Important files

- `ROADMAP.md` — product scope and feature expectations.
- `AI_DESIGN_GUIDELINES.md` — mandatory product UI philosophy and review process.
- `ttf/` — versioned Vazirmatn TTF source assets (Regular, Medium, SemiBold, Bold, and additional weights).
- `test-media/` — ignored local playback corpus; currently includes MKV AVC/H.264 and HEVC/H.265 samples, several 10-bit HEVC and 6-channel variants, embedded soft subtitles, and an externally matched SRT sample.
- `AGENTS.md` — this guide.

## Validation

- Once the Android project exists, run the narrowest relevant Gradle task first (for example `gradlew.bat :app:assembleDebug`), then install and test on the configured Android 16 tablet emulator.
- Test playback behavior and subtitle rendering with representative real media files on the Xiaomi Pad 7 before calling a feature complete.
- Put local playback samples in the ignored `test-media/` directory. Do not commit media files, subtitles, screenshots containing personal information, or codec-test artifacts.

## Pending

- Create the Android project foundation and select/pin the Kotlin, Compose, Android Gradle Plugin, and Media3 versions compatible with API 36.
- Define the initial library, player, subtitle, and playback-resume flows before UI implementation.
- Copy the required Vazirmatn weights into Android font resources when the Android resource structure exists.
- Collect a small legal test corpus covering MP4/MKV, AVC/H.264 8-bit and 10-bit, HEVC/H.265 (including Main 10), multiple audio tracks, embedded subtitles, and matching external Persian subtitle files.
